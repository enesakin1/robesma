from __future__ import annotations

from typing import Any

from fastapi.testclient import TestClient

from app.errors import (
    auth_expired,
    device_busy,
    device_offline,
    invalid_state,
    roborock_timeout,
    rooms_unavailable,
    unsupported_command,
)


def test_status_and_battery(client: TestClient, auth_headers: dict[str, str]) -> None:
    response = client.get("/api/v1/status", headers=auth_headers)
    assert response.status_code == 200
    body = response.json()
    assert body["battery"] == 87
    assert body["state_text"] == "Temizlik yapıyor"


def test_rooms_are_dynamic(client: TestClient, auth_headers: dict[str, str]) -> None:
    response = client.get("/api/v1/rooms", headers=auth_headers)
    assert response.status_code == 200
    rooms = response.json()["rooms"]
    assert [room["segment_id"] for room in rooms] == [17, 18]
    assert rooms[0]["name"] == "Salon"


def test_rename_room(client: TestClient, auth_headers: dict[str, str], fake_service) -> None:
    response = client.put("/api/v1/rooms/17", headers=auth_headers, json={"name": "  Oturma   odası "})
    assert response.status_code == 200
    assert response.json()["name"] == "Oturma odası"
    assert fake_service.calls[-1] == ("rename_room", (17, "Oturma odası"))


def test_clean_rooms_is_allowlisted_and_forwarded(
    client: TestClient, auth_headers: dict[str, str], fake_service
) -> None:
    response = client.post(
        "/api/v1/commands/clean-rooms",
        headers=auth_headers,
        json={"segment_ids": [17, 18]},
    )
    assert response.status_code == 200
    assert response.json()["verified"] is True
    assert fake_service.calls[-1] == ("execute", ("clean_rooms", [17, 18]))


def test_clean_all_dock_pause_resume_stop(
    client: TestClient, auth_headers: dict[str, str], fake_service
) -> None:
    for path, action in [
        ("/api/v1/commands/clean-all", "clean_all"),
        ("/api/v1/commands/dock", "dock"),
        ("/api/v1/commands/pause", "pause"),
        ("/api/v1/commands/resume", "resume"),
        ("/api/v1/commands/stop", "stop"),
        ("/api/v1/commands/remap", "remap"),
    ]:
        response = client.post(path, headers=auth_headers)
        assert response.status_code == 200, path
        assert fake_service.calls[-1] == ("execute", (action, None))


def test_unknown_command_path_is_not_exposed(client: TestClient, auth_headers: dict[str, str]) -> None:
    response = client.post("/api/v1/commands/delete-everything", headers=auth_headers)
    assert response.status_code == 404
    response = client.post("/api/v1/commands/clean-rooms", headers=auth_headers, json={"segment_ids": []})
    assert response.status_code == 422


def test_service_errors_are_mapped(client: TestClient, auth_headers: dict[str, str], fake_service) -> None:
    cases: list[tuple[Any, int, str]] = [
        (auth_expired(), 401, "AUTH_EXPIRED"),
        (device_offline(), 503, "DEVICE_OFFLINE"),
        (device_busy(), 409, "DEVICE_BUSY"),
        (invalid_state("Robot temizlik yapmıyor."), 409, "INVALID_STATE"),
        (rooms_unavailable(), 422, "ROOMS_UNAVAILABLE"),
        (unsupported_command(), 422, "UNSUPPORTED_COMMAND"),
        (roborock_timeout(), 504, "ROBOROCK_TIMEOUT"),
    ]
    for error, status, code in cases:
        fake_service.error = error
        response = client.post("/api/v1/commands/clean-all", headers=auth_headers)
        assert response.status_code == status
        assert response.json()["error"] == code
        assert "token" not in response.text.lower()


def test_login_endpoints_forward_email_and_code(
    client: TestClient, auth_headers: dict[str, str], fake_service
) -> None:
    response = client.post(
        "/api/v1/auth/request-code",
        headers=auth_headers,
        json={"email": "User@Example.com"},
    )
    assert response.status_code == 200
    assert fake_service.calls[-1] == ("request_code", "user@example.com")

    response = client.post(
        "/api/v1/auth/verify-code",
        headers=auth_headers,
        json={"email": "user@example.com", "code": "123456"},
    )
    assert response.status_code == 200
    assert fake_service.calls[-1] == ("verify_code", ("user@example.com", "123456"))


def test_invalid_email_is_rejected(client: TestClient, auth_headers: dict[str, str]) -> None:
    response = client.post(
        "/api/v1/auth/request-code",
        headers=auth_headers,
        json={"email": "not-an-email"},
    )
    assert response.status_code == 422
    assert response.json()["error"] == "INVALID_REQUEST"
