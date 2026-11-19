package com.robesma.app.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppLockTest {

    private val fiveMinutes = AppLockPolicy.LOCK_AFTER_MILLIS

    @Before
    fun resetState() {
        AppLockState.resetForTest()
    }

    @Test
    fun `no device lock means no app lock`() {
        assertFalse(
            AppLockPolicy.shouldLock(
                deviceSecure = false,
                unlocked = false,
                backgroundedAt = null,
                now = 0L,
            ),
        )
        assertFalse(
            AppLockPolicy.shouldLock(
                deviceSecure = false,
                unlocked = true,
                backgroundedAt = 0L,
                now = fiveMinutes * 2,
            ),
        )
    }

    @Test
    fun `cold start with a device lock locks`() {
        assertTrue(
            AppLockPolicy.shouldLock(
                deviceSecure = true,
                unlocked = false,
                backgroundedAt = null,
                now = 0L,
            ),
        )
    }

    @Test
    fun `recreating an unlocked activity does not lock`() {
        assertFalse(
            AppLockPolicy.shouldLock(
                deviceSecure = true,
                unlocked = true,
                backgroundedAt = null,
                now = 0L,
            ),
        )
    }

    @Test
    fun `background stay shorter than five minutes does not lock`() {
        assertFalse(
            AppLockPolicy.shouldLock(
                deviceSecure = true,
                unlocked = true,
                backgroundedAt = 10_000L,
                now = 10_000L + fiveMinutes - 1,
            ),
        )
    }

    @Test
    fun `exactly five minutes in background locks`() {
        assertTrue(
            AppLockPolicy.shouldLock(
                deviceSecure = true,
                unlocked = true,
                backgroundedAt = 10_000L,
                now = 10_000L + fiveMinutes,
            ),
        )
    }

    @Test
    fun `state locks on cold start and unlocks after authentication`() {
        assertTrue(AppLockState.shouldLock(deviceSecure = true, now = 0L))

        AppLockState.onUnlocked()
        assertFalse(AppLockState.shouldLock(deviceSecure = true, now = 0L))
    }

    @Test
    fun `state locks again after a long background stay`() {
        AppLockState.onUnlocked()
        AppLockState.onAppBackgrounded(now = 1_000L)

        assertFalse(AppLockState.shouldLock(deviceSecure = true, now = 1_000L + fiveMinutes - 1))
        assertTrue(AppLockState.shouldLock(deviceSecure = true, now = 1_000L + fiveMinutes))
    }

    @Test
    fun `returning before the timeout clears the timer for later rotations`() {
        AppLockState.onUnlocked()
        AppLockState.onAppBackgrounded(now = 1_000L)
        AppLockState.onAppForegrounded()

        assertFalse(AppLockState.shouldLock(deviceSecure = true, now = fiveMinutes * 10))
    }

    @Test
    fun `backgrounding while still locked does not start a timer`() {
        AppLockState.onAppBackgrounded(now = 1_000L)

        assertTrue(AppLockState.shouldLock(deviceSecure = true, now = 1_000L + fiveMinutes))
    }
}
