package com.robesma.app.voice

import com.robesma.app.net.Room

/**
 * Deterministic Turkish intent parser. No LLM, no network, no side effects.
 *
 * Precedence is intentional:
 * remap -> dock -> battery -> exclusion -> full home -> stop -> pause -> resume
 * -> status -> rooms.
 * Anything not recognised becomes [VoiceCommand.Unknown]; the caller must never
 * fall back to an arbitrary action.
 */
object VoiceCommandParser {

    fun parse(transcript: String, rooms: List<Room>): VoiceCommand {
        val text = TextNormalizer.normalize(transcript)
        if (text.isBlank()) return VoiceCommand.Unknown

        if (isRemap(text)) return VoiceCommand.Remap
        if (isDock(text)) return VoiceCommand.Dock
        if (isBattery(text)) return VoiceCommand.SpeakBattery
        // Exclusion must be handled before the generic "tüm odalar" match:
        // otherwise "oturma odası hariç tüm odaları temizle" would start a
        // full-home clean and ignore the room the user explicitly excluded.
        if (hasExclusion(text)) return parseExclusion(text, rooms)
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

    private fun isRemap(text: String): Boolean = REMAP_PHRASES.any { text.contains(it) }

    private fun isBattery(text: String): Boolean = BATTERY_WORDS.any { text.contains(it) } && !isDock(text)

    private fun isCleanAll(text: String): Boolean = CLEAN_ALL_PHRASES.any { text.contains(it) }

    private fun isStop(text: String): Boolean = STOP_WORDS.any { text.contains(it) }

    private fun isPause(text: String): Boolean = PAUSE_WORDS.any { text.contains(it) }

    private fun isResume(text: String): Boolean = RESUME_PHRASES.any { text.contains(it) }

    private fun isStatus(text: String): Boolean = STATUS_PHRASES.any { text.contains(it) }

    private fun hasCleaningVerb(text: String): Boolean = CLEANING_VERBS.any { text.contains(it) }

    private fun hasExclusion(text: String): Boolean =
        TextNormalizer.words(text).any { it in EXCLUSION_MARKERS }

    /**
     * Understands "X hariç tüm odaları temizle" without guessing.
     *
     * The excluded room is matched against the real room list, then the API
     * receives the complement through the existing `clean-rooms` endpoint.
     * If the excluded name is unknown or ambiguous we return
     * [VoiceCommand.UnknownExclusion] instead of falling back to "clean X" or
     * "clean all": both would be wrong and could clean a room the user excluded.
     */
    private fun parseExclusion(text: String, rooms: List<Room>): VoiceCommand {
        val words = TextNormalizer.words(text)
        val markerIndex = words.indexOfFirst { it in EXCLUSION_MARKERS }
        if (markerIndex < 0) return VoiceCommand.Unknown

        // Only whole-home requests make sense with an exclusion. "Salon hariç
        // mutfağı temizle" is intentionally not guessed.
        val allRoomsRequested = words.any { it in ALL_ROOM_WORDS } ||
            ALL_ROOM_PHRASES.any { text.contains(it) }
        if (!allRoomsRequested) return VoiceCommand.UnknownExclusion
        if (rooms.isEmpty()) return VoiceCommand.UnknownRoom

        val candidate = stripNonRoomWords(
            words.take(markerIndex).joinToString(" ") + " " +
                words.drop(markerIndex + 1).joinToString(" "),
        )
        if (candidate.isBlank()) return VoiceCommand.UnknownExclusion

        val match = RoomMatcher.match(candidate, rooms)
        if (match.isAmbiguous || match.isUnknown) return VoiceCommand.UnknownExclusion

        val excludedIds = match.rooms.mapTo(mutableSetOf()) { it.segmentId }
        val remaining = rooms.filterNot { it.segmentId in excludedIds }
        if (remaining.isEmpty()) return VoiceCommand.NoRoomsToClean

        return VoiceCommand.CleanAllExcept(rooms = remaining, excluded = match.rooms)
    }

    private fun stripNonRoomWords(text: String): String {
        var result = " ${TextNormalizer.normalize(text)} "
        for (phrase in NON_ROOM_PHRASES) {
            result = result.replace(Regex("\\b${Regex.escape(phrase)}\\b"), " ")
        }
        return TextNormalizer.normalize(result)
    }

    private val EXCLUSION_MARKERS = setOf(
        "haric",
        "harici",
        "haricinde",
        "haricindeki",
        "disinda",
        "disindaki",
    )

    /** Words that turn the request into "all rooms", not a single room. */
    private val ALL_ROOM_WORDS = setOf(
        "tum",
        "butun",
        "hepsi",
        "hepsini",
        "hepsinden",
        "tumu",
        "tumunu",
        "kalan",
        "kalanlar",
        "kalanlari",
        "diger",
        "digerleri",
        "digerlerini",
        "odalari",
        "odalar",
        "odalarin",
        "evi",
        "daireyi",
    )

    private val ALL_ROOM_PHRASES = listOf(
        "her yeri",
        "her yer",
        "her yerde",
    )

    /** Filler, quantifiers and verbs removed before room matching. */
    private val NON_ROOM_PHRASES = listOf(
        "tum odalari", "tum odalarin", "tum odalar",
        "butun odalari", "butun odalarin", "butun odalar",
        "tum evi", "tum evin", "tum ev",
        "butun evi", "butun evin", "butun ev",
        "tum daireyi", "tum daire", "butun daireyi", "butun daire",
        "her yeri", "her yer", "her yerde",
        "diger odalari", "diger odalar", "digerlerini", "digerleri", "diger",
        "kalan odalari", "kalan odalar", "kalanlari", "kalanlar", "kalan",
        "hepsini", "hepsinden", "hepsi", "tumunu", "tumu",
        "odalari", "odalar", "odalarin",
        "evi", "daireyi",
        "temizle", "temizlesin", "temizleme", "temizligi", "temizlik",
        "supur", "supursun", "supurme",
        "yika", "paspa",
        "lutfen", "simdi", "bana", "hemen", "bir",
    ).sortedByDescending { it.length }

    private val REMAP_PHRASES = listOf(
        "yeniden haritalandir",
        "yeniden haritalama",
        "yeniden harita",
        "haritayi yeniden",
        "haritayi yenile",
        "haritayi guncelle",
        "haritayi sil",
        "haritayi sifirla",
        "haritayi bastan",
        "haritayi tekrar",
        "hizli haritalandir",
        "hizli harita",
        "bastan haritalandir",
        "bastan tara",
        "tekrar haritalandir",
        "yeniden tara",
        "yeniden tarama",
        "harita olustur",
        "harita cikar",
    )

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
