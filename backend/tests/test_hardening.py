"""Hardening tests: headers, body limits, rate limits, validation, i18n edges,
token hashing and cipher tamper resistance."""

from __future__ import annotations

import dataclasses
from pathlib import Path

import pytest
from cryptography.fernet import Fernet
from fastapi.testclient import TestClient
from pydantic import ValidationError

from app.config import Settings
from app.i18n import get_language, localized, normalize_language, set_language
from app.main import create_app
from app.models import CleanRoomsRequest, RenameRoomRequest
from app.security import SessionCipher, constant_time_equals, token_hash
from app.turkish import error_text, state_text


# --------------------------------------------------------------------- headers

def test_security_headers_present(client: TestClient) -> None:
    response = client.get("/")
    assert response.status_code == 200
    assert response.headers["x-content-type-options"] == "nosniff"
    assert response.headers["x-frame-options"] == "DENY"
    assert response.headers["cache-control"] == "no-store"
    # HSTS is only added behind HTTPS.
    assert "strict-transport-security" not in response.headers


def test_hsts_added_behind_https_proxy(client: TestClient) -> None:
    response = client.get("/", headers={"x-forwarded-proto": "https"})
    assert response.headers["strict-transport-security"].startswith("max-age=31536000")


# ----------------------------------------------------------------- body limits

def test_oversized_request_is_rejected(client: TestClient) -> None:
    response = client.post(
        "/api/v1/pair",
        content=b"x" * 20_000,
        headers={"content-type": "application/json"},
    )
    assert response.status_code == 413
    body = response.json()
    assert body["error"] == "REQUEST_TOO_LARGE"
    assert body["message"]  # localized, non-empty in both languages


def test_malformed_content_length_is_rejected(client: TestClient) -> None:
    response = client.post(
        "/api/v1/pair",
        json={"pairing_code": "whatever", "device_name": "Phone"},
        headers={"content-length": "not-a-number"},
    )
    assert response.status_code == 400
    assert response.json()["error"] == "INVALID_REQUEST"


# ----------------------------------------------------------------- rate limits

def test_pairing_rate_limit(settings: Settings, fake_service, tmp_path: Path) -> None:
    limited = dataclasses.replace(
        settings,
        database_path=tmp_path / "limited.db",
        pair_rate_limit=2,
        pair_rate_window=60,
    )
    app = create_app(limited, service=fake_service)
    with TestClient(app) as client:
        statuses = [
            client.post(
                "/api/v1/pair",
                json={"pairing_code": "wrong-code", "device_name": "Phone"},
            ).status_code
            for _ in range(3)
        ]
    assert statuses == [401, 401, 429]


# ------------------------------------------------------------------ validation

def test_clean_rooms_requires_at_least_one_room(client, auth_headers) -> None:
    response = client.post(
        "/api/v1/commands/clean-rooms",
        json={"segment_ids": []},
        headers=auth_headers,
    )
    assert response.status_code == 422
    assert response.json()["error"] == "INVALID_REQUEST"


def test_clean_rooms_rejects_non_positive_ids(client, auth_headers) -> None:
    response = client.post(
        "/api/v1/commands/clean-rooms",
        json={"segment_ids": [0]},
        headers=auth_headers,
    )
    assert response.status_code == 422


def test_clean_rooms_deduplicates_segment_ids(client, auth_headers, fake_service) -> None:
    response = client.post(
        "/api/v1/commands/clean-rooms",
        json={"segment_ids": [17, 17, 18, 17]},
        headers=auth_headers,
    )
    assert response.status_code == 200
    assert fake_service.calls[-1] == ("execute", ("clean_rooms", [17, 18]))


def test_room_id_dedupes_and_keeps_order() -> None:
    assert CleanRoomsRequest(segment_ids=[5, 5, 3, 5]).segment_ids == [5, 3]


def test_blank_room_name_is_rejected() -> None:
    with pytest.raises(ValidationError):
        RenameRoomRequest(name="   ")


def test_verify_code_rejects_symbols(client, auth_headers) -> None:
    response = client.post(
        "/api/v1/auth/verify-code",
        json={"email": "user@example.com", "code": "12-34!!"},
        headers=auth_headers,
    )
    assert response.status_code == 422


# ------------------------------------------------------------------------ i18n

@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("TR", "tr"),
        ("tr_TR", "tr"),
        ("*", "en"),
        ("fr-FR,de;q=0.8", "en"),
        ("en-US;q=0", "en"),  # q-values are ignored; first supported tag wins
        ("", "en"),
        (None, "en"),
    ],
)
def test_normalize_language_edges(raw, expected) -> None:
    assert normalize_language(raw) == expected


def test_state_and_error_text_edges() -> None:
    assert state_text(None) == "Status unknown"
    assert state_text(None, language="tr") == "Durum bilinmiyor"
    assert state_text(9999) == "The robot reported an unknown status"
    assert state_text(9999, language="tr") == "Robottan bilinmeyen bir durum bildirildi"
    assert error_text(0) is None
    assert error_text(None) is None
    assert error_text(9999) == "The robot reported an error (code 9999)"
    assert error_text(9999, language="tr").startswith("Robot bir hata bildirdi")


def test_localized_explicit_language_overrides_context() -> None:
    token = set_language("en")
    try:
        assert get_language() == "en"
        assert localized(en="Hello", tr="Merhaba", language="tr") == "Merhaba"
    finally:
        from app.i18n import reset_language

        reset_language(token)


# -------------------------------------------------------------------- security

def test_token_hash_is_stable_and_hides_token() -> None:
    digest = token_hash("some-token")
    assert digest == token_hash("some-token")
    assert digest != token_hash("other-token")
    assert "some-token" not in digest
    assert len(digest) == 64  # sha256 hex


def test_constant_time_equals() -> None:
    assert constant_time_equals("abc", "abc") is True
    assert constant_time_equals("abc", "abd") is False
    assert constant_time_equals("abc", "abcd") is False


def test_session_cipher_rejects_tampered_ciphertext(settings: Settings) -> None:
    cipher = SessionCipher(settings.encryption_key)
    encrypted = bytearray(cipher.encrypt(b"session-data"))
    encrypted[-1] ^= 0xFF
    with pytest.raises(ValueError):
        cipher.decrypt(bytes(encrypted))


def test_session_cipher_wrong_key_fails(settings: Settings) -> None:
    other = SessionCipher(Fernet.generate_key().decode())
    encrypted = SessionCipher(settings.encryption_key).encrypt(b"session-data")
    with pytest.raises(ValueError):
        other.decrypt(encrypted)
