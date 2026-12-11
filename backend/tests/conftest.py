from __future__ import annotations

from pathlib import Path
from typing import Any

import pytest
from cryptography.fernet import Fernet
from fastapi.testclient import TestClient

from app.config import Settings
from app.errors import AppError
from app.main import create_app


class FakeRobotService:
    def __init__(self) -> None:
        self.calls: list[tuple[str, Any]] = []
        self.error: AppError | None = None
        self.session_info = {
            "ok": True,
            "paired": True,
            "roborock_logged_in": False,
            "account": None,
            "device": None,
            "message": "Roborock hesabına giriş yapın.",
        }
        self.room_list = [
            {"segment_id": 17, "name": "Salon", "source_name": "Living room", "custom": True},
            {"segment_id": 18, "name": "Mutfak", "source_name": None, "custom": False},
        ]
        self.status_payload = {
            "ok": True,
            "state": "cleaning",
            "state_text": "Temizlik yapıyor",
            "state_code": 5,
            "battery": 87,
            "charging": False,
            "cleaning": True,
            "paused": False,
            "docked": False,
            "error_code": 0,
            "error_text": None,
            "map_present": True,
            "online": True,
        }

    async def close(self) -> None:
        return None

    def _raise(self) -> None:
        if self.error is not None:
            raise self.error

    async def request_code(self, email: str) -> str:
        self._raise()
        self.calls.append(("request_code", email))
        return "Doğrulama kodu gönderildi."

    async def verify_code(self, email: str, code: str) -> dict[str, Any]:
        self._raise()
        self.calls.append(("verify_code", (email, code)))
        return {"ok": True, "roborock_logged_in": True, "account": "a***@example.com", "device": None}

    async def get_session_info(self) -> dict[str, Any]:
        self._raise()
        return self.session_info

    async def logout(self) -> None:
        self.calls.append(("logout", None))

    async def list_devices(self) -> list[dict[str, Any]]:
        self._raise()
        return []

    async def status(self) -> dict[str, Any]:
        self._raise()
        self.calls.append(("status", None))
        return self.status_payload

    async def rooms(self, map_flag: int | None = None) -> dict[str, Any]:
        self._raise()
        self.calls.append(("rooms", map_flag))
        chosen = 0 if map_flag is None else map_flag
        return {
            "ok": True,
            "rooms": self.room_list,
            "map_present": True,
            "map_flag": chosen,
            "maps": [
                {"map_flag": 0, "room_count": len(self.room_list), "current": chosen == 0},
            ],
        }

    async def rename_room(self, segment_id: int, name: str) -> dict[str, Any]:
        self._raise()
        self.calls.append(("rename_room", (segment_id, name)))
        return {"ok": True, "segment_id": segment_id, "name": name}

    async def execute(self, action: str, segment_ids: list[int] | None = None) -> dict[str, Any]:
        self._raise()
        self.calls.append(("execute", (action, segment_ids)))
        return {
            "ok": True,
            "accepted": True,
            "verified": True,
            "state": "cleaning",
            "state_text": "Temizlik yapıyor",
            "state_code": 5,
            "battery": 87,
            "message": "Komut doğrulandı.",
        }


@pytest.fixture
def settings(tmp_path: Path) -> Settings:
    return Settings(
        database_path=tmp_path / "test.db",
        encryption_key=Fernet.generate_key().decode(),
        pairing_code="test-pairing-code-123456789",
        environment="development",
        roborock_verify_attempts=2,
        roborock_verify_delay=0.0,
    )


@pytest.fixture
def fake_service() -> FakeRobotService:
    return FakeRobotService()


@pytest.fixture
def client(settings: Settings, fake_service: FakeRobotService):
    app = create_app(settings, service=fake_service)
    with TestClient(app) as test_client:
        yield test_client


@pytest.fixture
def auth_headers(client: TestClient) -> dict[str, str]:
    response = client.post(
        "/api/v1/pair",
        json={"pairing_code": "test-pairing-code-123456789", "device_name": "Test Telefonu"},
    )
    assert response.status_code == 200, response.text
    return {"Authorization": f"Bearer {response.json()['token']}"}
