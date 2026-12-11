"""Request language selection for user-facing API messages.

Supported languages are English (default) and Turkish. The language comes
from the ``Accept-Language`` header; the Android app always sends its UI
language, so every message/error returned below already matches the phone.
"""

from __future__ import annotations

import contextvars
import re

SUPPORTED_LANGUAGES = ("en", "tr")
DEFAULT_LANGUAGE = "en"

_language: contextvars.ContextVar[str] = contextvars.ContextVar(
    "robesma_language", default=DEFAULT_LANGUAGE
)

_TAG_RE = re.compile(r"^[A-Za-z]{2,3}(?:[-_][A-Za-z0-9]+)*$")


def normalize_language(value: str | None) -> str:
    """Map any language tag/header value to a supported language."""
    if not value:
        return DEFAULT_LANGUAGE
    # Accept-Language may list several languages with q-values; the first
    # supported primary subtag wins, otherwise English.
    for part in value.split(","):
        tag = part.split(";", 1)[0].strip().replace("_", "-")
        primary = tag.split("-", 1)[0].lower()
        if primary in SUPPORTED_LANGUAGES:
            return primary
        if primary and _TAG_RE.match(tag) and primary not in SUPPORTED_LANGUAGES:
            continue
    return DEFAULT_LANGUAGE


def set_language(language: str | None) -> contextvars.Token[str]:
    return _language.set(normalize_language(language))


def reset_language(token: contextvars.Token[str]) -> None:
    _language.reset(token)


def get_language() -> str:
    return _language.get()


def localized(*, en: str, tr: str, language: str | None = None) -> str:
    """Pick the message for the current (or given) request language."""
    lang = normalize_language(language) if language is not None else _language.get()
    return tr if lang == "tr" else en
