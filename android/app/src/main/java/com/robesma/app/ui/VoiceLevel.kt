package com.robesma.app.ui

/**
 * Maps the RMS dB value reported by [android.speech.RecognitionListener.onRmsChanged]
 * to a 0..1 level. The recogniser normally reports approximately -2..10 dB.
 */
object VoiceLevel {
    fun normalize(rmsDb: Float): Float {
        if (rmsDb.isNaN()) return 0f
        return ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)
    }
}
