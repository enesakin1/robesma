package com.robesma.app.voice

import com.robesma.app.AppLanguage
import com.robesma.app.net.Room

/**
 * Deterministic intent parser. No LLM, no network, no side effects.
 *
 * Precedence is intentional:
 * remap -> dock -> battery -> exclusion -> full home -> stop -> pause -> resume
 * -> status -> rooms.
 * Anything not recognised becomes [VoiceCommand.Unknown]; the caller must never
 * fall back to an arbitrary action.
 *
 * Two vocabularies exist (Turkish default for existing callers/tests, English).
 * Room names are never translated: a user who named rooms in English says the
 * English names, and the matcher compares them as-is.
 */
object VoiceCommandParser {

    fun parse(
        transcript: String,
        rooms: List<Room>,
        language: String = AppLanguage.TURKISH,
    ): VoiceCommand {
        val lang = AppLanguage.normalize(language)
        val vocab = if (AppLanguage.isTurkish(lang)) TR else EN
        val text = TextNormalizer.normalize(transcript, lang)
        if (text.isBlank()) return VoiceCommand.Unknown

        // A negated command must never execute ("don't clean the kitchen",
        // "mutfağı temizleme"): substring matching would otherwise happily
        // find the room/verb inside the negation. Unknown is the safe answer.
        if (vocab.negations.any { text.contains(it) }) return VoiceCommand.Unknown

        if (vocab.remap.any { text.contains(it) }) return VoiceCommand.Remap
        if (vocab.dock.any { text.contains(it) }) return VoiceCommand.Dock
        if (vocab.battery.any { text.contains(it) }) return VoiceCommand.SpeakBattery
        // Exclusion must be handled before the generic "all rooms" match:
        // otherwise "clean all rooms except the kitchen" would start a
        // full-home clean and ignore the room the user explicitly excluded.
        if (hasExclusion(text, vocab)) return parseExclusion(text, rooms, vocab, lang)
        if (vocab.cleanAll.any { text.contains(it) }) return VoiceCommand.CleanAll
        if (vocab.stop.any { text.contains(it) }) return VoiceCommand.Stop
        if (vocab.pause.any { text.contains(it) }) return VoiceCommand.Pause
        if (vocab.resume.any { text.contains(it) }) return VoiceCommand.Resume
        if (vocab.status.any { text.contains(it) }) return VoiceCommand.SpeakStatus

        val match = RoomMatcher.match(transcript, rooms, lang)
        if (match.isAmbiguous) return VoiceCommand.AmbiguousRooms(match.ambiguousCandidates)
        if (match.rooms.isNotEmpty()) return VoiceCommand.CleanRooms(match.rooms)
        return if (vocab.cleaningVerbs.any { text.contains(it) }) {
            VoiceCommand.UnknownRoom
        } else {
            VoiceCommand.Unknown
        }
    }

    private fun exclusionAt(words: List<String>, vocab: Vocab): Pair<Int, Int>? {
        for ((index, word) in words.withIndex()) {
            if (word in vocab.exclusionWords) return index to 1
            for (phrase in vocab.exclusionPhrases) {
                val phraseWords = phrase.split(' ')
                if (phraseWords.firstOrNull() == word &&
                    words.drop(index).take(phraseWords.size) == phraseWords
                ) {
                    return index to phraseWords.size
                }
            }
        }
        return null
    }

    private fun hasExclusion(text: String, vocab: Vocab): Boolean =
        exclusionAt(TextNormalizer.words(text, vocab.language), vocab) != null

    /**
     * Understands "X except all rooms clean" style requests without guessing
     * ("clean all rooms except the kitchen").
     *
     * The excluded room is matched against the real room list, then the API
     * receives the complement through the existing `clean-rooms` endpoint.
     * If the excluded name is unknown or ambiguous we return
     * [VoiceCommand.UnknownExclusion] instead of falling back to "clean X" or
     * "clean all": both would be wrong and could clean a room the user excluded.
     */
    private fun parseExclusion(
        text: String,
        rooms: List<Room>,
        vocab: Vocab,
        language: String,
    ): VoiceCommand {
        val words = TextNormalizer.words(text, language)
        val (markerIndex, markerLength) = exclusionAt(words, vocab)
            ?: return VoiceCommand.Unknown

        // Only whole-home requests make sense with an exclusion. Naming one
        // room to include together with an exclusion is intentionally not guessed.
        val allRoomsRequested = words.any { it in vocab.allRoomWords } ||
            vocab.allRoomPhrases.any { text.contains(it) }
        if (!allRoomsRequested) return VoiceCommand.UnknownExclusion
        if (rooms.isEmpty()) return VoiceCommand.UnknownRoom

        val candidate = stripNonRoomWords(
            (words.take(markerIndex) + words.drop(markerIndex + markerLength))
                .joinToString(" "),
            vocab,
            language,
        )
        if (candidate.isBlank()) return VoiceCommand.UnknownExclusion

        val match = RoomMatcher.match(candidate, rooms, language)
        if (match.isAmbiguous || match.isUnknown) return VoiceCommand.UnknownExclusion

        val excludedIds = match.rooms.mapTo(mutableSetOf()) { it.segmentId }
        val remaining = rooms.filterNot { it.segmentId in excludedIds }
        if (remaining.isEmpty()) return VoiceCommand.NoRoomsToClean

        return VoiceCommand.CleanAllExcept(rooms = remaining, excluded = match.rooms)
    }

    private fun stripNonRoomWords(text: String, vocab: Vocab, language: String): String {
        var result = " ${TextNormalizer.normalize(text, language)} "
        for (phrase in vocab.nonRoomPhrases) {
            result = result.replace(Regex("\\b${Regex.escape(phrase)}\\b"), " ")
        }
        return TextNormalizer.normalize(result, language)
    }

    private data class Vocab(
        val language: String,
        val negations: List<String>,
        val exclusionWords: Set<String>,
        val exclusionPhrases: List<String>,
        val allRoomWords: Set<String>,
        val allRoomPhrases: List<String>,
        val nonRoomPhrases: List<String>,
        val remap: List<String>,
        val dock: List<String>,
        val battery: List<String>,
        val cleanAll: List<String>,
        val stop: List<String>,
        val pause: List<String>,
        val resume: List<String>,
        val status: List<String>,
        val cleaningVerbs: List<String>,
    )

    private val TR = Vocab(
        language = AppLanguage.TURKISH,
        negations = listOf(
            "temizleme", "supurme", "baslatma", "yapma", "gitme", "donme",
        ),
        exclusionWords = setOf("haric", "harici", "haricinde", "haricindeki", "disinda", "disindaki"),
        exclusionPhrases = emptyList(),
        allRoomWords = setOf(
            "tum", "butun", "hepsi", "hepsini", "hepsinden", "tumu", "tumunu",
            "kalan", "kalanlar", "kalanlari", "diger", "digerleri", "digerlerini",
            "odalari", "odalar", "odalarin", "evi", "daireyi",
        ),
        allRoomPhrases = listOf("her yeri", "her yer", "her yerde"),
        nonRoomPhrases = listOf(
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
        ).sortedByDescending { it.length },
        remap = listOf(
            "yeniden haritalandir", "yeniden haritalama", "yeniden harita",
            "haritayi yeniden", "haritayi yenile", "haritayi guncelle",
            "haritayi sil", "haritayi sifirla", "haritayi bastan", "haritayi tekrar",
            "hizli haritalandir", "hizli harita", "bastan haritalandir",
            "bastan tara", "tekrar haritalandir", "yeniden tara", "yeniden tarama",
            "harita olustur", "harita cikar",
        ),
        dock = listOf(
            "istasyon", "sarja git", "sarja gonder", "sarja don", "sarj olmaya",
            "sarj et", "geri don", "dona don", "yuvasina", "yuvalan", "sarjina don",
            "eve don", "eve geri don", "yuvaya don", "docka git", "doka don",
        ),
        battery = listOf("sarj", "pil", "batarya", "enerji"),
        cleanAll = listOf(
            "butun ev", "tum ev", "evi temizle", "evi supur", "her yeri", "bastan sona",
            "tum odalar", "butun odalar", "ev temizligi", "butun daire", "tum daire",
            "temizligi baslat", "supurmeye basla", "her tarafi temizle",
        ),
        stop = listOf("durdur", "iptal", "bitir", "son ver", "kes"),
        pause = listOf("duraklat", "beklet", "bekle", "mola", "ara ver"),
        resume = listOf("devam", "kaldigin yerden", "kaldigi yerden", "sur dur"),
        status = listOf(
            "durum", "ne yapiyor", "nerede", "nasil gidiyor", "hazir mi",
            "ne alemde", "bilgi ver", "anlat",
        ),
        cleaningVerbs = listOf("temizle", "supur", "temizlik", "yika", "paspa"),
    )

    private val EN = Vocab(
        language = AppLanguage.DEFAULT,
        negations = listOf(
            "dont clean", "do not clean", "never clean",
            "dont vacuum", "do not vacuum", "never vacuum",
            "dont start", "do not start", "never start",
            "dont stop", "do not stop", "never stop", "dont halt", "never halt",
            "dont dock", "do not dock", "never dock",
            "dont remap", "do not remap", "never remap",
            "dont pause", "do not pause", "never pause",
            "never mind",
        ),
        exclusionWords = setOf("except", "excluding"),
        exclusionPhrases = listOf("except for", "other than", "apart from", "but not"),
        allRoomWords = setOf(
            "all", "every", "whole", "entire", "remaining", "rest", "other", "others",
            "rooms", "room", "house", "home", "apartment", "everything", "everywhere", "else",
        ),
        allRoomPhrases = listOf("all rooms", "every room", "whole house", "entire house", "all of them"),
        nonRoomPhrases = listOf(
            "all the rooms", "all rooms", "every room", "the other rooms", "other rooms",
            "the remaining rooms", "remaining rooms", "the rest",
            "the whole house", "whole house", "the entire house", "entire house",
            "all of them", "everything", "everywhere",
            "the house", "house", "home", "apartment",
            "clean", "vacuum", "sweep", "mop",
            "please", "now", "for me", "right now", "the robot", "robot",
        ).sortedByDescending { it.length },
        remap = listOf(
            "remap", "delete the map", "erase the map", "reset the map",
            "rebuild the map", "new map", "map again", "scan again",
            "build a map", "create a map", "start mapping", "quick mapping",
            "redo the map", "recreate the map", "delete map", "erase map", "new mapping",
        ),
        dock = listOf(
            "go to the dock", "return to the dock", "back to the dock",
            "go to dock", "return to dock", "to the dock", "dock",
            "to the base", "back to base", "base station",
            "charging station", "go to the charger", "return to charger",
            "go charge", "go home", "return home", "head home",
        ),
        battery = listOf("battery", "charge level", "battery level", "how much charge"),
        cleanAll = listOf(
            "clean the whole house", "clean the entire house", "clean whole house",
            "clean everything", "clean all rooms", "clean all the rooms",
            "clean the house", "clean everywhere", "whole house", "entire house",
            "all rooms", "every room", "full clean", "full house",
        ),
        stop = listOf("stop", "cancel", "abort", "stop cleaning", "end cleaning", "halt"),
        pause = listOf("pause", "take a break", "hold on"),
        resume = listOf("resume", "continue", "carry on", "keep going", "keep cleaning", "start again"),
        status = listOf(
            "status", "what is it doing", "what are you doing", "where is it",
            "how is it going", "is it ready", "tell me", "where are you", "are you done", "is it cleaning",
        ),
        cleaningVerbs = listOf("clean", "vacuum", "sweep", "mop"),
    )
}
