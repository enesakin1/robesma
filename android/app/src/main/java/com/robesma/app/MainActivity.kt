package com.robesma.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.robesma.app.databinding.ActivityMainBinding
import com.robesma.app.net.ApiClient
import com.robesma.app.net.ApiException
import com.robesma.app.net.CommandResult
import com.robesma.app.net.RobotStatus
import com.robesma.app.net.Room
import com.robesma.app.net.SecureStore
import com.robesma.app.ui.VoiceWaveView
import com.robesma.app.voice.RoomNameFormatter
import com.robesma.app.voice.VoiceCommand
import com.robesma.app.voice.VoiceCommandParser
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var store: SecureStore
    private lateinit var api: ApiClient

    private var rooms: List<Room> = emptyList()
    private var busy = false
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pollJob: Job? = null
    private var isListening = false
    private var refreshing = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startListening()
            } else {
                resetVoiceUi()
                binding.heardText.setText(R.string.speak_hint)
                showMessage(getString(R.string.voice_permission_denied), MessageKind.ERROR)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        store = SecureStore(this)
        api = ApiClient(store)

        bindButtons()
        initTextToSpeech()

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            binding.micButton.isEnabled = false
            showMessage(getString(R.string.voice_unavailable), MessageKind.ERROR)
        }

        if (!store.isPaired()) {
            openSetup()
        }
    }

    override fun onResume() {
        super.onResume()
        if (store.isPaired()) {
            refreshAll()
        }
    }

    override fun onStart() {
        super.onStart()
        pollJob?.cancel()
        pollJob = lifecycleScope.launch {
            while (isActive) {
                delay(STATUS_POLL_MS)
                refreshStatusSilently()
            }
        }
    }

    override fun onStop() {
        pollJob?.cancel()
        pollJob = null
        if (isListening) {
            // Do not let a recogniser that outlives the screen send a command
            // while the app is in the background.
            isListening = false
            recognizer?.cancel()
            resetVoiceUi()
            binding.heardText.setText(R.string.speak_hint)
        }
        super.onStop()
    }

    override fun onDestroy() {
        recognizer?.destroy()
        recognizer = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    // ------------------------------------------------------------------ setup

    private fun bindButtons() {
        binding.micButton.setOnClickListener { requestMicrophone() }
        binding.cleanAllButton.setOnClickListener { confirmCleanAll() }
        binding.dockButton.setOnClickListener { sendDock() }
        binding.pauseButton.setOnClickListener { sendPause() }
        binding.resumeButton.setOnClickListener { sendResume() }
        binding.stopButton.setOnClickListener { sendStop() }
        binding.remapButton.setOnClickListener { confirmRemap() }
        binding.refreshButton.setOnClickListener { refreshAll() }
        binding.pickRoomButton.setOnClickListener { showRoomPicker(multi = true, candidates = rooms) }
        binding.settingsButton.setOnClickListener { openSetup() }
    }

    private fun openSetup() {
        startActivity(Intent(this, SetupActivity::class.java))
    }

    // ------------------------------------------------------------------ data

    private fun refreshAll() {
        if (busy || refreshing) return
        lifecycleScope.launch {
            refreshing = true
            updateControlStates()
            try {
                val status = try {
                    api.status()
                } catch (error: ApiException) {
                    handleError(error)
                    return@launch
                }
                renderStatus(status)
                try {
                    val loaded = api.rooms()
                    rooms = loaded
                    renderRooms(loaded)
                } catch (error: ApiException) {
                    handleError(error)
                }
            } finally {
                refreshing = false
                updateControlStates()
            }
        }
    }

    private fun refreshStatusSilently() {
        if (busy || refreshing || !store.isPaired()) return
        lifecycleScope.launch {
            try {
                renderStatus(api.status())
            } catch (_: Exception) {
                // Polling is best effort; explicit actions surface errors.
            }
        }
    }

    private fun renderStatus(status: RobotStatus) {
        binding.statusText.text = status.stateText
        val battery = status.battery
        binding.batteryText.text = battery?.let { getString(R.string.battery_format, it) }
            ?: getString(R.string.battery_unknown)
        binding.batteryProgress.visibility = if (battery == null) View.GONE else View.VISIBLE
        if (battery != null) {
            binding.batteryProgress.setProgressCompat(battery, true)
        }
        binding.statusDot.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, statusColorRes(status)),
        )
        if (status.errorText != null) {
            showMessage(status.errorText, MessageKind.ERROR)
        }
    }

    private fun statusColorRes(status: RobotStatus): Int = when {
        !status.online -> R.color.status_offline
        status.errorText != null -> R.color.status_error
        status.cleaning -> R.color.status_running
        status.paused -> R.color.status_paused
        status.docked -> R.color.status_charging
        else -> R.color.status_idle
    }

    private fun renderRooms(loaded: List<Room>) {
        binding.roomContainer.removeAllViews()
        binding.roomsEmptyText.setText(R.string.rooms_empty)
        binding.roomsEmptyText.visibility = if (loaded.isEmpty()) View.VISIBLE else View.GONE
        if (loaded.isEmpty()) return

        var row: LinearLayout? = null
        loaded.forEachIndexed { index, room ->
            if (index % 2 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                binding.roomContainer.addView(
                    row,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }
            val button = layoutInflater.inflate(R.layout.item_room_button, row, false) as Button
            button.text = room.name
            button.contentDescription = getString(R.string.cd_room_button, room.name)
            button.isAllCaps = false
            button.isEnabled = !busy && !refreshing
            button.layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            button.setOnClickListener { cleanSelectedRooms(listOf(room)) }
            button.setOnLongClickListener {
                showRenameDialog(room)
                true
            }
            row?.addView(button)

            if (index % 2 == 0 && index == loaded.lastIndex) {
                row?.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
            }
        }
    }

    private fun setBusy(value: Boolean) {
        busy = value
        updateControlStates()
    }

    /**
     * Voice input stays available during a read-only refresh, so the user can
     * speak as soon as the screen opens. Actions that would change the robot
     * stay disabled until both the refresh and any command finish.
     */
    private fun updateControlStates() {
        val actionsEnabled = !busy && !refreshing
        listOf(
            binding.cleanAllButton,
            binding.dockButton,
            binding.pauseButton,
            binding.resumeButton,
            binding.stopButton,
            binding.remapButton,
            binding.refreshButton,
            binding.pickRoomButton,
            binding.settingsButton,
        ).forEach { it.isEnabled = actionsEnabled }
        binding.micButton.isEnabled = !busy
        for (rowIndex in 0 until binding.roomContainer.childCount) {
            val row = binding.roomContainer.getChildAt(rowIndex) as? LinearLayout ?: continue
            for (childIndex in 0 until row.childCount) {
                row.getChildAt(childIndex).isEnabled = actionsEnabled
            }
        }
    }

    // ------------------------------------------------------------------ commands

    private fun runCommand(
        progress: String,
        friendlyMessage: ((Boolean) -> String)? = null,
        onSuccess: (() -> Unit)? = null,
        call: suspend () -> CommandResult,
    ) {
        if (busy) return
        lifecycleScope.launch {
            setBusy(true)
            showMessage(progress, MessageKind.INFO)
            try {
                val result = call()
                if (result.accepted) {
                    onSuccess?.invoke()
                }
                val text = if (result.accepted && friendlyMessage != null) {
                    friendlyMessage(result.verified)
                } else {
                    result.message.ifBlank {
                        if (result.verified) {
                            getString(R.string.message_ready)
                        } else {
                            getString(R.string.message_unverified)
                        }
                    }
                }
                if (result.battery != null) {
                    binding.batteryText.text = getString(R.string.battery_format, result.battery)
                }
                if (result.stateText.isNotBlank()) {
                    binding.statusText.text = result.stateText
                }
                showMessage(
                    text,
                    if (result.verified) MessageKind.SUCCESS else MessageKind.INFO,
                )
                speak(text)
            } catch (error: ApiException) {
                handleError(error)
            } catch (_: Exception) {
                showMessage(getString(R.string.message_generic_error), MessageKind.ERROR)
            } finally {
                setBusy(false)
            }
            delay(600)
            refreshStatusSilently()
        }
    }

    private fun cleanSelectedRooms(selected: List<Room>) {
        if (selected.isEmpty()) {
            showMessage(getString(R.string.rooms_empty), MessageKind.INFO)
            return
        }
        runCommand(
            getString(R.string.message_sending),
            friendlyMessage = { verified -> roomCleaningText(selected, verified) },
        ) {
            api.cleanRooms(selected.map { it.segmentId })
        }
    }

    private fun cleanWholeHome() {
        runCommand(
            getString(R.string.message_sending),
            friendlyMessage = { verified ->
                getString(
                    if (verified) R.string.message_home_cleaning else R.string.message_home_clean_sent,
                )
            },
        ) { api.cleanAll() }
    }

    private fun sendDock() {
        runCommand(
            getString(R.string.message_sending),
            friendlyMessage = { verified ->
                getString(if (verified) R.string.message_dock_done else R.string.message_dock_sent)
            },
        ) { api.dock() }
    }

    private fun sendPause() {
        runCommand(
            getString(R.string.message_sending),
            friendlyMessage = { verified ->
                getString(if (verified) R.string.message_pause_done else R.string.message_pause_sent)
            },
        ) { api.pause() }
    }

    private fun sendResume() {
        runCommand(
            getString(R.string.message_sending),
            friendlyMessage = { verified ->
                getString(if (verified) R.string.message_resume_done else R.string.message_resume_sent)
            },
        ) { api.resume() }
    }

    private fun sendStop() {
        runCommand(
            getString(R.string.message_sending),
            friendlyMessage = { verified ->
                getString(if (verified) R.string.message_stop_done else R.string.message_stop_sent)
            },
        ) { api.stop() }
    }

    private fun roomCleaningText(selected: List<Room>, verified: Boolean): String {
        val names = RoomNameFormatter.join(selected.map { it.name })
            .ifBlank { getString(R.string.message_rooms_generic) }
        return getString(
            if (verified) R.string.message_rooms_cleaning else R.string.message_rooms_clean_sent,
            names,
        )
    }

    private fun confirmCleanAll() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.confirm_clean_all_title)
            .setMessage(R.string.confirm_clean_all_message)
            .setNegativeButton(R.string.confirm_no, null)
            .setPositiveButton(R.string.confirm_yes) { _, _ -> cleanWholeHome() }
            .show()
    }

    private fun confirmRemap() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.confirm_remap_title)
            .setMessage(R.string.confirm_remap_message)
            .setNegativeButton(R.string.confirm_no, null)
            .setPositiveButton(R.string.confirm_yes) { _, _ ->
                runCommand(
                    getString(R.string.message_remap_starting),
                    onSuccess = {
                        // The old segment ids and custom room names are no
                        // longer valid once the map is deleted.
                        rooms = emptyList()
                        renderRooms(emptyList())
                        binding.roomsEmptyText.setText(R.string.rooms_remap_in_progress)
                    },
                ) { api.remap() }
            }
            .show()
    }

    private fun showRoomPicker(multi: Boolean, candidates: List<Room>) {
        if (candidates.isEmpty()) {
            showMessage(getString(R.string.rooms_empty), MessageKind.INFO)
            refreshAll()
            return
        }
        val names = candidates.map { it.name }.toTypedArray()
        val checked = BooleanArray(candidates.size)
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(
                if (multi) R.string.room_picker_multi_title else R.string.room_picker_title,
            )
            .setNegativeButton(R.string.room_picker_cancel, null)

        if (multi) {
            builder.setMultiChoiceItems(names, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            builder.setPositiveButton(R.string.room_picker_confirm) { _, _ ->
                val selected = candidates.filterIndexed { index, _ -> checked[index] }
                cleanSelectedRooms(selected)
            }
        } else {
            builder.setItems(names) { _, which ->
                cleanSelectedRooms(listOf(candidates[which]))
            }
        }
        builder.show()
    }

    private fun showRenameDialog(room: Room) {
        val input = EditText(this).apply {
            setText(room.name)
            setSelection(text.length)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        val container = FrameLayout(this).apply { addView(input) }

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.rename_title)
            .setMessage(R.string.rename_message)
            .setView(container)
            .setNegativeButton(R.string.rename_cancel, null)
            .setPositiveButton(R.string.rename_save) { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isBlank()) {
                    showMessage(getString(R.string.rename_message), MessageKind.ERROR)
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    setBusy(true)
                    try {
                        api.renameRoom(room.segmentId, name)
                        rooms = api.rooms()
                        renderRooms(rooms)
                        showMessage(getString(R.string.setup_finish), MessageKind.SUCCESS)
                    } catch (error: ApiException) {
                        handleError(error)
                    } finally {
                        setBusy(false)
                    }
                }
            }
            .show()
    }

    // ------------------------------------------------------------------ voice

    private fun requestMicrophone() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startListening()
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            showMessage(getString(R.string.voice_unavailable), MessageKind.ERROR)
            return
        }
        // The app speaks command results aloud. If the microphone is opened
        // while TTS is still talking, the recogniser can hear the app itself
        // (for example "Mutfak ve Oturma odası temizleniyor") and send the
        // same command again. Always silence TTS before listening.
        tts?.stop()
        clearMessage()
        setVoiceUi(VoiceWaveView.State.LISTENING, R.string.speak_button_listening)
        binding.heardText.setText(R.string.voice_listening)
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).also {
                it.setRecognitionListener(recognitionListener)
            }
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, "tr-TR")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.speak_hint))
        }
        isListening = true
        recognizer?.startListening(intent)
    }

    private fun setVoiceUi(state: VoiceWaveView.State, buttonText: Int) {
        binding.voiceWave.setState(state)
        binding.micButton.setText(buttonText)
        if (state == VoiceWaveView.State.LISTENING) {
            binding.micButton.animate().cancel()
            binding.micButton.scaleX = 1f
            binding.micButton.scaleY = 1f
        } else {
            binding.micButton.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(180L)
                .start()
        }
    }

    private fun resetVoiceUi() {
        setVoiceUi(VoiceWaveView.State.IDLE, R.string.speak_button)
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (!isListening) return
            setVoiceUi(VoiceWaveView.State.LISTENING, R.string.speak_button_listening)
        }

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(rmsdB: Float) {
            if (!isListening) return
            binding.voiceWave.setAmplitude(rmsdB)
            // Let the button itself breathe with the user's voice, not just
            // the waveform above it.
            val pulse = 1f + VoiceWaveView.normalizedAmplitude(rmsdB) * 0.025f
            binding.micButton.scaleX = pulse
            binding.micButton.scaleY = pulse
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            if (!isListening) return
            setVoiceUi(VoiceWaveView.State.PROCESSING, R.string.speak_button_processing)
        }

        override fun onError(error: Int) {
            if (!isListening) return
            isListening = false
            val message = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                -> getString(R.string.voice_no_match)

                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    getString(R.string.voice_permission_denied)

                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                -> getString(R.string.voice_no_internet)

                SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                    getString(R.string.voice_busy)

                else -> getString(R.string.voice_error)
            }
            resetVoiceUi()
            if (binding.heardText.text.toString() == getString(R.string.voice_listening)) {
                binding.heardText.setText(R.string.speak_hint)
            }
            showMessage(message, MessageKind.ERROR)
        }

        override fun onResults(results: Bundle?) {
            if (!isListening) return
            isListening = false
            val texts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val transcript = texts?.firstOrNull()?.trim().orEmpty()
            resetVoiceUi()
            if (transcript.isBlank()) {
                binding.heardText.setText(R.string.speak_hint)
                showMessage(getString(R.string.voice_no_match), MessageKind.ERROR)
                return
            }
            handleTranscript(transcript)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!isListening) return
            val texts = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val partial = texts?.firstOrNull()?.trim().orEmpty()
            if (partial.isNotBlank()) {
                binding.heardText.text = getString(R.string.heard_format, partial)
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun handleTranscript(transcript: String) {
        binding.heardText.text = getString(R.string.heard_format, transcript)
        when (val command = VoiceCommandParser.parse(transcript, rooms)) {
            VoiceCommand.CleanAll -> confirmCleanAll()
            VoiceCommand.Remap -> confirmRemap()
            VoiceCommand.Dock -> sendDock()
            VoiceCommand.Pause -> sendPause()
            VoiceCommand.Resume -> sendResume()
            VoiceCommand.Stop -> sendStop()
            VoiceCommand.SpeakStatus -> announceStatus()
            VoiceCommand.SpeakBattery -> announceBattery()
            is VoiceCommand.CleanRooms -> cleanSelectedRooms(command.rooms)

            is VoiceCommand.AmbiguousRooms -> {
                speak(getString(R.string.voice_ambiguous_room))
                showRoomPicker(multi = true, candidates = command.candidates)
            }

            VoiceCommand.UnknownRoom -> {
                speak(getString(R.string.voice_unknown_room))
                showRoomPicker(multi = true, candidates = rooms)
            }

            VoiceCommand.Unknown -> {
                speak(getString(R.string.voice_unknown_command))
                showMessage(getString(R.string.voice_unknown_command), MessageKind.ERROR)
            }
        }
    }

    private fun announceStatus() {
        announce { status ->
            val battery = status.battery
            if (battery != null) {
                getString(R.string.speak_status_format, status.stateText, battery)
            } else {
                getString(R.string.speak_status_no_battery, status.stateText)
            }
        }
    }

    private fun announceBattery() {
        announce { status ->
            status.battery?.let { getString(R.string.speak_battery_format, it) }
                ?: getString(R.string.speak_battery_unknown)
        }
    }

    private fun announce(textFor: (RobotStatus) -> String) {
        if (busy) return
        lifecycleScope.launch {
            setBusy(true)
            try {
                val status = api.status()
                renderStatus(status)
                val text = textFor(status)
                showMessage(text, MessageKind.INFO)
                speak(text)
            } catch (error: ApiException) {
                handleError(error)
            } finally {
                setBusy(false)
            }
        }
    }

    // ------------------------------------------------------------------ feedback

    private fun initTextToSpeech() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val result = tts?.setLanguage(Locale.forLanguageTag("tr-TR"))
                ttsReady = result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
    }

    private fun speak(text: String) {
        if (!ttsReady || text.isBlank()) return
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "robesma")
    }

    private fun handleError(error: ApiException) {
        val text = when {
            error.isNetworkProblem -> getString(R.string.message_backend_unreachable)
            error.code == "DEVICE_OFFLINE" -> getString(R.string.message_offline_robot)
            error.code == "DEVICE_BUSY" && error.message.isNotBlank() -> error.message
            error.code == "DEVICE_BUSY" -> getString(R.string.message_busy)
            error.isSessionProblem -> getString(R.string.message_session_expired)
            error.message.isNotBlank() -> error.message
            else -> getString(R.string.message_generic_error)
        }
        showMessage(text, MessageKind.ERROR)
        // Voice users need to hear why a spoken command was rejected, not
        // only see the red message on screen.
        speak(text)
        if (error.isSessionProblem) {
            openSetup()
        }
    }

    private fun clearMessage() {
        binding.messageText.text = ""
        binding.messageIcon.visibility = View.GONE
    }

    private fun showMessage(text: String, kind: MessageKind) {
        binding.messageIcon.visibility = View.VISIBLE
        binding.messageText.text = text
        val colorRes = when (kind) {
            MessageKind.INFO -> R.color.message_info
            MessageKind.SUCCESS -> R.color.message_success
            MessageKind.ERROR -> R.color.message_error
        }
        val iconRes = when (kind) {
            MessageKind.INFO -> R.drawable.ic_info
            MessageKind.SUCCESS -> R.drawable.ic_check_circle
            MessageKind.ERROR -> R.drawable.ic_error
        }
        val color = ContextCompat.getColor(this, colorRes)
        binding.messageText.setTextColor(color)
        binding.messageIcon.setImageResource(iconRes)
        binding.messageIcon.imageTintList = ColorStateList.valueOf(color)
        if (kind == MessageKind.ERROR) {
            binding.messageText.announceForAccessibility(text)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private enum class MessageKind { INFO, SUCCESS, ERROR }

    private companion object {
        const val STATUS_POLL_MS = 20_000L
    }
}
