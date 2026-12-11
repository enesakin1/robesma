"""Request/response schemas. No secrets are ever returned."""

from __future__ import annotations

import re

from pydantic import BaseModel, Field, field_validator

from .i18n import localized

_EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")


class PairRequest(BaseModel):
    pairing_code: str = Field(min_length=1, max_length=128)
    device_name: str = Field(default="Phone", min_length=1, max_length=64)

    @field_validator("device_name")
    @classmethod
    def clean_device_name(cls, value: str) -> str:
        value = " ".join(value.split())
        if not value:
            raise ValueError(localized(en="Device name cannot be empty.", tr="Cihaz adı boş olamaz."))
        return value


class PairResponse(BaseModel):
    ok: bool = True
    token: str
    installation_id: str
    message: str


class RequestCodeRequest(BaseModel):
    email: str = Field(min_length=3, max_length=254)

    @field_validator("email")
    @classmethod
    def validate_email(cls, value: str) -> str:
        value = value.strip().lower()
        if not _EMAIL_RE.match(value):
            raise ValueError(localized(en="Enter a valid email address.", tr="Geçerli bir e-posta adresi girin."))
        return value


class VerifyCodeRequest(BaseModel):
    email: str = Field(min_length=3, max_length=254)
    code: str = Field(min_length=3, max_length=16)

    @field_validator("email")
    @classmethod
    def validate_email(cls, value: str) -> str:
        value = value.strip().lower()
        if not _EMAIL_RE.match(value):
            raise ValueError(localized(en="Enter a valid email address.", tr="Geçerli bir e-posta adresi girin."))
        return value

    @field_validator("code")
    @classmethod
    def clean_code(cls, value: str) -> str:
        value = "".join(value.split())
        if not value.isalnum():
            raise ValueError(localized(en="The verification code may only contain letters and digits.", tr="Doğrulama kodu yalnızca harf ve rakam içermelidir."))
        return value


class RenameRoomRequest(BaseModel):
    name: str = Field(min_length=1, max_length=40)

    @field_validator("name")
    @classmethod
    def clean_name(cls, value: str) -> str:
        value = " ".join(value.split())
        if not value:
            raise ValueError(localized(en="Room name cannot be empty.", tr="Oda adı boş olamaz."))
        if any(ord(char) < 32 for char in value):
            raise ValueError(localized(en="Room name contains invalid characters.", tr="Oda adı geçersiz karakter içeriyor."))
        return value


class CleanRoomsRequest(BaseModel):
    segment_ids: list[int] = Field(min_length=1, max_length=20)

    @field_validator("segment_ids")
    @classmethod
    def validate_segments(cls, value: list[int]) -> list[int]:
        if any(segment_id <= 0 for segment_id in value):
            raise ValueError(localized(en="Room ids must be positive.", tr="Oda kimlikleri pozitif olmalıdır."))
        # Keep the order the user asked for, but never send the same room twice.
        return list(dict.fromkeys(value))


class DeviceOut(BaseModel):
    duid_masked: str
    name: str
    online: bool | None
    protocol: str | None
    selected: bool


class SessionOut(BaseModel):
    ok: bool = True
    paired: bool = True
    roborock_logged_in: bool
    account: str | None = None
    device: DeviceOut | None = None
    message: str | None = None


class StatusOut(BaseModel):
    ok: bool = True
    state: str
    state_text: str
    state_code: int | None
    battery: int | None
    charging: bool
    cleaning: bool
    paused: bool
    docked: bool
    error_code: int | None
    error_text: str | None
    map_present: bool
    online: bool


class RoomOut(BaseModel):
    segment_id: int
    name: str
    source_name: str | None
    custom: bool


class MapSummaryOut(BaseModel):
    map_flag: int
    room_count: int
    current: bool


class RoomsOut(BaseModel):
    ok: bool = True
    rooms: list[RoomOut]
    map_present: bool
    map_flag: int | None = None
    maps: list[MapSummaryOut] = []


class CommandOut(BaseModel):
    ok: bool = True
    accepted: bool
    verified: bool
    state: str | None
    state_text: str
    state_code: int | None
    battery: int | None
    message: str


class ErrorOut(BaseModel):
    ok: bool = False
    error: str
    message: str
