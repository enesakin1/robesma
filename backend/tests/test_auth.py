from __future__ import annotations

from fastapi.testclient import TestClient

from app.config import Settings


def test_health_requires_auth(client: TestClient) -> None:
    response = client.get("/api/v1/health")
    assert response.status_code == 401
    assert response.json()["error"] == "AUTH_REQUIRED"


def test_pairing_wrong_code_is_rejected(client: TestClient) -> None:
    response = client.post(
        "/api/v1/pair",
        json={"pairing_code": "not-the-right-code", "device_name": "Telefon"},
    )
    assert response.status_code == 401
    assert response.json()["error"] == "PAIRING_INVALID"


def test_pairing_and_token_auth(client: TestClient, auth_headers: dict[str, str]) -> None:
    response = client.get("/api/v1/health", headers=auth_headers)
    assert response.status_code == 200
    assert response.json()["ok"] is True

    assert client.get("/api/v1/health", headers={"Authorization": "Bearer wrong"}).status_code == 401
    assert client.get("/api/v1/health", headers={"Authorization": "Basic abc"}).status_code == 401


def test_second_pairing_is_disabled_by_default(client: TestClient, settings: Settings) -> None:
    first = client.post(
        "/api/v1/pair",
        json={"pairing_code": settings.pairing_code, "device_name": "Telefon 1"},
    )
    assert first.status_code == 200
    second = client.post(
        "/api/v1/pair",
        json={"pairing_code": settings.pairing_code, "device_name": "Telefon 2"},
    )
    assert second.status_code == 403
    assert second.json()["error"] == "PAIRING_DISABLED"


def test_session_endpoint_returns_no_secrets(client: TestClient, auth_headers: dict[str, str]) -> None:
    response = client.get("/api/v1/session", headers=auth_headers)
    assert response.status_code == 200
    payload = response.json()
    assert payload["roborock_logged_in"] is False
    assert "token" not in payload


def test_logout_revokes_installation_token(
    client: TestClient, auth_headers: dict[str, str], fake_service
) -> None:
    response = client.post("/api/v1/auth/logout", headers=auth_headers)
    assert response.status_code == 200
    assert ("logout", None) in fake_service.calls
    assert client.get("/api/v1/health", headers=auth_headers).status_code == 401
