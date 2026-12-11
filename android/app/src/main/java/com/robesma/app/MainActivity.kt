package com.robesma.app

import android.Manifest
import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.ColorFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.LinearInterpolator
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
import com.robesma.app.net.MapSummary
import com.robesma.app.net.Room
import com.robesma.app.net.SecureStore
import com.robesma.app.ui.VoiceLevel
import com.robesma.app.ui.VoiceWaveView
import com.robesma.app.voice.RoomNameFormatter
import com.robesma.app.voice.VoiceCommand
import com.robesma.app.voice.VoiceCommandParser
import com.robesma.app.voice.VoiceConfirmation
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
    private var mapSummaries: List<MapSummary> = emptyList()
    private var selectedMapFlag: Int? = null
    private var ttsSpeaking = false
    private var latestTtsId: String? = null
    private var ttsSeq = 0
    private var ttsWatchdog: Runnable? = null
    private var busy = false
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pollJob: Job? = null
    private var isListening = false
    private var refreshing = false
    private var recognizerUsesGoogle = false
    private var forceDefaultRecognizer = false
    private var noMatchAttempts = 0
    private var pendingListenStart: Runnable? = null
    private var listenTimeout: Runnable? = null
    private var lastPartialTranscript: String? = null
    private var partialHeardAt = 0L
    private var voiceAnimator: ValueAnimator? = null
    private var voiceLevel = 0f
    private var targetVoiceLevel = 0f
    private var lastRmsAt = 0L
    private var voiceState: VoiceUiState? = null
    private var voiceButtonText: Int? = null
    private var pendingConfirmation: PendingConfirmation? = null
    private var speechCompletion: (() -> Unit)? = null
    private val mainHandler = Handler(Looper.getMainLooper())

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

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (AppLock.isEnabled(this) && !AppLock.unlockedInSession) {
            startActivity(Intent(this, LockActivity::class.java))
            finish()
            return
        }
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        store = SecureStore(this)
        api = ApiClient(store) { AppLanguage.current(this) }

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
        // The language may have been changed on the Setup screen while this
        // activity was paused; recreate so every string/voice matches.
        @Suppress("DEPRECATION")
        val resourcesLanguage = AppLanguage.normalize(
            resources.configuration.locale?.toLanguageTag(),
        )
        if (AppLanguage.current(this) != resourcesLanguage) {
            recreate()
            return
        }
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
        // Do not let a recogniser or a delayed start that outlives the screen
        // send a command while the app is in the background.
        removePendingVoiceCallbacks()
        clearPendingConfirmation()
        stopVoiceLevelAnimation()
        if (isListening) {
            isListening = false
            recognizer?.cancel()
            resetVoiceUi()
            binding.heardText.setText(R.string.speak_hint)
        }
        super.onStop()
    }

    override fun onDestroy() {
        removePendingVoiceCallbacks()
        clearPendingConfirmation()
        stopVoiceLevelAnimation()
        recognizer?.destroy()
        recognizer = null
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsWatchdog?.let(mainHandler::removeCallbacks)
        super.onDestroy()
    }

    // ------------------------------------------------------------------ setup

    private fun bindButtons() {
        binding.micButton.setOnClickListener { requestMicrophone() }
        binding.cleanAllButton.setOnClickListener { cleanWholeHome() }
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
        refreshing = true
        updateControlStates()
        lifecycleScope.launch {
            try {
                val status = try {
                    api.status()
                } catch (error: ApiException) {
                    handleError(error)
                    return@launch
                }
                renderStatus(status)
                try {
                    val page = api.rooms(selectedMapFlag)
                    rooms = page.rooms
                    mapSummaries = page.maps
                    selectedMapFlag = page.mapFlag ?: selectedMapFlag
                    renderRooms(page.rooms)
                    if (page.rooms.isEmpty() && page.maps.size > 1) {
                        binding.roomsEmptyText.setText(R.string.map_no_rooms)
                    }
                    renderMapSelector()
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

    /** Map picker at the bottom of the screen; shown only for 2+ maps. */
    private fun renderMapSelector() {
        binding.mapsContainer.removeAllViews()
        val multiple = mapSummaries.size > 1
        binding.mapsTitle.visibility = if (multiple) View.VISIBLE else View.GONE
        binding.mapsContainer.visibility = if (multiple) View.VISIBLE else View.GONE
        if (!multiple) return

        mapSummaries.forEachIndexed { index, summary ->
            val label = buildString {
                append(getString(R.string.map_label, index + 1))
                append(" \u00b7 ")
                append(getString(R.string.map_rooms_count, summary.roomCount))
                if (summary.current) append(getString(R.string.map_active_suffix))
            }
            val button = com.google.android.material.button.MaterialButton(this).apply {
                text = label
                isAllCaps = false
                isEnabled = !busy && !refreshing
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (summary.mapFlag == selectedMapFlag) {
                            R.color.md_on_primary
                        } else {
                            R.color.md_on_secondary_container
                        },
                    ),
                )
                backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (summary.mapFlag == selectedMapFlag) {
                            R.color.md_primary
                        } else {
                            R.color.md_secondary_container
                        },
                    ),
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(0, dp(4), 0, dp(4)) }
                setOnClickListener {
                    if (summary.mapFlag != selectedMapFlag) {
                        selectedMapFlag = summary.mapFlag
                        refreshAll()
                    }
                }
            }
            binding.mapsContainer.addView(button)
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
        binding.micButton.isEnabled = !busy && !ttsSpeaking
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
        clearPendingConfirmation()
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

    private fun cleanAllExcept(command: VoiceCommand.CleanAllExcept) {
        val excludedNames = RoomNameFormatter.join(command.excluded.map { it.name }, appLanguage())
            .ifBlank { getString(R.string.message_rooms_generic) }
        runCommand(
            getString(R.string.message_sending),
            friendlyMessage = { verified ->
                getString(
                    if (verified) {
                        R.string.message_rooms_except_cleaning
                    } else {
                        R.string.message_rooms_except_clean_sent
                    },
                    excludedNames,
                )
            },
        ) { api.cleanRooms(command.rooms.map { it.segmentId }) }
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
        val names = RoomNameFormatter.join(selected.map { it.name }, appLanguage())
            .ifBlank { getString(R.string.message_rooms_generic) }
        return getString(
            if (verified) R.string.message_rooms_cleaning else R.string.message_rooms_clean_sent,
            names,
        )
    }

    private fun confirmRemap() {
        requestVoiceConfirmation(
            prompt = getString(R.string.voice_confirm_remap),
            onConfirm = { confirmRemapAction() },
            fallback = { showRemapDialog() },
        )
    }

    /**
     * Asks for an explicit spoken yes/no in the current language. The dialog is only a fallback
     * for phones where speech recognition, microphone permission or matching-language TTS
     * is unavailable; the normal path never requires reading.
     */
    private fun requestVoiceConfirmation(
        prompt: String,
        onConfirm: () -> Unit,
        fallback: () -> Unit,
    ) {
        if (isListening) cancelListening()
        clearPendingConfirmation()
        if (!canAskForVoiceConfirmation()) {
            fallback()
            return
        }
        askForVoiceConfirmation(prompt, onConfirm, attemptsLeft = 1)
    }

    private fun canAskForVoiceConfirmation(): Boolean =
        ttsReady &&
            SpeechRecognizer.isRecognitionAvailable(this) &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun askForVoiceConfirmation(
        prompt: String,
        onConfirm: () -> Unit,
        attemptsLeft: Int,
    ) {
        pendingConfirmation = PendingConfirmation(prompt, onConfirm, attemptsLeft)
        showMessage(prompt, MessageKind.INFO)
        speakAndThen(prompt) {
            if (pendingConfirmation != null) startListening()
        }
    }

    private fun handleConfirmationTranscript(transcript: String) {
        val pending = pendingConfirmation ?: return
        when (VoiceConfirmation.parse(transcript, appLanguage())) {
            VoiceConfirmation.Answer.CONFIRM -> {
                pendingConfirmation = null
                pending.onConfirm()
            }

            VoiceConfirmation.Answer.CANCEL -> {
                pendingConfirmation = null
                val text = getString(R.string.voice_confirm_cancelled)
                showMessage(text, MessageKind.INFO)
                speak(text)
            }

            null -> {
                if (pending.attemptsLeft > 0) {
                    askForVoiceConfirmation(
                        prompt = getString(R.string.voice_confirm_retry),
                        onConfirm = pending.onConfirm,
                        attemptsLeft = pending.attemptsLeft - 1,
                    )
                } else {
                    pendingConfirmation = null
                    val text = getString(R.string.voice_confirm_failed)
                    showMessage(text, MessageKind.ERROR)
                    speak(text)
                }
            }
        }
    }

    private fun clearPendingConfirmation() {
        pendingConfirmation = null
        speechCompletion = null
    }

    /** Safe default when the user does not answer: nothing is executed. */
    private fun failPendingConfirmation(): Boolean {
        if (pendingConfirmation == null) return false
        pendingConfirmation = null
        val text = getString(R.string.voice_confirm_failed)
        showMessage(text, MessageKind.ERROR)
        speak(text)
        return true
    }

    private fun showRemapDialog() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.confirm_remap_title)
            .setMessage(R.string.confirm_remap_message)
            .setNegativeButton(R.string.confirm_no, null)
            .setPositiveButton(R.string.confirm_yes) { _, _ -> confirmRemapAction() }
            .show()
    }

    private fun confirmRemapAction() {
        runCommand(
            getString(R.string.message_remap_starting),
            onSuccess = {
                // The old segment ids and custom room names are no longer valid
                // once the map is deleted.
                rooms = emptyList()
                mapSummaries = emptyList()
                selectedMapFlag = null
                renderRooms(emptyList())
                renderMapSelector()
                binding.roomsEmptyText.setText(R.string.rooms_remap_in_progress)
            },
        ) { api.remap() }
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
                        rooms = api.rooms(selectedMapFlag).rooms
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
        if (isListening) {
            cancelListening()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startListening()
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startListening() {
        if (isListening) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            showMessage(getString(R.string.voice_unavailable), MessageKind.ERROR)
            return
        }
        // The app speaks command results aloud. If the microphone is opened
        // while TTS is still talking, the recogniser can hear the app itself
        // (for example the app's own "Kitchen and Living room are being cleaned") and send the
        // same command again. Silence TTS and give the audio route a moment
        // to settle before opening the microphone.
        tts?.stop()
        setTtsSpeaking(false)
        speechCompletion = null
        if (pendingConfirmation == null) clearMessage()
        isListening = true
        lastPartialTranscript = null
        partialHeardAt = 0L
        resetVoiceLevel()
        setVoiceUi(VoiceUiState.LISTENING, R.string.speak_button_listening)
        binding.heardText.setText(R.string.voice_listening)
        binding.micButton.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

        removePendingVoiceCallbacks()
        pendingListenStart = Runnable {
            pendingListenStart = null
            if (isListening) beginRecognition()
        }.also { mainHandler.postDelayed(it, TTS_SETTLE_MS) }
        listenTimeout = Runnable {
            if (isListening) {
                isListening = false
                recognizer?.cancel()
                resetVoiceUi()
                binding.heardText.setText(R.string.speak_hint)
                if (!failPendingConfirmation()) {
                    showMessage(getString(R.string.voice_timeout), MessageKind.ERROR)
                }
            }
        }.also { mainHandler.postDelayed(it, LISTEN_TIMEOUT_MS) }
    }

    private fun beginRecognition() {
        if (!isListening) return
        try {
            ensureRecognizer()
            recognizer?.startListening(buildRecognizerIntent())
            Log.d(VOICE_TAG, "Listening started (Google=$recognizerUsesGoogle)")
        } catch (error: Exception) {
            Log.e(VOICE_TAG, "Could not start listening", error)
            isListening = false
            removePendingVoiceCallbacks()
            resetVoiceUi()
            binding.heardText.setText(R.string.speak_hint)
            showMessage(getString(R.string.voice_error), MessageKind.ERROR)
        }
    }

    private fun buildRecognizerIntent(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, AppLanguage.speechTag(appLanguage()))
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.speak_hint))
            // Short end-of-speech waits: commands (and yes/no answers) should
            // be confirmed immediately after speaking, not after a long
            // silence. These values are a request; a recogniser may ignore
            // them, but they do not break the standard flow.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_200L)
            putExtra(
                RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                1_200L,
            )
        }

    private fun ensureRecognizer() {
        if (recognizer != null) return
        val preferred = if (forceDefaultRecognizer) null else preferredRecognizerComponent()
        if (preferred != null) {
            try {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this, preferred)
                recognizerUsesGoogle = true
                Log.i(VOICE_TAG, "Recognizer: ${preferred.flattenToShortString()}")
            } catch (error: Exception) {
                Log.w(VOICE_TAG, "Could not open the Google recognizer", error)
                recognizer = null
            }
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this)
            recognizerUsesGoogle = false
            Log.i(VOICE_TAG, "Using the default recognizer")
        }
        recognizer?.setRecognitionListener(recognitionListener)
    }

    /**
     * Some phones expose an OEM speech service as the default one. That
     * service can return ERROR_NO_MATCH even for clear Turkish speech. Prefer
     * Google's recogniser when it is installed, and fall back to the default
     * if creating it fails.
     */
    private fun preferredRecognizerComponent(): ComponentName? {
        val services = try {
            packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
        } catch (error: Exception) {
            Log.w(VOICE_TAG, "Could not query speech services", error)
            emptyList()
        }
        // Prefer the full Google app recogniser. Do not force arbitrary
        // Google services such as the on-device com.google.android.as:
        // they can have a smaller language set and return
        // ERROR_LANGUAGE_NOT_SUPPORTED for Turkish. If the full Google app
        // is not installed, return null and let Android use its default.
        val google = services.firstOrNull { info ->
            val packageName = info.serviceInfo.packageName
            packageName == "com.google.android.googlequicksearchbox" ||
                packageName == "com.google.android.voicesearch" ||
                info.serviceInfo.name.contains("GoogleRecognitionService", ignoreCase = true)
        }
        return google?.let {
            ComponentName(it.serviceInfo.packageName, it.serviceInfo.name)
        }
    }

    private fun recreateRecognizerWithDefault() {
        forceDefaultRecognizer = true
        noMatchAttempts = 0
        recognizer?.destroy()
        recognizer = null
        recognizerUsesGoogle = false
        Log.i(VOICE_TAG, "Switched to the default recognizer")
    }

    private fun cancelListening() {
        if (!isListening) return
        val hadPendingConfirmation = pendingConfirmation != null
        isListening = false
        recognizer?.cancel()
        removePendingVoiceCallbacks()
        resetVoiceUi()
        binding.heardText.setText(R.string.speak_hint)
        clearPendingConfirmation()
        clearMessage()
        binding.micButton.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (hadPendingConfirmation) {
            val text = getString(R.string.voice_confirm_cancelled)
            showMessage(text, MessageKind.INFO)
            speak(text)
        }
    }

    private fun finishListening() {
        isListening = false
        removePendingVoiceCallbacks()
        resetVoiceUi()
    }

    private fun removePendingVoiceCallbacks() {
        pendingListenStart?.let(mainHandler::removeCallbacks)
        pendingListenStart = null
        listenTimeout?.let(mainHandler::removeCallbacks)
        listenTimeout = null
    }

    private fun resetVoiceLevel() {
        voiceLevel = 0f
        targetVoiceLevel = 0f
        lastRmsAt = 0L
    }

    private fun setVoiceUi(state: VoiceUiState, buttonText: Int) {
        if (voiceState == state && voiceButtonText == buttonText) {
            if (state != VoiceUiState.IDLE) {
                startVoiceLevelAnimation()
            }
            return
        }
        voiceState = state
        voiceButtonText = buttonText
        binding.micButton.setText(buttonText)
        binding.micButton.contentDescription = getString(
            if (state == VoiceUiState.IDLE) R.string.cd_mic_button else R.string.cd_mic_cancel,
        )
        binding.voiceWave.setMode(
            when (state) {
                VoiceUiState.IDLE -> VoiceWaveView.Mode.IDLE
                VoiceUiState.LISTENING -> VoiceWaveView.Mode.LISTENING
                VoiceUiState.PROCESSING -> VoiceWaveView.Mode.PROCESSING
            },
        )
        when (state) {
            VoiceUiState.IDLE -> stopVoiceLevelAnimation()
            VoiceUiState.LISTENING, VoiceUiState.PROCESSING -> startVoiceLevelAnimation()
        }
    }

    private fun resetVoiceUi() {
        setVoiceUi(VoiceUiState.IDLE, R.string.speak_button)
    }

    private fun startVoiceLevelAnimation() {
        if (voiceAnimator != null) return
        voiceAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1_000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                // If RMS updates stop (for example while the recogniser is
                // finishing), let the wave settle instead of freezing.
                if (SystemClock.uptimeMillis() - lastRmsAt > 380L) {
                    targetVoiceLevel *= 0.90f
                }
                val response = if (targetVoiceLevel > voiceLevel) 0.32f else 0.14f
                voiceLevel += (targetVoiceLevel - voiceLevel) * response
                applyVoiceLevel()
            }
            start()
        }
    }

    private fun applyVoiceLevel() {
        // Only the wave reacts to the microphone level. The button below
        // stays fixed, so repeated RMS callbacks cannot make it jitter.
        binding.voiceWave.setLevel(voiceLevel)
    }

    private fun stopVoiceLevelAnimation() {
        voiceAnimator?.cancel()
        voiceAnimator = null
        resetVoiceLevel()
    }

    private fun onVoiceRms(rmsDb: Float) {
        if (!isListening) return
        targetVoiceLevel = VoiceLevel.normalize(rmsDb)
        lastRmsAt = SystemClock.uptimeMillis()
    }

    private fun transcriptFrom(bundle: Bundle?): String {
        val recognized = bundle
            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        val unstable = bundle
            ?.getStringArrayList(UNSTABLE_TEXT)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        val merged = when {
            recognized.isBlank() -> unstable
            unstable.isBlank() -> recognized
            recognized.endsWith(unstable, ignoreCase = true) -> recognized
            else -> "$recognized $unstable"
        }
        return merged.replace(Regex("\\s+"), " ").trim()
    }

    private fun errorName(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "ERROR_AUDIO"
        SpeechRecognizer.ERROR_CLIENT -> "ERROR_CLIENT"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ERROR_INSUFFICIENT_PERMISSIONS"
        SpeechRecognizer.ERROR_NETWORK -> "ERROR_NETWORK"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT"
        SpeechRecognizer.ERROR_NO_MATCH -> "ERROR_NO_MATCH"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ERROR_RECOGNIZER_BUSY"
        SpeechRecognizer.ERROR_SERVER -> "ERROR_SERVER"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "ERROR_SPEECH_TIMEOUT"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "ERROR_LANGUAGE_NOT_SUPPORTED"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "ERROR_LANGUAGE_UNAVAILABLE"
        else -> "ERROR_$error"
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (!isListening) return
            Log.d(VOICE_TAG, "onReadyForSpeech")
            setVoiceUi(VoiceUiState.LISTENING, R.string.speak_button_listening)
        }

        override fun onBeginningOfSpeech() {
            if (!isListening) return
            lastPartialTranscript = null
            partialHeardAt = 0L
            Log.d(VOICE_TAG, "onBeginningOfSpeech")
        }

        override fun onRmsChanged(rmsdB: Float) {
            onVoiceRms(rmsdB)
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            if (!isListening) return
            Log.d(VOICE_TAG, "onEndOfSpeech")
            setVoiceUi(VoiceUiState.PROCESSING, R.string.speak_button_processing)
        }

        override fun onError(error: Int) {
            if (!isListening) return
            Log.w(VOICE_TAG, "onError: $error (${errorName(error)})")
            val partial = lastPartialTranscript
                ?.takeIf { it.length >= 2 }
                ?.takeIf { SystemClock.uptimeMillis() - partialHeardAt < PARTIAL_MAX_AGE_MS }
            // Some recognisers (especially offline) return a usable partial
            // transcript and then ERROR_NO_MATCH. Do not throw that transcript
            // away; it is often the user's complete command.
            if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            ) {
                if (partial != null) {
                    noMatchAttempts = 0
                    forceDefaultRecognizer = false
                    finishListening()
                    handleTranscript(partial)
                    return
                }
            }

            val hadPendingConfirmation = pendingConfirmation != null
            pendingConfirmation = null
            finishListening()
            if (error == SpeechRecognizer.ERROR_CLIENT) {
                if (recognizerUsesGoogle) {
                    recreateRecognizerWithDefault()
                } else {
                    noMatchAttempts = 0
                    recognizer?.destroy()
                    recognizer = null
                }
            } else if (recognizerUsesGoogle && !forceDefaultRecognizer) {
                when (error) {
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                    -> recreateRecognizerWithDefault()

                    SpeechRecognizer.ERROR_NO_MATCH -> {
                        noMatchAttempts += 1
                        // If the full Google recogniser repeatedly hears
                        // nothing, the phone's default service may handle
                        // this microphone/language better.
                        if (noMatchAttempts >= 2) recreateRecognizerWithDefault()
                    }

                    else -> Unit
                }
            }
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

                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                -> getString(R.string.voice_language_missing)

                else -> getString(R.string.voice_error)
            }
            if (binding.heardText.text.toString() == getString(R.string.voice_listening)) {
                binding.heardText.setText(R.string.speak_hint)
            }
            if (hadPendingConfirmation) {
                val text = getString(R.string.voice_confirm_failed)
                showMessage(text, MessageKind.ERROR)
                speak(text)
            } else {
                showMessage(message, MessageKind.ERROR)
            }
        }

        override fun onResults(results: Bundle?) {
            if (!isListening) return
            val finalTranscript = transcriptFrom(results)
            val partialTranscript = lastPartialTranscript.orEmpty()
            // A final one-character result is usually noise. If a longer
            // partial transcript arrived during the same utterance, prefer it.
            val transcript = when {
                finalTranscript.length >= 2 -> finalTranscript
                partialTranscript.length >= 2 -> partialTranscript
                else -> finalTranscript
            }
            // Transcript text stays out of the logs (privacy + noise).
            Log.d(VOICE_TAG, "onResults (len=${transcript.length})")
            finishListening()
            if (transcript.length < 2) {
                binding.heardText.setText(R.string.speak_hint)
                if (!failPendingConfirmation()) {
                    showMessage(getString(R.string.voice_no_match), MessageKind.ERROR)
                }
                return
            }
            noMatchAttempts = 0
            // A successful result proves the preferred recogniser works;
            // undo any earlier fallback to the default recogniser.
            forceDefaultRecognizer = false
            handleTranscript(transcript)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!isListening) return
            val partial = transcriptFrom(partialResults)
            if (partial.isBlank()) return
            lastPartialTranscript = partial
            partialHeardAt = SystemClock.uptimeMillis()
            binding.heardText.text = getString(R.string.heard_format, partial)
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun handleTranscript(transcript: String) {
        binding.heardText.text = getString(R.string.heard_format, transcript)
        if (pendingConfirmation != null) {
            handleConfirmationTranscript(transcript)
            return
        }
        when (val command = VoiceCommandParser.parse(transcript, rooms, appLanguage())) {
            VoiceCommand.CleanAll -> cleanWholeHome()
            VoiceCommand.Remap -> confirmRemap()
            VoiceCommand.Dock -> sendDock()
            VoiceCommand.Pause -> sendPause()
            VoiceCommand.Resume -> sendResume()
            VoiceCommand.Stop -> sendStop()
            VoiceCommand.SpeakStatus -> announceStatus()
            VoiceCommand.SpeakBattery -> announceBattery()
            is VoiceCommand.CleanRooms -> cleanSelectedRooms(command.rooms)
            is VoiceCommand.CleanAllExcept -> cleanAllExcept(command)

            is VoiceCommand.AmbiguousRooms -> {
                speak(getString(R.string.voice_ambiguous_room))
                showRoomPicker(multi = true, candidates = command.candidates)
            }

            VoiceCommand.UnknownRoom -> {
                speak(getString(R.string.voice_unknown_room))
                showRoomPicker(multi = true, candidates = rooms)
            }

            VoiceCommand.UnknownExclusion -> {
                speak(getString(R.string.voice_unknown_exclusion))
                showMessage(getString(R.string.voice_unknown_exclusion), MessageKind.ERROR)
            }

            VoiceCommand.NoRoomsToClean -> {
                speak(getString(R.string.voice_no_rooms_left))
                showMessage(getString(R.string.voice_no_rooms_left), MessageKind.INFO)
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

    /** Current UI language ("en" default, "tr" on Turkish phones). */
    private fun appLanguage(): String = AppLanguage.current(this)

    private fun initTextToSpeech() {
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                var result = tts?.setLanguage(Locale.forLanguageTag(AppLanguage.speechTag(appLanguage())))
                // Only fall back to the system voice when it speaks the same
                // language as the app; otherwise the confirmation flow would
                // speak an unintelligible prompt. ttsReady=false makes it use
                // the dialog fallback instead.
                val defaultMatchesApp = AppLanguage.normalize(Locale.getDefault().toLanguageTag()) ==
                    appLanguage()
                if ((result == TextToSpeech.LANG_MISSING_DATA ||
                        result == TextToSpeech.LANG_NOT_SUPPORTED) && defaultMatchesApp
                ) {
                    result = tts?.setLanguage(Locale.getDefault())
                }
                ttsReady = result != null &&
                    result != TextToSpeech.LANG_MISSING_DATA &&
                    result != TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
        // Utterance callbacks arrive on a binder thread. All view/state
        // updates from them must hop to the main thread, otherwise the mic
        // button can end up looking disabled while actually being enabled
        // (its enabled state is read on the UI thread, its appearance was
        // last painted from the wrong thread).
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                mainHandler.post {
                    if (utteranceId != null && utteranceId == latestTtsId) setTtsSpeaking(true)
                }
            }

            override fun onDone(utteranceId: String?) {
                mainHandler.post {
                    onTtsFinished(utteranceId)
                    finishSpeech(utteranceId)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                mainHandler.post {
                    onTtsFinished(utteranceId)
                    finishSpeech(utteranceId)
                }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                mainHandler.post {
                    onTtsFinished(utteranceId)
                    finishSpeech(utteranceId)
                }
            }
        })
    }

    private fun onTtsFinished(utteranceId: String?) {
        if (utteranceId != null && utteranceId == latestTtsId) {
            setTtsSpeaking(false)
        }
    }

    private fun setTtsSpeaking(value: Boolean) {
        if (ttsSpeaking == value) return
        ttsSpeaking = value
        ttsWatchdog?.let(mainHandler::removeCallbacks)
        ttsWatchdog = null
        // Full resync (not just the mic button) so its enabled appearance
        // always matches the current busy/speaking state.
        if (::binding.isInitialized) {
            updateControlStates()
        }
    }

    private fun scheduleTtsWatchdog(utteranceId: String) {
        ttsWatchdog?.let(mainHandler::removeCallbacks)
        ttsWatchdog = Runnable {
            if (latestTtsId == utteranceId) setTtsSpeaking(false)
        }.also { mainHandler.postDelayed(it, TTS_WATCHDOG_MS) }
    }

    /**
     * Opens the microphone only after the confirmation question has actually
     * been spoken. Starting earlier would let the recogniser hear the app's own
     * prompt and interpret it as an answer.
     */
    private fun speakAndThen(text: String, onDone: () -> Unit) {
        if (!ttsReady || text.isBlank()) {
            onDone()
            return
        }
        speechCompletion = onDone
        latestTtsId = SPEECH_ID_CONFIRM
        setTtsSpeaking(true)
        scheduleTtsWatchdog(SPEECH_ID_CONFIRM)
        val result = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, SPEECH_ID_CONFIRM)
        if (result != TextToSpeech.SUCCESS) {
            speechCompletion = null
            setTtsSpeaking(false)
            onDone()
        }
    }

    private fun finishSpeech(utteranceId: String?) {
        if (utteranceId != SPEECH_ID_CONFIRM) return
        val callback = speechCompletion ?: return
        speechCompletion = null
        mainHandler.post {
            if (!isFinishing && !isDestroyed) callback()
        }
    }

    private fun speak(text: String) {
        if (!ttsReady || text.isBlank()) return
        // Never speak while the microphone is open: the recogniser would
        // hear the app's own voice and could treat it as a command. The
        // message is still shown on screen by the caller.
        if (isListening) return
        val utteranceId = "robesma-${++ttsSeq}"
        latestTtsId = utteranceId
        setTtsSpeaking(true)
        scheduleTtsWatchdog(utteranceId)
        val result = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (result != TextToSpeech.SUCCESS) {
            setTtsSpeaking(false)
        }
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

    private enum class VoiceUiState { IDLE, LISTENING, PROCESSING }

    private data class PendingConfirmation(
        val prompt: String,
        val onConfirm: () -> Unit,
        val attemptsLeft: Int,
    )

    private companion object {
        const val STATUS_POLL_MS = 20_000L
        const val VOICE_TAG = "RobesmaVoice"
        const val TTS_SETTLE_MS = 280L
        const val TTS_WATCHDOG_MS = 10_000L
        const val LISTEN_TIMEOUT_MS = 20_000L
        const val PARTIAL_MAX_AGE_MS = 15_000L
        const val SPEECH_ID_CONFIRM = "robesma-confirm"
        const val UNSTABLE_TEXT = "android.speech.extra.UNSTABLE_TEXT"
    }
}
