"""Application errors and their safe HTTP representation."""

from __future__ import annotations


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


def pairing_invalid() -> AppError:
    return AppError("PAIRING_INVALID", "Eşleştirme kodu geçersiz.", 401)


def pairing_disabled() -> AppError:
    return AppError(
        "PAIRING_DISABLED",
        "Bu arka uç zaten eşleştirilmiş. Yeni telefon için ALLOW_ADDITIONAL_PAIRING açılmalı.",
        403,
    )


def auth_required() -> AppError:
    return AppError("AUTH_REQUIRED", "Bu işlem için eşleştirilmiş telefon gerekli.", 401)


def auth_expired() -> AppError:
    return AppError("AUTH_EXPIRED", "Roborock oturumu sona erdi. Lütfen yeniden giriş yapın.", 401)


def login_required() -> AppError:
    return AppError("ROBOROCK_LOGIN_REQUIRED", "Roborock hesabına giriş yapılmamış.", 401)


def device_not_found(message: str = "Roborock Q7 Max bulunamadı.") -> AppError:
    return AppError("DEVICE_NOT_FOUND", message, 404)


def device_offline() -> AppError:
    return AppError("DEVICE_OFFLINE", "Robot çevrimiçi değil. Wi-Fi ve güç bağlantısını kontrol edin.", 503)


def device_busy(message: str = "Robot şu anda başka bir işlemle meşgul.") -> AppError:
    return AppError("DEVICE_BUSY", message, 409)


def rooms_unavailable(message: str = "Oda listesi alınamadı. Haritanın hazır olduğundan emin olun.") -> AppError:
    return AppError("ROOMS_UNAVAILABLE", message, 422)


def unknown_room(message: str = "Seçilen oda bu haritada bulunamadı.") -> AppError:
    return AppError("UNKNOWN_ROOM", message, 422)


def unsupported_command() -> AppError:
    return AppError("UNSUPPORTED_COMMAND", "Bu robot bu komutu desteklemiyor.", 422)


def invalid_state(message: str) -> AppError:
    return AppError("INVALID_STATE", message, 409)


def command_rejected(message: str = "Robot komutu reddetti.") -> AppError:
    return AppError("COMMAND_REJECTED", message, 502)


def roborock_timeout() -> AppError:
    return AppError("ROBOROCK_TIMEOUT", "Robot zamanında yanıt vermedi. Lütfen tekrar deneyin.", 504)


def roborock_unavailable() -> AppError:
    return AppError("BACKEND_ERROR", "Roborock bağlantısında bir sorun oluştu. Lütfen tekrar deneyin.", 502)
