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

    @Test
    fun `english joining`() {
        assertEquals("Kitchen", RoomNameFormatter.join(listOf("Kitchen"), language = "en"))
        assertEquals(
            "Kitchen and Living room",
            RoomNameFormatter.join(listOf("Kitchen", "Living room"), language = "en"),
        )
        assertEquals(
            "Kitchen, Living room and Bathroom",
            RoomNameFormatter.join(listOf("Kitchen", "Living room", "Bathroom"), language = "en"),
        )
    }

}
