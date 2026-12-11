"""Application errors and their safe HTTP representation."""

from __future__ import annotations

from .i18n import localized


class AppError(Exception):
    """An expected, user-facing error.

    ``message`` is always safe to show to the user. Internal exception details
    must never be placed here.
    """

    def __init__(self, code: str, message: str, status_code: int = 400) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.status_code = status_code


def _msg(en: str, tr: str) -> str:
    return localized(en=en, tr=tr)


def pairing_invalid() -> AppError:
    return AppError("PAIRING_INVALID", _msg("Invalid pairing code.", "Eşleştirme kodu geçersiz."), 401)


def pairing_disabled() -> AppError:
    return AppError(
        "PAIRING_DISABLED",
        _msg(
            "This backend is already paired. Set ALLOW_ADDITIONAL_PAIRING=true on the server to add a new phone.",
            "Bu arka uç zaten eşleştirilmiş. Yeni telefon için ALLOW_ADDITIONAL_PAIRING açılmalı.",
        ),
        403,
    )


def auth_required() -> AppError:
    return AppError("AUTH_REQUIRED", _msg("A paired phone is required for this action.", "Bu işlem için eşleştirilmiş telefon gerekli."), 401)


def auth_expired() -> AppError:
    return AppError("AUTH_EXPIRED", _msg("Your Roborock session has expired. Please sign in again.", "Roborock oturumu sona erdi. Lütfen yeniden giriş yapın."), 401)


def login_required() -> AppError:
    return AppError("ROBOROCK_LOGIN_REQUIRED", _msg("Not signed in to your Roborock account.", "Roborock hesabına giriş yapılmamış."), 401)


def device_not_found(message: str | None = None) -> AppError:
    text = message or _msg("Roborock Q7 Max not found.", "Roborock Q7 Max bulunamadı.")
    return AppError("DEVICE_NOT_FOUND", text, 404)


def device_offline() -> AppError:
    return AppError("DEVICE_OFFLINE", _msg("The robot is offline. Check its power and Wi-Fi.", "Robot çevrimiçi değil. Wi-Fi ve güç bağlantısını kontrol edin."), 503)


def device_busy(message: str | None = None) -> AppError:
    text = message or _msg("The robot is busy with another task right now.", "Robot şu anda başka bir işlemle meşgul.")
    return AppError("DEVICE_BUSY", text, 409)


def rooms_unavailable(message: str | None = None) -> AppError:
    text = message or _msg("Could not get the room list. Make sure a map exists.", "Oda listesi alınamadı. Haritanın hazır olduğundan emin olun.")
    return AppError("ROOMS_UNAVAILABLE", text, 422)


def unknown_room(message: str | None = None) -> AppError:
    text = message or _msg("That room is not on this map.", "Seçilen oda bu haritada bulunamadı.")
    return AppError("UNKNOWN_ROOM", text, 422)


def unsupported_command() -> AppError:
    return AppError("UNSUPPORTED_COMMAND", _msg("This robot does not support that command.", "Bu robot bu komutu desteklemiyor."), 422)


def invalid_state(message: str) -> AppError:
    return AppError("INVALID_STATE", message, 409)


def command_rejected(message: str | None = None) -> AppError:
    text = message or _msg("The robot rejected the command.", "Robot komutu reddetti.")
    return AppError("COMMAND_REJECTED", text, 502)


def roborock_timeout() -> AppError:
    return AppError("ROBOROCK_TIMEOUT", _msg("The robot did not reply in time. Please try again.", "Robot zamanında yanıt vermedi. Lütfen tekrar deneyin."), 504)


def roborock_unavailable() -> AppError:
    return AppError("BACKEND_ERROR", _msg("There was a problem connecting to Roborock. Please try again.", "Roborock bağlantısında bir sorun oluştu. Lütfen tekrar deneyin."), 502)
