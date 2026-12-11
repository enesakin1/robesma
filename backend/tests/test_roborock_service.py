from __future__ import annotations

import asyncio
from pathlib import Path
from types import SimpleNamespace
from typing import Any
from unittest.mock import AsyncMock, call

import pytest
from roborock.exceptions import RoborockException, RoborockInvalidCredentials, RoborockTimeout
from roborock.roborock_typing import RoborockCommand

from app.config import Settings
from app.db import Database
from app.errors import AppError
from app.roborock_service import RoborockService, StoredSession
from app.security import SessionCipher
from app.turkish import (
    is_cleaning,
    is_docked,
    state_name,
    state_text,
    success_message,
    verification_matches,
)


def status(
    code: int,
    *,
    battery: int = 80,
    error: int = 0,
    map_present: int = 1,
    map_flag: int | None = 0,
    in_cleaning: int = 0,
) -> dict:
    return {
        "state_code": code,
        "state": state_name(code),
        "state_text": state_text(code),
        "battery": battery,
        "charging": is_docked(code),
        "cleaning": is_cleaning(code),
        "paused": code == 10,
        "docked": is_docked(code),
        "returning": code in {6, 15, 26},
        "in_cleaning": in_cleaning,
        "interrupted_job": in_cleaning in {1, 2, 3},
        "error_code": error,
        "error_text": "Hata" if error else None,
        "map_present": bool(map_present),
        "map_flag": map_flag,
        "online": True,
    }


def make_service(settings: Settings) -> RoborockService:
    return RoborockService(settings, Database(Path(settings.database_path)))


@pytest.mark.asyncio
async def test_clean_rooms_sends_verified_segment_payload(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})
    service._read_rooms = AsyncMock(return_value={"rooms": [{"segment_id": 17}, {"segment_id": 18}]})

    await service._execute_locked(device, status(3), "clean_rooms", [18, 17])

    service._send.assert_awaited_once_with(
        device,
        RoborockCommand.APP_SEGMENT_CLEAN,
        params=[{"segments": [18, 17], "repeat": 1}],
    )
    service._verify.assert_awaited_once_with(device, "clean_rooms")


@pytest.mark.asyncio
async def test_clean_rooms_unknown_room_does_not_send(settings: Settings) -> None:
    service = make_service(settings)
    service._send = AsyncMock()
    service._verify = AsyncMock()
    service._read_rooms = AsyncMock(return_value={"rooms": [{"segment_id": 17}]})

    with pytest.raises(AppError) as error:
        await service._execute_locked(object(), status(3), "clean_rooms", [99])

    assert error.value.code == "UNKNOWN_ROOM"
    service._send.assert_not_awaited()


@pytest.mark.asyncio
async def test_full_home_cleaning_sends_app_start(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    await service._execute_locked(device, status(3), "clean_all", [])

    service._send.assert_awaited_once_with(device, RoborockCommand.APP_START)


@pytest.mark.asyncio
async def test_dock_sends_charge_and_skips_when_already_docked(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    await service._execute_locked(device, status(3), "dock", [])
    service._send.assert_awaited_once_with(device, RoborockCommand.APP_CHARGE)

    service._send.reset_mock()
    result = await service._execute_locked(device, status(8), "dock", [])
    service._send.assert_not_awaited()
    assert result["accepted"] is False
    assert result["verified"] is True


@pytest.mark.asyncio
async def test_pause_requires_active_cleaning(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    await service._execute_locked(device, status(5), "pause", [])
    service._send.assert_awaited_once_with(device, RoborockCommand.APP_PAUSE)

    with pytest.raises(AppError) as error:
        await service._execute_locked(device, status(3), "pause", [])
    assert error.value.code == "INVALID_STATE"


@pytest.mark.asyncio
async def test_resume_allowed_while_paused(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    await service._execute_locked(device, status(10, in_cleaning=1), "resume", [])
    service._send.assert_awaited_once_with(device, RoborockCommand.APP_START)


@pytest.mark.asyncio
async def test_resume_uses_the_job_specific_command(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    cases = [
        (1, RoborockCommand.APP_START),
        (2, RoborockCommand.RESUME_ZONED_CLEAN),
        (3, RoborockCommand.RESUME_SEGMENT_CLEAN),
    ]
    for in_cleaning, expected in cases:
        service._send.reset_mock()
        await service._execute_locked(
            device,
            status(8, in_cleaning=in_cleaning),
            "resume",
            [],
        )
        service._send.assert_awaited_once_with(device, expected)


@pytest.mark.asyncio
async def test_resume_while_paused_keeps_a_segment_job(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    await service._execute_locked(device, status(10, in_cleaning=3), "resume", [])
    service._send.assert_awaited_once_with(device, RoborockCommand.RESUME_SEGMENT_CLEAN)


@pytest.mark.asyncio
async def test_resume_continues_an_interrupted_job_while_charging(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    await service._execute_locked(device, status(8, in_cleaning=1), "resume", [])
    service._send.assert_awaited_once_with(device, RoborockCommand.APP_START)

    service._send.reset_mock()
    await service._execute_locked(device, status(100, in_cleaning=3), "resume", [])
    service._send.assert_awaited_once_with(device, RoborockCommand.RESUME_SEGMENT_CLEAN)


@pytest.mark.asyncio
async def test_resume_on_idle_dock_never_starts_a_new_clean(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    for code in (8, 100, 3):
        with pytest.raises(AppError) as error:
            await service._execute_locked(device, status(code), "resume", [])
        assert error.value.code == "INVALID_STATE"

    service._send.assert_not_awaited()


@pytest.mark.asyncio
async def test_resume_without_a_saved_job_is_rejected(settings: Settings) -> None:
    service = make_service(settings)
    service._send = AsyncMock()

    with pytest.raises(AppError) as error:
        await service._execute_locked(object(), status(10), "resume", [])

    assert error.value.code == "INVALID_STATE"
    service._send.assert_not_awaited()


@pytest.mark.asyncio
async def test_stop_sends_stop_when_busy(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    await service._execute_locked(device, status(5), "stop", [])
    service._send.assert_awaited_once_with(device, RoborockCommand.APP_STOP)

    service._send.reset_mock()
    result = await service._execute_locked(device, status(3), "stop", [])
    service._send.assert_not_awaited()
    assert result["accepted"] is False


@pytest.mark.asyncio
async def test_remap_deletes_current_map_then_starts_quick_mapping(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    await service._execute_locked(device, status(2, map_flag=0), "remap", [])

    assert service._send.await_args_list == [
        call(device, RoborockCommand.DEL_MAP, params=[0]),
        call(device, RoborockCommand.APP_START_BUILD_MAP),
    ]
    service._verify.assert_awaited_once_with(device, "remap")


@pytest.mark.asyncio
async def test_remap_without_a_saved_map_only_starts_quick_mapping(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    await service._execute_locked(device, status(3, map_present=0, map_flag=None), "remap", [])

    service._send.assert_awaited_once_with(device, RoborockCommand.APP_START_BUILD_MAP)


@pytest.mark.asyncio
async def test_remap_skips_delete_for_an_unsaved_map(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    await service._execute_locked(device, status(3, map_present=1, map_flag=None), "remap", [])

    service._send.assert_awaited_once_with(device, RoborockCommand.APP_START_BUILD_MAP)


@pytest.mark.asyncio
async def test_remap_clears_custom_room_names(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock()
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})
    service._db.delete_room_names = AsyncMock()

    await service._execute_locked(device, status(3, map_flag=0), "remap", [])

    service._db.delete_room_names.assert_awaited_once()


@pytest.mark.asyncio
async def test_new_cleaning_is_rejected_with_actionable_message(settings: Settings) -> None:
    service = make_service(settings)
    service._send = AsyncMock()

    with pytest.raises(AppError) as error:
        await service._execute_locked(object(), status(5), "clean_rooms", [16])

    assert error.value.code == "DEVICE_BUSY"
    assert "Stop it first" in error.value.message
    service._send.assert_not_awaited()


@pytest.mark.asyncio
async def test_remap_is_rejected_while_cleaning(settings: Settings) -> None:
    service = make_service(settings)
    service._send = AsyncMock()

    with pytest.raises(AppError) as error:
        await service._execute_locked(object(), status(5), "remap", [])

    assert error.value.code == "DEVICE_BUSY"
    service._send.assert_not_awaited()


@pytest.mark.asyncio
async def test_remap_continues_when_map_deletion_is_unsupported(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock(
        side_effect=[AppError("UNSUPPORTED_COMMAND", "desteklenmiyor", 422), None],
    )
    service._verify = AsyncMock(return_value={"ok": True, "accepted": True, "verified": True})

    result = await service._execute_locked(device, status(3, map_flag=0), "remap", [])

    assert service._send.await_args_list[-1] == call(device, RoborockCommand.APP_START_BUILD_MAP)
    assert "could not be deleted" in result["message"]


@pytest.mark.asyncio
async def test_remap_reports_partial_failure_when_quick_mapping_fails_after_delete(settings: Settings) -> None:
    service = make_service(settings)
    device = object()
    service._send = AsyncMock(
        side_effect=[None, AppError("COMMAND_REJECTED", "reddedildi", 502)],
    )
    service._verify = AsyncMock()

    with pytest.raises(AppError) as error:
        await service._execute_locked(device, status(3, map_flag=0), "remap", [])

    assert error.value.code == "REMAP_PARTIAL"
    assert "was deleted" in error.value.message.lower()
    service._verify.assert_not_awaited()


@pytest.mark.asyncio
async def test_clean_while_paused_is_rejected(settings: Settings) -> None:
    service = make_service(settings)
    service._send = AsyncMock()
    with pytest.raises(AppError) as error:
        await service._execute_locked(object(), status(10), "clean_all", [])
    assert error.value.code == "INVALID_STATE"
    service._send.assert_not_awaited()


@pytest.mark.asyncio
async def test_unsupported_action_is_rejected(settings: Settings) -> None:
    service = make_service(settings)
    with pytest.raises(AppError) as error:
        await service._execute_locked(object(), status(3), "open_door", [])
    assert error.value.code == "UNSUPPORTED_COMMAND"


@pytest.mark.asyncio
async def test_verify_reports_delayed_confirmation(settings: Settings) -> None:
    service = make_service(settings)
    service._read_status = AsyncMock(side_effect=[status(3), status(18)])
    result = await service._verify(object(), "clean_rooms")
    assert result["accepted"] is True
    assert result["verified"] is True


@pytest.mark.asyncio
async def test_verify_does_not_fake_success_when_state_never_changes(settings: Settings) -> None:
    service = make_service(settings)
    service._read_status = AsyncMock(return_value=status(3))
    result = await service._verify(object(), "clean_rooms")
    assert result["accepted"] is True
    assert result["verified"] is False
    assert result["message"] == "Cleaning command sent."
    assert "not verified" not in result["message"].lower()


def test_success_messages_are_user_friendly() -> None:
    assert success_message("clean_all", True) == "Cleaning the whole house."
    assert success_message("dock", True) == "Returning to the dock."
    assert success_message("pause", True) == "Cleaning paused."
    assert success_message("remap", True) == "Remapping started."
    assert success_message("clean_rooms", False) == "Cleaning command sent."
    assert "verified" not in success_message("clean_all", True).lower()
    assert "reached the robot" not in success_message("dock", True).lower()
    # Turkish variants stay available via the request language.
    assert success_message("clean_all", True, language="tr") == "Tüm ev temizleniyor."
    assert success_message("dock", True, language="tr") == "Robot istasyona dönüyor."
    assert success_message("pause", True, language="tr") == "Temizlik duraklatıldı."
    assert success_message("remap", True, language="tr") == "Yeniden haritalandırma başlatıldı."
    assert success_message("clean_rooms", False, language="tr") == "Temizlik komutu gönderildi."


def test_verification_state_families() -> None:
    assert verification_matches("clean_rooms", 18) is True
    assert verification_matches("clean_all", 5) is True
    assert verification_matches("clean_all", 3) is False
    assert verification_matches("pause", 10) is True
    assert verification_matches("resume", 10) is False
    assert verification_matches("dock", 6) is True
    assert verification_matches("dock", 8) is True
    assert verification_matches("dock", 3) is False
    assert verification_matches("stop", 3) is True
    assert verification_matches("stop", 5) is False
    assert verification_matches("remap", 29) is True
    assert verification_matches("remap", 5) is True
    assert verification_matches("remap", 3) is False


def test_turkish_state_labels() -> None:
    assert state_text(18, language="tr") == "Oda temizliği yapıyor"
    assert state_text(100, language="tr") == "Şarj tamamlandı"
    assert state_text(18) == "Room cleaning"
    assert state_text(100) == "Charge complete"
    assert state_name(101) == "device_offline"


def test_session_cipher_roundtrip_hides_plaintext(settings: Settings) -> None:
    cipher = SessionCipher(settings.encryption_key)
    plaintext = b'{"username":"user@example.com","token":"secret-token"}'
    encrypted = cipher.encrypt(plaintext)
    assert encrypted != plaintext
    assert b"secret-token" not in encrypted
    assert cipher.decrypt(encrypted) == plaintext


class FakeProduct:
    def __init__(self, model: str) -> None:
        self.model = model


class FakeDeviceInfo:
    def __init__(self, name: str, online: bool = True) -> None:
        self.online = online
        self.pv = "1.0"


class FakeDevice:
    def __init__(self, name: str, model: str = "roborock.vacuum.a27", v1: bool = True) -> None:
        self.duid = f"duid-{name}"
        self.name = name
        self.product = FakeProduct(model)
        self.device_info = FakeDeviceInfo(name)
        self.v1_properties = SimpleNamespace() if v1 else None


@pytest.mark.asyncio
async def test_q7_device_is_preferred(settings: Settings) -> None:
    service = make_service(settings)
    service._session = StoredSession(username="a@b.com", user_data={}, base_url=None)
    other = FakeDevice("Mutfak Robotu")
    q7 = FakeDevice("Q7 Max")
    assert await service._select_device([other, q7]) is q7


@pytest.mark.asyncio
async def test_single_v1_device_is_selected(settings: Settings) -> None:
    service = make_service(settings)
    service._session = StoredSession(username="a@b.com", user_data={}, base_url=None)
    only = FakeDevice("Salon Robotu")
    assert await service._select_device([only, FakeDevice("B01", v1=False)]) is only


@pytest.mark.asyncio
async def test_ambiguous_devices_require_configuration(settings: Settings) -> None:
    service = make_service(settings)
    service._session = StoredSession(username="a@b.com", user_data={}, base_url=None)
    with pytest.raises(AppError) as error:
        await service._select_device([FakeDevice("Robot A"), FakeDevice("Robot B")])
    assert error.value.code == "DEVICE_NOT_FOUND"
    assert "ROBOROCK_DEVICE_NAME" in error.value.message


@pytest.mark.asyncio
async def test_status_auth_expiry_invalidates_session(settings: Settings) -> None:
    db = Database(Path(settings.database_path))
    await db.connect()
    service = RoborockService(settings, db)
    fake_status = SimpleNamespace(refresh=AsyncMock(side_effect=RoborockInvalidCredentials("expired")))
    device = SimpleNamespace(
        v1_properties=SimpleNamespace(status=fake_status),
        device_info=SimpleNamespace(online=True),
    )
    with pytest.raises(AppError) as error:
        await service._read_status(device)
    assert error.value.code == "AUTH_EXPIRED"
    await db.close()


@pytest.mark.asyncio
async def test_status_tells_an_interrupted_job_apart_from_idle_docking(settings: Settings) -> None:
    service = make_service(settings)
    fake_status = SimpleNamespace(
        refresh=AsyncMock(),
        state=8,
        error_code=0,
        battery=35,
        map_present=1,
        current_map=0,
        in_cleaning=1,
    )
    device = SimpleNamespace(
        v1_properties=SimpleNamespace(status=fake_status),
        device_info=SimpleNamespace(online=True),
    )

    result = await service._read_status(device)
    assert result["in_cleaning"] == 1
    assert result["interrupted_job"] is True

    fake_status.in_cleaning = 0
    result = await service._read_status(device)
    assert result["interrupted_job"] is False


@pytest.mark.asyncio
async def test_status_timeout_is_mapped(settings: Settings) -> None:
    service = make_service(settings)
    fake_status = SimpleNamespace(refresh=AsyncMock(side_effect=RoborockTimeout("slow")))
    device = SimpleNamespace(
        v1_properties=SimpleNamespace(status=fake_status),
        device_info=SimpleNamespace(online=True),
    )
    with pytest.raises(AppError) as error:
        await service._read_status(device)
    assert error.value.code == "ROBOROCK_TIMEOUT"


@pytest.mark.asyncio
async def test_generic_command_timeout_is_mapped_to_timeout(settings: Settings) -> None:
    service = make_service(settings)
    fake_status = SimpleNamespace(
        refresh=AsyncMock(side_effect=RoborockException("Command timed out after 10.0s"))
    )
    device = SimpleNamespace(
        v1_properties=SimpleNamespace(status=fake_status),
        device_info=SimpleNamespace(online=True),
    )

    with pytest.raises(AppError) as error:
        await service._read_status(device)

    assert error.value.code == "ROBOROCK_TIMEOUT"


@pytest.mark.asyncio
async def test_transient_status_failure_is_retried_once(settings: Settings) -> None:
    service = make_service(settings)
    service._read_status = AsyncMock(
        side_effect=[
            AppError("BACKEND_ERROR", "geçici", 502),
            status(3),
        ]
    )

    result = await service._read_status_with_retry(object(), retry_delay=0)

    assert result["state_code"] == 3
    assert service._read_status.await_count == 2


@pytest.mark.asyncio
async def test_status_retry_gives_up_after_one_attempt(settings: Settings) -> None:
    service = make_service(settings)
    service._read_status = AsyncMock(
        side_effect=[
            AppError("ROBOROCK_TIMEOUT", "geçici", 504),
            AppError("ROBOROCK_TIMEOUT", "hâlâ geçici", 504),
        ]
    )

    with pytest.raises(AppError) as error:
        await service._read_status_with_retry(object(), retry_delay=0)

    assert error.value.code == "ROBOROCK_TIMEOUT"
    assert service._read_status.await_count == 2


@pytest.mark.asyncio
async def test_auth_failure_is_not_retried(settings: Settings) -> None:
    service = make_service(settings)
    service._read_status = AsyncMock(
        side_effect=AppError("AUTH_EXPIRED", "oturum bitti", 401)
    )

    with pytest.raises(AppError) as error:
        await service._read_status_with_retry(object(), retry_delay=0)

    assert error.value.code == "AUTH_EXPIRED"
    service._read_status.assert_awaited_once()


@pytest.mark.asyncio
async def test_transient_room_failure_is_retried_once(settings: Settings) -> None:
    service = make_service(settings)
    service._read_rooms = AsyncMock(
        side_effect=[
            AppError("ROOMS_UNAVAILABLE", "geçici", 422),
            {"ok": True, "rooms": []},
        ]
    )

    result = await service._read_rooms_with_retry(object(), status(3), retry_delay=0)

    assert result["rooms"] == []
    assert service._read_rooms.await_count == 2


@pytest.mark.asyncio
async def test_device_discovery_timeout_is_bounded_and_mapped(
    settings: Settings, monkeypatch: pytest.MonkeyPatch
) -> None:
    """An unreachable robot must fail fast instead of hanging the request.

    Discovery opens the persistent MQTT connection, so it is the step that hangs
    when the robot is offline.
    """
    import app.roborock_service as module
    from dataclasses import replace

    service = make_service(replace(settings, roborock_connect_timeout=0.05))
    service._session = StoredSession(username="a@b.com", user_data={}, base_url=None)
    monkeypatch.setattr(module, "UserData", SimpleNamespace(from_dict=lambda data: data))

    async def never_returns(*args: Any, **kwargs: Any) -> Any:
        await asyncio.sleep(30)

    monkeypatch.setattr(module, "create_device_manager", never_returns)

    with pytest.raises(AppError) as error:
        await service.status()

    assert error.value.code == "ROBOROCK_TIMEOUT"
    assert service._manager is None
    assert service._device is None
    await service.close()


@pytest.mark.asyncio
async def test_offline_device_is_rejected_without_rpc(settings: Settings) -> None:
    service = make_service(settings)
    fake_status = SimpleNamespace(refresh=AsyncMock())
    device = SimpleNamespace(
        v1_properties=SimpleNamespace(status=fake_status),
        device_info=SimpleNamespace(online=False),
    )
    with pytest.raises(AppError) as error:
        await service._read_status(device)
    assert error.value.code == "DEVICE_OFFLINE"
    fake_status.refresh.assert_not_awaited()


@pytest.mark.asyncio
async def test_login_account_error_is_mapped(settings: Settings, monkeypatch: pytest.MonkeyPatch) -> None:
    import app.roborock_service as module
    from roborock.exceptions import RoborockAccountDoesNotExist

    class FakeClient:
        def __init__(self, username: str, session=None) -> None:
            self.username = username

        async def request_code(self) -> None:
            raise RoborockAccountDoesNotExist("nope")

    monkeypatch.setattr(module, "RoborockApiClient", FakeClient)
    service = make_service(settings)
    with pytest.raises(AppError) as error:
        await service.request_code("nobody@example.com")
    assert error.value.code == "ROBOROCK_ACCOUNT_NOT_FOUND"
    await service.close()


# ------------------------------------------------------------ hardening tests

@pytest.mark.parametrize(
    ("in_cleaning", "command"),
    [
        (1, RoborockCommand.APP_START),
        (2, RoborockCommand.RESUME_ZONED_CLEAN),
        (3, RoborockCommand.RESUME_SEGMENT_CLEAN),
        (0, RoborockCommand.APP_START),
        (None, RoborockCommand.APP_START),
    ],
)
def test_resume_command_selection(in_cleaning, command) -> None:
    assert RoborockService._resume_command(in_cleaning) is command


@pytest.mark.asyncio
async def test_named_device_is_selected(settings: Settings) -> None:
    import dataclasses

    configured = dataclasses.replace(settings, device_name="Kitchen Bot")
    service = make_service(configured)
    service._session = StoredSession(username="a@b.com", user_data={}, base_url=None)
    wanted = FakeDevice("Kitchen Bot")
    assert await service._select_device([FakeDevice("Other"), wanted]) is wanted


@pytest.mark.asyncio
async def test_named_device_not_found_is_reported(settings: Settings) -> None:
    import dataclasses

    configured = dataclasses.replace(settings, device_name="Missing Bot")
    service = make_service(configured)
    service._session = StoredSession(username="a@b.com", user_data={}, base_url=None)
    with pytest.raises(AppError) as error:
        await service._select_device([FakeDevice("Kitchen Bot")])
    assert error.value.code == "DEVICE_NOT_FOUND"
    assert "Missing Bot" in error.value.message


@pytest.mark.asyncio
async def test_remap_is_rejected_while_paused(settings: Settings) -> None:
    service = make_service(settings)
    service._send = AsyncMock()
    with pytest.raises(AppError) as error:
        await service._execute_locked(object(), status(10), "remap", [])
    assert error.value.code == "INVALID_STATE"
    service._send.assert_not_awaited()


@pytest.mark.asyncio
async def test_remap_is_rejected_while_already_mapping(settings: Settings) -> None:
    service = make_service(settings)
    service._send = AsyncMock()
    with pytest.raises(AppError) as error:
        await service._execute_locked(object(), status(29), "remap", [])
    assert error.value.code == "DEVICE_BUSY"
    service._send.assert_not_awaited()


@pytest.mark.asyncio
async def test_remap_is_rejected_in_error_state(settings: Settings) -> None:
    service = make_service(settings)
    service._send = AsyncMock()
    with pytest.raises(AppError) as error:
        await service._execute_locked(object(), status(3, error=12), "remap", [])
    assert error.value.code == "INVALID_STATE"
    service._send.assert_not_awaited()


@pytest.mark.asyncio
async def test_verify_without_any_status_read_is_unverified(settings: Settings) -> None:
    service = make_service(settings)
    service._read_status = AsyncMock(
        side_effect=AppError("BACKEND_ERROR", "down", 502),
    )
    with pytest.raises(AppError) as error:
        await service._verify(object(), "clean_rooms")
    assert error.value.code == "COMMAND_UNVERIFIED"
    assert error.value.status_code == 502


# ------------------------------------------------------------- multi-map rooms

class _FakeMapsTrait:
    def __init__(self, flags_with_times, current):
        self._infos = [
            SimpleNamespace(map_flag=flag, add_time=add_time)
            for flag, add_time in flags_with_times
        ]
        self._current = current
        self.switches: list[int] = []

    @property
    def map_info(self):
        return self._infos

    @property
    def current_map(self):
        return self._current

    async def refresh(self) -> None:
        return None

    async def set_current_map(self, map_flag: int) -> None:
        self.switches.append(map_flag)
        self._current = map_flag


class _FakeRoomsTrait:
    def __init__(self, by_flag, maps: _FakeMapsTrait) -> None:
        self._by_flag = by_flag
        self._maps = maps
        self.rooms = None

    async def refresh(self) -> None:
        self.rooms = self._by_flag.get(self._maps.current_map, [])


def _multi_map_service(settings, *, current, by_flag):
    maps = _FakeMapsTrait([(0, 100), (1, 200)], current)
    rooms_trait = _FakeRoomsTrait(by_flag, maps)
    device = SimpleNamespace(
        duid="duid-multi",
        v1_properties=SimpleNamespace(rooms=rooms_trait, maps=maps),
    )
    service = make_service(settings)
    service._db.get_room_names = AsyncMock(return_value={})
    return service, device, maps


def _seg(segment_id, name):
    return SimpleNamespace(segment_id=segment_id, raw_name=name)


@pytest.mark.asyncio
async def test_rooms_fall_back_to_populated_map_when_current_is_empty(settings) -> None:
    by_flag = {0: [_seg(17, "Living room"), _seg(18, "Kitchen")], 1: []}
    service, device, maps = _multi_map_service(settings, current=1, by_flag=by_flag)
    st = status(8)
    st["map_flag"] = 1

    result = await service._read_rooms(device, st)

    assert result["map_flag"] == 0
    assert [room["segment_id"] for room in result["rooms"]] == [17, 18]
    assert result["maps"] == [
        {"map_flag": 0, "room_count": 2, "current": False},
        {"map_flag": 1, "room_count": 0, "current": True},
    ]
    # Original map restored after collection.
    assert maps.current_map == 1


@pytest.mark.asyncio
async def test_rooms_explicit_map_selection(settings) -> None:
    by_flag = {0: [_seg(17, "Living room")], 1: [_seg(21, "Hall")]}
    service, device, _maps = _multi_map_service(settings, current=0, by_flag=by_flag)
    st = status(8)
    st["map_flag"] = 0

    result = await service._read_rooms(device, st, map_flag=1)

    assert result["map_flag"] == 1
    assert [room["segment_id"] for room in result["rooms"]] == [21]


@pytest.mark.asyncio
async def test_rooms_no_rooms_anywhere_gives_detailed_error(settings) -> None:
    by_flag = {0: [], 1: []}
    service, device, _maps = _multi_map_service(settings, current=1, by_flag=by_flag)
    st = status(8)
    st["map_flag"] = 1

    with pytest.raises(AppError) as error:
        await service._read_rooms(device, st)

    assert error.value.code == "ROOMS_UNAVAILABLE"
    assert "2 map" in error.value.message
    assert "active map has no rooms" in error.value.message


@pytest.mark.parametrize(
    ("current", "requested", "expected"),
    [
        (0, 1, 1),      # explicit request wins
        (0, None, 0),   # then the current map when it has rooms
        (1, None, 1),   # current map wins whenever it has rooms
        (None, None, 0),  # no current -> richest map (2 rooms beats 1)
    ],
)
def test_pick_map_policy(current, requested, expected) -> None:
    collected = {0: [_seg(17, "A"), _seg(18, "B")], 1: [_seg(21, "C")]}
    picked = RoborockService._pick_map(collected, {0: 100, 1: 200}, current, requested)
    assert picked == expected


def test_pick_map_none_when_all_empty() -> None:
    assert RoborockService._pick_map({0: [], 1: []}, {}, 0, None) is None


@pytest.mark.asyncio
async def test_explicit_empty_map_returns_empty_page(settings) -> None:
    by_flag = {0: [_seg(17, "Living room")], 1: []}
    service, device, _maps = _multi_map_service(settings, current=1, by_flag=by_flag)
    st = status(8)
    st["map_flag"] = 1

    result = await service._read_rooms(device, st, map_flag=1)

    assert result["rooms"] == []
    assert result["map_flag"] == 1
    assert result["maps"] == [
        {"map_flag": 0, "room_count": 1, "current": False},
        {"map_flag": 1, "room_count": 0, "current": True},
    ]
