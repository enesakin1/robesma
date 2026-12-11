"""Labels and state-family helpers for robot telemetry (EN default, TR supported)."""

from __future__ import annotations

from .i18n import get_language

STATE_NAMES: dict[int, str] = {
    0: "unknown",
    1: "starting",
    2: "charger_disconnected",
    3: "idle",
    4: "remote_control",
    5: "cleaning",
    6: "returning_home",
    7: "manual_mode",
    8: "charging",
    9: "charging_problem",
    10: "paused",
    11: "spot_cleaning",
    12: "error",
    13: "shutting_down",
    14: "updating",
    15: "docking",
    16: "going_to_target",
    17: "zoned_cleaning",
    18: "segment_cleaning",
    22: "emptying_the_bin",
    23: "washing_the_mop",
    25: "washing_the_mop",
    26: "going_to_wash_the_mop",
    28: "in_call",
    29: "mapping",
    30: "egg_attack",
    32: "patrol",
    33: "attaching_the_mop",
    34: "detaching_the_mop",
    100: "charging_complete",
    101: "device_offline",
    103: "locked",
    202: "air_drying_stopping",
    6301: "robot_status_mopping",
    6302: "clean_mop_cleaning",
    6303: "clean_mop_mopping",
    6304: "segment_mopping",
    6305: "segment_clean_mop_cleaning",
    6306: "segment_clean_mop_mopping",
    6307: "zoned_mopping",
    6308: "zoned_clean_mop_cleaning",
    6309: "zoned_clean_mop_mopping",
    6310: "back_to_dock_washing_duster",
}

STATE_TEXTS: dict[int, str] = {
    0: "Durum bilinmiyor",
    1: "Temizliğe hazırlanıyor",
    2: "Şarjdan çıktı",
    3: "Boşta",
    4: "Uzaktan kumanda açık",
    5: "Temizlik yapıyor",
    6: "İstasyona dönüyor",
    7: "Manuel modda",
    8: "Şarj oluyor",
    9: "Şarj sorunu var",
    10: "Temizlik duraklatıldı",
    11: "Nokta temizliği yapıyor",
    12: "Hata var",
    13: "Kapanıyor",
    14: "Güncelleniyor",
    15: "İstasyona yerleşiyor",
    16: "Hedefe gidiyor",
    17: "Bölge temizliği yapıyor",
    18: "Oda temizliği yapıyor",
    22: "Toz haznesini boşaltıyor",
    23: "Paspası yıkıyor",
    25: "Paspası yıkıyor",
    26: "Paspas yıkamaya gidiyor",
    28: "Görüntülü aramada",
    29: "Harita oluşturuyor",
    30: "Eğlence modunda",
    32: "Devriye geziyor",
    33: "Paspası takıyor",
    34: "Paspası çıkarıyor",
    100: "Şarj tamamlandı",
    101: "Çevrimdışı",
    103: "Kilitli",
    202: "Paspas kurutmayı durduruyor",
    6301: "Temizlik yapıyor",
    6302: "Temizlik yapıyor",
    6303: "Paspaslama yapıyor",
    6304: "Oda temizliği yapıyor",
    6305: "Temizlik yapıyor",
    6306: "Paspaslama yapıyor",
    6307: "Bölge temizliği yapıyor",
    6308: "Temizlik yapıyor",
    6309: "Paspaslama yapıyor",
    6310: "İstasyona dönüyor",
}

STATE_TEXTS_EN: dict[int, str] = {
    0: "Status unknown",
    1: "Getting ready to clean",
    2: "Left the charger",
    3: "Idle",
    4: "Remote control on",
    5: "Cleaning",
    6: "Returning to the dock",
    7: "Manual mode",
    8: "Charging",
    9: "Charging problem",
    10: "Cleaning paused",
    11: "Spot cleaning",
    12: "Error",
    13: "Shutting down",
    14: "Updating",
    15: "Docking",
    16: "Going to target",
    17: "Zone cleaning",
    18: "Room cleaning",
    22: "Emptying the dust bin",
    23: "Washing the mop",
    25: "Washing the mop",
    26: "Going to wash the mop",
    28: "In a video call",
    29: "Building a map",
    30: "Fun mode",
    32: "Patrolling",
    33: "Attaching the mop",
    34: "Detaching the mop",
    100: "Charge complete",
    101: "Offline",
    103: "Locked",
    202: "Stopping mop drying",
    6301: "Cleaning",
    6302: "Cleaning",
    6303: "Mopping",
    6304: "Room mopping",
    6305: "Cleaning",
    6306: "Room mopping",
    6307: "Zone mopping",
    6308: "Cleaning",
    6309: "Mopping",
    6310: "Returning to the dock",
}

CLEANING_STATES = {1, 5, 11, 17, 18, 6301, 6302, 6303, 6304, 6305, 6306, 6307, 6308, 6309}
PAUSED_STATES = {10}
CHARGING_STATES = {8, 100}
DOCKED_STATES = {8, 22, 23, 25, 100}
RETURNING_STATES = {6, 15, 26}
MAPPING_STATES = {29}

# `in_cleaning` values reported by the robot while it charges at the dock
# between two legs of the same job. 1 = full home, 2 = zone, 3 = segment.
INTERRUPTED_JOB_STATES = {1, 2, 3}

_ERROR_TEXTS: dict[int, str] = {
    0: "Hata yok",
    1: "LiDAR kilitli veya engelli",
    2: "Çarpışma sensörü takılı",
    3: "Tekerlek sıkışmış",
    4: "Fırça sıkışmış",
    5: "Ana fırça sıkışmış",
    6: "Yan fırça sıkışmış",
    7: "Tekerlek sıkışmış",
    8: "Sensör engelli",
    9: "Toz haznesi takılı değil",
    10: "Su haznesi takılı değil",
    11: "Filtre kirli veya takılı değil",
    12: "Kenar fırçası sorunu",
    16: "Konum bulunamadı",
    17: "Harita sorunu",
    18: "Harita yüklenemedi",
    21: "Ana fırça sorunu",
    22: "Yan fırça sorunu",
    23: "Tekerlek sorunu",
    24: "Tekerlek sorunu",
    26: "Fırça sorunu",
    27: "Filtre sorunu",
    28: "Toz haznesi sorunu",
    29: "Su haznesi sorunu",
    30: "Pil sorunu",
    31: "İstasyon bağlantı sorunu",
    32: "Paspas sorunu",
    33: "Paspas sorunu",
    34: "Paspas sorunu",
}

_ERROR_TEXTS_EN: dict[int, str] = {
    0: "No error",
    1: "LiDAR blocked",
    2: "Collision sensor stuck",
    3: "Wheel jammed",
    4: "Brush jammed",
    5: "Main brush jammed",
    6: "Side brush jammed",
    7: "Wheel jammed",
    8: "Sensor blocked",
    9: "Dust bin not installed",
    10: "Water tank not installed",
    11: "Filter dirty or missing",
    12: "Side brush problem",
    16: "Position not found",
    17: "Map problem",
    18: "Map could not be loaded",
    21: "Main brush problem",
    22: "Side brush problem",
    23: "Wheel problem",
    24: "Wheel problem",
    26: "Brush problem",
    27: "Filter problem",
    28: "Dust bin problem",
    29: "Water tank problem",
    30: "Battery problem",
    31: "Dock connection problem",
    32: "Mop problem",
    33: "Mop problem",
    34: "Mop problem",
}


def state_name(code: int | None) -> str:
    if code is None:
        return "unknown"
    return STATE_NAMES.get(code, f"unknown_{code}")


def state_text(code: int | None, language: str | None = None) -> str:
    lang = language or get_language()
    texts = STATE_TEXTS if lang == "tr" else STATE_TEXTS_EN
    if code is None:
        return "Durum bilinmiyor" if lang == "tr" else "Status unknown"
    unknown = "Robottan bilinmeyen bir durum bildirildi" if lang == "tr" else "The robot reported an unknown status"
    return texts.get(code, unknown)


def error_text(code: int | None, language: str | None = None) -> str | None:
    if code is None or code == 0:
        return None
    lang = language or get_language()
    texts = _ERROR_TEXTS if lang == "tr" else _ERROR_TEXTS_EN
    fallback = f"Robot bir hata bildirdi (kod {code})" if lang == "tr" else f"The robot reported an error (code {code})"
    return texts.get(code, fallback)


def is_cleaning(code: int | None) -> bool:
    return code in CLEANING_STATES


def is_paused(code: int | None) -> bool:
    return code in PAUSED_STATES


def is_charging(code: int | None) -> bool:
    return code in CHARGING_STATES


def is_docked(code: int | None) -> bool:
    return code in DOCKED_STATES


def has_interrupted_job(in_cleaning: int | None) -> bool:
    """Return whether the robot is charging in the middle of a saved job.

    The robot reports ``in_cleaning`` as done (0) after a finished job, so this
    separates "continuing after a low-battery pause" from a plain idle robot on
    the dock, where starting would be an unintended new clean.
    """
    return in_cleaning in INTERRUPTED_JOB_STATES


def is_returning(code: int | None) -> bool:
    return code in RETURNING_STATES


def is_mapping(code: int | None) -> bool:
    return code in MAPPING_STATES


def is_offline(code: int | None) -> bool:
    return code == 101


def verification_matches(action: str, code: int | None) -> bool:
    """Return whether ``code`` is consistent with the requested action."""
    if action in {"clean_rooms", "clean_all", "resume"}:
        return is_cleaning(code)
    if action == "pause":
        return is_paused(code)
    if action == "dock":
        return is_docked(code) or is_returning(code)
    if action == "stop":
        return not is_cleaning(code)
    if action == "remap":
        # Fast mapping can report the dedicated mapping state or a cleaning
        # state on different firmware builds.
        return is_mapping(code) or is_cleaning(code)
    return False


_VERIFIED_MESSAGES: dict[str, str] = {
    "clean_rooms": "Temizlik başladı.",
    "clean_all": "Tüm ev temizleniyor.",
    "dock": "Robot istasyona dönüyor.",
    "pause": "Temizlik duraklatıldı.",
    "resume": "Temizliğe devam ediliyor.",
    "stop": "Temizlik durduruldu.",
    "remap": "Yeniden haritalandırma başlatıldı.",
}

_UNVERIFIED_MESSAGES: dict[str, str] = {
    "clean_rooms": "Temizlik komutu gönderildi.",
    "clean_all": "Tüm ev için temizlik komutu gönderildi.",
    "dock": "Robot istasyona yönlendirildi.",
    "pause": "Duraklatma komutu gönderildi.",
    "resume": "Devam komutu gönderildi.",
    "stop": "Durdurma komutu gönderildi.",
    "remap": "Harita yenileme komutu gönderildi.",
}


_VERIFIED_MESSAGES_EN: dict[str, str] = {
    "clean_rooms": "Cleaning started.",
    "clean_all": "Cleaning the whole house.",
    "dock": "Returning to the dock.",
    "pause": "Cleaning paused.",
    "resume": "Resuming cleaning.",
    "stop": "Cleaning stopped.",
    "remap": "Remapping started.",
}

_UNVERIFIED_MESSAGES_EN: dict[str, str] = {
    "clean_rooms": "Cleaning command sent.",
    "clean_all": "Cleaning command sent for the whole house.",
    "dock": "Sent to the dock.",
    "pause": "Pause command sent.",
    "resume": "Resume command sent.",
    "stop": "Stop command sent.",
    "remap": "Map refresh command sent.",
}


def success_message(action: str, verified: bool, language: str | None = None) -> str:
    """Return a short, non-technical message for a completed action.

    ``verified`` only changes the wording; callers still expose the separate
    ``verified`` flag in the API response. No "reached the robot / verified"
    jargon is shown to the user.
    """
    lang = language or get_language()
    if lang == "tr":
        messages = _VERIFIED_MESSAGES if verified else _UNVERIFIED_MESSAGES
        return messages.get(action, "Komut tamamlandı." if verified else "Komut gönderildi.")
    messages = _VERIFIED_MESSAGES_EN if verified else _UNVERIFIED_MESSAGES_EN
    return messages.get(action, "Command complete." if verified else "Command sent.")
