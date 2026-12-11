package com.robesma.app

import android.content.Context
import java.util.Locale

/**
 * The app's two supported languages plus the user's manual override.
 *
 * Default behaviour follows the phone language: English, or Turkish on
 * Turkish phones. The user can also force English or Turkish explicitly in
 * the Setup/Settings screen; that choice is stored locally (plain prefs —
 * a language choice is not a secret) and applied to every activity via
 * [wrap], so UI strings, speech recognition, TTS and the backend
 * `Accept-Language` header always agree.
 */
object AppLanguage {

    const val ENGLISH = "en"
    const val TURKISH = "tr"
    const val DEFAULT = ENGLISH
    const val CHOICE_SYSTEM = "system"

    private const val PREFS_NAME = "robesma_prefs"
    private const val KEY_CHOICE = "language_choice"

    fun normalize(tag: String?): String {
        val language = tag?.substringBefore('-')?.substringBefore('_')?.lowercase(Locale.ROOT)
        return if (language == TURKISH) TURKISH else DEFAULT
    }

    /** Stored manual choice: [CHOICE_SYSTEM], [ENGLISH] or [TURKISH]. */
    fun storedChoice(context: Context): String {
        val stored = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CHOICE, CHOICE_SYSTEM)
        return when (stored) {
            ENGLISH, TURKISH -> stored
            else -> CHOICE_SYSTEM
        }
    }

    fun saveChoice(context: Context, choice: String) {
        val normalized = when (normalize(choice)) {
            TURKISH -> TURKISH
            else -> if (choice == ENGLISH) ENGLISH else CHOICE_SYSTEM
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CHOICE, normalized)
            .apply()
    }

    /**
     * Language actually in effect for [context]: the stored manual choice
     * when one is set, otherwise the (system or wrapped) resources locale.
     */
    fun current(context: Context): String {
        val choice = storedChoice(context)
        if (choice == ENGLISH || choice == TURKISH) return choice
        @Suppress("DEPRECATION")
        return normalize(context.resources.configuration.locale?.toLanguageTag())
    }

    fun isTurkish(language: String): Boolean = normalize(language) == TURKISH

    /** BCP-47 tag for SpeechRecognizer / TextToSpeech. */
    fun speechTag(language: String): String =
        if (isTurkish(language)) "tr-TR" else "en-US"

    /**
     * Wraps [base] with the stored manual language, or returns it unchanged
     * for [CHOICE_SYSTEM]. Call from `attachBaseContext` in every activity.
     */
    fun wrap(base: Context): Context {
        val choice = storedChoice(base)
        if (choice != ENGLISH && choice != TURKISH) return base
        val locale = Locale.forLanguageTag(speechTag(choice))
        val config = android.content.res.Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }
}
