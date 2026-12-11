package com.robesma.app

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.DialogInterface
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal

/**
 * Optional child lock: the phone's own screen lock (PIN/pattern/password or
 * biometric, whatever the user already set up) asked for when the app is
 * opened, so children cannot start the robot or change settings by
 * accident. There is no separate app PIN to remember — the same model as
 * the React Native Robesma Local app.
 *
 * The lock is OFF by default and can only be turned on when the device
 * actually has a screen lock ([isDeviceSecure]). [unlockedInSession] is
 * process memory only: the lock re-arms whenever the app process dies, but
 * not on activity recreation (e.g. language change).
 *
 * Legacy keys from the old app-PIN lock are removed on [clear]; installs
 * that had the PIN lock enabled keep the lock on, now unlocking with the
 * device credential instead.
 */
object AppLock {

    @Volatile
    var unlockedInSession: Boolean = false

    private const val PREFS_NAME = "robesma_prefs"
    private const val KEY_ENABLED = "lock_enabled"

    // Legacy app-PIN keys, cleared legacy only; never read anymore.
    private const val KEY_PIN_HASH = "lock_pin_hash"
    private const val KEY_PIN_SALT = "lock_pin_salt"

    fun isEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ENABLED, false)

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

    /** Whether the phone has a screen lock (PIN/pattern/password/biometric). */
    fun isDeviceSecure(context: Context): Boolean {
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return false
        return keyguard.isDeviceSecure
    }

    /**
     * Shows the system credential prompt: the device's existing screen lock
     * or biometric, whichever the user set up. Returns false when the
     * prompt cannot be shown (pre-Android-9 device).
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    fun promptDeviceUnlock(
        activity: Activity,
        onSuccess: () -> Unit,
        onError: () -> Unit,
    ): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        val executor = activity.mainExecutor
        val builder = BiometricPrompt.Builder(activity)
            .setTitle(activity.getString(R.string.lock_title))
            .setSubtitle(activity.getString(R.string.lock_subtitle))
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
                .setNegativeButton(
                    activity.getString(R.string.lock_cancel),
                    executor,
                    DialogInterface.OnClickListener { _, _ -> onError() },
                )
        }
        val prompt = builder.build()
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

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
