package com.robesma.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {

    @Test
    fun `correct pin verifies against its salted hash`() {
        val salt = AppLock.newSaltHex()
        val hash = AppLock.hashPin(salt, "1234")
        assertTrue(AppLock.verifyPin("1234", salt, hash))
    }

    @Test
    fun `wrong pin is rejected`() {
        val salt = AppLock.newSaltHex()
        val hash = AppLock.hashPin(salt, "1234")
        assertFalse(AppLock.verifyPin("1235", salt, hash))
        assertFalse(AppLock.verifyPin("", salt, hash))
        assertFalse(AppLock.verifyPin("12340", salt, hash))
    }

    @Test
    fun `same pin with different salt hashes differently`() {
        val hashA = AppLock.hashPin(AppLock.newSaltHex(), "1234")
        val hashB = AppLock.hashPin(AppLock.newSaltHex(), "1234")
        assertFalse(hashA == hashB)
    }

    @Test
    fun `hash is not the pin and salt is hex sized`() {
        val salt = AppLock.newSaltHex()
        assertEquals(32, salt.length) // 16 bytes hex-encoded
        assertTrue(salt.all { it in "0123456789abcdef" })
        val hash = AppLock.hashPin(salt, "9876")
        assertEquals(64, hash.length) // sha256 hex
        assertFalse(hash.contains("9876"))
    }
}
