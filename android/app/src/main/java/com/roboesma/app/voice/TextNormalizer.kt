package com.roboesma.app.voice

import java.text.Normalizer
import java.util.Locale

/**
 * Turkish-aware normalisation for deterministic command parsing.
 *
 * Steps: Turkish lowercase, Unicode decomposition (removes accents/cedillas),
 * folding of Turkish letters, apostrophe removal, punctuation to spaces and
 * whitespace collapsing. The result contains only `[a-z0-9 ]`.
 */
object TextNormalizer {

    fun normalize(input: String): String {
        val lowered = input.lowercase(Locale.forLanguageTag("tr"))
        val decomposed = Normalizer.normalize(lowered, Normalizer.Form.NFD)
        val builder = StringBuilder(decomposed.length)
        for (char in decomposed) {
            if (char == '\'' || char == '\u2019') continue
            if (char.code in 0x0300..0x036F) continue // combining marks
            val folded = when (char) {
                'ı' -> 'i'
                'ş' -> 's'
                'ğ' -> 'g'
                'ü' -> 'u'
                'ö' -> 'o'
                'ç' -> 'c'
                else -> char
            }
            if (folded.isLetterOrDigit()) {
                builder.append(folded)
            } else {
                builder.append(' ')
            }
        }
        return builder.toString()
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun words(input: String): List<String> =
        normalize(input).split(' ').filter { it.isNotBlank() }
}
