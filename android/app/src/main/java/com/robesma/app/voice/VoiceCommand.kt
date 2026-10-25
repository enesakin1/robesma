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

    /**
     * "Oturma odası hariç tüm odaları temizle" style request.
     *
     * [rooms] is the already-computed complement that will be sent to
     * `clean-rooms`; [excluded] is kept only for the spoken confirmation so the
     * user hears which room was left out.
     */
    data class CleanAllExcept(
        val rooms: List<Room>,
        val excluded: List<Room>,
    ) : VoiceCommand

    data class AmbiguousRooms(val candidates: List<Room>) : VoiceCommand
    data object UnknownRoom : VoiceCommand
    data object UnknownExclusion : VoiceCommand
    data object NoRoomsToClean : VoiceCommand
    data object Unknown : VoiceCommand
}
