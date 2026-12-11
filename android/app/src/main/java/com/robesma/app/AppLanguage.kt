package com.robesma.app

import android.content.Context
import java.util.Locale

/**
 * The app's two supported languages. English is the default; Turkish is used
 * when the phone (or per-app language) is Turkish. Everything language-bound
 * — UI strings, speech recognition, TTS, voice-command vocabulary and the
 * backend `Accept-Language` header — goes through here so they never drift.
 */
object AppLanguage {

    const val ENGLISH = "en"
    const val TURKISH = "tr"
    const val DEFAULT = ENGLISH

    fun normalize(tag: String?): String {
        val language = tag?.substringBefore('-')?.substringBefore('_')?.lowercase(Locale.ROOT)
        return if (language == TURKISH) TURKISH else DEFAULT
    }

    /** Language of the current resources (system or per-app language). */
    @Suppress("DEPRECATION")
    fun current(context: Context): String =
        normalize(context.resources.configuration.locale?.toLanguageTag())

    fun isTurkish(language: String): Boolean = normalize(language) == TURKISH

    /** BCP-47 tag for SpeechRecognizer / TextToSpeech. */
    fun speechTag(language: String): String =
        if (isTurkish(language)) "tr-TR" else "en-US"
}
