package com.robesma.app.voice

import com.robesma.app.AppLanguage
import java.text.Normalizer
import java.util.Locale

/**
 * Language-aware normalisation for deterministic command parsing.
 *
 * Steps: locale lowercase, Unicode decomposition (removes accents), folding
 * of Turkish letters (Turkish only), apostrophe removal, punctuation to
 * spaces and whitespace collapsing. The result contains only `[a-z0-9 ]`.
 */
object TextNormalizer {

    fun normalize(input: String, language: String = AppLanguage.TURKISH): String {
        val turkish = AppLanguage.isTurkish(language)
        val lowered = input.lowercase(if (turkish) Locale.forLanguageTag("tr") else Locale.ENGLISH)
        val decomposed = Normalizer.normalize(lowered, Normalizer.Form.NFD)
        val builder = StringBuilder(decomposed.length)
        for (char in decomposed) {
            if (char == '\'' || char == '\u2019') continue
            if (char.code in 0x0300..0x036F) continue // combining marks
            val folded = when {
                turkish && char == 'ı' -> 'i'
                turkish && char == 'ş' -> 's'
                turkish && char == 'ğ' -> 'g'
                turkish && char == 'ü' -> 'u'
                turkish && char == 'ö' -> 'o'
                turkish && char == 'ç' -> 'c'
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

    fun words(input: String, language: String = AppLanguage.TURKISH): List<String> =
        normalize(input, language).split(' ').filter { it.isNotBlank() }
}
