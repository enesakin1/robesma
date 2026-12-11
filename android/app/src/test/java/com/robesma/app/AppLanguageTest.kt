package com.robesma.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLanguageTest {

    @Test
    fun `normalize maps turkish tags and defaults everything else to english`() {
        assertEquals("tr", AppLanguage.normalize("tr"))
        assertEquals("tr", AppLanguage.normalize("tr-TR"))
        assertEquals("tr", AppLanguage.normalize("TR_tr"))
        assertEquals("en", AppLanguage.normalize("en-US"))
        assertEquals("en", AppLanguage.normalize("de-DE"))
        assertEquals("en", AppLanguage.normalize(null))
        assertEquals("en", AppLanguage.normalize(""))
    }

    @Test
    fun `speech tags follow the language`() {
        assertEquals("tr-TR", AppLanguage.speechTag("tr"))
        assertEquals("en-US", AppLanguage.speechTag("en"))
        assertEquals("en-US", AppLanguage.speechTag(AppLanguage.DEFAULT))
    }

    @Test
    fun `isTurkish only matches turkish`() {
        assertTrue(AppLanguage.isTurkish("tr-TR"))
        assertFalse(AppLanguage.isTurkish("en-US"))
    }

    @Test
    fun `normalize handles case and underscores`() {
        assertEquals("tr", AppLanguage.normalize("TR"))
        assertEquals("en", AppLanguage.normalize("en_US"))
        assertEquals("en-US", AppLanguage.speechTag("system"))
    }

}
