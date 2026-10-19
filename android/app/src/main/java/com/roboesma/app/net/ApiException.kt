package com.roboesma.app.net

/**
 * Error raised for any failed backend interaction.
 *
 * [code] is a stable machine code returned by the backend (for example
 * `DEVICE_OFFLINE`), or `NETWORK` when the server could not be reached at all.
 * [message] is always safe to show to the user and is Turkish.
 */
class ApiException(
    val code: String,
    override val message: String,
    val httpStatus: Int = 0,
) : Exception(message) {

    val isSessionProblem: Boolean
        get() = code == "AUTH_REQUIRED" ||
            code == "AUTH_EXPIRED" ||
            code == "ROBOROCK_LOGIN_REQUIRED" ||
            code == "PAIRING_REQUIRED"

    val isNetworkProblem: Boolean
        get() = code == NETWORK

    val isTimeoutProblem: Boolean
        get() = code == TIMEOUT

    companion object {
        const val NETWORK = "NETWORK"
        const val TIMEOUT = "TIMEOUT"
        const val NOT_CONFIGURED = "NOT_CONFIGURED"
    }
}
