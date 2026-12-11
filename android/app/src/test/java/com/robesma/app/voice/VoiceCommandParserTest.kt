package com.robesma.app.voice

import com.robesma.app.net.Room
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandParserTest {

    private val rooms = listOf(
        Room(17, "Salon", custom = true),
        Room(18, "Mutfak", custom = false),
        Room(19, "Yatak odası", custom = false),
        Room(20, "Banyo", custom = false),
        Room(21, "Çocuk odası", custom = false),
        Room(22, "Koridor", custom = false),
    )

    private fun parse(text: String): VoiceCommand = VoiceCommandParser.parse(text, rooms)

    private fun roomIds(command: VoiceCommand): List<Int> =
        (command as VoiceCommand.CleanRooms).rooms.map { it.segmentId }

    // --------------------------------------------------------- required commands

    @Test
    fun `salonu temizle`() {
        assertEquals(listOf(17), roomIds(parse("Salonu temizle.")))
    }

    @Test
    fun `mutfagi temizle`() {
        assertEquals(listOf(18), roomIds(parse("Mutfağı temizle.")))
    }

    @Test
    fun `yatak odasini temizle`() {
        assertEquals(listOf(19), roomIds(parse("Yatak odasını temizle.")))
    }

    @Test
    fun `su odalari temizle salon ve mutfak`() {
        assertEquals(listOf(17, 18), roomIds(parse("Şu odaları temizle: salon ve mutfak.")))
    }

    @Test
    fun `butun evi temizle`() {
        assertEquals(VoiceCommand.CleanAll, parse("Bütün evi temizle."))
    }

    @Test
    fun `remap commands`() {
        assertEquals(VoiceCommand.Remap, parse("Yeniden haritalandır."))
        assertEquals(VoiceCommand.Remap, parse("Haritayı sil ve yeniden tara."))
        assertEquals(VoiceCommand.Remap, parse("Hızlı haritalandırma başlat."))
        assertEquals(VoiceCommand.Remap, parse("Haritayı yenile."))
        assertEquals(VoiceCommand.Remap, parse("Baştan haritalandır."))
        assertEquals(VoiceCommand.Remap, parse("Yeniden tara."))
    }

    @Test
    fun `robotu istasyona gonder`() {
        assertEquals(VoiceCommand.Dock, parse("Robotu istasyona gönder."))
    }

    @Test
    fun `temizligi durdur`() {
        assertEquals(VoiceCommand.Stop, parse("Temizliği durdur."))
    }

    @Test
    fun `temizlige devam et`() {
        assertEquals(VoiceCommand.Resume, parse("Temizliğe devam et."))
    }

    @Test
    fun `robotun durumunu soyle`() {
        assertEquals(VoiceCommand.SpeakStatus, parse("Robotun durumunu söyle."))
    }

    @Test
    fun `sarji kac`() {
        assertEquals(VoiceCommand.SpeakBattery, parse("Şarjı kaç?"))
    }

    // --------------------------------------------------------- variations

    @Test
    fun `variations for cleaning a room`() {
        assertEquals(listOf(17), roomIds(parse("salon")))
        assertEquals(listOf(17), roomIds(parse("salonu süpür")))
        assertEquals(listOf(17), roomIds(parse("salonu temizle lütfen")))
        assertEquals(listOf(18), roomIds(parse("mutfağı temizle")))
        assertEquals(listOf(18), roomIds(parse("mutfak")))
    }

    @Test
    fun `variations for full home`() {
        assertEquals(VoiceCommand.CleanAll, parse("tüm evi temizle"))
        assertEquals(VoiceCommand.CleanAll, parse("bütün evi süpür"))
        assertEquals(VoiceCommand.CleanAll, parse("her yeri temizle"))
        assertEquals(VoiceCommand.CleanAll, parse("evi baştan sona temizle"))
        assertEquals(
            VoiceCommand.CleanAll,
            VoiceCommandParser.parse("tüm odaları temizle", rooms + Room(23, "Oturma odası", false)),
        )
    }

    @Test
    fun `cleans all rooms except the spoken room`() {
        val withLivingRoom = rooms + Room(23, "Oturma odası", custom = false)

        val command = VoiceCommandParser.parse(
            "oturma odası hariç tüm odaları temizle",
            withLivingRoom,
        ) as VoiceCommand.CleanAllExcept

        assertEquals(listOf(23), command.excluded.map { it.segmentId })
        assertEquals(listOf(17, 18, 19, 20, 21, 22), command.rooms.map { it.segmentId })
    }

    @Test
    fun `accepts the shorter exclusion wording`() {
        val withLivingRoom = rooms + Room(23, "Oturma odası", custom = false)

        val command = VoiceCommandParser.parse(
            "oturma odası hariç odaları temizle",
            withLivingRoom,
        ) as VoiceCommand.CleanAllExcept

        assertEquals(listOf(23), command.excluded.map { it.segmentId })
        assertEquals(6, command.rooms.size)
    }

    @Test
    fun `understands disinda and multiple excluded rooms`() {
        val withLivingRoom = rooms + Room(23, "Oturma odası", custom = false)

        val command = VoiceCommandParser.parse(
            "salon ve mutfak dışında tüm evi temizle",
            withLivingRoom,
        ) as VoiceCommand.CleanAllExcept

        assertEquals(listOf(17, 18), command.excluded.map { it.segmentId })
        assertEquals(listOf(19, 20, 21, 22, 23), command.rooms.map { it.segmentId })
    }

    @Test
    fun `accepts the exclusion after the full home phrase`() {
        val withLivingRoom = rooms + Room(23, "Oturma odası", custom = false)

        val command = VoiceCommandParser.parse(
            "tüm odaları oturma odası hariç temizle",
            withLivingRoom,
        ) as VoiceCommand.CleanAllExcept

        assertEquals(listOf(23), command.excluded.map { it.segmentId })
        assertEquals(6, command.rooms.size)
    }

    @Test
    fun `a room named Ev is not treated as full home when it is excluded`() {
        val withEv = rooms + Room(23, "Oturma odası", false) + Room(30, "Ev", false)

        val command = VoiceCommandParser.parse(
            "ev hariç tüm odaları temizle",
            withEv,
        ) as VoiceCommand.CleanAllExcept

        assertEquals(listOf(30), command.excluded.map { it.segmentId })
    }

    @Test
    fun `unknown excluded room never starts a clean`() {
        val withLivingRoom = rooms + Room(23, "Oturma odası", custom = false)

        assertEquals(
            VoiceCommand.UnknownExclusion,
            VoiceCommandParser.parse("balkon hariç tüm odaları temizle", withLivingRoom),
        )
    }

    @Test
    fun `exclusion without a whole home request is not guessed`() {
        val withLivingRoom = rooms + Room(23, "Oturma odası", custom = false)

        assertEquals(
            VoiceCommand.UnknownExclusion,
            VoiceCommandParser.parse("oturma odası hariç mutfağı temizle", withLivingRoom),
        )
    }

    @Test
    fun `excluding the only room leaves nothing to clean`() {
        val onlySalon = listOf(Room(17, "Salon", custom = true))

        assertEquals(
            VoiceCommand.NoRoomsToClean,
            VoiceCommandParser.parse("salon hariç tüm odaları temizle", onlySalon),
        )
    }

    @Test
    fun `ambiguous excluded room is not guessed`() {
        val duplicate = listOf(Room(1, "Salon", true), Room(2, "Salon", false))

        assertEquals(
            VoiceCommand.UnknownExclusion,
            VoiceCommandParser.parse("salon hariç tüm odaları temizle", duplicate),
        )
    }

    @Test
    fun `variations for docking`() {
        assertEquals(VoiceCommand.Dock, parse("şarja git"))
        assertEquals(VoiceCommand.Dock, parse("geri dön"))
        assertEquals(VoiceCommand.Dock, parse("robotu yuvasına gönder"))
    }

    @Test
    fun `variations for stop pause and resume`() {
        assertEquals(VoiceCommand.Stop, parse("temizliği iptal et"))
        assertEquals(VoiceCommand.Stop, parse("durdur"))
        assertEquals(VoiceCommand.Pause, parse("duraklat"))
        assertEquals(VoiceCommand.Pause, parse("temizliği beklet"))
        assertEquals(VoiceCommand.Resume, parse("devam et"))
        assertEquals(VoiceCommand.Resume, parse("kaldığı yerden devam"))
    }

    @Test
    fun `variations for status and battery`() {
        assertEquals(VoiceCommand.SpeakStatus, parse("robot ne yapıyor"))
        assertEquals(VoiceCommand.SpeakStatus, parse("durum nedir"))
        assertEquals(VoiceCommand.SpeakBattery, parse("pili kaç"))
        assertEquals(VoiceCommand.SpeakBattery, parse("batarya ne durumda"))
    }

    @Test
    fun `multi room with ile and commas`() {
        assertEquals(listOf(17, 18), roomIds(parse("salon ile mutfağı temizle")))
        assertEquals(listOf(17, 18, 19), roomIds(parse("salon, mutfak ve yatak odası")))
    }

    @Test
    fun `mutfak ve oturma odasini temizle matches both rooms`() {
        val withLivingRoom = rooms + Room(23, "Oturma odası", custom = false)
        val command = VoiceCommandParser.parse(
            "mutfak ve oturma odasını temizle",
            withLivingRoom,
        )
        assertEquals(listOf(18, 23), roomIds(command))
    }

    @Test
    fun `real robot room names are matched from natural speech`() {
        val actual = listOf(
            Room(16, "Mutfağı", custom = false),
            Room(17, "Antreyi", custom = false),
            Room(18, "Çalışma odasını", custom = false),
            Room(19, "Ebeveyn yatak odasını", custom = false),
            Room(20, "Oturma odası", custom = false),
        )
        assertEquals(
            listOf(16, 20),
            roomIds(VoiceCommandParser.parse("mutfak ve oturma odasını temizle", actual)),
        )
        assertEquals(listOf(16), roomIds(VoiceCommandParser.parse("mutfağı temizle", actual)))
        assertEquals(listOf(17), roomIds(VoiceCommandParser.parse("antreyi temizle", actual)))
        assertEquals(listOf(18), roomIds(VoiceCommandParser.parse("çalışma odasını temizle", actual)))
        assertEquals(
            listOf(19),
            roomIds(VoiceCommandParser.parse("ebeveyn yatak odasını temizle", actual)),
        )
        assertEquals(listOf(20), roomIds(VoiceCommandParser.parse("oturma odasını temizle", actual)))
    }

    // --------------------------------------------------------- failure modes

    @Test
    fun `unknown room asks for a selection`() {
        assertEquals(VoiceCommand.UnknownRoom, parse("balkonu temizle"))
    }

    @Test
    fun `unrelated sentence is unknown`() {
        assertEquals(VoiceCommand.Unknown, parse("bugün hava çok güzel"))
    }

    @Test
    fun `empty transcript is unknown`() {
        assertEquals(VoiceCommand.Unknown, parse("   "))
    }

    @Test
    fun `ambiguous rooms are surfaced`() {
        val duplicate = listOf(Room(1, "Salon", true), Room(2, "Salon", false))
        val command = VoiceCommandParser.parse("salonu temizle", duplicate)
        assertTrue(command is VoiceCommand.AmbiguousRooms)
        assertEquals(2, (command as VoiceCommand.AmbiguousRooms).candidates.size)
    }

    @Test
    fun `room request without rooms becomes unknown room`() {
        assertEquals(VoiceCommand.UnknownRoom, VoiceCommandParser.parse("salonu temizle", emptyList()))
    }

    @Test
    fun `full home is not misread as a room when an ev room exists`() {
        val withEv = rooms + Room(30, "Ev", custom = false)
        assertEquals(VoiceCommand.CleanAll, VoiceCommandParser.parse("tüm evi temizle", withEv))
    }

    @Test
    fun `arbitrary instructions produce no action`() {
        assertEquals(VoiceCommand.Unknown, parse("kapıyı aç"))
        assertEquals(VoiceCommand.Unknown, parse("internetten pizza söyle"))
    }

    // --------------------------------------------------------- English commands

    private val enRooms = listOf(
        Room(17, "Living room", custom = true),
        Room(18, "Kitchen", custom = false),
        Room(19, "Bedroom", custom = false),
        Room(20, "Bathroom", custom = false),
    )

    private fun parseEn(text: String): VoiceCommand =
        VoiceCommandParser.parse(text, enRooms, language = "en")

    @Test
    fun `english room commands`() {
        assertEquals(listOf(18), roomIds(parseEn("Clean the kitchen.")))
        assertEquals(listOf(19), roomIds(parseEn("Vacuum the bedroom please")))
        assertEquals(listOf(17, 18), roomIds(parseEn("Clean the living room and the kitchen.")))
    }

    @Test
    fun `english whole home and exclusion`() {
        assertEquals(VoiceCommand.CleanAll, parseEn("Clean the whole house."))
        val except = parseEn("Clean all rooms except the kitchen.") as VoiceCommand.CleanAllExcept
        assertEquals(listOf(17, 19, 20), except.rooms.map { it.segmentId })
        assertEquals(listOf(18), except.excluded.map { it.segmentId })
    }

    @Test
    fun `english control commands`() {
        assertEquals(VoiceCommand.Dock, parseEn("Go to the dock."))
        assertEquals(VoiceCommand.Stop, parseEn("Stop cleaning."))
        assertEquals(VoiceCommand.Pause, parseEn("Pause."))
        assertEquals(VoiceCommand.Resume, parseEn("Continue cleaning."))
        assertEquals(VoiceCommand.SpeakBattery, parseEn("What's the battery?"))
        assertEquals(VoiceCommand.SpeakStatus, parseEn("What is it doing?"))
        assertEquals(VoiceCommand.Remap, parseEn("Remap the map."))
    }

    @Test
    fun `english unknown room does not guess`() {
        assertEquals(VoiceCommand.UnknownRoom, parseEn("Clean the attic."))
        assertEquals(VoiceCommand.Unknown, parseEn("Make me a coffee."))
    }


    @Test
    fun `english charger is dock not battery`() {
        assertEquals(VoiceCommand.Dock, parseEn("Go to the charger."))
        assertEquals(VoiceCommand.Dock, parseEn("Return to the dock."))
        assertEquals(VoiceCommand.SpeakBattery, parseEn("What is the charge level?"))
    }

    @Test
    fun `english exclusion with other than`() {
        val cmd = parseEn("Clean everything other than the bathroom.")
        assertEquals(listOf(20), (cmd as VoiceCommand.CleanAllExcept).excluded.map { it.segmentId })
        assertEquals(listOf(17, 18, 19), cmd.rooms.map { it.segmentId })
    }

    @Test
    fun `english ambiguous duplicate room names ask the user`() {
        val dupRooms = listOf(
            Room(31, "Living room", custom = false),
            Room(32, "Living room", custom = false),
        )
        val cmd = VoiceCommandParser.parse("Clean the living room.", dupRooms, language = "en")
        assertTrue(cmd is VoiceCommand.AmbiguousRooms)
    }


    // ------------------------------------------------- broader phrasing coverage

    @Test
    fun `english additional phrasings`() {
        assertEquals(VoiceCommand.Dock, parseEn("Go home."))
        assertEquals(VoiceCommand.Dock, parseEn("Head home please."))
        assertEquals(VoiceCommand.Pause, parseEn("Hold on a moment."))
        assertEquals(VoiceCommand.Resume, parseEn("Keep cleaning."))
        assertEquals(VoiceCommand.Resume, parseEn("Start again."))
        assertEquals(VoiceCommand.Stop, parseEn("Halt."))
        assertEquals(VoiceCommand.SpeakStatus, parseEn("Where are you?"))
        assertEquals(VoiceCommand.SpeakStatus, parseEn("Are you done?"))
        assertEquals(VoiceCommand.SpeakStatus, parseEn("Is it cleaning?"))
        assertEquals(VoiceCommand.CleanAll, parseEn("Do a full clean."))
        assertEquals(VoiceCommand.CleanAll, parseEn("Clean the full house."))
        assertEquals(VoiceCommand.Remap, parseEn("Redo the map."))
        assertEquals(VoiceCommand.Remap, parseEn("Delete map and start over."))
    }

    @Test
    fun `turkish additional phrasings`() {
        assertEquals(VoiceCommand.Dock, parse("Eve dön."))
        assertEquals(VoiceCommand.Dock, parse("Yuvaya dön."))
        assertEquals(VoiceCommand.CleanAll, parse("Temizliği başlat."))
        assertEquals(VoiceCommand.CleanAll, parse("Her tarafı temizle."))
        assertEquals(VoiceCommand.Resume, parse("Kaldığın yerden."))
    }

    @Test
    fun `negated commands never execute`() {
        // English negations block the matching action entirely.
        assertEquals(VoiceCommand.Unknown, parseEn("Don't clean the kitchen."))
        assertEquals(VoiceCommand.Unknown, parseEn("Do not vacuum the bedroom."))
        assertEquals(VoiceCommand.Unknown, parseEn("Never remap the map."))
        assertEquals(VoiceCommand.Unknown, parseEn("Don't stop cleaning."))
        // Turkish negations likewise.
        assertEquals(VoiceCommand.Unknown, parse("Mutfağı temizleme."))
        assertEquals(VoiceCommand.Unknown, parse("Temizliği başlatma."))
        assertEquals(VoiceCommand.Unknown, parse("İstasyona gitme."))
    }

}
