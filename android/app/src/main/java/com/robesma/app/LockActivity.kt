package com.robesma.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.appcompat.app.AppCompatActivity
import com.robesma.app.databinding.ActivityLockBinding

/**
 * Optional PIN/fingerprint gate shown on cold start when the user enabled
 * the app lock in Settings. Finishing it (back) simply exits the app; the
 * lock is re-armed on the next cold start.
 */
class LockActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLockBinding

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

        binding.pinInput.inputType = InputType.TYPE_CLASS_NUMBER or
            InputType.TYPE_TEXT_VARIATION_PASSWORD
        binding.pinInput.setSingleLine(true)
        binding.pinInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                tryUnlock()
                true
            } else {
                false
            }
        }
        binding.unlockButton.setOnClickListener { tryUnlock() }

        if (AppLock.isBiometricAvailable(this)) {
            binding.fingerprintButton.visibility = View.VISIBLE
            binding.fingerprintButton.setOnClickListener {
                if (android.os.Build.VERSION.SDK_INT >= 28) {
                    AppLock.promptBiometric(
                        activity = this,
                        onSuccess = { unlock() },
                        onError = { showError(getString(R.string.lock_biometric_failed)) },
                    )
                }
            }
        }
        binding.pinInput.requestFocus()
    }

    private fun tryUnlock() {
        val pin = binding.pinInput.text?.toString().orEmpty()
        if (AppLock.verify(this, pin)) {
            unlock()
        } else {
            showError(getString(R.string.lock_wrong_pin))
            binding.pinInput.text?.clear()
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
