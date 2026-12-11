package com.robesma.app.voice

import com.robesma.app.net.Room
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomMatcherTest {

    private val rooms = listOf(
        Room(17, "Salon", custom = true),
        Room(18, "Mutfak", custom = false),
        Room(19, "Yatak odası", custom = false),
        Room(20, "Banyo", custom = false),
        Room(21, "Çocuk odası", custom = false),
        Room(22, "Koridor", custom = false),
    )

    @Test
    fun `matches single room with simple suffix`() {
        val result = RoomMatcher.match("salonu temizle", rooms)
        assertEquals(listOf(17), result.rooms.map { it.segmentId })
    }

    @Test
    fun `matches turkish consonant softening`() {
        assertEquals(listOf(18), RoomMatcher.match("mutfağı temizle", rooms).rooms.map { it.segmentId })
        assertEquals(listOf(21), RoomMatcher.match("çocuk odasını süpür", rooms).rooms.map { it.segmentId })
    }

    @Test
    fun `matches multi word room names`() {
        assertEquals(listOf(19), RoomMatcher.match("yatak odasını temizle", rooms).rooms.map { it.segmentId })
    }

    @Test
    fun `matches multiple rooms in one sentence`() {
        val result = RoomMatcher.match("şu odaları temizle: salon ve mutfak", rooms)
        assertEquals(listOf(17, 18), result.rooms.map { it.segmentId })
    }

    @Test
    fun `returns unknown when no room matches`() {
        val result = RoomMatcher.match("balkonu temizle", rooms)
        assertTrue(result.isUnknown)
    }

    @Test
    fun `returns unknown when rooms list is empty`() {
        assertTrue(RoomMatcher.match("salonu temizle", emptyList()).isUnknown)
    }

    @Test
    fun `reports ambiguity for duplicate names`() {
        val duplicate = listOf(Room(1, "Salon", true), Room(2, "Salon", false))
        val result = RoomMatcher.match("salonu temizle", duplicate)
        assertTrue(result.isAmbiguous)
        assertEquals(2, result.ambiguousCandidates.size)
    }

    @Test
    fun `prefers the more specific room over a prefix room`() {
        val nested = listOf(Room(1, "Salon", true), Room(2, "Salon 2", false))
        assertEquals(listOf(1), RoomMatcher.match("salonu temizle", nested).rooms.map { it.segmentId })
        assertEquals(listOf(2), RoomMatcher.match("salon 2 yi temizle", nested).rooms.map { it.segmentId })
    }

    @Test
    fun `does not match a generic word to a specific room`() {
        assertTrue(RoomMatcher.match("odayı temizle", rooms).isUnknown)
    }

    // --------------------------------------------------------- English matching

    private val enRooms = listOf(
        Room(17, "Living room", custom = true),
        Room(18, "Kitchen", custom = false),
        Room(19, "Bedroom", custom = false),
    )

    @Test
    fun `english matches multi word and multiple rooms`() {
        assertEquals(
            listOf(17),
            RoomMatcher.match("clean the living room", enRooms, language = "en")
                .rooms.map { it.segmentId },
        )
        assertEquals(
            listOf(18, 19),
            RoomMatcher.match("kitchen and bedroom", enRooms, language = "en")
                .rooms.map { it.segmentId },
        )
    }

    @Test
    fun `english plural still matches`() {
        assertEquals(
            listOf(18),
            RoomMatcher.match("clean the kitchens", enRooms, language = "en")
                .rooms.map { it.segmentId },
        )
    }


    @Test
    fun `english apostrophe in room name still matches`() {
        val kidsRooms = listOf(Room(33, "Kids room", custom = false))
        assertEquals(
            listOf(33),
            RoomMatcher.match("clean the kids room", kidsRooms, language = "en")
                .rooms.map { it.segmentId },
        )
    }

}
