package com.robesma.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceWaveViewTest {

    @Test
    fun `idle level still ripples`() {
        val low = VoiceWaveView.barFraction(level = 0f, wave = 0f, envelope = 1f)
        val high = VoiceWaveView.barFraction(level = 0f, wave = 1f, envelope = 1f)
        assertTrue(high > low)
        assertTrue(low > 0f)
    }

    @Test
    fun `louder input grows the bars`() {
        val quiet = VoiceWaveView.barFraction(level = 0.1f, wave = 0.5f, envelope = 1f)
        val loud = VoiceWaveView.barFraction(level = 0.9f, wave = 0.5f, envelope = 1f)
        assertTrue(loud > quiet)
    }

    @Test
    fun `envelope shrinks edge bars`() {
        val center = VoiceWaveView.barFraction(level = 0.5f, wave = 0.5f, envelope = 1f)
        val edge = VoiceWaveView.barFraction(level = 0.5f, wave = 0.5f, envelope = 0.55f)
        assertTrue(center > edge)
    }

    @Test
    fun `fraction is clamped to zero one`() {
        assertEquals(
            1f,
            VoiceWaveView.barFraction(level = 2f, wave = 2f, envelope = 2f),
            0.001f,
        )
        assertEquals(
            0f,
            VoiceWaveView.barFraction(level = -1f, wave = 0.5f, envelope = 0f),
            0.001f,
        )
    }
}
