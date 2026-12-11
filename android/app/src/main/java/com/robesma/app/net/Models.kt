package com.robesma.app.net

/** A single cleanable room discovered from the robot map. */
data class Room(
    val segmentId: Int,
    val name: String,
    val custom: Boolean,
)

/** One stored map on the robot (robots can keep several maps). */
data class MapSummary(
    val mapFlag: Int,
    val roomCount: Int,
    val current: Boolean,
)

/** Rooms of the shown map plus the full map list for the map selector. */
data class RoomsPage(
    val rooms: List<Room>,
    val maps: List<MapSummary>,
    val mapFlag: Int?,
)

/** Snapshot of robot telemetry returned by `GET /api/v1/status`. */
data class RobotStatus(
    val stateText: String,
    val battery: Int?,
    val cleaning: Boolean,
    val paused: Boolean,
    val docked: Boolean,
    val online: Boolean,
    val errorText: String?,
)

/**
 * Result of a command.
 *
 * [accepted] means the robot acknowledged the request. [verified] means the new
 * state was read back from the robot. The UI must not claim success on
 * [accepted] alone.
 */
data class CommandResult(
    val accepted: Boolean,
    val verified: Boolean,
    val stateText: String,
    val battery: Int?,
    val message: String,
)

/** Roborock account/session overview. */
data class SessionInfo(
    val loggedIn: Boolean,
    val account: String?,
    val deviceName: String?,
    val message: String?,
)
