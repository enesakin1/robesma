"""Adapter around python-roborock for a single Q7 Max (V1 protocol).

Verified against python-roborock 7.13.0:
- login: RoborockApiClient.request_code()/code_login()
- discovery: create_device_manager(UserParams(...)).get_devices()
- status: device.v1_properties.status.refresh()
- rooms: device.v1_properties.rooms.refresh()
- selective clean: APP_SEGMENT_CLEAN params=[{"segments": [...], "repeat": 1}]
- full clean: APP_START, dock: APP_CHARGE, pause: APP_PAUSE, stop: APP_STOP
- resume: APP_START when paused, or when a low-battery pause left an unfinished
  job and the robot is charging at the dock (in_cleaning != 0)
- remap: DEL_MAP with the current map_flag, then APP_START_BUILD_MAP
  (quick map builder; destructive, physically unverified)
"""

from __future__ import annotations

import asyncio
import json
import logging
import time
from dataclasses import asdict, dataclass
from typing import Any

import aiohttp
from roborock.data import UserData
from roborock.devices.device import RoborockDevice
from roborock.devices.device_manager import UserParams, create_device_manager
from roborock.exceptions import (
    RoborockAccountDoesNotExist,
    RoborockBackoffException,
    RoborockConnectionException,
    RoborockDeviceBusy,
    RoborockException,
    RoborockInvalidCode,
    RoborockInvalidCredentials,
    RoborockInvalidEmail,
    RoborockInvalidStatus,
    RoborockInvalidUserAgreement,
    RoborockNoResponseFromBaseURL,
    RoborockNoUserAgreement,
    RoborockRateLimit,
    RoborockTimeout,
    RoborockTooFrequentCodeRequests,
    RoborockUnsupportedFeature,
    UnknownMethodError,
)
from roborock.roborock_typing import RoborockCommand
from roborock.web_api import RoborockApiClient

from .config import Settings
from .db import Database
from .errors import (
    AppError,
    auth_expired,
    auth_required,
    command_rejected,
    device_busy,
    device_not_found,
    device_offline,
    invalid_state,
    login_required,
    roborock_timeout,
    roborock_unavailable,
    rooms_unavailable,
    unknown_room,
    unsupported_command,
)
from .i18n import localized
from .security import SessionCipher
from .turkish import (
    error_text,
    has_interrupted_job,
    is_charging,
    is_cleaning,
    is_docked,
    is_mapping,
    is_offline,
    is_paused,
    is_returning,
    state_name,
    state_text,
    success_message,
    verification_matches,
)

_LOGGER = logging.getLogger(__name__)
_PENDING_LOGIN_TTL = 600.0
# Failures that are worth one immediate retry: the Roborock channel can drop a
# single request and recover on the next one (seen with the Q7 Max at idle).
_TRANSIENT_READ_CODES = {"BACKEND_ERROR", "ROBOROCK_TIMEOUT", "DEVICE_OFFLINE"}


@dataclass
class StoredSession:
    username: str
    user_data: dict[str, Any]
    base_url: str | None
    device_duid: str | None = None
    device_name: str | None = None

    def to_bytes(self) -> bytes:
        return json.dumps(asdict(self), ensure_ascii=False, separators=(",", ":")).encode("utf-8")

    @classmethod
    def from_bytes(cls, raw: bytes) -> "StoredSession":
        data = json.loads(raw.decode("utf-8"))
        return cls(
            username=str(data["username"]),
            user_data=dict(data["user_data"]),
            base_url=data.get("base_url"),
            device_duid=data.get("device_duid"),
            device_name=data.get("device_name"),
        )


@dataclass
class PendingLogin:
    client: RoborockApiClient
    expires_at: float


def mask_email(email: str) -> str:
    local, _, domain = email.partition("@")
    if not domain:
        return "***"
    visible = local[:1] if local else ""
    return f"{visible}***@{domain}"


def mask_duid(duid: str | None) -> str:
    if not duid:
        return "***"
    return f"{duid[:4]}***"


def _enum_int(value: Any) -> int | None:
    if value is None:
        return None
    if hasattr(value, "value"):
        value = value.value
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


class RoborockService:
    """Owns the Roborock session, device manager and command serialization."""

    def __init__(self, settings: Settings, db: Database) -> None:
        self._settings = settings
        self._db = db
        self._cipher = SessionCipher(settings.encryption_key)
        self._session: StoredSession | None = None
        self._manager = None
        self._device: RoborockDevice | None = None
        self._http: aiohttp.ClientSession | None = None
        self._state_lock = asyncio.Lock()
        self._command_lock = asyncio.Lock()
        self._pending: dict[str, PendingLogin] = {}

    # ------------------------------------------------------------------ lifecycle
    async def close(self) -> None:
        if self._manager is not None:
            try:
                await self._manager.close()
            except Exception:  # noqa: BLE001 - teardown must not mask shutdown
                _LOGGER.warning("Roborock manager could not be closed cleanly")
            self._manager = None
            self._device = None
        if self._http is not None and not self._http.closed:
            await self._http.close()
        self._http = None
        self._pending.clear()

    async def _get_http(self) -> aiohttp.ClientSession:
        if self._http is None or self._http.closed:
            timeout = aiohttp.ClientTimeout(
                total=self._settings.roborock_connect_timeout,
                connect=15,
                sock_read=30,
            )
            self._http = aiohttp.ClientSession(timeout=timeout)
        return self._http

    # ------------------------------------------------------------------ session storage
    async def _load_session(self) -> StoredSession | None:
        if self._session is not None:
            return self._session
        raw = await self._db.load_session()
        if raw is None:
            return None
        try:
            self._session = StoredSession.from_bytes(self._cipher.decrypt(raw))
        except (ValueError, KeyError, json.JSONDecodeError):
            _LOGGER.warning("Stored Roborock session is unreadable; clearing it")
            await self._db.delete_session()
            self._session = None
            return None
        return self._session

    async def _save_session(self) -> None:
        if self._session is None:
            return
        await self._db.save_session(self._cipher.encrypt(self._session.to_bytes()))

    async def _clear_session(self) -> None:
        self._session = None
        await self._db.delete_session()
        if self._manager is not None:
            try:
                await self._manager.close()
            except Exception:  # noqa: BLE001
                _LOGGER.debug("Manager close failed during session invalidation")
        self._manager = None
        self._device = None

    # ------------------------------------------------------------------ login
    def _prune_pending(self) -> None:
        now = time.monotonic()
        for email in [email for email, pending in self._pending.items() if pending.expires_at <= now]:
            self._pending.pop(email, None)

    async def request_code(self, email: str) -> str:
        email = email.strip().lower()
        self._prune_pending()
        http = await self._get_http()
        client = RoborockApiClient(username=email, session=http)
        try:
            await asyncio.wait_for(client.request_code(), timeout=self._settings.roborock_command_timeout)
        except (RoborockTooFrequentCodeRequests, RoborockRateLimit) as exc:
            raise AppError(
                "ROBOROCK_RATE_LIMIT",
                localized(en="Too many code requests. Please wait a few minutes and try again.", tr="Çok fazla kod istendi. Lütfen birkaç dakika sonra tekrar deneyin."),
                429,
            ) from exc
        except RoborockInvalidEmail as exc:
            raise AppError("ROBOROCK_INVALID_EMAIL", localized(en="That email address is not valid.", tr="E-posta adresi geçersiz."), 422) from exc
        except RoborockAccountDoesNotExist as exc:
            raise AppError("ROBOROCK_ACCOUNT_NOT_FOUND", localized(en="No Roborock account was found for that email.", tr="Bu e-posta ile Roborock hesabı bulunamadı."), 404) from exc
        except RoborockNoResponseFromBaseURL as exc:
            raise AppError(
                "ROBOROCK_UNAVAILABLE",
                localized(en="Could not reach the Roborock server. Check your internet connection.", tr="Roborock sunucusuna ulaşılamadı. İnternet bağlantısını kontrol edin."),
                502,
            ) from exc
        except (asyncio.TimeoutError, TimeoutError) as exc:
            raise roborock_timeout() from exc
        except (aiohttp.ClientError, OSError, RoborockConnectionException) as exc:
            raise roborock_unavailable() from exc
        except RoborockException as exc:
            _LOGGER.warning("Roborock code request failed (%s)", type(exc).__name__)
            raise roborock_unavailable() from exc

        self._pending[email] = PendingLogin(client=client, expires_at=time.monotonic() + _PENDING_LOGIN_TTL)
        return localized(en="Verification code sent to your email.", tr="Doğrulama kodu e-posta adresinize gönderildi.")

    async def verify_code(self, email: str, code: str) -> dict[str, Any]:
        email = email.strip().lower()
        self._prune_pending()
        http = await self._get_http()
        pending = self._pending.get(email)
        client = pending.client if pending is not None else RoborockApiClient(username=email, session=http)
        try:
            user_data = await asyncio.wait_for(
                client.code_login(code), timeout=self._settings.roborock_command_timeout
            )
            base_url = await asyncio.wait_for(client.base_url, timeout=15)
        except RoborockInvalidCode as exc:
            raise AppError("ROBOROCK_CODE_INVALID", localized(en="That verification code is invalid. Please check it.", tr="Doğrulama kodu geçersiz. Kodu kontrol edin."), 401) from exc
        except RoborockNoUserAgreement as exc:
            raise AppError(
                "ROBOROCK_USER_AGREEMENT",
                localized(en="Please accept the Roborock user agreement in the Roborock app first.", tr="Roborock kullanıcı sözleşmesini önce Roborock uygulamasında kabul edin."),
                422,
            ) from exc
        except RoborockInvalidUserAgreement as exc:
            raise AppError(
                "ROBOROCK_USER_AGREEMENT",
                localized(en="The Roborock agreement needs to be accepted again. Sign in with the Roborock app and try again.", tr="Roborock sözleşmesi yeniden kabul edilmeli. Roborock uygulamasından giriş yapıp tekrar deneyin."),
                422,
            ) from exc
        except RoborockTooFrequentCodeRequests as exc:
            raise AppError("ROBOROCK_RATE_LIMIT", localized(en="Too many attempts. Please wait a moment.", tr="Çok fazla deneme yapıldı. Lütfen bekleyin."), 429) from exc
        except (asyncio.TimeoutError, TimeoutError) as exc:
            raise roborock_timeout() from exc
        except (aiohttp.ClientError, OSError, RoborockConnectionException) as exc:
            raise roborock_unavailable() from exc
        except RoborockException as exc:
            _LOGGER.warning("Roborock code login failed (%s)", type(exc).__name__)
            raise roborock_unavailable() from exc

        self._pending.pop(email, None)
        await self._clear_session()
        self._session = StoredSession(
            username=email,
            user_data=user_data.as_dict(),
            base_url=base_url,
            device_duid=None,
            device_name=None,
        )
        await self._save_session()

        message = localized(en="Signed in to your Roborock account.", tr="Roborock hesabına giriş yapıldı.")
        device_info = None
        try:
            device = await self._ensure_device()
            device_info = self._device_out(device, selected=True)
            message = localized(en=f"Signed in. Found {device.name}.", tr=f"Giriş başarılı. {device.name} bulundu.")
        except AppError as exc:
            # Login itself succeeded; the robot may be offline. Report that without
            # discarding the valid, encrypted session.
            message = localized(en=f"Signed in, but the robot could not be verified right now: {exc.message}", tr=f"Giriş başarılı, ancak robot şu anda doğrulanamadı: {exc.message}")
        return {
            "ok": True,
            "roborock_logged_in": True,
            "account": mask_email(email),
            "device": device_info,
            "message": message,
        }

    async def logout(self) -> None:
        await self._clear_session()
        await self._db.delete_room_names()
        self._pending.clear()

    # ------------------------------------------------------------------ discovery
    async def get_session_info(self) -> dict[str, Any]:
        session = await self._load_session()
        if session is None:
            return {
                "ok": True,
                "paired": True,
                "roborock_logged_in": False,
                "account": None,
                "device": None,
                "message": localized(en="Sign in to your Roborock account.", tr="Roborock hesabına giriş yapın."),
            }
        device_out = None
        if session.device_duid:
            device_out = {
                "duid_masked": mask_duid(session.device_duid),
                "name": session.device_name or "Roborock",
                "online": None,
                "protocol": "1.0",
                "selected": True,
            }
        return {
            "ok": True,
            "paired": True,
            "roborock_logged_in": True,
            "account": mask_email(session.username),
            "device": device_out,
            "message": None,
        }

    async def list_devices(self) -> list[dict[str, Any]]:
        await self._ensure_device()
        assert self._manager is not None
        devices = await self._manager.get_devices()
        selected_duid = self._device.duid if self._device is not None else None
        return [self._device_out(device, selected=device.duid == selected_duid) for device in devices]

    @staticmethod
    def _device_out(device: RoborockDevice, selected: bool) -> dict[str, Any]:
        return {
            "duid_masked": mask_duid(device.duid),
            "name": device.name,
            "online": device.device_info.online,
            "protocol": device.device_info.pv,
            "selected": selected,
        }

    async def _select_device(self, devices: list[RoborockDevice]) -> RoborockDevice:
        v1_devices = [device for device in devices if device.v1_properties is not None]
        if not v1_devices:
            raise device_not_found(localized(en="No map-capable Roborock vacuum was found in this account.", tr="Hesapta harita destekli bir Roborock süpürge bulunamadı."))

        if self._settings.device_name:
            wanted = self._settings.device_name.casefold()
            matches = [device for device in v1_devices if device.name.casefold() == wanted]
            if not matches:
                raise device_not_found(localized(en=f"No robot named '{self._settings.device_name}' was found.", tr=f"'{self._settings.device_name}' adlı robot bulunamadı."))
            return matches[0]

        session = await self._load_session()
        if session and session.device_duid:
            for device in v1_devices:
                if device.duid == session.device_duid:
                    return device

        q7_devices = [
            device
            for device in v1_devices
            if "q7" in f"{device.name} {device.product.model}".casefold()
        ]
        if len(q7_devices) == 1:
            return q7_devices[0]
        if len(v1_devices) == 1:
            return v1_devices[0]
        names = ", ".join(device.name for device in v1_devices)
        raise device_not_found(
            localized(en=f"Several suitable robots were found ({names}). Set ROBOROCK_DEVICE_NAME.", tr=f"Birden fazla uygun robot bulundu ({names}). ROBOROCK_DEVICE_NAME ayarlayın.")
        )

    async def _ensure_device(self) -> RoborockDevice:
        session = await self._load_session()
        if session is None:
            raise login_required()
        if self._device is not None:
            return self._device

        async with self._state_lock:
            if self._device is not None:
                return self._device
            http = await self._get_http()

            async def discover() -> RoborockDevice:
                user_data = UserData.from_dict(session.user_data)
                manager = await create_device_manager(
                    UserParams(
                        username=session.username,
                        user_data=user_data,
                        base_url=session.base_url,
                    ),
                    session=http,
                )
                self._manager = manager
                found = await manager.get_devices()
                return await self._select_device(found)

            try:
                # Discovery opens the persistent MQTT connection to the robot.
                # Without this bound an unreachable robot would hang the request
                # until the client gave up.
                device = await asyncio.wait_for(
                    discover(), timeout=self._settings.roborock_connect_timeout
                )
            except (asyncio.TimeoutError, TimeoutError) as exc:
                self._manager = None
                self._device = None
                raise roborock_timeout() from exc
            except RoborockInvalidCredentials as exc:
                await self._clear_session()
                raise auth_expired() from exc
            except RoborockException as exc:
                _LOGGER.warning("Device discovery failed (%s)", type(exc).__name__)
                raise AppError(
                    "DEVICE_DISCOVERY_FAILED",
                    localized(en="Could not get the robot list. Check the Roborock connection.", tr="Robot listesi alınamadı. Roborock bağlantısını kontrol edin."),
                    502,
                ) from exc
            except (aiohttp.ClientError, OSError) as exc:
                raise roborock_unavailable() from exc

            self._device = device
            session.device_duid = device.duid
            session.device_name = device.name
            await self._save_session()
            return device

    # ------------------------------------------------------------------ status / rooms
    async def _read_status(self, device: RoborockDevice) -> dict[str, Any]:
        if device.v1_properties is None:
            raise unsupported_command()
        if device.device_info.online is False:
            raise device_offline()
        try:
            status = device.v1_properties.status
            await asyncio.wait_for(status.refresh(), timeout=self._settings.roborock_command_timeout)
        except RoborockInvalidCredentials as exc:
            await self._clear_session()
            raise auth_expired() from exc
        except (asyncio.TimeoutError, TimeoutError, RoborockTimeout) as exc:
            raise roborock_timeout() from exc
        except (RoborockConnectionException, RoborockBackoffException, aiohttp.ClientError, OSError) as exc:
            raise device_offline() from exc
        except RoborockException as exc:
            _LOGGER.warning("Status refresh failed (%s: %.300s)", type(exc).__name__, exc)
            if "timed out" in str(exc).casefold():
                # The library raises a generic RoborockException (not
                # RoborockTimeout) when both its local and MQTT attempts run
                # out of time.
                raise roborock_timeout() from exc
            raise roborock_unavailable() from exc

        state_code = _enum_int(status.state)
        error_code = _enum_int(status.error_code)
        in_cleaning = _enum_int(getattr(status, "in_cleaning", None))
        battery = status.battery
        online = not is_offline(state_code)
        return {
            "state_code": state_code,
            "state": state_name(state_code),
            "state_text": state_text(state_code),
            "battery": battery,
            "charging": is_docked(state_code),
            "cleaning": is_cleaning(state_code),
            "paused": is_paused(state_code),
            "docked": is_docked(state_code),
            "returning": is_returning(state_code),
            "in_cleaning": in_cleaning,
            "interrupted_job": has_interrupted_job(in_cleaning),
            "error_code": error_code,
            "error_text": error_text(error_code),
            "map_present": bool(status.map_present),
            "map_flag": status.current_map,
            "online": online,
        }

    async def _read_status_with_retry(
        self,
        device: RoborockDevice,
        *,
        retry_delay: float = 0.5,
    ) -> dict[str, Any]:
        """Retry one transient status failure before surfacing it to the app.

        The robot's cloud/MQTT channel occasionally drops a single request and
        answers the next one; without this the user sees "Roborock
        bağlantısında bir sorun oluştu" until the official app wakes the robot.
        """
        try:
            return await self._read_status(device)
        except AppError as exc:
            if exc.code not in _TRANSIENT_READ_CODES:
                raise
            _LOGGER.info("Transient robot status failure (%s); retrying once", exc.code)
            await asyncio.sleep(retry_delay)
            return await self._read_status(device)

    async def _read_rooms_with_retry(
        self,
        device: RoborockDevice,
        status: dict[str, Any],
        map_flag: int | None = None,
        *,
        retry_delay: float = 0.5,
    ) -> dict[str, Any]:
        try:
            return await self._read_rooms(device, status, map_flag)
        except AppError as exc:
            if exc.code not in _TRANSIENT_READ_CODES and exc.code != "ROOMS_UNAVAILABLE":
                raise
            _LOGGER.info("Transient robot room failure (%s); retrying once", exc.code)
            await asyncio.sleep(retry_delay)
            return await self._read_rooms(device, status, map_flag)

    async def status(self) -> dict[str, Any]:
        device = await self._ensure_device()
        result = await self._read_status_with_retry(device)
        if not result["online"]:
            raise device_offline()
        return result

    async def rooms(self, map_flag: int | None = None) -> dict[str, Any]:
        device = await self._ensure_device()
        status = await self._read_status_with_retry(device)
        if not status["online"]:
            raise device_offline()
        return await self._read_rooms_with_retry(device, status, map_flag)

    async def _read_rooms(
        self,
        device: RoborockDevice,
        status: dict[str, Any],
        map_flag: int | None = None,
    ) -> dict[str, Any]:
        if device.v1_properties is None:
            raise unsupported_command()
        if not status.get("map_present"):
            raise rooms_unavailable(
                localized(en="The robot has no saved map. Create one in the Roborock app.", tr="Robotun kayıtlı haritası yok. Roborock uygulamasında bir harita oluşturun.")
            )

        current_flag = status.get("map_flag")
        mappings = await self._refresh_current_mappings(device)

        known_flags, add_times = await self._list_map_flags(device)

        # Fast path: a single known map (or none listed) with rooms on the
        # current map needs no map switching at all.
        if len(known_flags) <= 1 and map_flag is None:
            if not mappings:
                mappings = await self._home_current_mappings(device)
            if not mappings:
                raise rooms_unavailable(
                    localized(en="No rooms are defined on the robot map.", tr="Robot haritasında tanımlı oda bulunamadı.")
                )
            summaries = [
                {"map_flag": flag, "room_count": len(mappings), "current": True}
                for flag in ([current_flag] if current_flag is not None else known_flags)
            ]
            return await self._rooms_result(device, mappings, current_flag, summaries)

        # Multi-map (or an explicit selection, or an empty current map):
        # collect every map's rooms, then pick deterministically.
        collected = await self._collect_map_rooms(device, known_flags, current_flag)
        if mappings and current_flag is not None and current_flag not in collected:
            collected[current_flag] = mappings

        summaries = [
            {
                "map_flag": flag,
                "room_count": len(collected.get(flag, [])),
                "current": flag == current_flag,
            }
            for flag in known_flags
        ]

        chosen = self._pick_map(collected, add_times, current_flag, map_flag)
        if chosen is not None and collected.get(chosen):
            return await self._rooms_result(device, collected[chosen], chosen, summaries)

        # An explicitly selected map that exists but has no rooms yet is a
        # valid empty page, not an error: the user picked it on purpose.
        if map_flag is not None and map_flag in collected:
            return await self._rooms_result(device, [], map_flag, summaries)

        if known_flags:
            raise rooms_unavailable(
                localized(
                    en=(
                        f"No rooms found on any map. The robot has {len(known_flags)} map(s) "
                        "and the active map has no rooms yet - finish mapping or delete the "
                        "unused map in the Roborock app, then refresh."
                    ),
                    tr=(
                        f"Hiçbir haritada oda bulunamadı. Robotta {len(known_flags)} harita var "
                        "ve aktif haritada oda yok - Roborock uygulamasında haritalandırmayı "
                        "bitirin veya kullanılmayan haritayı silin, sonra yenileyin."
                    ),
                )
            )
        raise rooms_unavailable(
            localized(en="No rooms are defined on the robot map.", tr="Robot haritasında tanımlı oda bulunamadı.")
        )

    async def _refresh_current_mappings(self, device: RoborockDevice) -> list[Any]:
        """Room mappings of the currently active map (errors mapped as before)."""
        try:
            rooms_trait = device.v1_properties.rooms
            await asyncio.wait_for(rooms_trait.refresh(), timeout=self._settings.roborock_command_timeout)
            return list(rooms_trait.rooms or [])
        except RoborockInvalidCredentials as exc:
            await self._clear_session()
            raise auth_expired() from exc
        except (asyncio.TimeoutError, TimeoutError, RoborockTimeout) as exc:
            raise roborock_timeout() from exc
        except RoborockException as exc:
            _LOGGER.warning("Room discovery failed (%s: %.300s)", type(exc).__name__, exc)
            if "timed out" in str(exc).casefold():
                raise roborock_timeout() from exc
            raise rooms_unavailable() from exc

    async def _home_current_mappings(self, device: RoborockDevice) -> list[Any]:
        """Fallback: rooms exposed only through the home trait (current map)."""
        try:
            home = device.v1_properties.home
            await asyncio.wait_for(home.refresh(), timeout=self._settings.roborock_command_timeout)
            return list(home.current_rooms)
        except (RoborockException, asyncio.TimeoutError, TimeoutError) as exc:
            _LOGGER.info("Home room fallback failed (%s)", type(exc).__name__)
            raise rooms_unavailable() from exc

    async def _list_map_flags(self, device: RoborockDevice) -> tuple[list[int], dict[int, int]]:
        """All map flags the robot knows, plus their add times (best effort)."""
        try:
            maps = device.v1_properties.maps
            await asyncio.wait_for(maps.refresh(), timeout=self._settings.roborock_command_timeout)
            infos = list(maps.map_info or [])
        except Exception as exc:  # noqa: BLE001 - listing is best effort
            _LOGGER.info("Map list refresh failed (%s)", type(exc).__name__)
            return [], {}
        flags = [int(info.map_flag) for info in infos]
        add_times = {
            int(info.map_flag): int(getattr(info, "add_time", 0) or 0) for info in infos
        }
        return flags, add_times

    async def _collect_map_rooms(
        self,
        device: RoborockDevice,
        flags: list[int],
        original_flag: int | None,
    ) -> dict[int, list[Any]]:
        """Read every map's rooms by switching the active map, then restore.

        The original map is visited last (mirroring the library's home
        discovery) and restored afterwards on a best-effort basis. Switching
        only changes which map is active; the robot does not move.
        """
        if not flags:
            return {}
        maps = device.v1_properties.maps
        rooms_trait = device.v1_properties.rooms
        ordered = [flag for flag in flags if flag != original_flag]
        if original_flag in flags:
            ordered.append(original_flag)

        collected: dict[int, list[Any]] = {}
        try:
            for flag in ordered:
                await asyncio.wait_for(
                    maps.set_current_map(flag), timeout=self._settings.roborock_command_timeout
                )
                await asyncio.wait_for(
                    rooms_trait.refresh(), timeout=self._settings.roborock_command_timeout
                )
                collected[flag] = list(rooms_trait.rooms or [])
        except (asyncio.TimeoutError, TimeoutError, RoborockTimeout) as exc:
            _LOGGER.warning("Multi-map room collection timed out (%s)", type(exc).__name__)
            if not collected:
                raise roborock_timeout() from exc
        except RoborockException as exc:
            _LOGGER.warning("Multi-map room collection failed (%s: %.200s)", type(exc).__name__, exc)
        finally:
            if original_flag is not None and original_flag in flags:
                try:
                    await asyncio.wait_for(
                        maps.set_current_map(original_flag),
                        timeout=self._settings.roborock_command_timeout,
                    )
                except Exception as exc:  # noqa: BLE001 - restore is best effort
                    _LOGGER.warning("Could not restore the original map (%s)", type(exc).__name__)
        return collected

    @staticmethod
    def _pick_map(
        collected: dict[int, list[Any]],
        add_times: dict[int, int],
        current_flag: int | None,
        requested_flag: int | None,
    ) -> int | None:
        """Deterministic map choice: requested > current > most rooms/newest."""
        if requested_flag is not None and requested_flag in collected:
            return requested_flag
        if current_flag is not None and collected.get(current_flag):
            return current_flag
        with_rooms = [flag for flag, rooms in collected.items() if rooms]
        if not with_rooms:
            return None
        return max(with_rooms, key=lambda flag: (len(collected[flag]), add_times.get(flag, 0), flag))

    async def _rooms_result(
        self,
        device: RoborockDevice,
        mappings: list[Any],
        chosen_flag: int | None,
        summaries: list[dict[str, Any]],
    ) -> dict[str, Any]:
        custom_names = await self._db.get_room_names(device.duid)
        result = []
        for mapping in mappings:
            segment_id = int(mapping.segment_id)
            custom = custom_names.get(segment_id)
            source_name = getattr(mapping, "raw_name", None)
            name = custom or source_name or localized(en=f"Room {segment_id}", tr=f"Oda {segment_id}")
            result.append(
                {
                    "segment_id": segment_id,
                    "name": name,
                    "source_name": source_name,
                    "custom": bool(custom),
                }
            )
        result.sort(key=lambda room: room["segment_id"])
        return {
            "ok": True,
            "rooms": result,
            "map_present": True,
            "map_flag": chosen_flag,
            "maps": summaries,
        }

    async def rename_room(self, segment_id: int, name: str) -> dict[str, Any]:
        device = await self._ensure_device()
        rooms = await self.rooms()
        if not any(room["segment_id"] == segment_id for room in rooms["rooms"]):
            raise unknown_room()
        await self._db.set_room_name(device.duid, segment_id, name)
        return {"ok": True, "segment_id": segment_id, "name": name}

    # ------------------------------------------------------------------ commands
    async def execute(self, action: str, segment_ids: list[int] | None = None) -> dict[str, Any]:
        allowed = {"clean_rooms", "clean_all", "dock", "pause", "resume", "stop", "remap"}
        if action not in allowed:
            raise unsupported_command()

        try:
            await asyncio.wait_for(self._command_lock.acquire(), timeout=0.01)
        except (asyncio.TimeoutError, TimeoutError) as exc:
            raise device_busy(localized(en="The previous command is still being processed. Please try again in a moment.", tr="Önceki komut hâlâ işleniyor. Lütfen kısa bir süre sonra deneyin.")) from exc

        try:
            device = await self._ensure_device()
            status = await self._read_status_with_retry(device)
            if not status["online"]:
                raise device_offline()
            return await self._execute_locked(device, status, action, segment_ids or [])
        finally:
            self._command_lock.release()

    async def _execute_locked(
        self,
        device: RoborockDevice,
        status: dict[str, Any],
        action: str,
        segment_ids: list[int],
    ) -> dict[str, Any]:
        state_code = status["state_code"]

        if action == "dock":
            if is_docked(state_code):
                return self._command_result(action, status, accepted=False, verified=True, message=localized(en="The robot is already at the dock.", tr="Robot zaten istasyonda."))
            if is_returning(state_code):
                return self._command_result(action, status, accepted=False, verified=True, message=localized(en="The robot is already returning to the dock.", tr="Robot zaten istasyona dönüyor."))
            await self._send(device, RoborockCommand.APP_CHARGE)
            return await self._verify(device, action)

        if action == "pause":
            if is_paused(state_code):
                return self._command_result(action, status, accepted=False, verified=True, message=localized(en="Cleaning is already paused.", tr="Temizlik zaten duraklatılmış."))
            if not is_cleaning(state_code):
                raise invalid_state(localized(en="The robot is not cleaning right now; there is nothing to pause.", tr="Robot şu anda temizlik yapmıyor; duraklatılacak bir işlem yok."))
            await self._send(device, RoborockCommand.APP_PAUSE)
            return await self._verify(device, action)

        if action == "resume":
            if is_cleaning(state_code):
                return self._command_result(action, status, accepted=False, verified=True, message=localized(en="Cleaning is already running.", tr="Temizlik zaten sürüyor."))
            # When the battery runs low mid-job the robot docks, keeps the
            # unfinished job and charges. The official app offers "Continue"
            # here and the matching resume command continues that saved job.
            in_cleaning = status.get("in_cleaning")
            interrupted_charge = is_charging(state_code) and has_interrupted_job(in_cleaning)
            if not is_paused(state_code) and not interrupted_charge:
                # Never send APP_START here: on an idle docked robot that could
                # start an unintended full-home clean.
                raise invalid_state(
                    localized(en="To resume, the robot must be paused or charging with an unfinished clean.", tr="Devam etmek için robotun duraklatılmış olması ya da şarj "
                    "sırasında yarım kalmış bir temizliği olması gerekir.")
                )
            if not has_interrupted_job(in_cleaning):
                raise invalid_state(localized(en="There is no unfinished clean to resume.", tr="Devam edilecek yarım kalmış bir temizlik yok."))
            await self._send(device, self._resume_command(in_cleaning))
            return await self._verify(device, action)

        if action == "stop":
            if not is_cleaning(state_code) and not is_paused(state_code):
                return self._command_result(action, status, accepted=False, verified=True, message=localized(en="Cleaning is not running.", tr="Temizlik zaten çalışmıyor."))
            await self._send(device, RoborockCommand.APP_STOP)
            return await self._verify(device, action)

        if action == "remap":
            return await self._remap(device, status)

        # Starting a new cleaning job.
        if status["error_code"]:
            raise invalid_state(localized(en=f"Robot is in an error state: {status['error_text']}. Fix the error first.", tr=f"Robot hata durumunda: {status['error_text']}. Önce hatayı giderin."))
        if is_paused(state_code):
            raise invalid_state(localized(en="The robot is paused. Choose 'Resume' or 'Stop' first.", tr="Robot duraklatılmış. Önce 'Devam et' veya 'Durdur' seçin."))
        if is_cleaning(state_code):
            raise device_busy(
                localized(en="The robot is already cleaning. Stop it first to start a new clean.", tr="Robot zaten temizlik yapıyor. Yeni bir temizlik için önce durdurun.")
            )

        if action == "clean_all":
            await self._send(device, RoborockCommand.APP_START)
            return await self._verify(device, action)

        if action == "clean_rooms":
            if not segment_ids:
                raise AppError("INVALID_REQUEST", localized(en="Select at least one room.", tr="En az bir oda seçilmelidir."), 422)
            rooms = await self._read_rooms(device, status)
            valid_ids = {room["segment_id"] for room in rooms["rooms"]}
            if any(segment_id not in valid_ids for segment_id in segment_ids):
                raise unknown_room(localized(en="One of the selected rooms is not on this map. Refresh the room list.", tr="Seçilen odalardan biri bu haritada yok. Oda listesini yenileyin."))
            # Verified format from docs/V1_API_COMMANDS.md:
            # app_segment_clean params = [{"segments": [17, 19], "repeat": 2}]
            await self._send(
                device,
                RoborockCommand.APP_SEGMENT_CLEAN,
                params=[{"segments": list(segment_ids), "repeat": 1}],
            )
            return await self._verify(device, action)

        raise unsupported_command()

    @staticmethod
    def _resume_command(in_cleaning: int | None) -> RoborockCommand:
        """Return the command that continues the saved job without restarting it.

        ``app_start`` means "start a full-home clean" and abandons a paused
        room/zone job (the robot then cleans the whole home from scratch), so
        the specific resume command must be used for those job types.
        """
        if in_cleaning == 2:
            return RoborockCommand.RESUME_ZONED_CLEAN
        if in_cleaning == 3:
            return RoborockCommand.RESUME_SEGMENT_CLEAN
        return RoborockCommand.APP_START

    async def _remap(self, device: RoborockDevice, status: dict[str, Any]) -> dict[str, Any]:
        """Delete the stored map (best effort) and start a quick mapping run.

        ``del_map`` is the command Valetudo uses to delete a saved map slot;
        the parameter is the current ``map_flag``. ``app_start_build_map`` is
        the Q7 Max quick-map-builder command. Both are reverse engineered, so
        deletion is treated as best effort and the command is never sent while
        the robot is busy.
        """
        state_code = status["state_code"]
        if status["error_code"]:
            raise invalid_state(localized(en=f"Robot is in an error state: {status['error_text']}. Fix the error first.", tr=f"Robot hata durumunda: {status['error_text']}. Önce hatayı giderin."))
        if is_paused(state_code):
            raise invalid_state(localized(en="The robot is paused. Choose 'Resume' or 'Stop' first.", tr="Robot duraklatılmış. Önce 'Devam et' veya 'Durdur' seçin."))
        if is_mapping(state_code):
            raise device_busy(localized(en="The robot is already building a map. Please wait for it to finish.", tr="Robot zaten harita oluşturuyor. Bitmesini bekleyin."))
        if is_cleaning(state_code) or is_returning(state_code) or state_code in {4, 7, 15, 16, 32}:
            raise device_busy(
                localized(
                    en="To refresh the map, the robot must be idle or docked. First stop cleaning and wait for the robot to stop.",
                    tr="Haritayı yenilemek için robotun boşta veya istasyonda olması gerekir. Önce temizliği durdurun ve robotun durmasını bekleyin.",
                )
            )

        map_flag = status.get("map_flag")
        map_deleted = False
        delete_rejected = False
        if status.get("map_present") and isinstance(map_flag, int):
            try:
                # Valetudo sends del_map with [mapSlotId]; map_flag is the
                # current saved map identifier from the status payload.
                await self._send(device, RoborockCommand.DEL_MAP, params=[map_flag])
                map_deleted = True
            except AppError as exc:
                if exc.code != "UNSUPPORTED_COMMAND":
                    raise
                _LOGGER.info("del_map is not supported; starting quick mapping without deletion")
                delete_rejected = True

        try:
            await self._send(device, RoborockCommand.APP_START_BUILD_MAP)
        except AppError as exc:
            if not map_deleted:
                raise
            await self._forget_room_names()
            if exc.code in {"AUTH_EXPIRED", "ROBOROCK_LOGIN_REQUIRED"}:
                raise
            raise AppError(
                "REMAP_PARTIAL",
                localized(
                    en="The existing map was deleted, but quick mapping could not start. Please start remapping from the Roborock app.",
                    tr="Mevcut harita silindi ancak hızlı haritalandırma başlatılamadı. Lütfen Roborock uygulamasından yeniden haritalandırın.",
                ),
                502,
            ) from exc

        await self._forget_room_names()
        result = await self._verify(device, "remap")
        if delete_rejected:
            result["message"] = (
                localized(en="The existing map could not be deleted; quick mapping started anyway. ", tr="Mevcut harita silinemedi; hızlı haritalandırma yine de başlatıldı. ")
                + success_message("remap", bool(result["verified"]))
            )
        return result

    async def _forget_room_names(self) -> None:
        """Drop custom names: a new map will have new segment ids."""
        try:
            await self._db.delete_room_names()
        except Exception:  # noqa: BLE001 - never fail a started remap on local cleanup
            _LOGGER.warning("Could not clear custom room names after remap")

    async def _send(self, device: RoborockDevice, command: RoborockCommand, params: Any = None) -> None:
        if device.v1_properties is None:
            raise unsupported_command()
        try:
            await asyncio.wait_for(
                device.v1_properties.command.send(command, params=params),
                timeout=self._settings.roborock_command_timeout,
            )
        except (UnknownMethodError, RoborockUnsupportedFeature) as exc:
            raise unsupported_command() from exc
        except RoborockInvalidCredentials as exc:
            await self._clear_session()
            raise auth_expired() from exc
        except (RoborockDeviceBusy, RoborockInvalidStatus) as exc:
            raise device_busy(localized(en="The robot is not accepting this command right now. Check its status.", tr="Robot bu komutu şu anda kabul etmiyor. Durumu kontrol edin.")) from exc
        except (asyncio.TimeoutError, TimeoutError, RoborockTimeout) as exc:
            raise roborock_timeout() from exc
        except (RoborockConnectionException, RoborockBackoffException, aiohttp.ClientError, OSError) as exc:
            raise device_offline() from exc
        except RoborockException as exc:
            _LOGGER.warning("Roborock command %s failed (%s)", command.name, type(exc).__name__)
            raise command_rejected() from exc

    def _command_result(
        self,
        action: str,
        status: dict[str, Any],
        *,
        accepted: bool,
        verified: bool,
        message: str | None = None,
    ) -> dict[str, Any]:
        return {
            "ok": True,
            "accepted": accepted,
            "verified": verified,
            "state": status["state"],
            "state_text": status["state_text"],
            "state_code": status["state_code"],
            "battery": status["battery"],
            "message": message or success_message(action, verified),
        }

    async def _verify(self, device: RoborockDevice, action: str) -> dict[str, Any]:
        latest: dict[str, Any] | None = None
        for attempt in range(self._settings.roborock_verify_attempts):
            await asyncio.sleep(self._settings.roborock_verify_delay)
            try:
                latest = await self._read_status(device)
            except AppError as exc:
                # The command was accepted. A transient read failure must not be
                # reported as a command failure; it only means "not verified".
                if exc.code in {"AUTH_EXPIRED", "ROBOROCK_TIMEOUT"}:
                    raise
                if attempt == self._settings.roborock_verify_attempts - 1:
                    break
                continue
            if verification_matches(action, latest["state_code"]):
                return self._command_result(action, latest, accepted=True, verified=True)

        if latest is None:
            raise AppError(
                "COMMAND_UNVERIFIED",
                localized(en="The command was sent to the robot, but its status could not be read. Please check the status.", tr="Komut robota iletildi ancak durum okunamadı. Lütfen durumu kontrol edin."),
                502,
            )
        return self._command_result(action, latest, accepted=True, verified=False)
