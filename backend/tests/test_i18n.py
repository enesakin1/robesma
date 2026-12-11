"""User-facing messages follow the request language (EN default, TR supported)."""

from __future__ import annotations

from app.i18n import get_language, localized, normalize_language, set_language
from app.turkish import state_text, success_message


def test_normalize_language() -> None:
    assert normalize_language(None) == "en"
    assert normalize_language("tr-TR") == "tr"
    assert normalize_language("tr") == "tr"
    assert normalize_language("en-US,en;q=0.9") == "en"
    assert normalize_language("de-DE,de;q=0.8") == "en"
    assert normalize_language("fr-FR,tr;q=0.7") == "tr"


def test_localized_follows_context() -> None:
    token = set_language("tr")
    try:
        assert get_language() == "tr"
        assert localized(en="Hello", tr="Merhaba") == "Merhaba"
        assert state_text(3) == "Boşta"
        assert success_message("dock", True) == "Robot istasyona dönüyor."
    finally:
        token_reset(token)


def token_reset(token) -> None:  # tiny helper kept local to this module
    from app.i18n import reset_language

    reset_language(token)


def test_http_error_language(client) -> None:
    en = client.get("/api/v1/status")
    assert en.status_code == 401
    assert en.json()["message"] == "A paired phone is required for this action."

    tr = client.get("/api/v1/status", headers={"Accept-Language": "tr-TR"})
    assert tr.status_code == 401
    assert tr.json()["message"] == "Bu işlem için eşleştirilmiş telefon gerekli."


def test_http_pair_language(client) -> None:
    bad_tr = client.post(
        "/api/v1/pair",
        json={"pairing_code": "wrong-code", "device_name": "Phone"},
        headers={"Accept-Language": "tr"},
    )
    assert bad_tr.status_code == 401
    assert bad_tr.json()["error"] == "PAIRING_INVALID"
    assert "geçersiz" in bad_tr.json()["message"]
