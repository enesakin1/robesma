"""FastAPI application for Robesma.

Endpoints are intentionally small and explicit. Every command maps to one
allowlisted Roborock action in RoborockService; no user-supplied command name or
method reaches the library.
"""

from __future__ import annotations

import asyncio
import logging
import time
from collections import defaultdict, deque
from contextlib import asynccontextmanager
from typing import Any, AsyncIterator

from fastapi import Depends, FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.middleware.base import BaseHTTPMiddleware

from .config import Settings
from .db import Database
from .errors import (
    AppError,
    auth_required,
    pairing_disabled,
    pairing_invalid,
)
from .models import (
    CleanRoomsRequest,
    CommandOut,
    DeviceOut,
    ErrorOut,
    PairRequest,
    PairResponse,
    RenameRoomRequest,
    RequestCodeRequest,
    RoomsOut,
    SessionOut,
    StatusOut,
    VerifyCodeRequest,
)
from .roborock_service import RoborockService
from .i18n import localized, reset_language, set_language
from .security import constant_time_equals, new_device_token, token_hash

_LOGGER = logging.getLogger(__name__)
VERSION = "1.0.0"


class SlidingWindowLimiter:
    def __init__(self) -> None:
        self._events: dict[str, deque[float]] = defaultdict(deque)

    def allow(self, key: str, maximum: int, window_seconds: int) -> bool:
        now = time.monotonic()
        events = self._events[key]
        while events and now - events[0] > window_seconds:
            events.popleft()
        if len(events) >= maximum:
            return False
        events.append(now)
        return True


class SecurityHeadersMiddleware(BaseHTTPMiddleware):
    async def dispatch(self, request: Request, call_next):
        token = set_language(request.headers.get("accept-language"))
        try:
            return await self._dispatch(request, call_next)
        finally:
            reset_language(token)

    async def _dispatch(self, request: Request, call_next):
        content_length = request.headers.get("content-length")
        if content_length is not None:
            try:
                if int(content_length) > 16_384:
                    return JSONResponse(
                        status_code=413,
                        content={"ok": False, "error": "REQUEST_TOO_LARGE", "message": localized(en="Request is too large.", tr="İstek çok büyük.")},
                    )
            except ValueError:
                return JSONResponse(
                    status_code=400,
                    content={"ok": False, "error": "INVALID_REQUEST", "message": localized(en="Invalid request.", tr="Geçersiz istek.")},
                )
        response = await call_next(request)
        response.headers["X-Content-Type-Options"] = "nosniff"
        response.headers["X-Frame-Options"] = "DENY"
        response.headers["Cache-Control"] = "no-store"
        response.headers["Referrer-Policy"] = "no-referrer"
        if request.headers.get("x-forwarded-proto") == "https" or request.url.scheme == "https":
            response.headers["Strict-Transport-Security"] = "max-age=31536000; includeSubDomains"
        return response


def _client_key(request: Request) -> str:
    # Rate limiting only. Authentication never relies on forwarded headers.
    forwarded = request.headers.get("fly-client-ip") or request.headers.get("x-forwarded-for")
    if forwarded:
        return forwarded.split(",")[0].strip()
    return request.client.host if request.client else "unknown"


def create_app(
    settings: Settings | None = None,
    service: Any | None = None,
) -> FastAPI:
    settings = settings or Settings.from_env()
    db = Database(settings.database_path)
    robot_service = service or RoborockService(settings, db)
    limiter = SlidingWindowLimiter()
    pairing_lock = asyncio.Lock()

    @asynccontextmanager
    async def lifespan(_: FastAPI) -> AsyncIterator[None]:
        await db.connect()
        try:
            yield
        finally:
            await robot_service.close()
            await db.close()

    docs_url = "/docs" if settings.environment == "development" else None
    app = FastAPI(
        title="Robesma",
        version=VERSION,
        docs_url=docs_url,
        redoc_url=None,
        openapi_url="/openapi.json" if settings.environment == "development" else None,
        lifespan=lifespan,
    )
    app.state.settings = settings
    app.state.db = db
    app.state.robot_service = robot_service
    app.add_middleware(SecurityHeadersMiddleware)

    @app.exception_handler(AppError)
    async def handle_app_error(_: Request, exc: AppError) -> JSONResponse:
        return JSONResponse(
            status_code=exc.status_code,
            content=ErrorOut(error=exc.code, message=exc.message).model_dump(),
        )

    @app.exception_handler(RequestValidationError)
    async def handle_validation_error(_: Request, exc: RequestValidationError) -> JSONResponse:
        first = exc.errors()[0] if exc.errors() else None
        message = localized(en="The information sent is invalid.", tr="Gönderilen bilgiler geçersiz.")
        if first and first.get("loc"):
            field = ".".join(str(part) for part in first["loc"] if part != "body")
            message = localized(en=f"Invalid field: {field}.", tr=f"Geçersiz alan: {field}.")
        return JSONResponse(
            status_code=422,
            content=ErrorOut(error="INVALID_REQUEST", message=message).model_dump(),
        )

    @app.exception_handler(Exception)
    async def handle_unexpected(_: Request, exc: Exception) -> JSONResponse:
        _LOGGER.exception("Unhandled backend error (%s)", type(exc).__name__)
        return JSONResponse(
            status_code=500,
            content=ErrorOut(error="BACKEND_ERROR", message=localized(en="An unexpected error occurred.", tr="Beklenmeyen bir hata oluştu.")).model_dump(),
        )

    async def require_installation(request: Request) -> dict[str, Any]:
        authorization = request.headers.get("Authorization", "")
        scheme, _, token = authorization.partition(" ")
        if scheme.lower() != "bearer" or not token.strip():
            raise auth_required()
        installation = await db.find_installation(token_hash(token.strip()))
        if installation is None:
            raise auth_required()
        request.state.installation = installation
        return installation

    from fastapi import APIRouter

    router = APIRouter(prefix="/api/v1")
    protected = APIRouter(dependencies=[Depends(require_installation)])

    @router.post("/pair", response_model=PairResponse)
    async def pair(request: Request, body: PairRequest) -> PairResponse:
        if not limiter.allow(f"pair:{_client_key(request)}", settings.pair_rate_limit, settings.pair_rate_window):
            raise AppError("RATE_LIMITED", localized(en="Too many pairing attempts. Please try again later.", tr="Çok fazla eşleştirme denemesi. Lütfen sonra tekrar deneyin."), 429)
        if not constant_time_equals(body.pairing_code.strip(), settings.pairing_code):
            _LOGGER.warning("Rejected pairing attempt")
            raise pairing_invalid()
        async with pairing_lock:
            if await db.count_installations() > 0 and not settings.allow_additional_pairing:
                raise pairing_disabled()
            token = new_device_token()
            installation_id = await db.create_installation(body.device_name, token_hash(token))
        return PairResponse(
            token=token,
            installation_id=installation_id,
            message=localized(en="Phone paired. Store this token securely; it will not be shown again.", tr="Telefon eşleştirildi. Bu jetonu güvenli biçimde saklayın; bir daha gösterilmez."),
        )

    @router.get("/health", dependencies=[Depends(require_installation)])
    async def health() -> dict[str, Any]:
        return {"ok": True, "service": "robesma", "version": VERSION}

    @protected.post("/auth/request-code")
    async def request_code(request: Request, body: RequestCodeRequest) -> dict[str, Any]:
        installation_id = request.state.installation["id"]
        if not limiter.allow(f"code:{installation_id}", 4, 600):
            raise AppError("RATE_LIMITED", localized(en="Too many code requests. Please wait a few minutes.", tr="Çok fazla kod isteği. Lütfen birkaç dakika bekleyin."), 429)
        message = await robot_service.request_code(body.email)
        return {"ok": True, "message": message}

    @protected.post("/auth/verify-code")
    async def verify_code(request: Request, body: VerifyCodeRequest) -> dict[str, Any]:
        installation_id = request.state.installation["id"]
        if not limiter.allow(f"verify:{installation_id}", 8, 600):
            raise AppError("RATE_LIMITED", localized(en="Too many verification attempts. Please wait.", tr="Çok fazla doğrulama denemesi. Lütfen bekleyin."), 429)
        return await robot_service.verify_code(body.email, body.code)

    @protected.get("/session", response_model=SessionOut)
    async def session() -> dict[str, Any]:
        return await robot_service.get_session_info()

    @protected.post("/auth/logout")
    async def logout(request: Request) -> dict[str, Any]:
        await robot_service.logout()
        await db.delete_installation(request.state.installation["id"])
        return {"ok": True, "message": localized(en="Roborock session closed. Pairing is required to use it again.", tr="Roborock oturumu kapatıldı. Yeniden kullanmak için eşleştirme gerekir.")}

    @protected.get("/devices")
    async def devices() -> dict[str, Any]:
        return {"ok": True, "devices": await robot_service.list_devices()}

    @protected.get("/status", response_model=StatusOut)
    async def status() -> dict[str, Any]:
        return await robot_service.status()

    @protected.get("/rooms", response_model=RoomsOut)
    async def rooms(map_flag: int | None = None) -> dict[str, Any]:
        return await robot_service.rooms(map_flag)

    @protected.put("/rooms/{segment_id}")
    async def rename_room(segment_id: int, body: RenameRoomRequest) -> dict[str, Any]:
        return await robot_service.rename_room(segment_id, body.name)

    @protected.post("/commands/clean-rooms", response_model=CommandOut)
    async def clean_rooms(body: CleanRoomsRequest) -> dict[str, Any]:
        return await robot_service.execute("clean_rooms", body.segment_ids)

    @protected.post("/commands/clean-all", response_model=CommandOut)
    async def clean_all() -> dict[str, Any]:
        return await robot_service.execute("clean_all")

    @protected.post("/commands/dock", response_model=CommandOut)
    async def dock() -> dict[str, Any]:
        return await robot_service.execute("dock")

    @protected.post("/commands/pause", response_model=CommandOut)
    async def pause() -> dict[str, Any]:
        return await robot_service.execute("pause")

    @protected.post("/commands/resume", response_model=CommandOut)
    async def resume() -> dict[str, Any]:
        return await robot_service.execute("resume")

    @protected.post("/commands/stop", response_model=CommandOut)
    async def stop() -> dict[str, Any]:
        return await robot_service.execute("stop")

    @protected.post("/commands/remap", response_model=CommandOut)
    async def remap() -> dict[str, Any]:
        return await robot_service.execute("remap")

    router.include_router(protected)
    app.include_router(router)

    @app.get("/")
    async def root() -> dict[str, Any]:
        return {"ok": True, "service": "robesma", "version": VERSION}

    return app


# Uvicorn entrypoint: uvicorn app.main:create_app --factory
# The factory keeps imports secret-free and lets tests build an app with
# injected settings/fakes.
