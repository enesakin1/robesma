package com.roboesma.app.voice

import com.roboesma.app.net.Room

/**
 * Matches free-form Turkish speech to the room names discovered from the robot.
 *
 * Nothing is hardcoded: matching only uses [Room.name]. To stay safe on a wrong
 * transcription the matcher never guesses:
 *  - no match -> [RoomMatchResult.isUnknown]
 *  - one spoken phrase matches several rooms -> ambiguous, ask the user
 *
 * Turkish suffixes and final-consonant softening are handled (mutfak/mutfağı,
 * çocuk/çocuğu, salon/salonu) without a language model.
 */
object RoomMatcher {

    private val separators = setOf("ve", "ile", "veya", "arti", "hem")

    data class RoomMatchResult(
        val rooms: List<Room> = emptyList(),
        val ambiguousCandidates: List<Room> = emptyList(),
    ) {
        val isAmbiguous: Boolean get() = ambiguousCandidates.isNotEmpty()
        val isUnknown: Boolean get() = rooms.isEmpty() && ambiguousCandidates.isEmpty()
    }

    fun match(input: String, rooms: List<Room>): RoomMatchResult {
        if (rooms.isEmpty()) return RoomMatchResult()

        val segments = splitSegments(input)
        val selected = LinkedHashMap<Int, Room>()

        for (segment in segments) {
            if (segment.isEmpty()) continue
            val matches = rooms.filter { room -> matchesSegment(segment, room) }
            val specific = mostSpecific(matches)
            if (specific.size > 1) {
                if (isConfusable(specific)) {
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

    private fun splitSegments(input: String): List<List<String>> {
        val segments = mutableListOf<List<String>>()
        for (part in input.split(Regex("[;,:\\n\\r]"))) {
            val words = TextNormalizer.words(part)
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
    private fun isConfusable(rooms: List<Room>): Boolean {
        for (first in rooms.indices) {
            for (second in first + 1 until rooms.size) {
                val a = rooms[first]
                val b = rooms[second]
                val aTokens = tokensOf(a)
                val bTokens = tokensOf(b)
                if (aTokens.any { it in bTokens } || bTokens.any { it in aTokens }) return true
                val aName = TextNormalizer.normalize(a.name)
                val bName = TextNormalizer.normalize(b.name)
                if (aName.startsWith(bName) || bName.startsWith(aName)) return true
            }
        }
        return false
    }

    private fun mostSpecific(matches: List<Room>): List<Room> {
        if (matches.size <= 1) return matches
        val tokens = matches.associateWith { tokensOf(it) }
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

    private fun matchesSegment(segment: List<String>, room: Room): Boolean {
        val tokens = tokensOf(room)
        if (tokens.isEmpty()) return false
        return tokens.all { token -> segment.any { word -> wordMatches(token, word) } }
    }

    private fun tokensOf(room: Room): List<String> =
        TextNormalizer.normalize(room.name).split(' ').filter { it.isNotBlank() }

    private fun wordMatches(token: String, word: String): Boolean {
        if (token == word) return true
        if (word.startsWith(token)) return true
        if (word.length >= 4 && token.startsWith(word)) return true

        val tokenStem = stem(token)
        val wordStem = stem(word)
        if (tokenStem.length < 3 || wordStem.length < 3) return false
        return tokenStem == wordStem ||
            wordStem.startsWith(tokenStem) ||
            tokenStem.startsWith(wordStem)
    }

    /**
     * Very small suffix stripper plus Turkish final-consonant unvoicing.
     * It is deliberately conservative: used only as a fallback after prefix
     * checks, so normal room names do not depend on it.
     */
    private fun stem(word: String): String {
        var result = word
        val suffixes = listOf(
            "larindan", "lerinden", "larini", "lerini", "larin", "lerin",
            "lari", "leri", "lar", "ler",
            "ndan", "nden", "dan", "den", "tan", "ten",
            "nin", "nun", "in", "un", "in",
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
