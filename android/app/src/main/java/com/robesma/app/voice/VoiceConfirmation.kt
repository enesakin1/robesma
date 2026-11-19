package com.robesma.app.voice

/**
 * Parses the short spoken answer to a confirmation question.
 *
 * Only explicit yes/no answers are accepted. Anything else returns `null` so
 * the caller can ask again or cancel safely; a misunderstood transcript must
 * never start a cleaning or remapping command.
 */
object VoiceConfirmation {

    enum class Answer { CONFIRM, CANCEL }

    fun parse(transcript: String): Answer? {
        val text = TextNormalizer.normalize(transcript)
        if (text.isBlank()) return null

        val words = text.split(' ').filter { it.isNotBlank() }.toSet()
        val confirm = CONFIRM_WORDS.any { it in words } ||
            CONFIRM_PHRASES.any { text.contains(it) }
        val cancel = CANCEL_WORDS.any { it in words } ||
            CANCEL_PHRASES.any { text.contains(it) }

        // Cancellation wins when both are heard ("evet, hayır"): doing nothing
        // is always safer than starting a cleaning/remapping command.
        return when {
            cancel -> Answer.CANCEL
            confirm -> Answer.CONFIRM
            else -> null
        }
    }

    private val CONFIRM_WORDS = setOf(
        "evet",
        "tamam",
        "tamamdir",
        "onay",
        "onayla",
        "onayliyorum",
        "basla",
        "baslat",
        "olur",
        "kabul",
        "okey",
        "ok",
    )

    // Only explicit assent belongs here. Action phrases such as "haritayı
    // yenile" must not confirm an unrelated pending cleaning request.
    private val CONFIRM_PHRASES = listOf(
        "onay veriyorum",
    )

    private val CANCEL_WORDS = setOf(
        "hayir",
        "iptal",
        "vazgec",
        "vazgectim",
        "yapma",
        "baslama",
        "olmaz",
        "istemiyorum",
        "etmiyorum",
        "vermiyorum",
        "onaylamiyorum",
        "degil",
        "yok",
        "dur",
        "bekle",
    )

    private val CANCEL_PHRASES = listOf(
        "iptal et",
        "vazgec",
        "temizleme",
        "baslatma",
    )
}
