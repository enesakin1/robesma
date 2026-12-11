package com.robesma.app

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.robesma.app.databinding.ActivityLockBinding

/**
 * Optional child-lock gate shown on cold start when the user enabled the
 * app lock in Settings. The system credential prompt (the phone's own
 * screen lock or biometric) opens right away; the button stays as a retry
 * after a cancellation. Finishing it (back) simply exits the app; the lock
 * is re-armed on the next cold start.
 */
class LockActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLockBinding
    private var prompting = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AppLock.isEnabled(this)) {
            openMain()
            return
        }
        binding = ActivityLockBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.unlockButton.setOnClickListener { promptNow() }

        // Open the device prompt right away, like a button press would.
        promptNow()
    }

    private fun promptNow() {
        if (prompting) return
        if (Build.VERSION.SDK_INT < 28) {
            showError(getString(R.string.lock_failed))
            return
        }
        prompting = true
        binding.lockErrorText.visibility = View.GONE
        val shown = AppLock.promptDeviceUnlock(
            activity = this,
            onSuccess = {
                prompting = false
                unlock()
            },
            onError = {
                prompting = false
                showError(getString(R.string.lock_failed))
            },
        )
        if (!shown) {
            prompting = false
            showError(getString(R.string.lock_failed))
        }
    }

    private fun showError(message: String) {
        binding.lockErrorText.text = message
        binding.lockErrorText.visibility = View.VISIBLE
        binding.lockErrorText.announceForAccessibility(message)
    }

    private fun unlock() {
        AppLock.unlockedInSession = true
        openMain()
    }

    private fun openMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
