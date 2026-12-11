"""Robesma backend configuration.

All secrets are supplied through environment variables. Nothing is hardcoded and
no secret is ever returned to the Android client.
"""

from __future__ import annotations

import os
from dataclasses import dataclass
from pathlib import Path

from cryptography.fernet import Fernet

# Load backend/.env when present so a local run needs no manual export.
# Existing environment variables always win; nothing is logged.
try:
    from dotenv import load_dotenv

    load_dotenv(Path(__file__).resolve().parents[1] / ".env")
except ImportError:  # pragma: no cover - dotenv is a normal dependency
    pass


def _env_bool(name: str, default: bool) -> bool:
    raw = os.getenv(name)
    if raw is None:
        return default
    return raw.strip().lower() in {"1", "true", "yes", "on"}


@dataclass(frozen=True)
class Settings:
    database_path: Path
    encryption_key: str
    pairing_code: str
    device_name: str | None = None
    environment: str = "production"
    allow_additional_pairing: bool = False
    roborock_connect_timeout: float = 30.0
    roborock_command_timeout: float = 25.0
    roborock_verify_attempts: int = 4
    roborock_verify_delay: float = 0.9
    pair_rate_limit: int = 8
    pair_rate_window: int = 900

    def __post_init__(self) -> None:
        if len(self.pairing_code) < 16:
            raise ValueError("PAIRING_CODE must be at least 16 characters.")
        if len(self.encryption_key) < 32:
            raise ValueError("APP_ENCRYPTION_KEY is invalid.")
        try:
            Fernet(self.encryption_key.encode("ascii"))
        except Exception as exc:  # noqa: BLE001 - configuration must fail closed
            raise ValueError(
                "APP_ENCRYPTION_KEY must be a valid Fernet key. "
                "Generate one with: python -c \"from cryptography.fernet import Fernet; "
                "print(Fernet.generate_key().decode())\""
            ) from exc
        if self.roborock_verify_attempts < 1:
            raise ValueError("ROBOROCK_VERIFY_ATTEMPTS must be at least 1.")
        if self.roborock_verify_delay < 0:
            raise ValueError("ROBOROCK_VERIFY_DELAY cannot be negative.")

    @classmethod
    def from_env(cls) -> "Settings":
        database_path = Path(os.getenv("DATABASE_PATH", "data/robesma.db"))
        encryption_key = os.getenv("APP_ENCRYPTION_KEY", "").strip()
        pairing_code = os.getenv("PAIRING_CODE", "").strip()
        if not encryption_key:
            raise ValueError("APP_ENCRYPTION_KEY environment variable is required.")
        if not pairing_code:
            raise ValueError("PAIRING_CODE environment variable is required.")
        return cls(
            database_path=database_path,
            encryption_key=encryption_key,
            pairing_code=pairing_code,
            device_name=(os.getenv("ROBOROCK_DEVICE_NAME") or "").strip() or None,
            environment=os.getenv("APP_ENV", "production").strip().lower(),
            allow_additional_pairing=_env_bool("ALLOW_ADDITIONAL_PAIRING", False),
            roborock_connect_timeout=float(os.getenv("ROBOROCK_CONNECT_TIMEOUT", "30")),
            roborock_command_timeout=float(os.getenv("ROBOROCK_COMMAND_TIMEOUT", "25")),
            roborock_verify_attempts=int(os.getenv("ROBOROCK_VERIFY_ATTEMPTS", "4")),
            roborock_verify_delay=float(os.getenv("ROBOROCK_VERIFY_DELAY", "0.9")),
        )
