package com.robesma.app.security

/**
 * Pure decision logic for the child lock, kept free of Android APIs so it can be
 * unit tested without an emulator.
 *
 * The lock is intentionally a convenience gate, not a cryptographic boundary:
 * it keeps a family member from opening the app and starting the robot, while
 * the bearer token stays protected by the Keystore as before.
 */
object AppLockPolicy {

    /** How long the app must stay in the background before it locks again. */
    const val LOCK_AFTER_MILLIS = 5 * 60 * 1000L

    fun shouldLock(
        deviceSecure: Boolean,
        unlocked: Boolean,
        backgroundedAt: Long?,
        now: Long,
        lockAfterMillis: Long = LOCK_AFTER_MILLIS,
    ): Boolean {
        // No phone screen lock means no app lock: there is nothing to fall back
        // to, and the user explicitly chose this behaviour.
        if (!deviceSecure) return false
        // A fresh process has never been unlocked, so a cold start always locks.
        if (!unlocked) return true
        val since = backgroundedAt ?: return false
        return now - since >= lockAfterMillis
    }
}

/**
 * Process-wide lock state. It survives activity recreation (rotation, theme
 * changes) but not process death, which is exactly what "lock on cold start"
 * needs.
 */
object AppLockState {

    private var unlocked = false
    private var backgroundedAt: Long? = null

    fun shouldLock(deviceSecure: Boolean, now: Long): Boolean =
        AppLockPolicy.shouldLock(deviceSecure, unlocked, backgroundedAt, now)

    fun onUnlocked() {
        unlocked = true
        backgroundedAt = null
    }

    /** Called when the whole app leaves the foreground, not on rotation. */
    fun onAppBackgrounded(now: Long) {
        if (unlocked) backgroundedAt = now
    }

    /** Called when the app returns within the timeout, so a later rotation
     * must not be mistaken for a long background stay. */
    fun onAppForegrounded() {
        if (unlocked) backgroundedAt = null
    }

    /** Test-only reset; production state is reset by process death. */
    fun resetForTest() {
        unlocked = false
        backgroundedAt = null
    }
}
