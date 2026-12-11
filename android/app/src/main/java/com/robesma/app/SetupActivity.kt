package com.robesma.app

import android.content.Context
import android.content.Intent
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.robesma.app.databinding.ActivitySetupBinding
import com.robesma.app.net.ApiClient
import com.robesma.app.net.ApiException
import com.robesma.app.net.SecureStore
import kotlinx.coroutines.launch
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * One-time setup wizard: pair this phone with the backend, log in to the
 * Roborock account with an e-mailed code, then verify the robot is reachable.
 *
 * No password is ever stored. The pairing code is sent once and exchanged for a
 * per-installation token that is encrypted with the Android Keystore.
 */
class SetupActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySetupBinding
    private lateinit var store: SecureStore
    private lateinit var api: ApiClient
    private var busy = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySetupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        store = SecureStore(this)
        api = ApiClient(store) { AppLanguage.current(this) }

        initLanguagePicker()
        initAppLock()

        binding.serverUrlInput.setText(store.baseUrl.orEmpty())
        binding.emailInput.setText(store.lastEmail.orEmpty())
        binding.startButton.isEnabled = store.isPaired()

        if (store.isPaired()) {
            binding.loginSection.visibility = View.VISIBLE
            showMessage(getString(R.string.setup_connected_info), MessageKind.INFO)
        }

        binding.pairButton.setOnClickListener { pairPhone() }
        binding.sendCodeButton.setOnClickListener { sendCode() }
        binding.verifyButton.setOnClickListener { verifyCode() }
        binding.testRobotButton.setOnClickListener { testRobot() }
        binding.startButton.setOnClickListener { startApp() }
    }

    // ------------------------------------------------------------------ language

    private fun initLanguagePicker() {
        val stored = AppLanguage.storedChoice(this)
        binding.languageGroup.check(
            when (stored) {
                AppLanguage.ENGLISH -> R.id.languageEn
                AppLanguage.TURKISH -> R.id.languageTr
                else -> R.id.languageSystem
            },
        )
        binding.languageGroup.setOnCheckedChangeListener { _, checkedId ->
            val choice = when (checkedId) {
                R.id.languageEn -> AppLanguage.ENGLISH
                R.id.languageTr -> AppLanguage.TURKISH
                else -> AppLanguage.CHOICE_SYSTEM
            }
            if (choice != AppLanguage.storedChoice(this)) {
                AppLanguage.saveChoice(this, choice)
                recreate()
            }
        }
    }

    // ---------------------------------------------------------------- app lock

    private fun initAppLock() {
        val enabled = AppLock.isEnabled(this)
        binding.lockSwitch.isChecked = enabled
        binding.changePinButton.visibility = if (enabled) View.VISIBLE else View.GONE
        binding.lockSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                showSetPinDialog(
                    onSaved = {
                        AppLock.setEnabled(this, true)
                        binding.changePinButton.visibility = View.VISIBLE
                        showMessage(getString(R.string.setup_lock_pin_set), MessageKind.SUCCESS)
                    },
                    onCancel = { binding.lockSwitch.isChecked = false },
                )
            } else {
                AppLock.clear(this)
                binding.changePinButton.visibility = View.GONE
            }
        }
        binding.changePinButton.setOnClickListener {
            showSetPinDialog(
                onSaved = {
                    showMessage(getString(R.string.setup_lock_pin_set), MessageKind.SUCCESS)
                },
                onCancel = null,
            )
        }
    }

    private fun showSetPinDialog(onSaved: () -> Unit, onCancel: (() -> Unit)?) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = getString(R.string.setup_lock_pin_hint)
            setSingleLine(true)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        val container = FrameLayout(this).apply { addView(input) }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.setup_lock_title)
            .setView(container)
            .setNegativeButton(R.string.lock_cancel) { _, _ -> onCancel?.invoke() }
            .setPositiveButton(R.string.setup_lock_set_pin, null)
            .create()
        dialog.show()
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
            ?.setOnClickListener {
                val pin = input.text?.toString().orEmpty()
                if (pin.length < 4) {
                    input.error = getString(R.string.setup_lock_pin_too_short)
                } else {
                    AppLock.setPin(this, pin)
                    dialog.dismiss()
                    onSaved()
                }
            }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ------------------------------------------------------------------ pairing

    private fun pairPhone() {
        val serverUrl = validatedServerUrl() ?: return
        val pairingCode = binding.pairingCodeInput.text?.toString()?.trim().orEmpty()
        if (pairingCode.isBlank()) {
            showMessage(getString(R.string.setup_error_missing_fields), MessageKind.ERROR)
            return
        }

        lifecycleScope.launch {
            setBusy(true)
            showMessage(getString(R.string.setup_working), MessageKind.INFO)
            try {
                val token = api.pair(serverUrl, pairingCode, deviceName())
                store.baseUrl = serverUrl
                store.token = token
                binding.loginSection.visibility = View.VISIBLE
                binding.startButton.isEnabled = true
                binding.pairingCodeInput.text?.clear()
                showMessage(getString(R.string.setup_success_pair), MessageKind.SUCCESS)
            } catch (error: ApiException) {
                showError(error)
            } catch (_: Exception) {
                showMessage(getString(R.string.message_generic_error), MessageKind.ERROR)
            } finally {
                setBusy(false)
            }
        }
    }

    // ------------------------------------------------------------------ login

    private fun sendCode() {
        val email = binding.emailInput.text?.toString()?.trim().orEmpty()
        if (email.isBlank()) {
            showMessage(getString(R.string.setup_error_missing_fields), MessageKind.ERROR)
            return
        }
        if (!store.isPaired()) {
            showMessage(getString(R.string.setup_error_missing_fields), MessageKind.ERROR)
            return
        }

        lifecycleScope.launch {
            setBusy(true)
            showMessage(getString(R.string.setup_working), MessageKind.INFO)
            try {
                val message = api.requestCode(email)
                store.lastEmail = email
                binding.codeInput.requestFocus()
                showMessage(message.ifBlank { getString(R.string.setup_success_code) }, MessageKind.SUCCESS)
            } catch (error: ApiException) {
                showError(error)
            } finally {
                setBusy(false)
            }
        }
    }

    private fun verifyCode() {
        val email = binding.emailInput.text?.toString()?.trim().orEmpty()
        val code = binding.codeInput.text?.toString()?.trim().orEmpty()
        if (email.isBlank() || code.isBlank()) {
            showMessage(getString(R.string.setup_error_missing_fields), MessageKind.ERROR)
            return
        }

        lifecycleScope.launch {
            setBusy(true)
            showMessage(getString(R.string.setup_working), MessageKind.INFO)
            try {
                val message = api.verifyCode(email, code)
                store.lastEmail = email
                showMessage(message.ifBlank { getString(R.string.setup_success_login) }, MessageKind.SUCCESS)
                testRobot()
            } catch (error: ApiException) {
                showError(error)
            } finally {
                setBusy(false)
            }
        }
    }

    // ------------------------------------------------------------------ verification

    private fun testRobot() {
        if (busy) return
        lifecycleScope.launch {
            setBusy(true)
            showMessage(getString(R.string.setup_working), MessageKind.INFO)
            try {
                val session = api.session()
                if (!session.loggedIn) {
                    showMessage(getString(R.string.message_session_expired), MessageKind.ERROR)
                    return@launch
                }
                val status = api.status()
                val roomText = try {
                    val rooms = api.rooms().rooms
                    getString(R.string.setup_rooms_found, rooms.size)
                } catch (error: ApiException) {
                    getString(R.string.setup_rooms_failed, error.message)
                }
                showMessage(
                    getString(R.string.setup_robot_status, status.stateText, status.battery?.toString() ?: "—", roomText),
                    MessageKind.SUCCESS,
                )
            } catch (error: ApiException) {
                showError(error)
            } finally {
                setBusy(false)
            }
        }
    }

    private fun startApp() {
        if (!store.isPaired()) {
            showMessage(getString(R.string.setup_error_missing_fields), MessageKind.ERROR)
            return
        }
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    // ------------------------------------------------------------------ helpers

    private fun validatedServerUrl(): String? {
        val raw = binding.serverUrlInput.text?.toString()?.trim().orEmpty()
        if (raw.isBlank()) {
            showMessage(getString(R.string.setup_error_missing_server), MessageKind.ERROR)
            return null
        }
        val normalized = if (raw.startsWith("http://", ignoreCase = true) ||
            raw.startsWith("https://", ignoreCase = true)
        ) {
            raw
        } else {
            "https://$raw"
        }
        val uri = Uri.parse(normalized)
        if (uri.host.isNullOrBlank()) {
            showMessage(getString(R.string.setup_error_missing_server), MessageKind.ERROR)
            return null
        }
        if (!uri.scheme.equals("https", ignoreCase = true) &&
            uri.host !in LOCAL_HOSTS
        ) {
            showMessage(getString(R.string.setup_error_insecure_server), MessageKind.ERROR)
            return null
        }
        return normalized.trimEnd('/')
    }

    private fun deviceName(): String {
        val model = Build.MODEL?.trim().orEmpty()
        return model.ifBlank { getString(R.string.setup_device_name_default) }.take(64)
    }

    private fun setBusy(value: Boolean) {
        busy = value
        val enabled = !value
        binding.pairButton.isEnabled = enabled
        binding.sendCodeButton.isEnabled = enabled
        binding.verifyButton.isEnabled = enabled
        binding.testRobotButton.isEnabled = enabled
        binding.startButton.isEnabled = enabled && store.isPaired()
    }

    private fun showError(error: ApiException) {
        val text = when {
            error.isNetworkProblem -> getString(R.string.message_backend_unreachable)
            error.code == "AUTH_REQUIRED" ->
                getString(R.string.setup_pairing_invalid)

            error.message.isNotBlank() -> error.message
            else -> getString(R.string.message_generic_error)
        }
        showMessage(text, MessageKind.ERROR)
    }

    private fun showMessage(text: String, kind: MessageKind) {
        binding.setupMessage.text = text
        binding.setupMessage.setTextColor(
            ContextCompat.getColor(
                this,
                when (kind) {
                    MessageKind.INFO -> R.color.message_info
                    MessageKind.SUCCESS -> R.color.message_success
                    MessageKind.ERROR -> R.color.message_error
                },
            ),
        )
        if (kind == MessageKind.ERROR) {
            binding.setupMessage.announceForAccessibility(text)
        }
    }

    private enum class MessageKind { INFO, SUCCESS, ERROR }

    private companion object {
        val LOCAL_HOSTS = setOf("10.0.2.2", "127.0.0.1", "localhost")
    }
}
