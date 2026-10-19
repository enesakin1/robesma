package com.roboesma.app.voice

import com.roboesma.app.net.Room

/**
 * Deterministic Turkish intent parser. No LLM, no network, no side effects.
 *
 * Precedence is intentional:
 * dock -> battery -> full home -> stop -> pause -> resume -> status -> rooms.
 * Anything not recognised becomes [VoiceCommand.Unknown]; the caller must never
 * fall back to an arbitrary action.
 */
object VoiceCommandParser {

    fun parse(transcript: String, rooms: List<Room>): VoiceCommand {
        val text = TextNormalizer.normalize(transcript)
        if (text.isBlank()) return VoiceCommand.Unknown

        if (isDock(text)) return VoiceCommand.Dock
        if (isBattery(text)) return VoiceCommand.SpeakBattery
        if (isCleanAll(text)) return VoiceCommand.CleanAll
        if (isStop(text)) return VoiceCommand.Stop
        if (isPause(text)) return VoiceCommand.Pause
        if (isResume(text)) return VoiceCommand.Resume
        if (isStatus(text)) return VoiceCommand.SpeakStatus

        val match = RoomMatcher.match(transcript, rooms)
        if (match.isAmbiguous) return VoiceCommand.AmbiguousRooms(match.ambiguousCandidates)
        if (match.rooms.isNotEmpty()) return VoiceCommand.CleanRooms(match.rooms)
        return if (hasCleaningVerb(text)) VoiceCommand.UnknownRoom else VoiceCommand.Unknown
    }

    private fun isDock(text: String): Boolean = DOCK_PHRASES.any { text.contains(it) }

    private fun isBattery(text: String): Boolean = BATTERY_WORDS.any { text.contains(it) } && !isDock(text)

    private fun isCleanAll(text: String): Boolean = CLEAN_ALL_PHRASES.any { text.contains(it) }

    private fun isStop(text: String): Boolean = STOP_WORDS.any { text.contains(it) }

    private fun isPause(text: String): Boolean = PAUSE_WORDS.any { text.contains(it) }

    private fun isResume(text: String): Boolean = RESUME_PHRASES.any { text.contains(it) }

    private fun isStatus(text: String): Boolean = STATUS_PHRASES.any { text.contains(it) }

    private fun hasCleaningVerb(text: String): Boolean = CLEANING_VERBS.any { text.contains(it) }

    private val DOCK_PHRASES = listOf(
        "istasyon",
        "sarja git",
        "sarja gonder",
        "sarja don",
        "sarj olmaya",
        "sarj et",
        "geri don",
        "dona don",
        "yuvasina",
        "yuvalan",
        "sarjina don",
    )

    private val BATTERY_WORDS = listOf("sarj", "pil", "batarya", "enerji")

    private val CLEAN_ALL_PHRASES = listOf(
        "butun ev",
        "tum ev",
        "evi temizle",
        "evi supur",
        "her yeri",
        "bastan sona",
        "tum odalar",
        "butun odalar",
        "ev temizligi",
        "butun daire",
        "tum daire",
    )

    private val STOP_WORDS = listOf("durdur", "iptal", "bitir", "son ver", "kes")

    private val PAUSE_WORDS = listOf("duraklat", "beklet", "bekle", "mola", "ara ver")

    private val RESUME_PHRASES = listOf("devam", "kaldigi yerden", "sur dur")

    private val STATUS_PHRASES = listOf(
        "durum",
        "ne yapiyor",
        "nerede",
        "nasil gidiyor",
        "hazir mi",
        "ne alemde",
        "bilgi ver",
        "anlat",
    )

    private val CLEANING_VERBS = listOf(
        "temizle",
        "supur",
        "temizlik",
        "yika",
        "paspa",
    )
}
