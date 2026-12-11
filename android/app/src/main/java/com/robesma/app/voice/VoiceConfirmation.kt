package com.robesma.app.voice

import com.robesma.app.AppLanguage

/**
 * Parses the short spoken answer to a confirmation question.
 *
 * Only explicit yes/no answers are accepted. Anything else returns `null` so
 * the caller can ask again or cancel safely; a misunderstood transcript must
 * never start a cleaning or remapping command.
 */
object VoiceConfirmation {

    enum class Answer { CONFIRM, CANCEL }

    fun parse(
        transcript: String,
        language: String = AppLanguage.TURKISH,
    ): Answer? {
        val lang = AppLanguage.normalize(language)
        val text = TextNormalizer.normalize(transcript, lang)
        if (text.isBlank()) return null

        val vocab = if (AppLanguage.isTurkish(lang)) TR else EN
        val words = text.split(' ').filter { it.isNotBlank() }.toSet()
        val confirm = vocab.confirmWords.any { it in words } ||
            vocab.confirmPhrases.any { text.contains(it) }
        val cancel = vocab.cancelWords.any { it in words } ||
            vocab.cancelPhrases.any { text.contains(it) }

        // Cancellation wins when both are heard ("evet, hayır" / "yes, no"):
        // doing nothing is always safer than starting a cleaning/remapping command.
        return when {
            cancel -> Answer.CANCEL
            confirm -> Answer.CONFIRM
            else -> null
        }
    }

    private data class Vocab(
        val confirmWords: Set<String>,
        val confirmPhrases: List<String>,
        val cancelWords: Set<String>,
        val cancelPhrases: List<String>,
    )

    private val TR = Vocab(
        confirmWords = setOf(
            "evet", "tamam", "tamamdir", "onay", "onayla", "onayliyorum",
            "basla", "baslat", "olur", "kabul", "okey", "ok",
        ),
        // Only explicit assent belongs here. Action phrases such as "haritayı
        // yenile" must not confirm an unrelated pending cleaning request.
        confirmPhrases = listOf("onay veriyorum"),
        cancelWords = setOf(
            "hayir", "iptal", "vazgec", "vazgectim", "yapma", "baslama",
            "olmaz", "istemiyorum", "etmiyorum", "vermiyorum", "onaylamiyorum",
            "degil", "yok", "dur", "bekle",
        ),
        cancelPhrases = listOf("iptal et", "vazgec", "temizleme", "baslatma"),
    )

    private val EN = Vocab(
        confirmWords = setOf(
            "yes", "okay", "ok", "sure", "confirm", "confirmed",
            "go", "start", "begin", "do",
        ),
        confirmPhrases = listOf("go ahead", "do it", "please do"),
        cancelWords = setOf(
            "no", "cancel", "dont", "not", "never", "stop", "wait",
        ),
        cancelPhrases = listOf("never mind", "do not", "dont do it"),
    )
}
