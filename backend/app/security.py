"""Token hashing and encrypted-at-rest helpers."""

from __future__ import annotations

import hashlib
import secrets

from cryptography.fernet import Fernet, InvalidToken


def new_device_token() -> str:
    """Return a fresh 256-bit opaque bearer token."""
    return secrets.token_urlsafe(32)


def token_hash(token: str) -> str:
    """Hash a bearer token before storing/looking it up.

    A fast hash is appropriate here because the token itself has 256 bits of
    entropy; there is no low-entropy password to brute force.
    """
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def constant_time_equals(left: str, right: str) -> bool:
    return secrets.compare_digest(left.encode("utf-8"), right.encode("utf-8"))


class SessionCipher:
    def __init__(self, key: str) -> None:
        self._fernet = Fernet(key.encode("ascii"))

    def encrypt(self, plaintext: bytes) -> bytes:
        return self._fernet.encrypt(plaintext)

    def decrypt(self, ciphertext: bytes) -> bytes:
        try:
            return self._fernet.decrypt(ciphertext)
        except InvalidToken as exc:
            raise ValueError("Encrypted session could not be decrypted") from exc
