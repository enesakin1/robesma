package com.robesma.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceWaveViewTest {

    @Test
    fun `rms below the recogniser range becomes zero`() {
        assertEquals(0f, VoiceWaveView.normalizedAmplitude(-10f), 0.001f)
    }

    @Test
    fun `rms above the recogniser range becomes one`() {
        assertEquals(1f, VoiceWaveView.normalizedAmplitude(20f), 0.001f)
    }

    @Test
    fun `rms midpoint becomes half`() {
        assertEquals(0.5f, VoiceWaveView.normalizedAmplitude(4f), 0.001f)
    }
}
