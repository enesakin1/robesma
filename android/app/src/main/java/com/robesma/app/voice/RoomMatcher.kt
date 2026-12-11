package com.robesma.app.voice

import com.robesma.app.AppLanguage
import com.robesma.app.net.Room

/**
 * Matches free-form speech to the room names discovered from the robot.
 *
 * Nothing is hardcoded: matching only uses [Room.name], in whatever language
 * the user named the rooms. To stay safe on a wrong transcription the matcher
 * never guesses:
 *  - no match -> [RoomMatchResult.isUnknown]
 *  - one spoken phrase matches several rooms -> ambiguous, ask the user
 *
 * Turkish suffixes and final-consonant softening are handled for Turkish
 * (mutfak/mutfağı, çocuk/çocuğu, salon/salonu); English gets a light plural
 * stemmer (kitchen/kitchens). No language model is involved.
 */
object RoomMatcher {

    private val SEPARATORS_TR = setOf("ve", "ile", "veya", "arti", "hem")
    private val SEPARATORS_EN = setOf("and", "with", "or", "plus", "also")

    data class RoomMatchResult(
        val rooms: List<Room> = emptyList(),
        val ambiguousCandidates: List<Room> = emptyList(),
    ) {
        val isAmbiguous: Boolean get() = ambiguousCandidates.isNotEmpty()
        val isUnknown: Boolean get() = rooms.isEmpty() && ambiguousCandidates.isEmpty()
    }

    fun match(
        input: String,
        rooms: List<Room>,
        language: String = AppLanguage.TURKISH,
    ): RoomMatchResult {
        if (rooms.isEmpty()) return RoomMatchResult()

        val lang = AppLanguage.normalize(language)
        val segments = splitSegments(input, lang)
        val selected = LinkedHashMap<Int, Room>()

        for (segment in segments) {
            if (segment.isEmpty()) continue
            val matches = rooms.filter { room -> matchesSegment(segment, room, lang) }
            val specific = mostSpecific(matches, lang)
            if (specific.size > 1) {
                if (isConfusable(specific, lang)) {
                    return RoomMatchResult(ambiguousCandidates = specific)
                }
                // Distinct rooms listed together (for example "salon, mutfak")
                // are a multi-room request, not an ambiguity.
                specific.forEach { selected[it.segmentId] = it }
                continue
            }
            specific.firstOrNull()?.let { selected[it.segmentId] = it }
        }

        return RoomMatchResult(rooms = selected.values.toList())
    }

    private fun separators(language: String): Set<String> =
        if (AppLanguage.isTurkish(language)) SEPARATORS_TR else SEPARATORS_EN

    private fun splitSegments(input: String, language: String): List<List<String>> {
        val segments = mutableListOf<List<String>>()
        val separators = separators(language)
        for (part in input.split(Regex("[;,:\\n\\r]"))) {
            val words = TextNormalizer.words(part, language)
            var current = mutableListOf<String>()
            for (word in words) {
                if (word in separators) {
                    if (current.isNotEmpty()) segments.add(current)
                    current = mutableListOf()
                } else {
                    current.add(word)
                }
            }
            if (current.isNotEmpty()) segments.add(current)
        }
        return segments
    }

    /**
     * Two rooms are confusable when one name is a prefix of the other or they
     * share a normalised word (for example two rooms both named "Salon").
     */
    private fun isConfusable(rooms: List<Room>, language: String): Boolean {
        for (first in rooms.indices) {
            for (second in first + 1 until rooms.size) {
                val a = rooms[first]
                val b = rooms[second]
                val aTokens = tokensOf(a, language)
                val bTokens = tokensOf(b, language)
                if (aTokens.any { it in bTokens } || bTokens.any { it in aTokens }) return true
                val aName = TextNormalizer.normalize(a.name, language)
                val bName = TextNormalizer.normalize(b.name, language)
                if (aName.startsWith(bName) || bName.startsWith(aName)) return true
            }
        }
        return false
    }

    private fun mostSpecific(matches: List<Room>, language: String): List<Room> {
        if (matches.size <= 1) return matches
        val tokens = matches.associateWith { tokensOf(it, language) }
        return matches.filter { room ->
            val own = tokens.getValue(room)
            matches.none { other ->
                other.segmentId != room.segmentId &&
                    tokens.getValue(other).let { otherTokens ->
                        otherTokens.size > own.size && otherTokens.containsAll(own)
                    }
            }
        }
    }

    private fun matchesSegment(segment: List<String>, room: Room, language: String): Boolean {
        val tokens = tokensOf(room, language)
        if (tokens.isEmpty()) return false
        return tokens.all { token -> segment.any { word -> wordMatches(token, word, language) } }
    }

    private fun tokensOf(room: Room, language: String): List<String> =
        TextNormalizer.normalize(room.name, language).split(' ').filter { it.isNotBlank() }

    private fun wordMatches(token: String, word: String, language: String): Boolean {
        if (token == word) return true
        if (word.startsWith(token)) return true
        if (word.length >= 4 && token.startsWith(word)) return true

        val tokenStem = stem(token, language)
        val wordStem = stem(word, language)
        if (tokenStem.length < 3 || wordStem.length < 3) return false
        return tokenStem == wordStem ||
            wordStem.startsWith(tokenStem) ||
            tokenStem.startsWith(wordStem)
    }

    private fun stem(word: String, language: String): String =
        if (AppLanguage.isTurkish(language)) stemTurkish(word) else stemEnglish(word)

    /** Light English stemmer: trailing plural -s/-es ("kitchens" -> "kitchen"). */
    private fun stemEnglish(word: String): String {
        var result = word
        if (result.length > 4 && result.endsWith("ies")) {
            result = result.dropLast(3) + "y"
        } else if (result.length > 3 && result.endsWith("ses")) {
            result = result.dropLast(2)
        } else if (result.length > 3 && result.endsWith("s") && !result.endsWith("ss")) {
            result = result.dropLast(1)
        }
        return result
    }

    /**
     * Very small Turkish suffix stripper plus final-consonant unvoicing.
     * It is deliberately conservative: used only as a fallback after prefix
     * checks, so normal room names do not depend on it.
     */
    private fun stemTurkish(word: String): String {
        var result = word
        val suffixes = listOf(
            "larindan", "lerinden", "larini", "lerini", "larin", "lerin",
            "lari", "leri", "lar", "ler",
            "ndan", "nden", "dan", "den", "tan", "ten",
            "nin", "nun", "in", "un",
            "ya", "ye", "yi", "yu", "da", "de", "ta", "te",
            "la", "le", "ca", "ce", "u", "i", "e", "a",
        ).sortedByDescending { it.length }

        for (suffix in suffixes) {
            if (result.length > suffix.length + 2 && result.endsWith(suffix)) {
                result = result.dropLast(suffix.length)
                break
            }
        }
        return unvoice(result)
    }

    private fun unvoice(word: String): String {
        if (word.isEmpty()) return word
        val head = word.dropLast(1)
        return when (word.last()) {
            'g' -> head + "k"
            'b' -> head + "p"
            'd' -> head + "t"
            else -> word
        }
    }
}
