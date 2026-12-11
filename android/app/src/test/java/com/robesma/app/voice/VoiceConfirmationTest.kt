package com.robesma.app.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceConfirmationTest {

    @Test
    fun `accepts common yes answers`() {
        assertEquals(VoiceConfirmation.Answer.CONFIRM, VoiceConfirmation.parse("Evet."))
        assertEquals(VoiceConfirmation.Answer.CONFIRM, VoiceConfirmation.parse("tamam"))
        assertEquals(VoiceConfirmation.Answer.CONFIRM, VoiceConfirmation.parse("Onaylıyorum"))
        assertEquals(VoiceConfirmation.Answer.CONFIRM, VoiceConfirmation.parse("başla"))
        assertEquals(VoiceConfirmation.Answer.CONFIRM, VoiceConfirmation.parse("onay veriyorum"))
    }

    @Test
    fun `accepts common no answers`() {
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("Hayır."))
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("iptal"))
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("vazgeç"))
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("yapma"))
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("temizleme"))
    }

    @Test
    fun `unrelated answers stay unresolved`() {
        assertNull(VoiceConfirmation.parse("mutfağı temizle"))
        assertNull(VoiceConfirmation.parse("haritayı yenile"))
        assertNull(VoiceConfirmation.parse("devam et"))
        assertNull(VoiceConfirmation.parse(""))
    }

    @Test
    fun `cancellation wins over a mixed answer`() {
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("evet hayır"))
    }

    @Test
    fun `negative forms are not mistaken for confirmations`() {
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("onaylamıyorum"))
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("kabul etmiyorum"))
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("başlatma"))
    }

    @Test
    fun `english yes and no answers`() {
        assertEquals(VoiceConfirmation.Answer.CONFIRM, VoiceConfirmation.parse("Yes.", language = "en"))
        assertEquals(VoiceConfirmation.Answer.CONFIRM, VoiceConfirmation.parse("go ahead", language = "en"))
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("No.", language = "en"))
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("never mind", language = "en"))
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("yes, no", language = "en"))
        assertNull(VoiceConfirmation.parse("clean the kitchen", language = "en"))
    }


    @Test
    fun `english negative phrases cancel`() {
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("don't do it", language = "en"))
        assertEquals(VoiceConfirmation.Answer.CANCEL, VoiceConfirmation.parse("don't", language = "en"))
        assertEquals(VoiceConfirmation.Answer.CONFIRM, VoiceConfirmation.parse("sure", language = "en"))
    }

}
