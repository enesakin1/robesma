package com.robesma.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceLevelTest {

    @Test
    fun `rms below the recogniser range becomes zero`() {
        assertEquals(0f, VoiceLevel.normalize(-10f), 0.001f)
    }

    @Test
    fun `rms above the recogniser range becomes one`() {
        assertEquals(1f, VoiceLevel.normalize(20f), 0.001f)
    }

    @Test
    fun `rms midpoint becomes half`() {
        assertEquals(0.5f, VoiceLevel.normalize(4f), 0.001f)
    }

    @Test
    fun `nan and infinite rms is clamped`() {
        assertEquals(0f, VoiceLevel.normalize(Float.NaN), 0.001f)
        assertEquals(1f, VoiceLevel.normalize(Float.POSITIVE_INFINITY), 0.001f)
        assertEquals(0f, VoiceLevel.normalize(Float.NEGATIVE_INFINITY), 0.001f)
    }

}
