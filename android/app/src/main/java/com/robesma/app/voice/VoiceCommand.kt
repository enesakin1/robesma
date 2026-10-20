package com.robesma.app.voice

import com.robesma.app.net.Room

/**
 * Every action the app understands. This sealed hierarchy is the allowlist:
 * speech can never produce an arbitrary API call.
 */
sealed interface VoiceCommand {
    data object CleanAll : VoiceCommand
    data object Remap : VoiceCommand
    data object Dock : VoiceCommand
    data object Pause : VoiceCommand
    data object Resume : VoiceCommand
    data object Stop : VoiceCommand
    data object SpeakStatus : VoiceCommand
    data object SpeakBattery : VoiceCommand
    data class CleanRooms(val rooms: List<Room>) : VoiceCommand
    data class AmbiguousRooms(val candidates: List<Room>) : VoiceCommand
    data object UnknownRoom : VoiceCommand
    data object Unknown : VoiceCommand
}
