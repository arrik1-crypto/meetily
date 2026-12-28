package com.meetily.mobile

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricPrompt
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.data.BackupManager
import com.meetily.mobile.data.DeviceProbe
import com.meetily.mobile.data.PickedFile
import com.meetily.mobile.export.ExportFile
import com.meetily.mobile.licences.ModelTerms
import com.meetily.mobile.llm.EngineChoice
import com.meetily.mobile.llm.LocalLlm
import com.meetily.mobile.llm.LocalLlmModels
import com.meetily.mobile.security.AppLock
import com.meetily.mobile.summarize.SummaryTemplates
import com.meetily.mobile.reminders.Reminders
import com.meetily.mobile.security.BackupCrypto
import com.meetily.mobile.security.EndpointApproval
import com.meetily.mobile.security.EndpointCertificate
import com.meetily.mobile.security.EndpointOrigin
import com.meetily.mobile.security.EndpointTrust
import com.meetily.mobile.whisper.CaptureTuning
import com.meetily.mobile.whisper.DiarizationModel
import com.meetily.mobile.whisper.DiarizationModels
import com.meetily.mobile.whisper.VoiceProfileStore
import com.meetily.mobile.whisper.WhisperModels

class SettingsActivity : AppCompatActivity() {

    private lateinit var settings: AppSettings

    private lateinit var useLlmSwitch: MaterialSwitch
    private lateinit var offlineSwitch: MaterialSwitch
    private lateinit var offlineDesc: TextView
    private lateinit var muteSoundsSwitch: MaterialSwitch
    private lateinit var whisperSwitch: MaterialSwitch
    private lateinit var calendarSwitch: MaterialSwitch
    private lateinit var whisperSection: View
    private lateinit var whisperModelStatus: TextView
    private lateinit var modelProgress: LinearProgressIndicator
    private lateinit var manageModelsButton: MaterialButton
    private lateinit var diarizeSwitch: MaterialSwitch
    private lateinit var diarizeSection: View
    private lateinit var diarizeModelStatus: TextView
    private lateinit var diarizeProgress: LinearProgressIndicator
    private lateinit var manageDiarizeButton: MaterialButton
    private lateinit var captureStatus: TextView
    private lateinit var voicesStatus: TextView
    private lateinit var urlInput: EditText
    private lateinit var keyInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var llmSection: View

    private var downloading = false

    /**
     * The switch to Android's speech service was already confirmed on this
     * screen. Kept across recreation: the restored switch state runs the
     * change listener again, and Cancel on a second dialog would undo a
     * choice the user has already made.
     */
    private var systemEngineConfirmed = false

    /**
     * This phone has an offline recognizer the speech service can use
     * (RecognizerChoice.onDeviceOnPhone). It cannot change while the screen
     * is up, so it is asked once.
     */
    private var onDeviceOnPhone = false

    /**
     * The warning for turning "Prefer on-device transcription" off is up and
     * unanswered. Kept across recreation, which takes the dialog away while
     * the switch stays off: the new screen asks again.
     */
    private var offlineOffAsking = false

    /**
     * The saved state is being put back, which runs the switches' listeners.
     * That is not the user turning "Prefer on-device transcription" off, and
     * the engine switch below it is restored later, so what it says at that
     * moment is the stored engine rather than the one on screen. Nor is it a
     * tap on an AI engine ([engineChoice]).
     */
    private var restoringSwitches = false

    /**
     * The AI engine as this screen shows it: wherever this screen asks which
     * one is chosen, it asks here. The private endpoint waits for Save, so
     * its choice is kept across recreation.
     */
    private lateinit var engineChoice: EngineChoice

    /**
     * The voiceprint capture this screen started and still owns. Ended, with
     * nothing saved, when the screen stops or is destroyed (EnrollmentCapture).
     */
    private var enrollment: EnrollmentCapture? = null

    /**
     * Turning the app lock off was confirmed with the unlock on this screen;
     * Save may store it. Kept across recreation for the same reason as
     * [systemEngineConfirmed]: the restored switch runs its listener again.
     */
    private var appLockOffConfirmed = false

    /**
     * Android's PIN page is open over this screen for [askUnlockToSwitchOff]
     * and its answer still to come. Kept across recreation: the restored
     * switch runs its listener again, which must not open a second page.
     */
    private var lockPageOpen = false

    /** A prompt of this screen ended without an unlock (AppLock.asksOnLockPage). */
    private var lockPromptFailed = false

    /**
     * The file the picker made for an encrypted backup while its passphrase
     * is asked for. Kept across recreation, so a rotation (or the process
     * being stopped) asks again rather than leaving that file empty.
     */
    private var pendingEncryptedBackup: Uri? = null

    private val exportBackup =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            uri?.let { writeBackup(it, null) }
        }
    /**
     * Encrypted export: pick the destination FIRST, then ask for the
     * passphrase.
     *
     * It used to run the other way round, holding the passphrase in a field
     * across the picker. The picker is another app, so this activity can be
     * destroyed and recreated behind it — and the field came back null. The
     * callback then quietly did nothing, having already created the
     * destination file: the user was left with a zero-byte file they believed
     * was an encrypted backup of everything.
     */
    private val exportBackupEncrypted =
        registerForActivityResult(
            ActivityResultContracts.CreateDocument("application/octet-stream")
        ) { uri ->
            uri?.let { promptExportPassphrase(it) }
        }
    private val importBackup =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri?.let { readBackup(it) }
        }

    /**
     * "Export library as Markdown": the folder picked here goes straight to
     * LibraryExportRunner, while this screen still holds the picker's
     * grant. The runner holds the access for the length of that one export
     * (so leaving Settings does not cut it off) and gives it back after.
     */
    private val exportLibrary =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
            tree?.let { startLibraryExport(it) }
        }

    /** Which library-export progress updates are read out; see ProgressAnnouncer. */
    private val libraryExportAnnouncer = ProgressAnnouncer()

    private val libraryExportListener = LibraryExportRunner.Listener { state ->
        if (!isFinishing && !isDestroyed) renderLibraryExport(state, live = true)
    }

    // --- Model downloads (owned by ModelDownloadService) --------------------

    private var downloadService: ModelDownloadService? = null
    private var downloadBound = false

    // Looked up once: these were re-resolved on every progress tick.
    private val llmProgress: LinearProgressIndicator by lazy {
        findViewById(R.id.localLlmProgress)
    }
    private val llmStatus: TextView by lazy { findViewById(R.id.localLlmStatus) }

    // Cancel under each section's progress bar: the notification's Cancel,
    // for a phone that does not show Recap's notifications.
    private val whisperCancel: View by lazy { findViewById(R.id.modelDownloadCancel) }
    private val diarizeCancel: View by lazy { findViewById(R.id.diarizeDownloadCancel) }
    private val llmCancel: View by lazy { findViewById(R.id.localLlmDownloadCancel) }

    // The approved server certificate's line under the address field.
    private val certStatus: TextView by lazy { findViewById(R.id.llmCertStatus) }
    private val certForget: View by lazy { findViewById(R.id.llmCertForget) }

    /** The word re-timing model's row (AlignModelRow). */
    private val alignRow: AlignModelRow by lazy {
        AlignModelRow(
            this,
            findViewById(R.id.alignModelStatus),
            findViewById(R.id.alignModelProgress),
            findViewById(R.id.alignModelButton),
            findViewById(R.id.alignModelCancel)
        ) { cancelModelDownload(ModelDownloadService.KIND_ALIGN) }
    }

    // Last state actually rendered, so a repeated value (e.g. the rebind
    // catch-up replay landing on the same percent) costs no layout pass.
    private var lastRenderedKey = ""
    private var lastRenderedPercent = -1

    /** Which download-progress updates are read out; see ProgressAnnouncer. */
    private val downloadAnnouncer = ProgressAnnouncer()

    private val downloadObserver = object : ModelDownloadService.Observer {
        override fun onDownloadProgress(kind: String, key: String, percent: Int) {
            if (isFinishing || isDestroyed) return
            downloading = true
            if (key == lastRenderedKey && percent == lastRenderedPercent) return
            // A new item in the queue: its first update is spoken.
            if (key != lastRenderedKey) downloadAnnouncer.reset()
            lastRenderedKey = key
            lastRenderedPercent = percent
            val announce = downloadAnnouncer.shouldAnnounce(percent)
            if (kind == ModelDownloadService.KIND_ALIGN) {
                alignRow.onProgress(percent)
            } else if (kind == ModelDownloadService.KIND_LLM) {
                val model = LocalLlmModels.byKey(key)
                llmProgress.visibility = View.VISIBLE
                llmProgress.isIndeterminate = percent == 0
                llmProgress.progress = percent
                A11y.setStatusText(
                    llmStatus, downloadingText(kind, key, model.displayName, percent), announce
                )
                renderStopping(kind)
            } else if (kind == ModelDownloadService.KIND_DIARIZE) {
                val model = DiarizationModels.byKey(key)
                diarizeProgress.visibility = View.VISIBLE
                diarizeProgress.isIndeterminate = percent == 0
                diarizeProgress.progress = percent
                A11y.setStatusText(
                    diarizeModelStatus,
                    downloadingText(kind, key, model.displayName, percent),
                    announce
                )
                renderStopping(kind)
            } else {
                val name = com.meetily.mobile.whisper.TranscriptionModels.displayName(key)
                modelProgress.visibility = View.VISIBLE
                modelProgress.isIndeterminate = percent == 0
                modelProgress.progress = percent
                A11y.setStatusText(
                    whisperModelStatus, downloadingText(kind, key, name, percent), announce
                )
                renderStopping(kind)
            }
        }

        override fun onDownloadDone(
            kind: String,
            key: String,
            cancelled: Boolean,
            error: String?
        ) {
            if (isFinishing || isDestroyed) return
            // More items may be queued behind this one; the next item's
            // progress callback re-lights its own section.
            downloading = ModelDownloadService.queuedCount > 0
            lastRenderedKey = ""
            lastRenderedPercent = -1
            when (kind) {
                ModelDownloadService.KIND_LLM -> {
                    llmProgress.visibility = View.GONE
                    llmCancel.visibility = View.GONE
                }
                ModelDownloadService.KIND_DIARIZE -> {
                    diarizeProgress.visibility = View.GONE
                    diarizeCancel.visibility = View.GONE
                }
                ModelDownloadService.KIND_ALIGN -> alignRow.onDone(cancelled, error)
                else -> {
                    modelProgress.visibility = View.GONE
                    whisperCancel.visibility = View.GONE
                }
            }
            // A cancel, or Android's time limit, also drops a re-timing
            // download waiting behind this one; its row then shows what is
            // on the phone again.
            if (kind != ModelDownloadService.KIND_ALIGN) alignRow.refreshWhenSettled()
            // The status line is about to read "<model> downloaded", the
            // change that matters most. Set with no live region up, it was
            // heard only when it landed inside the 100% milestone's brief
            // announcement. A failure has its toast; a cancel was the user's
            // own doing.
            if (!cancelled && error == null && kind != ModelDownloadService.KIND_ALIGN) {
                A11y.announceNextChange(
                    when (kind) {
                        ModelDownloadService.KIND_LLM -> llmStatus
                        ModelDownloadService.KIND_DIARIZE -> diarizeModelStatus
                        else -> whisperModelStatus
                    }
                )
            }
            updateWhisperSection()
            updateLocalLlmStatus()
            if (kind == ModelDownloadService.KIND_LLM && OnDeviceAiSetup.takeJustEnabled()) {
                showOnDeviceAiEnabled()
            }
            if (error != null) {
                Toast.makeText(
                    this@SettingsActivity,
                    getString(R.string.model_download_failed, error),
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        override fun onDownloadQueued(kind: String, key: String) {
            if (isFinishing || isDestroyed) return
            when (kind) {
                ModelDownloadService.KIND_ALIGN -> alignRow.onQueued()
                ModelDownloadService.KIND_LLM ->
                    llmStatus.text = getString(
                        R.string.download_queued_status,
                        LocalLlmModels.byKey(key).displayName
                    )
                ModelDownloadService.KIND_DIARIZE ->
                    diarizeModelStatus.text = getString(
                        R.string.download_queued_status,
                        DiarizationModels.byKey(key).displayName
                    )
                else ->
                    whisperModelStatus.text = getString(
                        R.string.download_queued_status,
                        com.meetily.mobile.whisper.TranscriptionModels.displayName(key)
                    )
            }
        }
    }

    private val downloadConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = (binder as? ModelDownloadService.DownloadBinder)?.service ?: return
            downloadService = svc
            svc.observer = downloadObserver
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            downloadService = null
        }
    }

    override fun onStart() {
        super.onStart()
        // Bind so a download started earlier (or from this screen) reports
        // progress here; downloads themselves live in the service and keep
        // going when this screen is left or the phone sleeps.
        bindService(
            Intent(this, ModelDownloadService::class.java),
            downloadConnection,
            Context.BIND_AUTO_CREATE
        )
        downloadBound = true
        // A library export runs on without this screen; pick its progress
        // (or its final count) up again, silently.
        LibraryExportRunner.listener = libraryExportListener
        renderLibraryExport(LibraryExportRunner.state(), live = false)
        if (!ModelDownloadService.isRunning && downloading) {
            // The download finished while we were away.
            downloading = false
            lastRenderedKey = ""
            lastRenderedPercent = -1
            modelProgress.visibility = View.GONE
            diarizeProgress.visibility = View.GONE
            llmProgress.visibility = View.GONE
            whisperCancel.visibility = View.GONE
            diarizeCancel.visibility = View.GONE
            llmCancel.visibility = View.GONE
            updateWhisperSection()
            updateLocalLlmStatus()
            alignRow.onDone(cancelled = false, error = null)
        }
    }

    override fun onResume() {
        super.onResume()
        // The first-run setup may have turned on-device AI on while this
        // screen was stopped, with no observer attached to hear it; Save
        // would then write the stale switches back over it. Checked here
        // rather than in onStart because a screen recreated while away
        // restores its switches' saved state after onStart.
        if (OnDeviceAiSetup.takeJustEnabled()) showOnDeviceAiEnabled()
        // Another Settings screen, opened over this one from a notification,
        // may have stored the engine since. Save must not leave one in use
        // that this screen does not show.
        showEngine()
        renderRetentionSummary()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // In front again: no PIN page is open over this screen any more,
        // even if no answer came from it (askUnlockToSwitchOff). Not in
        // onResume: a screen turned under that page passes through it.
        if (hasFocus) lockPageOpen = false
    }

    override fun onStop() {
        // A voiceprint capture is on screen or it is not running: the
        // microphone closes and nothing is saved.
        enrollment?.orphan()
        if (LibraryExportRunner.listener === libraryExportListener) LibraryExportRunner.listener = null
        downloadService?.let { if (it.observer === downloadObserver) it.observer = null }
        if (downloadBound) {
            try {
                unbindService(downloadConnection)
            } catch (_: Exception) {
            }
            downloadBound = false
        }
        downloadService = null
        super.onStop()
    }

    override fun onDestroy() {
        // onStop has normally done this; a screen destroyed without it must
        // not leave a capture running either.
        enrollment?.orphan()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeManager.apply(this)
        setContentView(R.layout.activity_settings)
        EdgeToEdge.setUp(this) {
            root(bottom = false)
            list(R.id.edgeScroll)
        }

        settings = AppSettings(this)
        engineChoice = EngineChoice(
            { settings.llmEngine }, { settings.llmEngine = it },
            pending = savedInstanceState?.getBoolean(KEY_ENDPOINT_PENDING, false) ?: false
        )
        if (!ModelDownloadService.isRunning) {
            // Never sweep .part files while the download service is mid-write.
            WhisperModels.cleanPartials(this)
            com.meetily.mobile.whisper.NemoModels.cleanPartials(this)
            DiarizationModels.cleanPartials(this)
            LocalLlmModels.cleanPartials(this)
            com.meetily.mobile.whisper.AlignerModels.cleanPartials(this)
            // A pick parked behind a download that died with the process
            // would otherwise claim "switching when ready" forever.
            PendingModelSelection.clearStale(this)
        }

        findViewById<MaterialToolbar>(R.id.settingsToolbar).setNavigationOnClickListener {
            finish()
        }

        useLlmSwitch = findViewById(R.id.useLlmSwitch)
        offlineSwitch = findViewById(R.id.offlineSwitch)
        offlineDesc = findViewById(R.id.offlineDesc)
        muteSoundsSwitch = findViewById(R.id.muteSoundsSwitch)
        whisperSwitch = findViewById(R.id.whisperSwitch)
        calendarSwitch = findViewById(R.id.calendarSwitch)
        whisperSection = findViewById(R.id.whisperSection)
        whisperModelStatus = findViewById(R.id.whisperModelStatus)
        modelProgress = findViewById(R.id.modelProgress)
        manageModelsButton = findViewById(R.id.manageModelsButton)
        diarizeSwitch = findViewById(R.id.diarizeSwitch)
        diarizeSection = findViewById(R.id.diarizeSection)
        diarizeModelStatus = findViewById(R.id.diarizeModelStatus)
        diarizeProgress = findViewById(R.id.diarizeProgress)
        manageDiarizeButton = findViewById(R.id.manageDiarizeButton)
        urlInput = findViewById(R.id.llmUrlInput)
        keyInput = findViewById(R.id.llmKeyInput)
        modelInput = findViewById(R.id.llmModelInput)
        llmSection = findViewById(R.id.llmSection)

        useLlmSwitch.isChecked = settings.useLlm
        offlineSwitch.isChecked = settings.preferOfflineRecognition
        onDeviceOnPhone = RecognizerChoice.onDeviceOnPhone(this)
        updateOfflineDesc()
        muteSoundsSwitch.isChecked = settings.muteRecognizerSounds
        whisperSwitch.isChecked = settings.transcriptionEngine == "whisper"
        systemEngineConfirmed =
            savedInstanceState?.getBoolean(KEY_SYSTEM_ENGINE_OK, false) ?: false
        offlineOffAsking =
            savedInstanceState?.getBoolean(KEY_OFFLINE_OFF_ASKING, false) ?: false
        diarizeSwitch.isChecked = settings.diarizationEnabled
        findViewById<MaterialSwitch>(R.id.translateSwitch).isChecked = settings.whisperTranslate
        findViewById<MaterialSwitch>(R.id.vadSwitch).isChecked = settings.vadSpeechGate
        findViewById<MaterialSwitch>(R.id.liveTranscriptionSwitch).isChecked =
            settings.liveTranscription
        findViewById<MaterialSwitch>(R.id.autoCheckSwitch).isChecked =
            settings.autoCheckTranscript
        setUpAutoWork()
        setUpLanguages()
        findViewById<android.widget.EditText>(R.id.vocabInput).setText(settings.customVocab)
        findViewById<android.widget.EditText>(R.id.userNameInput).setText(settings.userName)
        findViewById<com.google.android.material.button.MaterialButtonToggleGroup>(
            R.id.textSizeToggle
        ).apply {
            check(
                when (settings.transcriptTextSize) {
                    "small" -> R.id.textSizeSmall
                    "large" -> R.id.textSizeLarge
                    else -> R.id.textSizeMedium
                }
            )
            addOnButtonCheckedListener { _, checkedId, isChecked ->
                if (!isChecked) return@addOnButtonCheckedListener
                settings.transcriptTextSize = when (checkedId) {
                    R.id.textSizeSmall -> "small"
                    R.id.textSizeLarge -> "large"
                    else -> "medium"
                }
            }
        }
        findViewById<View>(R.id.calendarCheckButton).setOnClickListener {
            startActivity(Intent(this, CalendarDiagnosticsActivity::class.java))
        }
        findViewById<View>(R.id.vocabMedicalButton).setOnClickListener {
            appendVocabPreset(com.meetily.mobile.whisper.Vocab.MEDICAL_PRESET)
        }
        findViewById<View>(R.id.vocabLegalButton).setOnClickListener {
            appendVocabPreset(com.meetily.mobile.whisper.Vocab.LEGAL_PRESET)
        }
        findViewById<MaterialSwitch>(R.id.saveAudioSwitch).isChecked = settings.saveAudio
        calendarSwitch.isChecked = settings.calendarPrefill
        setUpNudgeSwitch()
        urlInput.setText(settings.llmBaseUrl)
        keyInput.setText(settings.llmApiKey)
        modelInput.setText(settings.llmModel)
        renderCertificateStatus()
        certForget.setOnClickListener { confirmForgetCertificate() }

        updateLlmSectionVisibility()
        setUpLlmEngine()
        updateWhisperSection()

        setUpThemeToggle()
        useLlmSwitch.setOnCheckedChangeListener { _, _ -> updateLlmSectionVisibility() }
        whisperSwitch.setOnCheckedChangeListener { _, checked ->
            updateWhisperSection()
            if (checked) {
                systemEngineConfirmed = false
                // The first runtime check loads the native library (llama.cpp
                // as well as whisper.cpp), so it runs off the main thread.
                Thread {
                    if (!WhisperModels.isRuntimeAvailable()) {
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            Toast.makeText(this, R.string.whisper_unavailable, Toast.LENGTH_LONG)
                                .show()
                        }
                    }
                }.start()
            } else if (!systemEngineConfirmed) {
                confirmSystemEngine()
            }
        }
        offlineSwitch.setOnCheckedChangeListener { _, checked ->
            updateOfflineDesc()
            if (!restoringSwitches &&
                RecognizerChoice.offNeedsWarning(
                    checked, speechServiceSelected = !whisperSwitch.isChecked
                )
            ) {
                confirmOfflineOff()
            }
        }
        manageModelsButton.setOnClickListener { showModelDialog() }
        whisperCancel.setOnClickListener { cancelModelDownload(ModelDownloadService.KIND_WHISPER) }
        diarizeCancel.setOnClickListener { cancelModelDownload(ModelDownloadService.KIND_DIARIZE) }
        llmCancel.setOnClickListener { cancelModelDownload(ModelDownloadService.KIND_LLM) }
        diarizeSwitch.setOnCheckedChangeListener { _, _ -> updateDiarizeSection() }
        manageDiarizeButton.setOnClickListener { showDiarizeModelDialog() }
        captureStatus = findViewById(R.id.captureStatus)
        updateCaptureStatus()
        findViewById<View>(R.id.micTuningButton).setOnClickListener { showMicTuningDialog() }
        findViewById<View>(R.id.micDeviceButton).setOnClickListener { showMicDeviceDialog() }
        voicesStatus = findViewById(R.id.voicesStatus)
        updateVoicesStatus()
        findViewById<View>(R.id.manageVoicesButton).setOnClickListener { showVoicesDialog() }
        alignRow.bind()

        findViewById<View>(R.id.exportBackupButton).setOnClickListener { showExportChoice() }
        findViewById<View>(R.id.importBackupButton).setOnClickListener {
            try {
                // "*/*" so encrypted .recapbak backups show up alongside zips.
                importBackup.launch("*/*")
            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    getString(
                        R.string.restore_failed,
                        e.message ?: getString(R.string.platform_error_no_picker)
                    ),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        setUpLibraryExport()

        setUpStorageSection()

        appLockOffConfirmed = savedInstanceState?.getBoolean(KEY_LOCK_OFF_OK, false) ?: false
        lockPageOpen = savedInstanceState?.getBoolean(KEY_LOCK_PAGE_OPEN, false) ?: false
        lockPromptFailed =
            savedInstanceState?.getBoolean(KEY_LOCK_PROMPT_FAILED, false) ?: false
        setUpSecuritySection()
        findViewById<View>(R.id.privacyLink).setOnClickListener {
            startActivity(Intent(this, PrivacyActivity::class.java))
        }
        findViewById<View>(R.id.licensesLink).setOnClickListener {
            startActivity(Intent(this, LicensesActivity::class.java))
        }
        findViewById<View>(R.id.termsLink).setOnClickListener {
            startActivity(Intent(this, TermsActivity::class.java))
        }
        findViewById<View>(R.id.reportBugLink).setOnClickListener { askToAttachCrash() }

        findViewById<View>(R.id.saveButton).setOnClickListener { beginSave() }

        // An encrypted backup's passphrase was being asked for when this
        // screen was re-created: ask again for the file the picker made.
        savedInstanceState?.getString(KEY_PENDING_BACKUP)?.let { promptExportPassphrase(Uri.parse(it)) }
    }

    // --- Save -------------------------------------------------------------

    /**
     * One Save's answers about the AI endpoint, gathered by its questions
     * before anything is written ([commitSave]). Back on any question, or a
     * screen re-created on the way, drops it and nothing is saved.
     */
    private class SavePlan(val url: String, var key: String, val origin: EndpointOrigin?) {
        /** The origin the saved key belongs to (llm_api_key_origin). */
        var keyOrigin = ""

        /** "Send automatically" accepted (true) or declined in this Save; null if not asked. */
        var autoSend: Boolean? = null

        /** The plain http notice accepted in this Save (EndpointApproval.Kind.ack), if any. */
        var ack: String? = null

        /** The network to record for the address, if any. */
        var network: String? = null

        /** Forget the network a request was refused on: the question about it was answered. */
        var clearRefused = false

        /** Saved, but this host could not be looked up: said after saving. */
        var unresolvedHost: String? = null

        /** A server certificate approved in this Save (EndpointCertificate.encode). */
        var approveCertificate: String? = null

        /** Said after saving: why the certificate cannot be used, or was not checked. */
        var certificateNotice: String? = null
    }

    /** A Save is asking its questions; another tap waits for it. */
    private var saveInProgress = false

    /**
     * Save, step 1: a key that cannot go in a header is sent back to be
     * typed again, before anything is saved. Checked while the key field
     * can be seen; a key kept from before in a hidden field is refused at
     * use instead (LlmClient), so a Save of unrelated settings is never
     * blocked by a field the user cannot reach.
     */
    private fun beginSave() {
        if (saveInProgress) return
        val url = urlInput.text.toString().trim()
        val key = keyInput.text.toString().trim()
        val keyVisible = useLlmSwitch.isChecked && !engineChoice.onDevice
        if (keyVisible && !EndpointApproval.isValidKey(key)) {
            AlertDialog.Builder(this)
                .setMessage(R.string.endpoint_key_invalid)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            keyInput.requestFocus()
            return
        }
        saveInProgress = true
        askKeyMove(SavePlan(url, key, EndpointOrigin.parse(url)))
    }

    /**
     * Step 2: the stored key goes to a new address only when asked. A key
     * typed on this visit is meant for the address beside it.
     */
    private fun askKeyMove(plan: SavePlan) {
        val origin = plan.origin
        val storedKey = settings.llmApiKey
        val storedOrigin = settings.llmApiKeyOrigin
        if (origin == null ||
            !EndpointApproval.needsKeyQuestion(plan.key, storedKey, storedOrigin, origin.key)
        ) {
            plan.keyOrigin =
                EndpointApproval.keyOriginAfterSave(plan.key, storedKey, storedOrigin, origin?.key)
            checkPlainHttp(plan)
            return
        }
        val from = EndpointOrigin.parse(storedOrigin)
        val (fromLabel, toLabel) =
            if (from != null) EndpointOrigin.labels(from, origin) else storedOrigin to origin.host
        AlertDialog.Builder(this)
            .setTitle(R.string.endpoint_key_move_title)
            .setMessage(
                getString(
                    if (origin.scheme == "http") {
                        R.string.endpoint_key_move_body_http
                    } else {
                        R.string.endpoint_key_move_body
                    },
                    fromLabel, toLabel
                )
            )
            .setPositiveButton(R.string.endpoint_key_move_send) { _, _ ->
                plan.keyOrigin = origin.key
                checkPlainHttp(plan)
            }
            .setNegativeButton(R.string.endpoint_key_move_remove) { _, _ ->
                plan.key = ""
                plan.keyOrigin = ""
                checkPlainHttp(plan)
            }
            .setOnCancelListener { abandonSave() }
            .showSecure() // names the server
    }

    /**
     * Step 3: a plain http address is used only once confirmed here, with
     * the notice for where it leads (EndpointApproval.httpStep). Asked only
     * while it is the endpoint in use; an address saved otherwise stays
     * unconfirmed and is refused until a Save with it in use. A name is
     * looked up off the main thread, for at most [PROBE_TIMEOUT_MS], with
     * the endpoint's fields held meanwhile ([holdEndpointFields]);
     * "localhost" and an IP literal need no lookup.
     * Any other address goes on to the certificate step ([checkCertificate]).
     */
    private fun checkPlainHttp(plan: SavePlan) {
        if (isFinishing || isDestroyed) return
        val origin = plan.origin
        if (!useLlmSwitch.isChecked || engineChoice.onDevice ||
            origin == null || origin.scheme != "http"
        ) {
            checkCertificate(plan)
            return
        }
        EndpointTrust.probeKnown(this, origin)?.let {
            onProbe(plan, origin, it)
            return
        }
        holdEndpointFields(true)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var answered = false
        fun deliver(probe: EndpointTrust.Probe) {
            if (answered) return
            answered = true
            holdEndpointFields(false)
            if (isFinishing || isDestroyed) return
            onProbe(plan, origin, probe)
        }
        val timeout = Runnable {
            deliver(EndpointTrust.Probe(EndpointApproval.ProbeKind.UNRESOLVED, ""))
        }
        handler.postDelayed(timeout, PROBE_TIMEOUT_MS)
        val app = applicationContext
        Thread {
            val probe = EndpointTrust.probe(app, origin)
            runOnUiThread {
                handler.removeCallbacks(timeout)
                deliver(probe)
            }
        }.start()
    }

    private fun onProbe(plan: SavePlan, origin: EndpointOrigin, probe: EndpointTrust.Probe) {
        val step = EndpointApproval.httpStep(
            settings.endpointTrust(), origin.key, probe.kind, probe.network
        )
        when (step) {
            EndpointApproval.HttpStep.NOTHING -> askAutoSend(plan)
            EndpointApproval.HttpStep.REFRESH_NETWORK -> {
                plan.network = probe.network
                askAutoSend(plan)
            }
            EndpointApproval.HttpStep.TELL_UNRESOLVED -> {
                plan.unresolvedHost = origin.host
                askAutoSend(plan)
            }
            EndpointApproval.HttpStep.ASK_LOOPBACK -> confirmPlainHttp(
                plan,
                R.string.endpoint_http_loopback_title,
                getString(R.string.endpoint_http_loopback_body, origin.key),
                R.string.endpoint_http_confirm
            ) { plan.ack = EndpointApproval.Kind.HTTP_LOOPBACK.ack }
            EndpointApproval.HttpStep.ASK_LAN,
            EndpointApproval.HttpStep.ASK_LAN_UNKNOWN_NETWORK -> {
                var body = getString(R.string.endpoint_http_lan_body, origin.key)
                if (step == EndpointApproval.HttpStep.ASK_LAN_UNKNOWN_NETWORK) {
                    body += "\n\n" + getString(R.string.endpoint_http_lan_unknown)
                }
                // Either answer settles a refusal noted on this network.
                plan.clearRefused = true
                confirmPlainHttp(
                    plan, R.string.endpoint_http_lan_title, body, R.string.endpoint_http_lan_confirm
                ) {
                    plan.ack = EndpointApproval.Kind.HTTP_LAN.ack
                    plan.network = probe.network
                }
            }
        }
    }

    /** [onConfirm] on the first button; "Not now" saves the rest and records nothing. */
    private fun confirmPlainHttp(
        plan: SavePlan,
        title: Int,
        body: String,
        confirm: Int,
        onConfirm: () -> Unit
    ) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(body)
            .setPositiveButton(confirm) { _, _ ->
                onConfirm()
                askAutoSend(plan)
            }
            .setNegativeButton(R.string.endpoint_http_not_now) { _, _ -> askAutoSend(plan) }
            .setOnCancelListener { abandonSave() }
            .showSecure() // names the server
    }

    /**
     * Step 3 for https: the certificate of the user's own server on this
     * phone or at a private IP address (EndpointCertificate). Checked while
     * it is the endpoint in use and no approval for it can be read
     * (EndpointApproval.shouldCheckCertificate); any other address, a name
     * included, goes straight on, with no lookup and no connection. The
     * check is up to three handshakes and no request, off the main thread,
     * for at most [CERT_CHECK_TIMEOUT_MS], with the endpoint's fields held
     * meanwhile ([holdEndpointFields]).
     */
    private fun checkCertificate(plan: SavePlan) {
        if (isFinishing || isDestroyed) return
        val origin = plan.origin
        val inUse = useLlmSwitch.isChecked && !engineChoice.onDevice
        if (origin == null || !EndpointApproval.shouldCheckCertificate(
                inUse, origin, settings.endpointTrust(), ::certificateReadable
            )
        ) {
            askAutoSend(plan)
            return
        }
        // "Could not check" is said only for an address changed in this Save.
        val changed = origin.key != settings.llmOriginKey
        holdEndpointFields(true)
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var answered = false
        val slow = Runnable {
            if (!answered && !isFinishing && !isDestroyed) {
                Toast.makeText(this, R.string.endpoint_cert_checking, Toast.LENGTH_SHORT).show()
            }
        }
        lateinit var timeout: Runnable
        fun deliver(found: EndpointCertificate.Found) {
            if (answered) return
            answered = true
            handler.removeCallbacks(slow)
            handler.removeCallbacks(timeout)
            holdEndpointFields(false)
            if (isFinishing || isDestroyed) return
            onCertificate(plan, origin, found, changed)
        }
        timeout = Runnable { deliver(EndpointCertificate.Found.NoAnswer) }
        handler.postDelayed(slow, CERT_CHECK_TOAST_MS)
        handler.postDelayed(timeout, CERT_CHECK_TIMEOUT_MS)
        Thread {
            val found = EndpointCertificate.checkAt(origin.host, origin.port)
            runOnUiThread { deliver(found) }
        }.start()
    }

    /**
     * Save and the fields its plan was read from, held while a check of the
     * address runs off the main thread. The plan already holds the address
     * and key; an edit made meanwhile would be overwritten when the check
     * answers, or not saved, with nothing said.
     */
    private fun holdEndpointFields(hold: Boolean) {
        findViewById<View>(R.id.saveButton).isEnabled = !hold
        urlInput.isEnabled = !hold
        keyInput.isEnabled = !hold
        modelInput.isEnabled = !hold
    }

    private fun onCertificate(
        plan: SavePlan,
        origin: EndpointOrigin,
        found: EndpointCertificate.Found,
        changed: Boolean
    ) {
        val question = EndpointCertificate.question(found, changed)
        if (question == EndpointCertificate.Question.APPROVE && found is EndpointCertificate.Found.Offered) {
            val fingerprint = EndpointCertificate.fingerprint(found.certificate)
            AlertDialog.Builder(this)
                .setTitle(R.string.endpoint_cert_approve_title)
                .setMessage(
                    monospaced(
                        getString(R.string.endpoint_cert_approve_body, origin.key, fingerprint),
                        fingerprint
                    )
                )
                .setPositiveButton(R.string.endpoint_cert_approve_yes) { _, _ ->
                    plan.approveCertificate = EndpointCertificate.encode(found.certificate)
                    askAutoSend(plan)
                }
                // Saves everything else; nothing is approved.
                .setNegativeButton(R.string.platform_lan_not_now) { _, _ -> askAutoSend(plan) }
                .setOnCancelListener { abandonSave() }
                .showSecure() // names the server
            return
        }
        plan.certificateNotice = when (question) {
            EndpointCertificate.Question.UNUSABLE ->
                getString(R.string.endpoint_cert_unusable, origin.key, origin.host)
            EndpointCertificate.Question.NO_ANSWER ->
                getString(R.string.endpoint_cert_unchecked, origin.key)
            else -> null
        }
        askAutoSend(plan)
    }

    /** Whether a stored approval still reads as a certificate. */
    private fun certificateReadable(stored: String): Boolean =
        EndpointCertificate.decode(stored) != null

    /** [text] with each occurrence of [part] (a fingerprint) set in a monospace typeface. */
    private fun monospaced(text: String, part: String): CharSequence {
        val out = android.text.SpannableString(text)
        var at = if (part.isEmpty()) -1 else text.indexOf(part)
        while (at >= 0) {
            out.setSpan(
                android.text.style.TypefaceSpan("monospace"), at, at + part.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            at = text.indexOf(part, at + part.length)
        }
        return out
    }

    /**
     * The certificate approved for the saved address, under the address
     * field, with Forget certificate. It names the origin it is for, so it
     * stays true while the field is edited. Shown whenever one is stored,
     * also when it cannot be read, so it can always be forgotten; nothing
     * stored can keep this screen from opening.
     */
    private fun renderCertificateStatus() {
        try {
            val record = settings.endpointTrust()
            if (record.certificate.isEmpty() || record.origin.isEmpty()) {
                certStatus.visibility = View.GONE
                certForget.visibility = View.GONE
                return
            }
            val certificate = EndpointCertificate.decode(record.certificate)
            certStatus.text = if (certificate == null) {
                getString(R.string.endpoint_cert_status_unreadable, record.origin)
            } else {
                val fingerprint = EndpointCertificate.fingerprint(certificate)
                monospaced(getString(R.string.endpoint_cert_status, record.origin, fingerprint), fingerprint)
            }
            certStatus.visibility = View.VISIBLE
            certForget.visibility = View.VISIBLE
        } catch (_: Exception) {
            certStatus.visibility = View.GONE
            certForget.visibility = View.GONE
        }
    }

    /**
     * Forget certificate: written at once, without Save. It can only make
     * Recap refuse more; a user who forgets and leaves with Back would
     * otherwise still trust the certificate.
     */
    private fun confirmForgetCertificate() {
        val origin = settings.endpointTrust().origin
        AlertDialog.Builder(this)
            .setTitle(R.string.endpoint_cert_forget_title)
            .setMessage(getString(R.string.endpoint_cert_forget_body, origin))
            .setPositiveButton(R.string.endpoint_cert_forget) { _, _ ->
                settings.forgetEndpointCertificate()
                renderCertificateStatus()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .showSecure() // names the server
    }

    /**
     * Step 4: "send automatically" is valid for one address and one engine.
     * When a switch is on and there is no consent for what is being saved,
     * ask, naming the address (EngineChoice.autoSendQuestion). Declining
     * withdraws any consent in the same write.
     */
    private fun askAutoSend(plan: SavePlan) {
        if (isFinishing || isDestroyed) return
        val origin = plan.origin
        val summaries = findViewById<MaterialSwitch>(R.id.autoSummarySwitch)
        val titles = findViewById<MaterialSwitch>(R.id.autoTitleSwitch)
        val question = engineChoice.autoSendQuestion(
            summaries.isChecked, titles.isChecked, useLlmSwitch.isChecked,
            settings.autoSendGranted, settings.autoSendOrigin, origin?.key
        )
        if (question == EndpointApproval.AutoSendQuestion.NONE || origin == null) {
            commitSave(plan)
            return
        }
        val forSummaries = question == EndpointApproval.AutoSendQuestion.SUMMARIES
        AlertDialog.Builder(this)
            .setTitle(
                getString(
                    if (forSummaries) {
                        R.string.auto_summary_endpoint_title
                    } else {
                        R.string.auto_title_endpoint_title
                    },
                    origin.host
                )
            )
            .setMessage(
                getString(
                    if (forSummaries) {
                        R.string.auto_summary_endpoint_body
                    } else {
                        R.string.auto_title_endpoint_body
                    },
                    origin.host
                )
            )
            .setPositiveButton(R.string.auto_summary_endpoint_yes) { _, _ ->
                plan.autoSend = true
                commitSave(plan)
            }
            .setNegativeButton(
                if (forSummaries) R.string.auto_summary_endpoint_no else R.string.auto_title_endpoint_no
            ) { _, _ ->
                plan.autoSend = false
                // Its listener stores the switch at once, as for a tap.
                if (forSummaries) summaries.isChecked = false
                commitSave(plan)
            }
            .setOnCancelListener { abandonSave() }
            .showSecure() // names the server
    }

    /**
     * Step 5: everything is written, the endpoint's part in one edit. The
     * confirmation record is updated at every Save, with AI on or off, so a
     * changed address always loses the old one's confirmation.
     */
    private fun commitSave(plan: SavePlan) {
        saveInProgress = false
        if (isFinishing || isDestroyed) return
        if (keyInput.text.toString().trim() != plan.key) keyInput.setText(plan.key)
        persistAll(plan)
        // Nudge/reminder alarms depend on the just-saved settings: re-armed
        // now, not when a notice below is closed, which a screen re-created
        // meanwhile never does. Best effort: nothing else catches on this
        // thread.
        Thread { runCatching { Reminders.rescheduleAll(applicationContext) } }.start()
        renderCertificateStatus()
        applyEngineVisibility()
        // Each begins by saying the settings were saved, so no toast follows.
        val notice = plan.unresolvedHost?.let { getString(R.string.endpoint_saved_unconfirmed, it) }
            ?: plan.certificateNotice
        if (notice == null) {
            finishSave()
            return
        }
        AlertDialog.Builder(this)
            .setMessage(notice)
            .setPositiveButton(android.R.string.ok, null)
            .setOnDismissListener { if (!isFinishing && !isDestroyed) finishSave(toast = false) }
            .showSecure() // names the server
    }

    /** Back on one of Save's questions: nothing is saved. */
    private fun abandonSave() {
        saveInProgress = false
    }

    private fun finishSave(toast: Boolean = true) {
        if (toast) Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_SHORT).show()
        if (!askLocalNetworkAfterSave()) finish()
    }

    /** The address in the field as an origin; null while it has no usable host. */
    private fun fieldOrigin(): EndpointOrigin? = EndpointOrigin.parse(urlInput.text.toString())

    /**
     * Report a bug: a stored crash report is added only when the user says
     * so, after seeing its date. With none stored, the share opens at once.
     */
    private fun askToAttachCrash() {
        val crash = com.meetily.mobile.diag.CrashLog.latestReport(this)
        if (crash == null) {
            shareBugReport(null)
            return
        }
        val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
            .format(java.util.Date(com.meetily.mobile.diag.CrashLog.reportTimeMs(crash)))
        AlertDialog.Builder(this)
            .setTitle(R.string.bug_report_attach_title)
            .setMessage(getString(R.string.bug_report_attach_message, date))
            .setPositiveButton(R.string.bug_report_attach_yes) { _, _ -> shareBugReport(crash) }
            .setNegativeButton(R.string.bug_report_attach_no) { _, _ -> shareBugReport(null) }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    /** The bug-report draft in the share sheet, with [crash] at its end when given. */
    private fun shareBugReport(crash: java.io.File?) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.bug_report_subject))
            putExtra(
                Intent.EXTRA_TEXT,
                com.meetily.mobile.diag.CrashLog.bugReportText(this@SettingsActivity, crash)
            )
        }
        com.meetily.mobile.export.MeetingShareFile.clearAll(this)
        startActivity(Intent.createChooser(send, getString(R.string.report_bug)))
    }

    /** A local network question is under way; Save waits for it. */
    private var localNetworkAsking = false

    private val localNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            localNetworkAsking = false
            if (granted) {
                finish()
            } else {
                // Saved before the question, so a screen re-created meanwhile
                // names the same host.
                val host = LocalNetworkUi.hostOf(settings.llmBaseUrl).orEmpty()
                LocalNetworkUi.showPermissionDialog(
                    this, getString(R.string.platform_lan_denied, host)
                ) { finish() }
            }
        }

    /**
     * Android 17, with a build targeting it: an AI endpoint on the local
     * network is reachable only with the local network permission, so saving
     * one asks for it. True when that question took over closing the screen.
     * Never true while the build targets 36 (LocalNetworkUi.applies).
     */
    private fun askLocalNetworkAfterSave(): Boolean {
        if (localNetworkAsking) return true
        if (!LocalNetworkUi.applies(this) || LocalNetworkUi.granted(this)) return false
        if (!settings.useLlm || engineChoice.onDevice) return false
        val url = settings.llmBaseUrl
        if (LocalNetworkUi.hostOf(url) == null) return false
        localNetworkAsking = true
        Thread {
            // A name is looked up, as EndpointGuard does before each request.
            val kind = LocalNetworkUi.endpointKind(url)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (com.meetily.mobile.security.LocalNetworkAccess.shouldRequest(
                        applies = true, granted = LocalNetworkUi.granted(this), kind = kind
                    )
                ) {
                    try {
                        localNetworkPermission.launch(
                            com.meetily.mobile.security.LocalNetworkAccess.PERMISSION
                        )
                        return@runOnUiThread
                    } catch (_: Exception) {
                    }
                }
                localNetworkAsking = false
                finish()
            }
        }.start()
        return true
    }

    /**
     * The Storage screen and the automatic clean-up rule. The rule is not a
     * Save-button setting: choosing one shows what its first run would
     * delete and is saved only on yes (RetentionUi).
     */
    private fun setUpStorageSection() {
        findViewById<View>(R.id.settingsStorageButton).setOnClickListener {
            startActivity(Intent(this, StorageActivity::class.java))
        }
        findViewById<View>(R.id.settingsTrashButton).setOnClickListener {
            startActivity(Intent(this, TrashActivity::class.java))
        }
        findViewById<View>(R.id.settingsRetentionButton).setOnClickListener {
            RetentionUi.choose(this) { if (!isFinishing && !isDestroyed) renderRetentionSummary() }
        }
    }

    /** Data: "Export library as Markdown" and its Stop button. */
    private fun setUpLibraryExport() {
        findViewById<View>(R.id.exportLibraryButton).setOnClickListener {
            try {
                exportLibrary.launch(null)
            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    getString(
                        R.string.export_failed,
                        e.message ?: getString(R.string.platform_error_no_picker)
                    ),
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        findViewById<View>(R.id.exportLibraryCancel).setOnClickListener {
            // Stops between meetings; the files already written stay.
            LibraryExportRunner.cancel()
        }
    }

    private fun startLibraryExport(tree: Uri) {
        if (!LibraryExportRunner.start(this, tree)) {
            Toast.makeText(this, R.string.export_library_running, Toast.LENGTH_SHORT).show()
            return
        }
        libraryExportAnnouncer.reset()
        renderLibraryExport(LibraryExportRunner.state(), live = true)
    }

    /**
     * The export's progress, Stop button and final count. [live] is true for
     * a change the run just made, which may be spoken (the start, a step of
     * ProgressAnnouncer, stopping, the result); a re-render when the screen
     * comes back is silent.
     */
    private fun renderLibraryExport(state: LibraryExportRunner.State, live: Boolean) {
        val button = findViewById<View>(R.id.exportLibraryButton)
        val stop = findViewById<View>(R.id.exportLibraryCancel)
        val bar = findViewById<LinearProgressIndicator>(R.id.exportLibraryProgress)
        val status = findViewById<TextView>(R.id.exportLibraryStatus)
        button.isEnabled = !state.running
        stop.visibility = if (state.running && !state.cancelling) View.VISIBLE else View.GONE
        if (!state.running) {
            bar.visibility = View.GONE
            val result = state.result
            if (result == null) {
                status.visibility = View.GONE
            } else {
                status.visibility = View.VISIBLE
                A11y.setStatusText(status, LibraryExportRunner.message(this, result), live)
            }
            return
        }
        bar.visibility = View.VISIBLE
        status.visibility = View.VISIBLE
        val percent = if (state.total > 0) state.done * 100 / state.total else -1
        bar.isIndeterminate = percent < 0
        if (percent >= 0) bar.progress = percent
        val text = when {
            state.cancelling -> getString(R.string.export_library_stopping)
            state.total <= 0 -> getString(R.string.export_library_listing)
            // The meeting being written now, counting from 1.
            else -> getString(
                R.string.export_library_progress, minOf(state.done + 1, state.total), state.total
            )
        }
        val announce = live && if (state.cancelling) {
            status.text.toString() != text
        } else {
            libraryExportAnnouncer.shouldAnnounce(percent)
        }
        A11y.setStatusText(status, text, announce)
    }

    /** On every resume too: the Storage screen can change the rule. */
    private fun renderRetentionSummary() {
        // With a batch the daily run held back for review, which Storage
        // and clean-up opens: its notification may never have shown.
        val pending = RetentionUi.pendingNote(this)
        val summary = RetentionUi.summary(this, RetentionRunner.rule(this))
        findViewById<TextView>(R.id.settingsRetentionSummary).text =
            if (pending == null) summary else summary + "\n" + pending
    }

    /**
     * Spoken language (Transcription) and summary language (Summaries).
     * Saved the moment one is picked, like the text-size toggle: a choice
     * made in a dialog has no view state for persistAll to read back.
     */
    private fun setUpLanguages() {
        val spoken = findViewById<MaterialButton>(R.id.languageSpokenButton)
        val summary = findViewById<MaterialButton>(R.id.languageSummaryButton)
        fun render() {
            val spokenName = LanguagePicker.spokenLabel(this, settings.spokenLanguage)
            spoken.text = spokenName
            spoken.contentDescription = getString(R.string.language_spoken_button_desc, spokenName)
            val summaryName = LanguagePicker.summaryLabel(this, settings.summaryLanguage)
            summary.text = summaryName
            summary.contentDescription =
                getString(R.string.language_summary_button_desc, summaryName)
        }
        render()
        spoken.setOnClickListener {
            LanguagePicker.show(
                this,
                getString(R.string.language_spoken_title),
                getString(R.string.language_auto),
                com.meetily.mobile.data.MeetingLanguage.AUTO,
                settings.spokenLanguage
            ) { value ->
                settings.spokenLanguage = value
                render()
            }
        }
        A11y.labelClick(spoken, getString(R.string.language_change_spoken))
        summary.setOnClickListener {
            LanguagePicker.show(
                this,
                getString(R.string.language_summary_title),
                getString(R.string.language_same_as_meeting),
                com.meetily.mobile.summarize.OutputLanguage.SAME,
                settings.summaryLanguage
            ) { value ->
                settings.summaryLanguage = value
                render()
            }
        }
        A11y.labelClick(summary, getString(R.string.language_change_summary))
    }

    /**
     * Automatic post-meeting work: the charging qualifier for the accuracy
     * pass, and the automatic summary with its style and timing.
     */
    private fun setUpAutoWork() {
        val autoCheck = findViewById<MaterialSwitch>(R.id.autoCheckSwitch)
        val charging = findViewById<MaterialSwitch>(R.id.autoCheckChargingSwitch)
        charging.isChecked = settings.autoCheckWhileChargingOnly
        charging.isEnabled = autoCheck.isChecked
        autoCheck.setOnCheckedChangeListener { _, on -> charging.isEnabled = on }

        val autoTitle = findViewById<MaterialSwitch>(R.id.autoTitleSwitch)
        autoTitle.isChecked = settings.autoTitleFromTranscript
        // The offline title needs no consent, but the endpoint refinement
        // shares the auto-summary's gate and had no way to be granted from
        // here, so on the endpoint engine it silently never ran.
        autoTitle.setOnCheckedChangeListener { _, on ->
            if (on) confirmEndpointTitles()
        }

        val autoSummary = findViewById<MaterialSwitch>(R.id.autoSummarySwitch)
        val styleButton =
            findViewById<com.google.android.material.button.MaterialButton>(
                R.id.autoSummaryStyleButton
            )
        val whenButton =
            findViewById<com.google.android.material.button.MaterialButton>(
                R.id.autoSummaryWhenButton
            )

        fun renderAutoSummary() {
            val on = autoSummary.isChecked
            styleButton.isEnabled = on
            whenButton.isEnabled = on
            val template = SummaryTemplates.allWithCustom(this)
                .firstOrNull { it.key == settings.autoSummaryTemplate }
            styleButton.text = getString(
                R.string.setting_auto_summary_style,
                template?.label(this) ?: getString(R.string.template_general)
            )
            whenButton.text = getString(
                R.string.setting_auto_summary_when,
                getString(
                    if (settings.autoSummaryWhen == "charging") {
                        R.string.auto_summary_when_charging
                    } else {
                        R.string.auto_summary_when_end
                    }
                )
            )
        }

        autoSummary.isChecked = settings.autoSummarize
        renderAutoSummary()
        autoSummary.setOnCheckedChangeListener { _, on ->
            if (on && !confirmEndpointSummaries()) {
                autoSummary.isChecked = false
                return@setOnCheckedChangeListener
            }
            settings.autoSummarize = on
            renderAutoSummary()
        }
        styleButton.setOnClickListener {
            val templates = SummaryTemplates.allWithCustom(this)
            val current = templates
                .indexOfFirst { it.key == settings.autoSummaryTemplate }
                .coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle(R.string.setting_auto_summary_style_title)
                .setSingleChoiceItems(
                    templates.map { it.label(this) }.toTypedArray(), current
                ) { dialog, which ->
                    settings.autoSummaryTemplate = templates[which].key
                    renderAutoSummary()
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .showSecure() // lists the user's own styles
        }
        whenButton.setOnClickListener {
            val keys = arrayOf("end", "charging")
            val labels = arrayOf(
                getString(R.string.auto_summary_when_end),
                getString(R.string.auto_summary_when_charging)
            )
            AlertDialog.Builder(this)
                .setTitle(R.string.setting_auto_summary_when_title)
                .setSingleChoiceItems(
                    labels, keys.indexOf(settings.autoSummaryWhen).coerceAtLeast(0)
                ) { dialog, which ->
                    settings.autoSummaryWhen = keys[which]
                    renderAutoSummary()
                    dialog.dismiss()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /**
     * An automatic summary against an endpoint would send the full text of
     * every meeting to it with the user never pressing anything. That needs
     * saying out loud once for each address, naming it, and re-saying if
     * the engine or the address changes. Asked here only for the saved
     * address (EndpointApproval.switchAsks) and engine: with no usable
     * address in the field, one not saved yet, or the endpoint only chosen
     * and not saved ([engineChoice]), nothing is asked or granted, and the
     * Save that stores them asks (askAutoSend).
     */
    private fun confirmEndpointSummaries(): Boolean {
        if (engineChoice.onDevice || engineChoice.pending) return true
        val origin = fieldOrigin() ?: return true
        if (!EndpointApproval.switchAsks(
                origin.key, settings.llmOriginKey, settings.autoSendConsentFor(origin.key)
            )
        ) {
            return true
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.auto_summary_endpoint_title, origin.host))
            .setMessage(getString(R.string.auto_summary_endpoint_body, origin.host))
            .setPositiveButton(R.string.auto_summary_endpoint_yes) { _, _ ->
                settings.grantAutoSend(origin.key)
                settings.autoSummarize = true
                findViewById<MaterialSwitch>(R.id.autoSummarySwitch).isChecked = true
            }
            .setNegativeButton(android.R.string.cancel, null)
            .showSecure() // names the server
        return false
    }

    /**
     * The endpoint half of "name meetings from the transcript": it sends the
     * transcript to the endpoint unprompted, so it asks like the
     * auto-summary does, and only for what is saved. Declining keeps
     * the switch on — titles are then taken on the device only — and is
     * remembered for that address, so Save does not ask again.
     */
    private fun confirmEndpointTitles() {
        if (engineChoice.onDevice || engineChoice.pending) return
        val origin = fieldOrigin() ?: return
        if (!EndpointApproval.switchAsks(
                origin.key, settings.llmOriginKey, settings.autoSendConsentFor(origin.key)
            )
        ) {
            return
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.auto_title_endpoint_title, origin.host))
            .setMessage(getString(R.string.auto_title_endpoint_body, origin.host))
            .setPositiveButton(R.string.auto_summary_endpoint_yes) { _, _ ->
                settings.grantAutoSend(origin.key)
            }
            .setNegativeButton(R.string.auto_title_endpoint_no) { _, _ ->
                settings.declineAutoSend(origin.key)
            }
            .showSecure() // names the server
    }

    /**
     * Turning the on-device engine off hands meetings to Android's speech
     * service, which on most phones is Google's and may send the audio to its
     * servers, and which leaves no recording to re-transcribe. Said once per
     * switch-off; Cancel or Back puts the switch back. The cloud half of the
     * warning is dropped only when the phone's offline recognizer is both
     * preferred and available, the test RecordingService makes for the
     * session (RecognizerChoice); a phone that has none is told so.
     */
    private fun confirmSystemEngine() {
        AlertDialog.Builder(this)
            .setTitle(R.string.privacy_system_engine_title)
            .setMessage(RecognizerChoice.warningRes(offlineSwitch.isChecked, onDeviceOnPhone))
            .setPositiveButton(R.string.privacy_system_engine_confirm) { _, _ ->
                systemEngineConfirmed = true
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                whisperSwitch.isChecked = true
            }
            .setOnCancelListener { whisperSwitch.isChecked = true }
            .show()
    }

    /** What this phone will do with "Prefer on-device transcription" as it stands. */
    private fun updateOfflineDesc() {
        offlineDesc.setText(
            RecognizerChoice.descriptionRes(offlineSwitch.isChecked, onDeviceOnPhone)
        )
    }

    /**
     * Turning "Prefer on-device transcription" off while Android's speech
     * service is the engine lets it send the audio to its servers. The
     * switch had no confirmation of its own, and the engine's may have said
     * only that the phone's offline model would be used, so the servers
     * could go unnamed. The same warning as [confirmSystemEngine]; Cancel or
     * Back puts the switch back on.
     */
    private fun confirmOfflineOff() {
        offlineOffAsking = true
        AlertDialog.Builder(this)
            .setTitle(R.string.privacy_system_engine_title)
            .setMessage(RecognizerChoice.warningRes(preferOffline = false, onDeviceOnPhone))
            .setPositiveButton(R.string.privacy_system_engine_confirm) { _, _ ->
                offlineOffAsking = false
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                offlineOffAsking = false
                offlineSwitch.isChecked = true
            }
            .setOnCancelListener {
                offlineOffAsking = false
                offlineSwitch.isChecked = true
            }
            .show()
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        restoringSwitches = true
        try {
            super.onRestoreInstanceState(savedInstanceState)
            // The toggle comes back as it was left; the engine may have been
            // stored by the first-run setup since (OnDeviceAiSetup).
            showEngine()
        } finally {
            restoringSwitches = false
        }
        updateOfflineDesc()
        // The warning that was up when the screen was re-created, asked
        // again now that both switches are back as they were.
        if (offlineOffAsking) {
            offlineOffAsking = false
            if (RecognizerChoice.offNeedsWarning(
                    offlineSwitch.isChecked, speechServiceSelected = !whisperSwitch.isChecked
                )
            ) {
                confirmOfflineOff()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_SYSTEM_ENGINE_OK, systemEngineConfirmed)
        outState.putBoolean(KEY_OFFLINE_OFF_ASKING, offlineOffAsking)
        outState.putBoolean(KEY_LOCK_OFF_OK, appLockOffConfirmed)
        outState.putBoolean(KEY_LOCK_PAGE_OPEN, lockPageOpen)
        outState.putBoolean(KEY_LOCK_PROMPT_FAILED, lockPromptFailed)
        outState.putBoolean(KEY_ENDPOINT_PENDING, engineChoice.pending)
        pendingEncryptedBackup?.let { outState.putString(KEY_PENDING_BACKUP, it.toString()) }
    }

    private fun persistAll(plan: SavePlan) {
        settings.useLlm = useLlmSwitch.isChecked
        settings.preferOfflineRecognition = offlineSwitch.isChecked
        settings.muteRecognizerSounds = muteSoundsSwitch.isChecked
        settings.transcriptionEngine =
            if (whisperSwitch.isChecked) "whisper" else "system"
        settings.calendarPrefill = calendarSwitch.isChecked
        settings.meetingNudges = findViewById<MaterialSwitch>(R.id.nudgeSwitch).isChecked
        settings.diarizationEnabled = diarizeSwitch.isChecked
        settings.whisperTranslate =
            findViewById<MaterialSwitch>(R.id.translateSwitch).isChecked
        settings.vadSpeechGate = findViewById<MaterialSwitch>(R.id.vadSwitch).isChecked
        settings.liveTranscription =
            findViewById<MaterialSwitch>(R.id.liveTranscriptionSwitch).isChecked
        settings.autoCheckTranscript =
            findViewById<MaterialSwitch>(R.id.autoCheckSwitch).isChecked
        settings.autoCheckWhileChargingOnly =
            findViewById<MaterialSwitch>(R.id.autoCheckChargingSwitch).isChecked
        settings.autoTitleFromTranscript =
            findViewById<MaterialSwitch>(R.id.autoTitleSwitch).isChecked
        settings.customVocab =
            findViewById<android.widget.EditText>(R.id.vocabInput).text.toString().trim()
        settings.userName =
            findViewById<android.widget.EditText>(R.id.userNameInput).text.toString().trim()
        settings.saveAudio = findViewById<MaterialSwitch>(R.id.saveAudioSwitch).isChecked
        // Before the edit below: a change of engine withdraws the consent to
        // send automatically, and that edit stores the one given in this Save.
        engineChoice.save()
        // Address, key, the key's origin, the automatic-send answer, the
        // plain http confirmation and the approved certificate in one edit
        // (AppSettings.saveEndpoint). A stored certificate that cannot be
        // read is dropped here (EndpointApproval.withCertificate).
        val originKey = plan.origin?.key.orEmpty()
        settings.saveEndpoint(
            plan.url, plan.key, plan.keyOrigin, plan.autoSend, originKey,
            EndpointApproval.withCertificate(
                EndpointApproval.afterSave(
                    settings.endpointTrust(), originKey, plan.ack, plan.network, plan.clearRefused
                ),
                plan.approveCertificate,
                ::certificateReadable
            )
        )
        settings.llmModel = modelInput.text.toString().trim()
        settings.localOnlyLlm = findViewById<MaterialSwitch>(R.id.localOnlySwitch).isChecked
        // Neither protection is saved as off while its switch still waits
        // for the unlock (askUnlockToSwitchOff). Screenshot hiding is stored
        // the moment that unlock is given, so one still stored as on here
        // was not confirmed.
        val screenLock = { AppLock.canUseLock(this) }
        val lockOn = findViewById<MaterialSwitch>(R.id.appLockSwitch).isChecked
        if (!AppLock.offNeedsUnlock(settings.appLock, lockOn, appLockOffConfirmed, screenLock)) {
            settings.appLock = lockOn
        }
        val secureOn = findViewById<MaterialSwitch>(R.id.secureScreenSwitch).isChecked
        if (!AppLock.offNeedsUnlock(settings.secureScreen, secureOn, false, screenLock)) {
            settings.secureScreen = secureOn
        }
    }

    private val nudgePermissions =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { grants ->
            if (grants[android.Manifest.permission.READ_CALENDAR] != true) {
                findViewById<MaterialSwitch>(R.id.nudgeSwitch).isChecked = false
                Toast.makeText(this, R.string.nudges_need_calendar, Toast.LENGTH_LONG).show()
            }
        }

    private fun setUpNudgeSwitch() {
        val nudgeSwitch = findViewById<MaterialSwitch>(R.id.nudgeSwitch)
        nudgeSwitch.isChecked = settings.meetingNudges
        nudgeSwitch.setOnCheckedChangeListener { _, checked ->
            if (!checked) return@setOnCheckedChangeListener
            val wanted = mutableListOf(android.Manifest.permission.READ_CALENDAR)
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                wanted.add(android.Manifest.permission.POST_NOTIFICATIONS)
            }
            val missing = wanted.filter {
                ContextCompat.checkSelfPermission(this, it) !=
                    PackageManager.PERMISSION_GRANTED
            }
            if (missing.isNotEmpty()) {
                try {
                    nudgePermissions.launch(missing.toTypedArray())
                } catch (_: Exception) {
                }
            }
        }
    }

    // --- AI engine (endpoint vs on-device) ----------------------------------

    private fun setUpLlmEngine() {
        showEngine()
        val toggle = findViewById<MaterialButtonToggleGroup>(R.id.llmEngineToggle)
        toggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || restoringSwitches) return@addOnButtonCheckedListener
            // The automatic-send switches stay as they are. A change of
            // engine withdraws the consent for them, so the Save that puts
            // the endpoint in use asks again (askAutoSend); a switch must
            // not show on while its work quietly stands down.
            engineChoice.choose(onDevice = checkedId == R.id.engineLocal)
            applyEngineVisibility()
        }
        findViewById<View>(R.id.manageLlmButton).setOnClickListener {
            showLlmModelDialog()
        }
        updateLocalLlmStatus()
    }

    /** The toggle and the section below it, as [engineChoice] has them. */
    private fun showEngine() {
        findViewById<MaterialButtonToggleGroup>(R.id.llmEngineToggle).check(
            if (engineChoice.onDevice) R.id.engineLocal else R.id.engineEndpoint
        )
        applyEngineVisibility()
    }

    private fun applyEngineVisibility() {
        val local = engineChoice.onDevice
        findViewById<View>(R.id.localLlmSection).visibility =
            if (local) View.VISIBLE else View.GONE
        findViewById<View>(R.id.endpointSection).visibility =
            if (local) View.GONE else View.VISIBLE
        // The toggle shows it as chosen, and it is not in use yet.
        findViewById<View>(R.id.enginePendingNote).visibility =
            if (engineChoice.pending) View.VISIBLE else View.GONE
    }

    /**
     * The first-run setup just turned on-device AI on behind this screen
     * (OnDeviceAiSetup). Shown on the switches, or Save would write their
     * old state back over it. An endpoint chosen here and not saved yet
     * stays chosen, and still waits for Save.
     */
    private fun showOnDeviceAiEnabled() {
        if (settings.useLlm) useLlmSwitch.isChecked = true
        showEngine()
    }

    private fun updateLocalLlmStatus() {
        val model = LocalLlmModels.byKey(settings.localLlmModel)
        llmStatus.text = withPendingNote(
            ModelDownloadService.KIND_LLM,
            if (LocalLlmModels.isDownloaded(this, model)) {
                getString(R.string.model_status_downloaded, model.displayName)
            } else {
                getString(R.string.model_status_missing, model.displayName)
            }
        )
    }

    private fun showLlmModelDialog() {
        ModelPickerSheet.show(
            this,
            getString(R.string.manage_llm_models),
            entriesProvider = {
                LocalLlmModels.ALL.map { model ->
                    ModelPickerSheet.Entry(
                        key = model.key,
                        title = model.displayName,
                        meta = pendingMeta(
                            ModelDownloadService.KIND_LLM,
                            model.key,
                            getString(
                                R.string.model_card_meta,
                                model.sizeMb,
                                getString(R.string.model_lang_multi),
                                "GGUF"
                            )
                        ),
                        downloaded = LocalLlmModels.isDownloaded(this, model),
                        selected = settings.localLlmModel == model.key,
                        licence = ModelTerms.pickerLine(this, model.key),
                        fit = DeviceProbe.verdict(this, model.fitNeed)
                    )
                }
            },
            onPick = { key ->
                // Switching frees the loaded model (in select) so the next
                // generation loads the new one — but only once it is on disk.
                pickModel(ModelDownloadService.KIND_LLM, LocalLlmModels.byKey(key).key)
            },
            onDelete = { entry ->
                if (!deleteBlockedByDownload(ModelDownloadService.KIND_LLM, entry.key)) {
                    // Deleting the active model: drop the loaded instance first.
                    val wasSelected = settings.localLlmModel == entry.key
                    if (wasSelected) LocalLlm.release()
                    LocalLlmModels.delete(this, LocalLlmModels.byKey(entry.key))
                    if (wasSelected) {
                        reselectAfterDelete(
                            ModelDownloadService.KIND_LLM,
                            entry.key,
                            LocalLlmModels.ALL
                                .filter { LocalLlmModels.isDownloaded(this, it) }
                                .map { it.key }
                        )
                    }
                    updateLocalLlmStatus()
                }
            },
            onDeleteAll = {
                if (!deleteBlockedByDownload(ModelDownloadService.KIND_LLM)) {
                    LocalLlm.release()
                    LocalLlmModels.deleteAll(this)
                    updateLocalLlmStatus()
                }
            }
        )
    }

    // --- Security -----------------------------------------------------------

    private fun setUpSecuritySection() {
        val appLockSwitch = findViewById<MaterialSwitch>(R.id.appLockSwitch)
        val secureScreenSwitch = findViewById<MaterialSwitch>(R.id.secureScreenSwitch)
        val localOnlySwitch = findViewById<MaterialSwitch>(R.id.localOnlySwitch)
        appLockSwitch.isChecked = settings.appLock
        secureScreenSwitch.isChecked = settings.secureScreen
        localOnlySwitch.isChecked = settings.localOnlyLlm
        val screenLock = { AppLock.canUseLock(this) }
        appLockSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                // Back on: switching it off again asks again.
                appLockOffConfirmed = false
                if (!AppLock.canUseLock(this)) {
                    appLockSwitch.isChecked = false
                    Toast.makeText(this, R.string.app_lock_unavailable, Toast.LENGTH_LONG).show()
                }
            } else if (
                AppLock.offNeedsUnlock(settings.appLock, checked, appLockOffConfirmed, screenLock)
            ) {
                askUnlockToSwitchOff(appLockSwitch)
            }
        }
        // Window flags are otherwise only decided at activity creation, so
        // reflect the toggle immediately — on every screen that is already
        // open, not just this one. Applying it here alone left the library
        // and any open meeting underneath still capturable for the rest of
        // their lives, while the UI said the protection was on.
        secureScreenSwitch.setOnCheckedChangeListener { _, checked ->
            if (AppLock.offNeedsUnlock(settings.secureScreen, checked, false, screenLock)) {
                // Stays on, on every screen, until the unlock is given.
                askUnlockToSwitchOff(secureScreenSwitch)
                return@setOnCheckedChangeListener
            }
            settings.secureScreen = checked
            AppLock.applySecureFlagToAll()
        }
    }

    /**
     * Switching the app lock or screenshot hiding off asks for the unlock
     * the lock screen asks for (LockActivity), so a moment with Recap open,
     * such as the half minute after its owner leaves it, is not enough to
     * remove either for good. [switch] is the one just moved; it goes back
     * on when the unlock is cancelled or fails.
     *
     * One answer settles both switches ([settleProtectionSwitches]): the
     * prompt lives across a rotation, and its answer then reaches the
     * screen that replaced this one. So does Android's PIN page, which asks
     * instead where Android 10's prompt cannot (AppLock.asksOnLockPage).
     */
    private fun askUnlockToSwitchOff(switch: MaterialSwitch) {
        // The PIN page asks already, and its answer settles this switch too.
        if (lockPageOpen) return
        // The lock screen is about to cover this screen (it was restored
        // after its process ended) and asks itself: no second prompt
        // under it.
        if (AppLock.shouldLock(this)) {
            switch.isChecked = true
            return
        }
        val title = getString(R.string.lock_confirm_off_title)
        if (AppLock.openLockPage(this, lockPage, title, null, lockPromptFailed)) {
            lockPageOpen = true
            return
        }
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: BiometricPrompt.AuthenticationResult
                ) {
                    settleProtectionSwitches(unlocked = true)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    lockPromptFailed = true
                    settleWithoutUnlock()
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setAllowedAuthenticators(AppLock.authenticators())
            .build()
        try {
            prompt.authenticate(info)
        } catch (_: Exception) {
            // The prompt could not be shown: nothing was confirmed.
            settleProtectionSwitches(unlocked = false)
        }
    }

    /**
     * The answer from Android's PIN page. Registered after this screen's
     * other launchers: an answer finds its launcher by their order, also
     * when Recap was updated while a picker was open.
     */
    private val lockPage =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { answer ->
            lockPageOpen = false
            if (answer.resultCode == RESULT_OK) {
                // The page may have been open for longer than the app lock
                // waits, and the user has just unlocked.
                AppLock.noteUnlocked()
                settleProtectionSwitches(unlocked = true)
            } else {
                settleWithoutUnlock()
            }
        }

    /**
     * Cancelled or failed: the switches go back on. Unless the screen lock
     * was removed while this was up: then there is nothing to ask for, and
     * the lock itself stands open.
     */
    private fun settleWithoutUnlock() =
        settleProtectionSwitches(unlocked = !AppLock.canUseLock(this))

    /**
     * The answer to [askUnlockToSwitchOff], for each protection that is
     * saved as on with its switch off: confirmed when [unlocked], otherwise
     * the switch goes back on.
     */
    private fun settleProtectionSwitches(unlocked: Boolean) {
        if (isFinishing || isDestroyed) return
        val appLockSwitch = findViewById<MaterialSwitch>(R.id.appLockSwitch)
        val secureScreenSwitch = findViewById<MaterialSwitch>(R.id.secureScreenSwitch)
        if (!appLockSwitch.isChecked && settings.appLock && !appLockOffConfirmed) {
            // Saved with the rest by Save, as the switch always was.
            if (unlocked) appLockOffConfirmed = true else appLockSwitch.isChecked = true
        }
        if (!secureScreenSwitch.isChecked && settings.secureScreen) {
            if (unlocked) {
                settings.secureScreen = false
                AppLock.applySecureFlagToAll()
            } else {
                secureScreenSwitch.isChecked = true
            }
        }
    }

    private var suppressThemeListener = false

    private fun setUpThemeToggle() {
        val toggle = findViewById<MaterialButtonToggleGroup>(R.id.themeToggle)
        suppressThemeListener = true
        toggle.check(
            when (settings.themeMode) {
                "light" -> R.id.themeLight
                "dark" -> R.id.themeDark
                else -> R.id.themeSystem
            }
        )
        suppressThemeListener = false
        toggle.addOnButtonCheckedListener { group, checkedId, isChecked ->
            if (!isChecked || suppressThemeListener) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.themeLight -> "light"
                R.id.themeDark -> "dark"
                else -> "system"
            }
            if (mode == settings.themeMode) return@addOnButtonCheckedListener
            // Model downloads live in ModelDownloadService, so the recreate
            // this triggers no longer orphans them.
            settings.themeMode = mode
            // Posted: setDefaultNightMode recreates this activity, and doing
            // that from inside the toggle-group's checked-change dispatch
            // (especially with FLAG_SECURE windows) can flicker or wedge.
            group.post { ThemeManager.applyNightMode(mode) }
        }
    }

    private fun updateLlmSectionVisibility() {
        llmSection.visibility = if (useLlmSwitch.isChecked) View.VISIBLE else View.GONE
    }

    private fun showExportChoice() {
        AlertDialog.Builder(this)
            .setTitle(R.string.backup_encrypt_title)
            .setMessage(R.string.backup_encrypt_message)
            .setPositiveButton(R.string.backup_encrypt_yes) { _, _ ->
                try {
                    exportBackupEncrypted.launch(getString(R.string.backup_enc_file_name))
                } catch (e: Exception) {
                    Toast.makeText(
                        this,
                        getString(
                            R.string.backup_failed,
                            e.message ?: getString(R.string.platform_error_no_picker)
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            .setNegativeButton(R.string.backup_plain) { _, _ ->
                try {
                    exportBackup.launch(getString(R.string.backup_file_name))
                } catch (e: Exception) {
                    Toast.makeText(
                        this,
                        getString(
                            R.string.backup_failed,
                            e.message ?: getString(R.string.platform_error_no_picker)
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            .show()
    }

    private fun promptExportPassphrase(destination: Uri) {
        val pass = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = getString(R.string.backup_passphrase_new_hint, BackupCrypto.MIN_PASSPHRASE_CHARS)
        }
        val repeat = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = getString(R.string.backup_passphrase_repeat_hint)
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
            addView(pass)
            addView(repeat)
        }
        pendingEncryptedBackup = destination
        // The destination file already exists by now: the picker made it.
        // Every way out of this question other than a backup written into
        // it removes that file (or says to), so an empty file is never left
        // looking like a backup, which is the failure this reordering
        // exists to remove. A file that was there before, picked to be
        // written over, is left as it is.
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.backup_encrypt_yes)
            .setView(container)
            // Set again once shown, so a passphrase that is too short or
            // does not match keeps the question up rather than ending it.
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel) { _, _ -> abandonEncryptedBackup(destination) }
            // Back, or a tap outside: the same as Cancel.
            .setOnCancelListener { abandonEncryptedBackup(destination) }
            .showSecure() // the passphrase is typed here
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            val p = pass.text.toString()
            when {
                // New backups only: a restore takes whatever passphrase
                // its backup was written under.
                !BackupCrypto.isLongEnough(p) -> pass.error =
                    getString(R.string.backup_passphrase_short, BackupCrypto.MIN_PASSPHRASE_CHARS)
                p != repeat.text.toString() -> repeat.error = getString(R.string.backup_passphrase_mismatch)
                else -> {
                    pendingEncryptedBackup = null
                    dialog.dismiss()
                    writeBackup(destination, p.toCharArray())
                }
            }
        }
    }

    /**
     * The encrypted backup's passphrase was not given: the empty file the
     * picker made for it is deleted, or, when its provider refuses, the
     * user is told to delete it. A file that holds something was there
     * before and is kept (ExportFile.isEmpty).
     */
    private fun abandonEncryptedBackup(destination: Uri) {
        pendingEncryptedBackup = null
        val app = applicationContext
        Thread {
            val message = when {
                !ExportFile.isEmpty(app, destination) -> R.string.backup_cancelled_kept
                deleteDocument(app, destination) -> R.string.backup_cancelled
                else -> R.string.backup_cancelled_empty
            }
            runOnUiThread { Toast.makeText(app, message, Toast.LENGTH_LONG).show() }
        }.start()
    }

    /** Deletes the document [uri] names; false when its provider would not. */
    private fun deleteDocument(context: Context, uri: Uri): Boolean = try {
        android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri)
    } catch (_: Exception) {
        false
    }

    private fun writeBackup(uri: Uri, passphrase: CharArray?) {
        // The application's context throughout: an export with audio runs
        // for minutes, and its result still has to show (and a failed one
        // still has to be cleared up) once this screen has closed.
        val app = applicationContext
        Thread {
            var begun = false
            val error = try {
                ExportFile.open(app, uri)?.use {
                    val out = ExportFile.Watched(it) { begun = true }
                    if (passphrase != null) {
                        BackupManager.exportEncrypted(app, out, passphrase)
                    } else {
                        BackupManager.export(app, out)
                    }
                } ?: throw RuntimeException(app.getString(R.string.platform_error_no_destination))
                null
            } catch (e: Exception) {
                e.message ?: app.getString(R.string.platform_error_unknown)
            }
            // What a failed export wrote is not a backup, yet a plain zip cut
            // short can still restore as if it were whole: it goes, or the
            // user is told it is incomplete. When nothing was written, only
            // an empty file goes: any other was there before.
            val leftover = error != null && (begun || ExportFile.isEmpty(app, uri))
            val removed = leftover && deleteDocument(app, uri)
            val message = when {
                error == null -> app.getString(R.string.backup_done)
                removed || !leftover -> app.getString(R.string.backup_failed, error)
                else -> app.getString(R.string.backup_failed_partial, error)
            }
            runOnUiThread {
                Toast.makeText(
                    app, message, if (error == null) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
                ).show()
            }
        }.start()
    }

    private fun readBackup(uri: Uri) {
        // Off the main thread: for a cloud document (Drive and the like),
        // opening the stream blocks until the provider has downloaded the
        // file, and a backup carries every meeting's audio — long enough for
        // the app-not-responding dialog if it ran here.
        Toast.makeText(this, R.string.restore_reading, Toast.LENGTH_SHORT).show()
        Thread {
            var error: String? = null
            val encrypted = try {
                PickedFile.open(this, uri)?.use { BackupManager.sniffEncrypted(it) }
                    ?: throw RuntimeException(getString(R.string.platform_error_read_failed))
            } catch (e: Exception) {
                // A file that cannot even be opened is a failure to report,
                // not a hint that it is unencrypted.
                error = e.message ?: getString(R.string.platform_error_unknown)
                false
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when {
                    error != null -> Toast.makeText(
                        this, getString(R.string.restore_failed, error), Toast.LENGTH_LONG
                    ).show()
                    encrypted -> promptRestorePassphrase(uri)
                    else -> doRestore(uri, null)
                }
            }
        }.start()
    }

    private fun promptRestorePassphrase(uri: Uri) {
        val pass = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = getString(R.string.backup_passphrase_hint)
        }
        val container = android.widget.FrameLayout(this).apply {
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
            addView(pass)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.restore_passphrase_title)
            .setMessage(R.string.restore_passphrase_message)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                // The whole backup is read before anything is asked, which
                // for a large one takes a while with nothing else to show.
                Toast.makeText(this, R.string.restore_reading, Toast.LENGTH_SHORT).show()
                doRestore(uri, pass.text.toString().toCharArray())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .showSecure() // the passphrase is typed here
    }

    /**
     * Reads the whole backup before anything is written (BackupManager.
     * inspect), then asks what has to be asked. A plain zip is always
     * confirmed first, with what it holds: it carries no proof of who made
     * it, and a file put in an encrypted backup's place must not restore
     * as if it were that backup. A wrong passphrase shows here, before any
     * question.
     */
    private fun doRestore(uri: Uri, passphrase: CharArray?) {
        Thread {
            var found: BackupManager.Found? = null
            val error = try {
                found = PickedFile.open(this, uri)?.use {
                    BackupManager.inspect(this, it, passphrase)
                } ?: throw RuntimeException(getString(R.string.platform_error_read_failed))
                null
            } catch (e: Exception) {
                restoreError(e)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val backup = found
                when {
                    error != null || backup == null -> Toast.makeText(
                        this,
                        getString(
                            R.string.restore_failed,
                            error ?: getString(R.string.platform_error_unknown)
                        ),
                        Toast.LENGTH_LONG
                    ).show()
                    backup.encrypted -> askKeepOrReplace(uri, passphrase, backup)
                    else -> AlertDialog.Builder(this)
                        .setTitle(R.string.restore_plain_title)
                        .setMessage(
                            getString(R.string.restore_plain_message, backup.meetings, backup.files)
                        )
                        .setPositiveButton(R.string.backup_import) { _, _ ->
                            askKeepOrReplace(uri, passphrase, backup)
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }
        }.start()
    }

    /**
     * When some of the backup's meetings are on this phone too, asks
     * whether the backup's copies replace them before anything is written:
     * a replaced meeting loses every change made here since the backup,
     * with no undo. Replace then reaches the meetings counted in [found]
     * and no others (BackupManager.import).
     */
    private fun askKeepOrReplace(uri: Uri, passphrase: CharArray?, found: BackupManager.Found) {
        val onPhone = found.onPhone.size
        if (onPhone == 0) {
            runRestore(uri, passphrase, found, replaceExisting = false)
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.restore_conflict_title)
            .setMessage(
                resources.getQuantityString(R.plurals.restore_conflict_message, onPhone, onPhone)
            )
            // Keeping is the answer that loses nothing.
            .setPositiveButton(R.string.restore_keep_phone) { _, _ ->
                runRestore(uri, passphrase, found, replaceExisting = false)
            }
            .setNegativeButton(R.string.restore_replace) { _, _ ->
                runRestore(uri, passphrase, found, replaceExisting = true)
            }
            .setNeutralButton(android.R.string.cancel, null)
            .show()
    }

    /** Why reading or restoring a backup failed, for "Restore failed: …". */
    private fun restoreError(e: Exception): String = when (e) {
        is BackupCrypto.WrongPassphraseException -> getString(R.string.restore_wrong_passphrase)
        is BackupCrypto.UnreadableException -> getString(R.string.restore_unreadable)
        is BackupManager.OutOfSpaceException -> getString(R.string.restore_no_space)
        is BackupManager.TooManyEntriesException -> getString(R.string.restore_too_many)
        is BackupManager.ChangedException -> getString(R.string.restore_changed)
        else -> e.message ?: getString(R.string.platform_error_unknown)
    }

    private fun runRestore(
        uri: Uri,
        passphrase: CharArray?,
        found: BackupManager.Found,
        replaceExisting: Boolean
    ) {
        Thread {
            var result = BackupManager.Restored(0, 0)
            val error = try {
                result = PickedFile.open(this, uri)?.use {
                    BackupManager.import(this, it, passphrase, found, replaceExisting)
                } ?: throw RuntimeException(getString(R.string.platform_error_read_failed))
                // Restored reminders have no alarm armed yet. Those already
                // due are not posted: the restore marked them delivered
                // (BackupManager), so a backup cannot put up notifications
                // of its own the moment it lands. Best effort: the restore
                // itself succeeded.
                try {
                    Reminders.rescheduleAll(applicationContext)
                } catch (_: Exception) {
                }
                null
            } catch (e: Exception) {
                restoreError(e)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (error == null) {
                    // A partly-restored backup has to say so. Reporting only
                    // the successes is how a user comes to trust an archive
                    // that is missing pieces.
                    var message = if (result.skipped > 0) {
                        getString(R.string.restore_done_skipped, result.meetings, result.skipped)
                    } else {
                        getString(R.string.restore_done, result.meetings)
                    }
                    if (result.keptOnPhone > 0) {
                        message += "\n" + resources.getQuantityString(
                            R.plurals.restore_kept_phone, result.keptOnPhone, result.keptOnPhone
                        )
                    }
                    if (result.voiceProfiles > 0) {
                        // Profiles name speakers in later meetings on their
                        // own, so a backup never adds one unannounced.
                        message += "\n\n" + resources.getQuantityString(
                            R.plurals.restore_voices_added, result.voiceProfiles, result.voiceProfiles
                        )
                    }
                    if (result.leftInTrash > 0) {
                        // Deleted here since the backup was made, and left
                        // in Recently deleted (BackupManager): the place to
                        // restore them from.
                        message += "\n\n" + resources.getQuantityString(
                            R.plurals.trash_restore_left, result.leftInTrash, result.leftInTrash
                        )
                    }
                    if (result.leftInTrash > 0 || result.voiceProfiles > 0) {
                        // Too much for a toast, which shows two lines.
                        val dialog = AlertDialog.Builder(this)
                            .setMessage(message)
                            .setPositiveButton(android.R.string.ok, null)
                        if (result.leftInTrash > 0) {
                            dialog.setNeutralButton(R.string.trash_storage_open_desc) { _, _ ->
                                startActivity(Intent(this, TrashActivity::class.java))
                            }
                        }
                        dialog.show()
                    } else {
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    }
                } else {
                    Toast.makeText(
                        this, getString(R.string.restore_failed, error), Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    private fun updateWhisperSection() {
        whisperSection.visibility = if (whisperSwitch.isChecked) View.VISIBLE else View.GONE
        val key = settings.whisperModel
        val name = com.meetily.mobile.whisper.TranscriptionModels.displayName(key)
        whisperModelStatus.text = withPendingNote(
            ModelDownloadService.KIND_WHISPER,
            if (com.meetily.mobile.whisper.TranscriptionModels.isDownloaded(this, key)) {
                getString(R.string.model_status_downloaded, name)
            } else {
                getString(R.string.model_status_missing, name)
            }
        )
        // Translate and custom vocabulary are Whisper features: RecordingService
        // passes translate=false and vocabPrompt=null whenever a NeMo model is
        // loaded, and AudioFileImporter does the same. Both controls stayed
        // fully interactive with no hint of that, so a Parakeet user could set
        // a translate toggle and a page of vocabulary and have every word of
        // it ignored, silently, for the life of the install.
        findViewById<View>(R.id.whisperOnlyNote).visibility =
            if (com.meetily.mobile.whisper.TranscriptionModels.isNemo(key)) {
                View.VISIBLE
            } else {
                View.GONE
            }
        updateDiarizeSection()
    }

    private fun updateDiarizeSection() {
        diarizeSection.visibility = if (diarizeSwitch.isChecked) View.VISIBLE else View.GONE
        // Not left to the app's start alone: that runs on another thread,
        // and the legacy model's file may have been deleted here since.
        DiarizationModels.retireLegacySelection(this)
        val model = DiarizationModels.byKey(settings.diarizationModel)
        diarizeModelStatus.text = withPendingNote(
            ModelDownloadService.KIND_DIARIZE,
            if (DiarizationModels.isDownloaded(this, model)) {
                getString(R.string.model_status_downloaded, model.displayName)
            } else {
                getString(R.string.model_status_missing, model.displayName)
            }
        )
    }

    private fun showModelDialog() {
        // Whisper family first, then the NVIDIA NeMo models (Parakeet /
        // Nemotron) served through sherpa-onnx — one sheet, one selection.
        ModelPickerSheet.show(
            this,
            getString(R.string.manage_models),
            entriesProvider = {
                com.meetily.mobile.whisper.TranscriptionModels.offeredKeys(this).map { key ->
                    ModelPickerSheet.Entry(
                        key = key,
                        title = com.meetily.mobile.whisper.TranscriptionModels
                            .displayName(key),
                        meta = pendingMeta(
                            ModelDownloadService.KIND_WHISPER,
                            key,
                            com.meetily.mobile.whisper.TranscriptionModels.metaLine(this, key)
                        ),
                        downloaded = com.meetily.mobile.whisper.TranscriptionModels
                            .isDownloaded(this, key),
                        selected = settings.whisperModel == key,
                        licence = ModelTerms.pickerLine(this, key),
                        fit = DeviceProbe.verdict(
                            this,
                            com.meetily.mobile.whisper.TranscriptionModels.fitNeedOrNull(key)
                        ),
                        replacedBody = R.string.delete_replaced_model_body.takeIf {
                            com.meetily.mobile.whisper.NemoModels.byKeyOrNull(key)?.legacy == true
                        }
                    )
                }
            },
            onPick = { key ->
                // A model that still has to download becomes the live
                // selection only when it is on disk (ModelDownloadService
                // applies it); until then recordings keep the working one.
                pickModel(ModelDownloadService.KIND_WHISPER, key)
            },
            onDelete = { entry ->
                if (!deleteBlockedByDownload(ModelDownloadService.KIND_WHISPER, entry.key)) {
                    val nemo = com.meetily.mobile.whisper.NemoModels.byKeyOrNull(entry.key)
                    if (nemo != null) {
                        com.meetily.mobile.whisper.NemoModels.delete(this, nemo)
                    } else {
                        WhisperModels.delete(this, WhisperModels.byKey(entry.key))
                    }
                    if (settings.whisperModel == entry.key) {
                        reselectAfterDelete(
                            ModelDownloadService.KIND_WHISPER,
                            entry.key,
                            com.meetily.mobile.whisper.TranscriptionModels.offeredKeys(this)
                                .filter {
                                    com.meetily.mobile.whisper.TranscriptionModels
                                        .isReady(this, it)
                                }
                        )
                    }
                    updateWhisperSection()
                }
            },
            onDeleteAll = {
                if (!deleteBlockedByDownload(ModelDownloadService.KIND_WHISPER)) {
                    WhisperModels.deleteAll(this)
                    com.meetily.mobile.whisper.NemoModels.deleteAll(this)
                    updateWhisperSection()
                }
            }
        )
    }

    // --- Voice profiles -----------------------------------------------------

    private fun updateVoicesStatus() {
        val count = VoiceProfileStore.load(this).size
        voicesStatus.text = getString(R.string.voices_status, count)
    }

    private fun showVoicesDialog() {
        val profiles = VoiceProfileStore.load(this)
        val labels = mutableListOf(getString(R.string.enroll_voice))
        for (profile in profiles) {
            labels.add(getString(R.string.voice_row, profile.name, profile.samples))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.setting_voices)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    startEnrollment()
                } else {
                    confirmDeleteVoice(profiles[which - 1].name)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .showSecure() // lists people's names
    }

    private fun confirmDeleteVoice(name: String) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.voice_delete_confirm, name))
            .setPositiveButton(R.string.delete) { _, _ -> deleteVoice(name) }
            .setNegativeButton(android.R.string.cancel, null)
            .showSecure() // names the person
    }

    /**
     * Deletes the voice, and says so when it, or some of the speech kept
     * with it, is still there. A second try takes up what the first left,
     * also once the name is off the list (VoiceProfileStore.delete).
     */
    private fun deleteVoice(name: String) {
        val gone = VoiceProfileStore.delete(this, name)
        updateVoicesStatus()
        if (gone) return
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.voice_delete_failed, name))
            .setPositiveButton(R.string.voice_delete_again) { _, _ -> deleteVoice(name) }
            .setNegativeButton(android.R.string.cancel, null)
            .showSecure() // names the person
    }

    private fun startEnrollment() {
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Toast.makeText(this, R.string.enroll_needs_mic, Toast.LENGTH_LONG).show()
            return
        }
        val dModel = DiarizationModels.byKey(settings.diarizationModel)
        if (!DiarizationModels.isDownloaded(this, dModel)) {
            Toast.makeText(this, R.string.enroll_needs_model, Toast.LENGTH_LONG).show()
            return
        }
        if (RecordingService.isRunning) {
            Toast.makeText(this, R.string.enroll_wait_recording, Toast.LENGTH_LONG).show()
            return
        }
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            hint = getString(R.string.voice_name_hint)
        }
        val container = android.widget.FrameLayout(this).apply {
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.enroll_voice)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotBlank()) recordEnrollment(name)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .showSecure() // the person's name is typed here
    }

    /**
     * Voiceprint capture with an explicit start: the dialog shows the
     * read-aloud script first, the mic goes hot only when "Start voiceprint
     * recording" is tapped, and a countdown bar drains over the 15-second
     * window so it's obvious when recording is live and how long remains.
     *
     * The capture is this screen's ([enrollment]): leaving or re-creating
     * the screen ends it and saves nothing.
     */
    private fun recordEnrollment(name: String) {
        val dModel = DiarizationModels.byKey(settings.diarizationModel)
        val modelPath = DiarizationModels.fileFor(this, dModel).absolutePath
        val capture = EnrollmentCapture()
        enrollment = capture
        // A fixed read-aloud script beats improvised speech for voiceprints:
        // continuous, phonetically varied audio with no dead air.
        val density = resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val countdown = com.google.android.material.progressindicator
            .LinearProgressIndicator(this).apply {
                max = 100
                progress = 100
                trackCornerRadius = (2 * density).toInt()
                visibility = View.GONE
            }
        val content = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, 0)
            addView(
                android.widget.TextView(this@SettingsActivity).apply {
                    text = getString(R.string.enroll_read_hint)
                    setTextColor(
                        com.google.android.material.color.MaterialColors.getColor(
                            this, com.google.android.material.R.attr.colorOnSurfaceVariant
                        )
                    )
                    textSize = 13f
                }
            )
            addView(
                android.widget.TextView(this@SettingsActivity).apply {
                    text = getString(R.string.enroll_script)
                    setBackgroundResource(R.drawable.bg_field)
                    val inner = (14 * density).toInt()
                    setPadding(inner, inner, inner, inner)
                    setTextColor(
                        com.google.android.material.color.MaterialColors.getColor(
                            this, com.google.android.material.R.attr.colorOnSurface
                        )
                    )
                    textSize = 16f
                    setLineSpacing(4 * density, 1f)
                }.also { script ->
                    val lp = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    lp.topMargin = (10 * density).toInt()
                    script.layoutParams = lp
                }
            )
            addView(
                countdown,
                android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (14 * density).toInt() }
            )
        }
        // Null click listeners: the real handlers are attached after show()
        // so the buttons don't auto-dismiss the dialog.
        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.enroll_title, name))
            .setView(content)
            .setCancelable(false)
            .setPositiveButton(R.string.enroll_start, null)
            .setNegativeButton(android.R.string.cancel, null)
            .showSecure() // names the person
        val actionButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            capture.discard()
            // Not yet recording: nothing will dismiss the dialog for us.
            if (!capture.isStarted) {
                if (enrollment === capture) enrollment = null
                dialog.dismiss()
            }
        }
        val ticker = android.os.Handler(mainLooper)
        actionButton.setOnClickListener {
            if (!capture.start()) {
                capture.finish() // second tap = "Done"
                return@setOnClickListener
            }
            // Fifteen seconds of reading aloud with no touch: a screen
            // timeout as short as that would stop this screen and end the
            // capture unsaved (onStop). On until the dialog closes.
            content.keepScreenOn = true
            actionButton.text = getString(R.string.enroll_stop)
            countdown.visibility = View.VISIBLE
            val startedAt = android.os.SystemClock.elapsedRealtime()
            ticker.post(object : Runnable {
                override fun run() {
                    if (capture.stopped || isFinishing || isDestroyed) return
                    val elapsed =
                        android.os.SystemClock.elapsedRealtime() - startedAt
                    countdown.progress =
                        (100 - elapsed * 100 / ENROLL_MS).toInt().coerceIn(0, 100)
                    if (elapsed < ENROLL_MS) ticker.postDelayed(this, 150)
                }
            })
            startEnrollmentCapture(name, dModel.key, modelPath, capture, dialog)
        }
    }

    private fun startEnrollmentCapture(
        name: String,
        modelKey: String,
        modelPath: String,
        capture: EnrollmentCapture,
        dialog: AlertDialog
    ) {
        Thread {
            var saved = false
            try {
                val sampleRate = 16_000
                val minBuffer = android.media.AudioRecord.getMinBufferSize(
                    sampleRate,
                    android.media.AudioFormat.CHANNEL_IN_MONO,
                    android.media.AudioFormat.ENCODING_PCM_FLOAT
                )
                val audio = FloatArray((sampleRate * ENROLL_MS / 1000L).toInt())
                var filled = 0
                val record = android.media.AudioRecord(
                    android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    android.media.AudioFormat.CHANNEL_IN_MONO,
                    android.media.AudioFormat.ENCODING_PCM_FLOAT,
                    maxOf(minBuffer, sampleRate * 4)
                )
                // Released whatever happens in between: an exception from
                // startRecording or read used to leave the microphone to the
                // finalizer.
                try {
                    if (record.state == android.media.AudioRecord.STATE_INITIALIZED) {
                        record.startRecording()
                        val frame = FloatArray(sampleRate / 10)
                        val startedAt = android.os.SystemClock.elapsedRealtime()
                        while (capture.keepsReading(
                                filled, audio.size,
                                android.os.SystemClock.elapsedRealtime() - startedAt, ENROLL_MS
                            )
                        ) {
                            val n = record.read(
                                frame, 0, frame.size,
                                android.media.AudioRecord.READ_BLOCKING
                            )
                            if (EnrollmentCapture.readFailed(n)) break
                            if (n == 0) continue
                            val count = minOf(n, audio.size - filled)
                            System.arraycopy(frame, 0, audio, filled, count)
                            filled += count
                        }
                    }
                } finally {
                    try {
                        record.stop()
                    } catch (_: Throwable) {
                        // Never started, or already dead: release still runs.
                    }
                    try {
                        record.release()
                    } catch (_: Throwable) {
                    }
                }
                // Cancelled recordings, and ones whose screen has gone, are
                // dropped here, never embedded.
                if (capture.mayStillSave && EnrollmentCapture.enoughAudio(filled, sampleRate)) {
                    val embedder = com.meetily.mobile.whisper.SherpaEmbedder
                        .create(modelPath, modelKey)
                    if (embedder != null) {
                        try {
                            val captured = audio.copyOf(filled)
                            embedder.embed(captured)?.let { embedding ->
                                // Embedding takes a while, and Cancel or the
                                // screen going away in that time still rules
                                // the save out: asked again, for good, as
                                // the last step before the write.
                                if (capture.claimSave()) {
                                    // Banking the audio lets the profile
                                    // roll over to future speaker models.
                                    saved = VoiceProfileStore.addSample(
                                        this, name, embedding, modelKey, captured
                                    )
                                }
                            }
                        } finally {
                            embedder.release()
                        }
                    }
                }
            } catch (_: Throwable) {
            }
            val outcome = capture.outcome(saved)
            runOnUiThread {
                if (enrollment === capture) enrollment = null
                if (!isFinishing && !isDestroyed) {
                    try {
                        dialog.dismiss()
                    } catch (_: Exception) {
                    }
                    updateVoicesStatus()
                }
                // Through the application rather than this screen, which may
                // be gone by now: a profile that was saved is always
                // reported, and so is a capture that ended because the
                // screen went away.
                outcome.messageRes?.let { res ->
                    Toast.makeText(
                        applicationContext,
                        if (outcome == EnrollmentCapture.Outcome.SAVED) getString(res, name)
                        else getString(res),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.apply {
            this.name = "voice-enroll"
            start()
        }
    }

    // --- Whisper capture tuning -------------------------------------------

    private fun updateCaptureStatus() {
        val tuning = when (settings.micSource) {
            CaptureTuning.SOURCE_FARFIELD -> getString(R.string.tuning_farfield)
            CaptureTuning.SOURCE_RAW -> getString(R.string.tuning_raw)
            else -> getString(R.string.tuning_default)
        }
        val deviceKey = settings.micDevice
        val device = when {
            deviceKey == CaptureTuning.DEVICE_AUTO -> getString(R.string.device_auto)
            else -> {
                val connected = CaptureTuning.findPreferred(this, deviceKey)
                if (connected != null) {
                    CaptureTuning.deviceLabel(connected)
                } else {
                    getString(
                        R.string.device_not_connected,
                        CaptureTuning.nameFromKey(deviceKey)
                    )
                }
            }
        }
        captureStatus.text = getString(R.string.capture_status, tuning, device)
    }

    private fun showMicTuningDialog() {
        val rawSupported = CaptureTuning.unprocessedSupported(this)
        val labels = arrayOf(
            getString(R.string.tuning_default),
            getString(R.string.tuning_farfield),
            if (rawSupported) getString(R.string.tuning_raw)
            else getString(R.string.tuning_raw_unsupported)
        )
        val checked = CaptureTuning.SOURCE_KEYS.indexOf(settings.micSource)
            .coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.mic_tuning_button)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                settings.micSource = CaptureTuning.SOURCE_KEYS[which]
                updateCaptureStatus()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showMicDeviceDialog() {
        val devices = CaptureTuning.inputDevices(this)
        val labels = mutableListOf(getString(R.string.device_auto))
        val keys = mutableListOf(CaptureTuning.DEVICE_AUTO)
        for (device in devices) {
            labels.add(CaptureTuning.deviceLabel(device))
            keys.add(CaptureTuning.deviceKey(device))
        }
        // Same matching as the recorder uses, so a key saved by an older
        // version (no address) still highlights its row.
        val checked = com.meetily.mobile.whisper.MicDeviceKeys
            .indexOf(keys, settings.micDevice).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.mic_device_button)
            .setSingleChoiceItems(labels.toTypedArray(), checked) { dialog, which ->
                settings.micDevice = keys[which]
                updateCaptureStatus()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .showSecure() // a headset is often named after its owner
    }

    private fun showDiarizeModelDialog() {
        ModelPickerSheet.show(
            this,
            getString(R.string.diarize_manage),
            entriesProvider = {
                DiarizationModels.offered(this).map { model ->
                    ModelPickerSheet.Entry(
                        key = model.key,
                        title = model.displayName,
                        meta = pendingMeta(
                            ModelDownloadService.KIND_DIARIZE,
                            model.key,
                            getString(
                                R.string.model_card_meta,
                                model.approxSizeMb,
                                // The language is in each model's name.
                                getString(R.string.platform_model_speaker_id),
                                "sherpa-onnx"
                            )
                        ),
                        downloaded = DiarizationModels.isDownloaded(this, model),
                        selected = settings.diarizationModel == model.key,
                        licence = ModelTerms.pickerLine(this, model.key),
                        fit = DeviceProbe.verdict(this, model.fitNeed),
                        replacedBody = R.string.delete_replaced_speaker_model_body.takeIf { model.legacy }
                    )
                }
            },
            onPick = { key ->
                val model = DiarizationModels.byKey(key)
                val profiles = DiarizationModels.leftBehind(
                    VoiceProfileStore.load(this),
                    model.key,
                    inUse = model.key == settings.diarizationModel &&
                        DiarizationModels.isDownloaded(this, model)
                )
                if (profiles.isEmpty()) {
                    applyDiarizeModelPick(model)
                } else {
                    // Voiceprints don't transfer between speaker models on
                    // their own — tell the user what will convert (banked
                    // audio) and what needs re-enrolling before switching.
                    val convertible = profiles.count {
                        VoiceProfileStore.hasStoredAudio(this, it.name)
                    }
                    val manual = profiles.size - convertible
                    val body = buildString {
                        append(getString(R.string.voice_switch_intro))
                        if (convertible > 0) {
                            append("\n\n")
                            append(
                                getString(
                                    R.string.voice_switch_auto,
                                    convertible, profiles.size
                                )
                            )
                        }
                        if (manual > 0) {
                            append("\n\n")
                            append(getString(R.string.voice_switch_reenroll, manual))
                        }
                    }
                    AlertDialog.Builder(this)
                        .setTitle(R.string.voice_switch_title)
                        .setMessage(body)
                        .setPositiveButton(R.string.voice_switch_go) { _, _ ->
                            applyDiarizeModelPick(model)
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            },
            onDelete = { entry ->
                if (!deleteBlockedByDownload(ModelDownloadService.KIND_DIARIZE, entry.key)) {
                    DiarizationModels.delete(this, DiarizationModels.byKey(entry.key))
                    if (settings.diarizationModel == entry.key) {
                        reselectAfterDelete(
                            ModelDownloadService.KIND_DIARIZE,
                            entry.key,
                            DiarizationModels.ALL
                                .filter { DiarizationModels.isDownloaded(this, it) }
                                .map { it.key }
                        )
                    }
                    updateDiarizeSection()
                }
            },
            onDeleteAll = {
                if (!deleteBlockedByDownload(ModelDownloadService.KIND_DIARIZE)) {
                    DiarizationModels.deleteAll(this)
                    updateDiarizeSection()
                }
            }
        )
    }

    /** Merges a starter glossary into the vocabulary field (deduped). */
    private fun appendVocabPreset(preset: List<String>) {
        val input = findViewById<android.widget.EditText>(R.id.vocabInput)
        val merged = com.meetily.mobile.whisper.Vocab
            .withPreset(input.text.toString(), preset)
        if (merged != input.text.toString().trim()) {
            input.setText(merged)
            input.setSelection(input.text.length)
            Toast.makeText(this, R.string.vocab_preset_added, Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Cancel under [kind]'s progress bar: the same as the notification's
     * Cancel (the download running and those waiting behind it stop; what
     * was downloaded is kept for next time), which a phone with Recap's
     * notifications turned off never shows. The section says the download
     * is stopping until the service reports it has.
     */
    private fun cancelModelDownload(kind: String) {
        val svc = downloadService
        if (svc != null) {
            svc.requestCancel()
        } else {
            // Not bound yet: the notification's own route.
            try {
                startService(
                    Intent(this, ModelDownloadService::class.java)
                        .setAction(ModelDownloadService.ACTION_CANCEL)
                )
            } catch (_: Exception) {
            }
        }
        if (kind == ModelDownloadService.KIND_ALIGN) {
            alignRow.onStopping()
            return
        }
        downloadCancel(kind).visibility = View.GONE
        A11y.setStatusText(downloadStatus(kind), getString(R.string.devicefit_download_stopping), true)
    }

    /**
     * Shows Cancel under [kind]'s progress while its download runs, or says
     * it is stopping once it was cancelled (a late progress replay, after
     * Settings came back, must not offer Cancel again).
     */
    private fun renderStopping(kind: String) {
        val stopping = ModelDownloadService.currentStopping
        downloadCancel(kind).visibility = if (stopping) View.GONE else View.VISIBLE
        if (stopping) downloadStatus(kind).text = getString(R.string.devicefit_download_stopping)
    }

    private fun downloadCancel(kind: String): View = when (kind) {
        ModelDownloadService.KIND_LLM -> llmCancel
        ModelDownloadService.KIND_DIARIZE -> diarizeCancel
        else -> whisperCancel
    }

    private fun downloadStatus(kind: String): TextView = when (kind) {
        ModelDownloadService.KIND_LLM -> llmStatus
        ModelDownloadService.KIND_DIARIZE -> diarizeModelStatus
        else -> whisperModelStatus
    }

    /**
     * Model pickers stay usable while downloads run (that's how queueing
     * works), so deletes need one guard: the file currently being written.
     */
    private fun deleteBlockedByDownload(kind: String, key: String? = null): Boolean {
        val busy = ModelDownloadService.isRunning &&
            ModelDownloadService.currentKind == kind &&
            (key == null || ModelDownloadService.currentKey == key)
        if (busy) {
            Toast.makeText(this, R.string.download_busy, Toast.LENGTH_SHORT).show()
        }
        return busy
    }

    private fun applyDiarizeModelPick(model: DiarizationModel) {
        pickModel(ModelDownloadService.KIND_DIARIZE, model.key)
    }

    /**
     * A pick from one of the model sheets. A model already on disk (or a
     * re-pick of the live selection) takes effect now and cancels any
     * earlier pick still waiting on a download. A model that still has to
     * download is only PARKED: the live selection keeps pointing at the
     * model that works, so a recording started during a 550 MB download
     * still transcribes, and ModelDownloadService switches over when the
     * download succeeds (see PendingModelSelection). A failed or cancelled
     * download leaves the old model selected. When the live selection is
     * not on disk either there is nothing working to protect, so the pick
     * applies at once.
     */
    private fun pickModel(kind: String, key: String, spaceChecked: Boolean = false) {
        val downloaded = PendingModelSelection.isDownloaded(this, kind, key)
        // Every download starts here, so this is where a model whose licence
        // passes use restrictions on to the user waits for their one-time
        // acceptance. Nothing is parked or selected until they agree; then
        // the pick runs again and goes through.
        if (!downloaded && !ModelTerms.mayDownload(this, key)) {
            val name = when (kind) {
                ModelDownloadService.KIND_LLM -> LocalLlmModels.byKey(key).displayName
                ModelDownloadService.KIND_DIARIZE -> DiarizationModels.byKey(key).displayName
                else -> com.meetily.mobile.whisper.TranscriptionModels.displayName(key)
            }
            ModelTerms.confirm(this, key, name) {
                if (!isFinishing && !isDestroyed) pickModel(kind, key)
            }
            return
        }
        // And where free space is checked, first download or re-download
        // alike, before anything is parked: short of room, the user can free
        // some, go ahead anyway, or cancel and keep what they had.
        if (!downloaded && !spaceChecked) {
            ModelSpaceCheck.confirm(this, ModelSpaceCheck.sizesFor(kind, key)) {
                if (!isFinishing && !isDestroyed) pickModel(kind, key, spaceChecked = true)
            }
            return
        }
        if (PendingModelSelection.pick(this, kind, key)) {
            // Progress (and the "switches when ready" wording) comes from
            // the download callbacks from here on.
            startModelDownload(kind, key)
        } else {
            refreshModelStatus(kind)
        }
    }

    private fun refreshModelStatus(kind: String) {
        when (kind) {
            ModelDownloadService.KIND_LLM -> updateLocalLlmStatus()
            ModelDownloadService.KIND_DIARIZE -> updateDiarizeSection()
            else -> updateWhisperSection()
        }
    }

    /**
     * After deleting the live selection, fall back to another downloaded
     * model of the same kind if there is one. With none left the setting is
     * left alone here (updateDiarizeSection moves that of a replaced speaker
     * model on to its successor); its status line then reads "not downloaded
     * yet", and every consumer checks the file before treating it as ready.
     */
    private fun reselectAfterDelete(kind: String, deletedKey: String, downloaded: List<String>) {
        val next = PendingModelSelection.replacementAfterDelete(deletedKey, downloaded) ?: return
        PendingModelSelection.select(this, kind, next)
        val name = when (kind) {
            ModelDownloadService.KIND_LLM -> LocalLlmModels.byKey(next).displayName
            ModelDownloadService.KIND_DIARIZE -> DiarizationModels.byKey(next).displayName
            else -> com.meetily.mobile.whisper.TranscriptionModels.displayName(next)
        }
        Toast.makeText(this, getString(R.string.model_reselected, name), Toast.LENGTH_SHORT)
            .show()
    }

    /** Progress line; says so when this download will switch the model over. */
    private fun downloadingText(kind: String, key: String, name: String, percent: Int): String =
        if (PendingModelSelection.get(this, kind) == key) {
            getString(R.string.model_downloading_pending, name, percent)
        } else {
            getString(R.string.model_downloading, name, percent)
        }

    /** Appends "switching to X when its download finishes" to a status line. */
    private fun withPendingNote(kind: String, status: String): String {
        val pending = PendingModelSelection.get(this, kind) ?: return status
        if (pending == PendingModelSelection.selected(this, kind)) return status
        val name = when (kind) {
            ModelDownloadService.KIND_LLM -> LocalLlmModels.byKey(pending).displayName
            ModelDownloadService.KIND_DIARIZE -> DiarizationModels.byKey(pending).displayName
            else -> com.meetily.mobile.whisper.TranscriptionModels.displayName(pending)
        }
        return status + "\n" + getString(R.string.model_pending_note, name)
    }

    /** Marks the picker card of a model that is parked behind its download. */
    private fun pendingMeta(kind: String, key: String, meta: String): String =
        if (PendingModelSelection.get(this, kind) == key) {
            getString(R.string.model_meta_pending, meta)
        } else {
            meta
        }

    /**
     * Hands the download to ModelDownloadService (foreground + wakelock), so
     * it keeps going when this screen is left or the phone sleeps. Progress
     * comes back through the bound observer. If a download is already
     * running, the service queues this one to run right after it — so a
     * whisper model, a speaker model, and an LLM can be tapped back-to-back
     * and download consecutively.
     */
    private fun startModelDownload(kind: String, key: String) {
        val wasRunning = ModelDownloadService.isRunning
        // A second tap on the model already downloading: the service ignores
        // it, so it is not "queued"; show where the download is instead.
        val alreadyDownloading = ModelDownloadService.isDownloading(kind, key)
        if (!ModelDownloadService.start(this, kind, key)) {
            // Android refused the service (see ModelDownloadService.start):
            // nothing will download, so nothing stays parked behind it.
            PendingModelSelection.clearIf(this, kind, key)
            refreshModelStatus(kind)
            Toast.makeText(this, R.string.devicefit_download_not_started, Toast.LENGTH_LONG).show()
            return
        }
        // Immediate visual feedback; service callbacks take over from here.
        if (alreadyDownloading) {
            lastRenderedPercent = -1
            downloadObserver.onDownloadProgress(kind, key, ModelDownloadService.currentPercent)
        } else if (wasRunning) {
            downloadObserver.onDownloadQueued(kind, key)
            Toast.makeText(this, R.string.download_queued_toast, Toast.LENGTH_SHORT).show()
        } else {
            downloadObserver.onDownloadProgress(kind, key, 0)
        }
    }

    companion object {
        /** Voiceprint capture window; the countdown bar drains over this. */
        private const val ENROLL_MS = 15_000L

        /** Saved-state key for [systemEngineConfirmed]. */
        private const val KEY_SYSTEM_ENGINE_OK = "sys_engine_ok"

        /** Saved-state key for [offlineOffAsking]. */
        private const val KEY_OFFLINE_OFF_ASKING = "offline_off_asking"

        /** Saved-state key for [appLockOffConfirmed]. */
        private const val KEY_LOCK_OFF_OK = "app_lock_off_ok"

        /** Saved-state key for [lockPageOpen]. */
        private const val KEY_LOCK_PAGE_OPEN = "lock_page_open"

        /** Saved-state key for [lockPromptFailed]. */
        private const val KEY_LOCK_PROMPT_FAILED = "lock_prompt_failed"

        /** Saved-state key for the endpoint chosen and not saved yet ([engineChoice]). */
        private const val KEY_ENDPOINT_PENDING = "endpoint_pending"

        /** Saved-state key for [pendingEncryptedBackup]. */
        private const val KEY_PENDING_BACKUP = "pending_encrypted_backup"

        /** How long Save waits for a plain http host to be looked up. */
        private const val PROBE_TIMEOUT_MS = 5_000L

        /** How long Save waits for the certificate check (EndpointCertificate.check). */
        private const val CERT_CHECK_TIMEOUT_MS = 12_000L

        /** After this, Save says it is checking the certificate. */
        private const val CERT_CHECK_TOAST_MS = 800L
    }
}
