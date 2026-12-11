package com.robesma.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextNormalizerTest {

    @Test
    fun `folds turkish characters and lowercases`() {
        assertEquals("salonu temizle", TextNormalizer.normalize("SALONU TEMİZLE"))
        assertEquals("mutfagi temizle", TextNormalizer.normalize("Mutfağı Temizle."))
        assertEquals("yatak odasini supur", TextNormalizer.normalize("Yatak Odasını Süpür!"))
    }

    @Test
    fun `removes apostrophes and punctuation`() {
        assertEquals("salonu temizle", TextNormalizer.normalize("Salon'u temizle."))
        assertEquals("sari kirmizi", TextNormalizer.normalize("sarı-kırmızı"))
        assertEquals("a b", TextNormalizer.normalize("  a   b  "))
    }

    @Test
    fun `words splits on whitespace`() {
        assertEquals(listOf("salon", "ve", "mutfak"), TextNormalizer.words("Salon ve Mutfak"))
    }

    @Test
    fun `handles transcription variants`() {
        assertTrue(TextNormalizer.normalize("mutfagı").startsWith("mutfag"))
        assertEquals("cocuk odasi", TextNormalizer.normalize("çocuk odası"))
    }

    @Test
    fun `english mode keeps plain text and folds accents`() {
        assertEquals(
            "clean the kitchen",
            TextNormalizer.normalize("Clean the KITCHEN!", language = "en"),
        )
        assertEquals(
            listOf("living", "room"),
            TextNormalizer.words("Living room", language = "en"),
        )
    }


    @Test
    fun `turkish dotted and dotless I fold correctly`() {
        assertEquals("igdir istanbul", TextNormalizer.normalize("IĞDIR İSTANBUL"))
        assertEquals("kirmizi", TextNormalizer.normalize("KIRMIZI"))
    }

    @Test
    fun `english apostrophes fold to remove the quote`() {
        assertEquals("dont stop", TextNormalizer.normalize("Don't stop!", language = "en"))
    }

}
