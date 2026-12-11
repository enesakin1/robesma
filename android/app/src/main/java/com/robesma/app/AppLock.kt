package com.robesma.app

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.Executor

/**
 * Optional child lock: a local PIN (hashed with a per-install salt, stored
 * only on this phone) asked for when the app is opened, so children cannot
 * start the robot or change settings by accident. Fingerprint unlock is
 * offered as a shortcut for grown-ups on supported devices once a PIN exists.
 *
 * The lock is OFF by default and is managed from the Setup/Settings screen.
 * [unlockedInSession] is process memory only: the lock re-arms whenever the
 * app process dies, but not on activity recreation (e.g. language change).
 */
object AppLock {

    @Volatile
    var unlockedInSession: Boolean = false

    private const val PREFS_NAME = "robesma_prefs"
    private const val KEY_ENABLED = "lock_enabled"
    private const val KEY_PIN_HASH = "lock_pin_hash"
    private const val KEY_PIN_SALT = "lock_pin_salt"

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false) && hasPin(context)

    fun hasPin(context: Context): Boolean =
        !prefs(context).getString(KEY_PIN_HASH, null).isNullOrBlank()

    fun setPin(context: Context, pin: String) {
        val salt = newSaltHex()
        prefs(context).edit()
            .putString(KEY_PIN_SALT, salt)
            .putString(KEY_PIN_HASH, hashPin(salt, pin))
            .apply()
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
        if (enabled) unlockedInSession = true
    }

    fun clear(context: Context) {
        prefs(context).edit()
            .remove(KEY_ENABLED)
            .remove(KEY_PIN_HASH)
            .remove(KEY_PIN_SALT)
            .apply()
        unlockedInSession = false
    }

    fun verify(context: Context, pin: String): Boolean {
        val stored = prefs(context)
        val salt = stored.getString(KEY_PIN_SALT, null) ?: return false
        val expected = stored.getString(KEY_PIN_HASH, null) ?: return false
        return verifyPin(pin, salt, expected)
    }

    fun isBiometricAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        val manager = context.getSystemService(BiometricManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= 30) {
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                BiometricManager.BIOMETRIC_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            manager.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
        }
    }

    /** Shows the framework biometric prompt. Returns false when unavailable. */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    fun promptBiometric(
        activity: Activity,
        onSuccess: () -> Unit,
        onError: () -> Unit,
    ): Boolean {
        if (Build.VERSION.SDK_INT < 28 || !isBiometricAvailable(activity)) return false
        val executor = activity.mainExecutor
        val prompt = BiometricPrompt.Builder(activity)
            .setTitle(activity.getString(R.string.lock_biometric_title))
            .setNegativeButton(
                activity.getString(R.string.lock_cancel),
                executor,
                android.content.DialogInterface.OnClickListener { _, _ -> onError() },
            )
            .build()
        prompt.authenticate(
            CancellationSignal(),
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    onSuccess()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    onError()
                }
            },
        )
        return true
    }

    // ------------------------------------------------------------ pure helpers

    fun hashPin(saltHex: String, pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$saltHex:$pin".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun verifyPin(pin: String, saltHex: String, expectedHashHex: String): Boolean =
        MessageDigest.isEqual(
            hashPin(saltHex, pin).toByteArray(Charsets.UTF_8),
            expectedHashHex.toByteArray(Charsets.UTF_8),
        )

    fun newSaltHex(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
