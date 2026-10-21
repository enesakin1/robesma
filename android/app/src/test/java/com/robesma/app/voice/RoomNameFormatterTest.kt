package com.robesma.app.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class RoomNameFormatterTest {

    @Test
    fun `single room`() {
        assertEquals("Mutfak", RoomNameFormatter.join(listOf("Mutfak")))
    }

    @Test
    fun `two rooms`() {
        assertEquals(
            "Mutfak ve Oturma odası",
            RoomNameFormatter.join(listOf("Mutfak", "Oturma odası")),
        )
    }

    @Test
    fun `three rooms`() {
        assertEquals(
            "Mutfak, Salon ve Banyo",
            RoomNameFormatter.join(listOf("Mutfak", "Salon", "Banyo")),
        )
    }

    @Test
    fun `no rooms`() {
        assertEquals("", RoomNameFormatter.join(emptyList()))
    }
}
