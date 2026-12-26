package com.meetily.mobile

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.os.Bundle
import android.os.IBinder
import androidx.activity.result.contract.ActivityResultContracts
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.data.AudioStore
import com.meetily.mobile.data.FirstRunSetup
import com.meetily.mobile.data.LibraryCards
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.search.FilterChips
import com.meetily.mobile.search.HomeSearch
import com.meetily.mobile.search.MeetingGroups
import com.meetily.mobile.search.SearchTexts

class MainActivity : AppCompatActivity() {

    private lateinit var store: MeetingStore
    private lateinit var adapter: MeetingAdapter
    private lateinit var emptyState: View
    private lateinit var meetingCount: TextView
    private lateinit var searchInput: EditText
    private lateinit var orbCaption: TextView
    private var allMeetings: List<Meeting> = emptyList()

    /**
     * The recurring series in [allMeetings], untitled recordings left out,
     * built with the library load: telling an untitled recording from a
     * titled one formats and parses dates, too much for the main thread on
     * every chip tap across a whole library.
     */
    private var librarySeries: List<MeetingGroups.Series> = emptyList()

    /**
     * Where each listed meeting matched the search shown, and that search as
     * typed (trimmed, not lowercased), for Find in meeting to start from.
     */
    private var shownMoments: Map<String, HomeSearch.Moment> = emptyMap()
    private var shownQuery = ""

    // Library filters: at most one active — flagged, a tag, or a series.
    private var selectedTag: String? = null
    private var selectedSeriesKey: String? = null
    private var flaggedOnly = false
    private lateinit var filterChips: android.widget.LinearLayout
    private lateinit var filterChipsScroll: View

    private var appliedAccent: String = ""

    // --- Import progress banner (mirrors ImportService state) ---------------

    private lateinit var importBanner: View
    private lateinit var importBannerName: TextView
    private lateinit var importBannerPct: TextView
    private lateinit var importBannerBar:
        com.google.android.material.progressindicator.LinearProgressIndicator
    private var importService: ImportService? = null
    private var importBound = false

    private val importObserver = object : ImportService.Observer {
        override fun onImportProgress(meetingId: String?, percent: Int, detail: String) {
            if (isFinishing || isDestroyed) return
            // A first transcript, a continued one included, is anchored to its
            // meeting like a check but is that meeting's transcript.
            val recheck = ImportService.isRecheck && !ImportService.isFirstTranscript
            val source = importService?.sourceName?.ifBlank { null }
                ?: getString(R.string.import_title)
            importWork = Work(
                meetingId = meetingId,
                bannerTitle = getString(
                    if (recheck) R.string.check_notif_title
                    else R.string.import_notif_title,
                    source
                ),
                // The detail line carries minutes done and minutes left. On a
                // long file a percentage alone barely moves, which reads as a
                // hang; this is what shows the run is alive.
                inlineLabel = if (detail.isNotBlank()) {
                    getString(
                        if (recheck) R.string.card_progress_checking_detail
                        else R.string.card_progress_transcribing_detail,
                        detail
                    )
                } else {
                    getString(
                        if (recheck) R.string.card_progress_checking
                        else R.string.card_progress_transcribing,
                        percent
                    )
                },
                percent = percent
            )
            // An import's meeting only reaches disk once its first line is
            // transcribed, so the list has to be reloaded to show it. One
            // reload per run: after that the card is there to paint into.
            if (meetingId != null && meetingId != importListedId &&
                // A file-exists test: this runs on the main thread for every
                // progress tick until the card is listed.
                !adapter.hasMeeting(meetingId) && store.exists(meetingId)
            ) {
                importListedId = meetingId
                refresh()
                return
            }
            syncProgressViews()
        }

        override fun onImportDone(
            meetingId: String?,
            wasCancelled: Boolean,
            error: String?,
            warning: String?
        ) {
            if (isFinishing || isDestroyed) return
            importWork = null
            importListedId = null
            refresh() // the imported meeting (or its final state) shows up
        }
    }

    private val importConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = (binder as? ImportService.ImportBinder)?.service ?: return
            importService = svc
            svc.addObserver(importObserver)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            importService = null
        }
    }

    // --- Summary progress banner (mirrors SummaryService state) -------------

    private lateinit var summaryBanner: View
    private lateinit var summaryBannerName: TextView
    private lateinit var summaryBannerPct: TextView
    private lateinit var summaryBannerBar:
        com.google.android.material.progressindicator.LinearProgressIndicator
    private var summaryService: SummaryService? = null
    private var summaryBound = false

    private val summaryObserver = object : SummaryService.Observer {
        override fun onSummaryProgress(meetingId: String, percent: Int, stage: String) {
            if (isFinishing || isDestroyed) return
            val notesRun = SummaryService.currentMode == SummaryService.MODE_NOTES
            val speakersRun = SummaryService.currentMode == SummaryService.MODE_SPEAKERS
            summaryWork = Work(
                meetingId = meetingId,
                bannerTitle = SummaryService.currentTitle.ifBlank {
                    getString(R.string.summary_banner_untitled)
                },
                inlineLabel = when {
                    percent < 0 && notesRun -> getString(R.string.card_progress_notes_plain)
                    percent < 0 && speakersRun ->
                        getString(R.string.card_progress_speakers_plain)
                    percent < 0 -> getString(R.string.card_progress_summarising_plain)
                    notesRun -> getString(R.string.card_progress_notes, percent)
                    speakersRun -> getString(R.string.card_progress_speakers, percent)
                    else -> getString(R.string.card_progress_summarising, percent)
                },
                percent = percent
            )
            syncProgressViews()
        }

        override fun onSummaryDone(meetingId: String, failed: Boolean) {
            if (isFinishing || isDestroyed) return
            summaryWork = null
            // currentTitle/currentMode are still set when observers hear
            // about the finish.
            val title = SummaryService.currentTitle
            val notesMode = SummaryService.currentMode == SummaryService.MODE_NOTES
            val speakersMode = SummaryService.currentMode == SummaryService.MODE_SPEAKERS
            Toast.makeText(
                this@MainActivity,
                when {
                    // Stopped on purpose because the charger came out; the
                    // job is back on the queue, and nothing was written.
                    SummaryService.lastStopped ->
                        getString(R.string.unplugged_stopped_title)
                    notesMode && failed -> getString(R.string.notes_failed_notif)
                    notesMode -> getString(R.string.notes_done_notif)
                    speakersMode && failed -> getString(R.string.speakers_failed_notif)
                    speakersMode -> getString(R.string.speakers_done_notif)
                    failed -> getString(R.string.summary_failed_notif)
                    title.isBlank() -> getString(R.string.summary_ready_plain)
                    else -> getString(R.string.summary_ready_toast, title)
                },
                Toast.LENGTH_SHORT
            ).show()
            refresh() // summary badge/preview on the meeting card updates
        }
    }

    private val summaryConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val svc = (binder as? SummaryService.SummaryBinder)?.service ?: return
            summaryService = svc
            svc.addObserver(summaryObserver)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            summaryService = null
        }
    }

    // --- Where progress goes -------------------------------------------------

    /** One piece of background work, as the home screen needs to show it. */
    private data class Work(
        val meetingId: String?,
        val bannerTitle: String,
        val inlineLabel: String,
        val percent: Int
    )

    private var importWork: Work? = null
    private var summaryWork: Work? = null

    /** The import meeting the list has already been reloaded for. */
    private var importListedId: String? = null

    // The card each observer is currently painting, so a run that moves to a
    // different meeting (or ends) takes its progress row with it instead of
    // leaving a frozen bar behind on the old card.
    private var importPaintedId: String? = null
    private var summaryPaintedId: String? = null

    // Which banner updates are read out; see ProgressAnnouncer.
    private val importAnnouncer = ProgressAnnouncer()
    private val summaryAnnouncer = ProgressAnnouncer()

    private fun syncProgressViews() {
        importPaintedId = renderWork(
            importWork, importPaintedId,
            importBanner, importBannerName, importBannerBar, importBannerPct, importAnnouncer
        )
        summaryPaintedId = renderWork(
            summaryWork, summaryPaintedId,
            summaryBanner, summaryBannerName, summaryBannerBar, summaryBannerPct, summaryAnnouncer
        )
    }

    /**
     * Progress belongs inside the meeting's own card — the card already names
     * the meeting, so a banner repeating it is redundant. The banner stays as
     * the fallback for work whose card is not on screen: filtered out by the
     * search box or a chip, or an import whose meeting is not in the list
     * yet. Never both at once.
     */
    private fun renderWork(
        work: Work?,
        paintedId: String?,
        banner: View,
        name: TextView,
        bar: com.google.android.material.progressindicator.LinearProgressIndicator,
        pct: TextView,
        announcer: ProgressAnnouncer
    ): String? {
        // Whatever this observer painted last, if it is not what it is
        // painting now, has to be wiped first — including when the work has
        // finished entirely.
        if (paintedId != null && paintedId != work?.meetingId) {
            adapter.setProgress(paintedId, null)
        }
        if (work == null) {
            banner.visibility = View.GONE
            announcer.reset()
            return null
        }
        // Asked of every update, wherever it is painted: the card is where
        // progress normally shows, so its milestones are spoken there, and
        // the banner speaks only for work it is standing in for.
        val speak = announcer.shouldAnnounce(work.percent)
        val inline = work.meetingId != null && adapter.setProgress(
            work.meetingId, MeetingAdapter.Progress(work.inlineLabel, work.percent), speak
        )
        if (inline) {
            banner.visibility = View.GONE
            return work.meetingId
        }
        // The banner reads as one phrase ("Importing standup.m4a, 50%"), so
        // the whole card is the live region, at milestones only.
        if (speak) {
            A11y.announceNextChange(banner)
        } else {
            A11y.endAnnouncement(banner)
        }
        banner.visibility = View.VISIBLE
        name.text = work.bannerTitle
        val wantIndeterminate = work.percent <= 0
        if (bar.isIndeterminate != wantIndeterminate) {
            // Material indicators refuse an in-place mode switch while
            // visible, so blink the bar around the change.
            bar.visibility = View.INVISIBLE
            bar.isIndeterminate = wantIndeterminate
            bar.visibility = View.VISIBLE
        }
        if (!wantIndeterminate) bar.progress = work.percent
        pct.text = if (work.percent < 0) "" else getString(R.string.percent_fmt, work.percent)
        // Nothing was painted into a card, so there is nothing to wipe later.
        return null
    }

    override fun onStart() {
        super.onStart()
        if (!ImportService.isRunning) importWork = null
        if (!SummaryService.isRunning) summaryWork = null
        // Bound whether or not a run is in progress, and without
        // BIND_AUTO_CREATE. Binding only when a run was already going missed
        // every job started after this point — including the ones this screen
        // starts itself from onResume's drain and the Resume prompt, and a
        // summary chained after an import — so they ran with no progress on
        // the card and no refresh at the end. A flags-0 binding connects
        // whenever someone else starts the service, reconnects for each new
        // instance, and never keeps a finished service alive.
        importBound = bindService(
            Intent(this, ImportService::class.java), importConnection, 0
        )
        summaryBound = bindService(
            Intent(this, SummaryService::class.java), summaryConnection, 0
        )
        syncProgressViews()
    }

    override fun onStop() {
        // Re-offered on the next resume if still unanswered; a prompt left up
        // while away is the one that goes stale.
        interruptedDialog?.dismiss()
        interruptedDialog = null
        importService?.removeObserver(importObserver)
        if (importBound) {
            try {
                unbindService(importConnection)
            } catch (_: Exception) {
            }
            importBound = false
        }
        importService = null
        summaryService?.removeObserver(summaryObserver)
        if (summaryBound) {
            try {
                unbindService(summaryConnection)
            } catch (_: Exception) {
            }
            summaryBound = false
        }
        summaryService = null
        super.onStop()
    }

    /**
     * If the app crashed last time, offer the locally saved report — the
     * user decides where (or whether) it goes, via their own share sheet.
     */
    private fun maybeOfferCrashReport() {
        // One prompt at a time. The resume prompt normally waits for this one
        // (see onResume); should it be up anyway, the report stays pending
        // for the next launch rather than opening on top of it.
        if (interruptedDialog?.isShowing == true) return
        val crash = com.meetily.mobile.diag.CrashLog.pendingCrash(this) ?: return
        // Same offer for a death Android recorded (native crash, ANR, memory
        // kill), worded for it: the app may not have "crashed" as such.
        val fromExitRecord = com.meetily.mobile.diag.CrashLog.isExitReport(crash)
        crashDialog = AlertDialog.Builder(this)
            .setTitle(
                if (fromExitRecord) R.string.exitinfo_prompt_title
                else R.string.crash_prompt_title
            )
            .setMessage(
                if (fromExitRecord) R.string.exitinfo_prompt_body
                else R.string.crash_prompt_body
            )
            .setPositiveButton(R.string.crash_share) { _, _ ->
                com.meetily.mobile.diag.CrashLog.markConsumed(this, crash)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, getString(R.string.bug_report_subject))
                    putExtra(
                        Intent.EXTRA_TEXT,
                        com.meetily.mobile.diag.CrashLog.shareText(crash)
                    )
                }
                com.meetily.mobile.export.MeetingShareFile.clearAll(this)
                startActivity(
                    Intent.createChooser(send, getString(R.string.crash_share))
                )
            }
            .setNegativeButton(R.string.crash_dismiss) { _, _ ->
                com.meetily.mobile.diag.CrashLog.markConsumed(this, crash)
            }
            // A death during a batch job also left that job to offer back;
            // its prompt comes once this one is answered. Not while stopped:
            // the next onResume offers it then.
            .setOnDismissListener {
                crashDialog = null
                if (canOfferInterruptedWork()) offerInterruptedWork()
            }
            .show()
    }

    /** The crash-report offer while it is up; see maybeOfferCrashReport. */
    private var crashDialog: AlertDialog? = null

    /**
     * Offers the on-device engine, once, to an install that predates it as
     * the default and was kept on Android's speech service by
     * AppSettings.migrateEngineDefault. Any answer, Back included, clears the
     * flag; a rotation with the dialog up shows it again, since nothing was
     * answered.
     */
    private fun maybeOfferOnDeviceEngine() {
        val settings = AppSettings(this)
        if (!settings.onDeviceEngineNoticePending) return
        if (settings.transcriptionEngine == com.meetily.mobile.data.EngineDefault.ON_DEVICE) {
            // Switched in Settings before this was ever shown.
            settings.onDeviceEngineNoticePending = false
            return
        }
        // One prompt at a time. The crash offer goes first, and a recording
        // in progress keeps the engine it started with; both wait a launch.
        if (com.meetily.mobile.diag.CrashLog.pendingCrash(this) != null) return
        if (RecordingService.isRunning) return
        // Only claim the audio may go to Google's servers when it may: with
        // "Prefer on-device transcription" on and an offline recognizer on
        // the phone, RecordingService.createRecognizer uses that instead (the
        // same test SettingsActivity.confirmSystemEngine makes).
        val offlineRecognizer = settings.preferOfflineRecognition &&
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S &&
            android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
        AlertDialog.Builder(this)
            .setTitle(R.string.privacy_engine_notice_title)
            .setMessage(
                if (offlineRecognizer) R.string.privacy_engine_notice_body_offline
                else R.string.privacy_engine_notice_body
            )
            .setPositiveButton(R.string.privacy_engine_notice_switch) { _, _ ->
                settings.onDeviceEngineNoticePending = false
                settings.transcriptionEngine = com.meetily.mobile.data.EngineDefault.ON_DEVICE
                if (staysOnDevice()) orbCaption.setText(R.string.tap_to_record)
                // No model yet: the recording still works (audio only), but
                // Settings is where one is downloaded, so go straight there.
                if (!com.meetily.mobile.whisper.TranscriptionModels
                        .isDownloaded(this, settings.whisperModel)
                ) {
                    startActivity(Intent(this, SettingsActivity::class.java))
                }
            }
            .setNegativeButton(R.string.privacy_engine_notice_keep) { _, _ ->
                settings.onDeviceEngineNoticePending = false
            }
            .setOnCancelListener { settings.onDeviceEngineNoticePending = false }
            .show()
    }

    /** Multi-select on the list: long press, the selection bar, bulk actions. */
    private val homeSelection = HomeSelection(
        this,
        refreshLibrary = { refresh() },
        showOptions = { meeting -> showMeetingActions(meeting) }
    )

    /**
     * The import picker: several files at once, of any type ImportActivity
     * takes (audio, video, WebVTT and SRT captions; ImportBatch.PICKER_TYPES).
     * GetMultipleContents filters by one type, so the list goes in as extra
     * types over all of them, which the system picker honours.
     */
    private class PickImports : ActivityResultContracts.GetMultipleContents() {
        override fun createIntent(context: android.content.Context, input: String): Intent =
            super.createIntent(context, "*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, com.meetily.mobile.data.ImportBatch.PICKER_TYPES)
    }

    private val pickAudio =
        registerForActivityResult(PickImports()) { uris ->
            val picked = uris.distinct()
            try {
                if (picked.size == 1) {
                    startActivity(
                        Intent(this, ImportActivity::class.java)
                            .setData(picked.first())
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    )
                } else if (picked.isNotEmpty()) {
                    // As a share of several would arrive; the clip data carries
                    // the read grant for each of them.
                    val clip = android.content.ClipData.newRawUri("", picked.first())
                    for (uri in picked.drop(1)) clip.addItem(android.content.ClipData.Item(uri))
                    startActivity(
                        Intent(this, ImportActivity::class.java)
                            .setAction(Intent.ACTION_SEND_MULTIPLE)
                            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(picked))
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            .also { it.clipData = clip }
                    )
                }
            } catch (_: RuntimeException) {
                // Android refuses the start when the app the files were
                // picked in gave Recap no access to one of them, or named
                // more than one start can carry. Left to go on, that ended
                // the app and a recording running in it.
                Toast.makeText(this, R.string.import_no_audio, Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        // This screen is exported, so the intent it is started with can be
        // another app's, with extras this app cannot unpack. Nothing here
        // reads them, but up to Android 12L the platform does, when a screen
        // finishes, stops or starts another one, and unpacking them then
        // throws outside any handler and ends the process, with a recording
        // running in it. Unpacked here first, inside the guard, a failure
        // costs nothing. Then, however that went, the extras the platform
        // acts on are dropped, or all of them when they could not be
        // unpacked; this screen reads none.
        val unpacked = com.meetily.mobile.data.ImportIntake.guarded(false) {
            intent?.hasExtra(Intent.EXTRA_STREAM)
            true
        }
        com.meetily.mobile.data.ImportIntake.dropPlatformExtras(
            unpacked,
            dropAll = { intent?.replaceExtras(Bundle()) },
            drop = { intent?.removeExtra(it) }
        )
        super.onCreate(savedInstanceState)
        appliedAccent = ThemeManager.apply(this)
        if (FirstRunSetup.opensWelcome(
                restored = savedInstanceState != null,
                onboardingDone = AppSettings(this).onboardingDone
            )
        ) {
            startActivity(Intent(this, OnboardingActivity::class.java))
        }
        setContentView(R.layout.activity_main)
        EdgeToEdge.setUp(this) { root() }

        store = MeetingStore(this)
        emptyState = findViewById(R.id.emptyState)
        meetingCount = findViewById(R.id.meetingCount)
        filterChips = findViewById(R.id.filterChips)
        filterChipsScroll = findViewById(R.id.filterChipsScroll)
        searchInput = findViewById(R.id.searchInput)
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                // Debounced: each pass scans every transcript in the library,
                // and typing a word used to do that once per character.
                searchInput.removeCallbacks(applyFilterNow)
                searchInput.postDelayed(applyFilterNow, SEARCH_DEBOUNCE_MS)
            }
        })

        val recycler = findViewById<RecyclerView>(R.id.meetingList)
        recycler.layoutManager = LinearLayoutManager(this)
        adapter = MeetingAdapter(
            context = this,
            onClick = { meeting ->
                if (homeSelection.active) {
                    homeSelection.toggle(meeting)
                } else {
                    startActivity(
                        Intent(this, MeetingDetailActivity::class.java)
                            .putExtra(MeetingDetailActivity.EXTRA_MEETING_ID, meeting.id)
                            .putExtra(MeetingDetailActivity.EXTRA_TITLE, meeting.title)
                            .putExtra(MeetingDetailActivity.EXTRA_CREATED_AT_MS, meeting.createdAtMs)
                            .putMomentExtras(meeting.id)
                    )
                }
            },
            // Long-press starts multi-select; the single-meeting sheet is in
            // the selection bar's More (one meeting selected) and is a
            // screen-reader action on every row (adapter.onOptions).
            onLongClick = { meeting -> homeSelection.onLongPress(meeting) },
            onToggleStar = { meeting -> toggleStar(meeting) }
        )
        adapter.onOptions = { meeting -> showMeetingActions(meeting) }
        recycler.adapter = adapter
        homeSelection.setUp(adapter, savedInstanceState)

        orbCaption = findViewById(R.id.orbCaption)
        val orb = findViewById<View>(R.id.recordOrb)
        orb.setOnClickListener {
            startActivity(Intent(this, RecordingActivity::class.java))
        }
        orb.setOnLongClickListener {
            showRecordSourceChooser()
            true
        }
        // Without a label the long-press is announced as "long press" with no
        // hint of what it does, so the microphone / device-audio choice is
        // effectively hidden from a screen-reader user.
        androidx.core.view.ViewCompat.replaceAccessibilityAction(
            orb,
            androidx.core.view.accessibility.AccessibilityNodeInfoCompat
                .AccessibilityActionCompat.ACTION_LONG_CLICK,
            getString(R.string.record_button_sources),
            null
        )
        importBanner = findViewById(R.id.importBanner)
        importBannerName = findViewById(R.id.importBannerName)
        importBannerPct = findViewById(R.id.importBannerPct)
        importBannerBar = findViewById(R.id.importBannerBar)
        importBanner.setOnClickListener {
            startActivity(Intent(this, ImportActivity::class.java))
        }
        // A report of a native crash, ANR or memory kill is written by the
        // exit-record scan RecapApp starts, which may still be running; wait
        // for it (briefly) so that crash is offered now, not next launch.
        com.meetily.mobile.diag.ExitInfoCapture.whenScanned {
            if (isFinishing || isDestroyed) return@whenScanned
            maybeOfferCrashReport()
            maybeOfferOnDeviceEngine()
        }
        summaryBanner = findViewById(R.id.summaryBanner)
        summaryBannerName = findViewById(R.id.summaryBannerName)
        summaryBannerPct = findViewById(R.id.summaryBannerPct)
        summaryBannerBar = findViewById(R.id.summaryBannerBar)
        summaryBanner.setOnClickListener {
            val id = SummaryService.currentMeetingId
            if (id.isNotBlank()) {
                startActivity(
                    Intent(this, MeetingDetailActivity::class.java)
                        .putExtra(MeetingDetailActivity.EXTRA_MEETING_ID, id)
                )
            }
        }
        findViewById<View>(R.id.importButton).setOnClickListener {
            // Always the picker, as from the shortcut and the widget: a file
            // picked while something else is transcribed is queued behind it
            // (ImportActivity, JobGate.requestImport). This used to open the
            // running pass's progress screen instead, a recording's
            // transcript or an accuracy check titled "Import recording",
            // whose Cancel then stopped that pass.
            try {
                pickAudio.launch("*/*")
            } catch (_: Exception) {
                Toast.makeText(this, R.string.import_no_picker, Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<View>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.followupsButton).setOnClickListener {
            startActivity(Intent(this, FollowUpsActivity::class.java))
        }
        findViewById<View>(R.id.askButton).setOnClickListener {
            startActivity(Intent(this, AskLibraryActivity::class.java))
        }
        findViewById<View>(R.id.digestButton).setOnClickListener {
            startActivity(Intent(this, DigestActivity::class.java))
        }
        findViewById<View>(R.id.themeToggle).setOnClickListener { v ->
            // Sun shows in dark (tap for daylight); moon shows in light.
            val next = if (isNightNow()) "light" else "dark"
            AppSettings(this).themeMode = next
            // Posted: the recreate must not run inside this click dispatch
            // (see SettingsActivity's theme toggle for the full story).
            v.post { ThemeManager.applyNightMode(next) }
        }

        RecordingService.recoverInterrupted(this)

        if (intent?.action == ACTION_IMPORT_PICK && savedInstanceState == null) {
            try {
                pickAudio.launch("*/*")
            } catch (_: Exception) {
                Toast.makeText(this, R.string.import_no_picker, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (appliedAccent.isNotEmpty() && appliedAccent != AppSettings(this).accentColor) {
            recreate()
            return
        }
        orbCaption.setText(
            when {
                // Still running, as the meeting waits to be finished.
                RecordingService.captureOver -> R.string.orb_stopped_caption
                RecordingService.isRunning -> R.string.orb_recording_caption
                // Only claim it when the settings actually keep it. The
                // system recognizer is cloud-backed on most phones, and a
                // remote AI endpoint sends the transcript off-device — so
                // the strong line is earned, not decorative.
                staysOnDevice() -> R.string.tap_to_record
                else -> R.string.tap_to_record_mixed
            }
        )
        findViewById<ImageButton>(R.id.themeToggle).setImageResource(
            if (isNightNow()) R.drawable.ic_sun else R.drawable.ic_moon
        )
        startIdleGlow()
        refresh()
        // The foreground is the one place starting a service is always legal,
        // so this is the reliable drain trigger — the charger broadcast can
        // only ask the user to come here.
        JobGate.drain(this)
        // After the exit-record scan, like the crash offer onCreate queued
        // first: a native crash, ANR or memory kill during a batch job leaves
        // both a report and a job to resume, and the report goes first.
        // Immediate once the scan is done, so only the first resume can wait.
        com.meetily.mobile.diag.ExitInfoCapture.whenScanned {
            if (canOfferInterruptedWork()) offerInterruptedWork()
        }
    }

    /** Visible and not on its way out: the only time a prompt may open. */
    private fun canOfferInterruptedWork(): Boolean =
        !isFinishing && !isDestroyed &&
            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)

    /**
     * Offers back work that died with the process — a force-stop from an ANR
     * dialog, or an out-of-memory kill.
     *
     * Deliberately a prompt rather than an automatic restart: the user may
     * have closed the app precisely to stop this, and silently spending
     * another twenty minutes of inference they thought they had killed would
     * be its own bug.
     */
    private fun offerInterruptedWork() {
        // Every resume lands here, and the job stays queued until a button is
        // pressed — so an app-lock unlock, or Home and back, used to stack a
        // second identical prompt on the first.
        if (interruptedDialog?.isShowing == true) return
        // One prompt at a time: the crash offer's dismissal calls this again.
        if (crashDialog?.isShowing == true) return
        if (!JobGate.canStartBatch()) return
        // A look already on its way answers this call too.
        if (interruptedLookup) return
        interruptedLookup = true
        // Working out the prompt parses the interrupted meeting's whole file,
        // which an hours-long one makes megabytes, and the job stays queued
        // until a button is pressed: a prompt dismissed with Back is worked
        // out again on every later resume. So on a worker, like the recovered
        // recording's check, and the prompt opens only if it still may when
        // the answer is back (InterruptedOffer.mayShow).
        val app = applicationContext
        interruptedWork.execute {
            val offer = try {
                findInterruptedWork(app)
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                interruptedLookup = false
                if (offer == null) return@runOnUiThread
                val may = InterruptedOffer.mayShow(
                    visible = canOfferInterruptedWork(),
                    promptShowing = interruptedDialog?.isShowing == true,
                    crashShowing = crashDialog?.isShowing == true,
                    canStartBatch = JobGate.canStartBatch(),
                    stillInterrupted = InterruptedOffer.stillInterrupted(
                        com.meetily.mobile.data.JobQueue.load(this), offer.job
                    )
                )
                if (may) showInterruptedWork(offer)
            }
        }
    }

    /** offerInterruptedWork's worker is between its look and its answer. */
    private var interruptedLookup = false

    /**
     * What offerInterruptedWork offers back, if anything, clearing the
     * markers nothing can offer on the way. Reads and writes the job queue,
     * meetings and audio: on interruptedWork only, so one look runs at a time.
     */
    @androidx.annotation.WorkerThread
    private fun findInterruptedWork(app: Context): InterruptedOffer.Offer? {
        val queue = com.meetily.mobile.data.JobQueue
        // A marker counts as dead only while nothing runs: a run started
        // since offerInterruptedWork looked owns its marker.
        if (!JobGate.canStartBatch()) return null
        // A restore replacing a meeting's file, or writing one, is no moment
        // to decide that a meeting is not there. The next resume looks again.
        if (com.meetily.mobile.data.BackupManager.isRestoring()) return null
        // A run that died before its meeting was ever saved (a file import
        // killed during its first batch) left a marker nothing can offer.
        // Nothing is running (canStartBatch above), so every marker is dead.
        // A direct import's copy goes with its marker: nothing else names it.
        val trashed by lazy { com.meetily.mobile.data.MeetingTrash(app).ids() }
        for (dead in queue.interrupted(queue.load(app))) {
            if (dead.kind != queue.KIND_IMPORT && !store.exists(dead.meetingId)) {
                val copy = if (dead.audioCopy.isBlank()) {
                    null
                } else {
                    InterruptedOffer.copyToDelete(dead, false, dead.meetingId in trashed)
                }
                // Asked again just before: a run started meanwhile owns its marker.
                if (copy != null && JobGate.canStartBatch() &&
                    !com.meetily.mobile.data.BackupManager.isRestoring()
                ) {
                    AudioStore.delete(app, copy)
                }
                queue.finished(app, dead.kind, dead.meetingId)
            }
        }
        val interrupted = queue.interrupted(queue.load(app))
        // An import that died before its staged file became a meeting's
        // audio can be offered back; one that died after it has either a
        // meeting to show (its partial transcript) or nothing, in which case
        // the renamed audio is an orphan nobody can reach.
        val deadImport = interrupted.firstOrNull { it.kind == queue.KIND_IMPORT }
        if (deadImport != null && !AudioStore.exists(app, deadImport.stagedFile)) {
            // A meeting in Recently deleted is not an orphan: its audio
            // stays for a restore. Deleting it drops the marker, but that
            // write may not have reached the disk before the process died.
            if (deadImport.meetingId.isNotBlank() && !store.exists(deadImport.meetingId) &&
                deadImport.meetingId !in com.meetily.mobile.data.MeetingTrash(app).ids()
            ) {
                // Named as the importer renames it: by the staged file's
                // extension (a video's sound is staged as .m4a or the like).
                AudioStore.delete(
                    app,
                    AudioStore.newImportFile(
                        app, deadImport.meetingId,
                        deadImport.stagedFile.ifBlank { deadImport.sourceName }
                    ).name
                )
            }
            queue.dequeueStaged(app, deadImport.stagedFile)
            // It had become a meeting whose words stop part-way: offered back
            // as carrying that meeting's transcript on from there, with the
            // model and language the import ran with (TranscriptResume).
            val unfinishedAt = deadImport.meetingId.takeIf { it.isNotBlank() }
                ?.let { store.load(it) }
                ?.takeIf { AudioStore.exists(app, it.audioFile) }
                ?.transcriptResumeMs
            if (unfinishedAt != null) {
                queue.markRunning(
                    app, queue.KIND_CHECK, deadImport.meetingId, deadImport.payload,
                    firstTranscript = true, language = deadImport.language,
                    resumeFromMs = unfinishedAt
                )
                return findInterruptedWork(app)
            }
            return null
        }
        val job = deadImport ?: interrupted.firstOrNull { store.exists(it.meetingId) } ?: return null
        if (job.kind == queue.KIND_IMPORT) return InterruptedOffer.offer(job, null, false, null)
        val target = store.load(job.meetingId)
        return InterruptedOffer.offer(
            job, target?.title, target != null && AudioStore.exists(app, target.audioFile),
            target?.transcriptResumeMs
        )
    }

    /** The prompt for [offer], worked out by findInterruptedWork. */
    private fun showInterruptedWork(offer: InterruptedOffer.Offer) {
        val queue = com.meetily.mobile.data.JobQueue
        val job = offer.job
        val continueFrom = offer.continueFromMs
        // A tap is only honoured while the job is still the interrupted one
        // offered. Otherwise a stale prompt could start a second run, or
        // dequeue the crash marker of a run that is already going.
        fun stillOffered(): Boolean =
            JobGate.canStartBatch() && InterruptedOffer.stillInterrupted(queue.load(this), job)
        interruptedDialog = AlertDialog.Builder(this)
            .setTitle(R.string.resume_job_title)
            .setMessage(
                if (continueFrom != null) {
                    getString(
                        R.string.resume_job_continue_body, offer.title,
                        com.meetily.mobile.data.TranscriptResume.clock(continueFrom)
                    )
                } else {
                    getString(R.string.resume_job_body, offer.title)
                }
            )
            .setPositiveButton(R.string.resume_job_yes) { _, _ ->
                if (!stillOffered()) return@setPositiveButton
                if (job.kind == queue.KIND_IMPORT) {
                    // Back on the queue as the file the user picked, and
                    // started now if nothing else is running.
                    queue.dequeueStaged(this, job.stagedFile)
                    queue.enqueue(
                        this,
                        job.copy(
                            meetingId = "", interrupted = false,
                            queuedAtMs = System.currentTimeMillis()
                        )
                    )
                    JobGate.drain(this)
                    return@setPositiveButton
                }
                queue.dequeue(this, job.kind, job.meetingId)
                // The user just said yes, so this is theirs now: never
                // trimmed, and a first transcript stays one.
                if (job.kind == queue.KIND_SUMMARY) {
                    JobGate.requestSummary(
                        this, job.meetingId, job.payload, false, required = true
                    )
                } else {
                    // A check the user ran on the clear-voice copy runs on
                    // it again, and carries on the draft the copy made.
                    JobGate.requestCheck(
                        this, job.meetingId, job.payload, false,
                        required = true, firstTranscript = job.firstTranscript,
                        language = job.language, resumeFromMs = continueFrom ?: 0L,
                        clearVoice = job.clearVoice
                    )
                }
            }
            .setNegativeButton(R.string.resume_job_no) { _, _ ->
                if (!stillOffered()) return@setNegativeButton
                if (job.kind == queue.KIND_IMPORT) {
                    // By staged file: every queued import shares a blank id.
                    queue.dequeueStaged(this, job.stagedFile)
                    com.meetily.mobile.data.AudioStore.delete(this, job.stagedFile)
                } else {
                    queue.dequeue(this, job.kind, job.meetingId)
                    // A check's half-made draft, kept to be continued, goes
                    // with it; a finished one still waits to be reviewed.
                    if (job.kind == queue.KIND_CHECK && !job.firstTranscript &&
                        !com.meetily.mobile.data.TranscriptDraft.isPending(this, job.meetingId)
                    ) {
                        com.meetily.mobile.data.TranscriptDraft.delete(this, job.meetingId)
                    }
                }
            }
            .setOnDismissListener { interruptedDialog = null }
            .showSecure()
    }

    /** The interrupted-work prompt while it is up; see offerInterruptedWork. */
    private var interruptedDialog: AlertDialog? = null

    /** Long-press the orb: choose microphone or device audio (webinars). */
    private fun showRecordSourceChooser() {
        if (android.os.Build.VERSION.SDK_INT < 29) {
            startActivity(Intent(this, RecordingActivity::class.java))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.record_source_title)
            .setItems(
                arrayOf(
                    getString(R.string.record_source_mic),
                    getString(R.string.record_source_device)
                )
            ) { _, which ->
                startActivity(
                    Intent(this, RecordingActivity::class.java)
                        .putExtra(RecordingActivity.EXTRA_DEVICE_AUDIO, which == 1)
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Serialises library loads, so a burst of refreshes cannot apply out of
     * order and show an older library over a newer one.
     *
     * One thread at most, in submission order, as newSingleThreadExecutor
     * gave; but its thread ends after a short idle spell, so a screen that
     * is gone (each rotation or theme change makes a new one) does not keep
     * a parked thread for the rest of the process. Not shut down in
     * onDestroy: a late refresh() or star write would then be refused.
     */
    private val libraryLoader = java.util.concurrent.ThreadPoolExecutor(
        1,
        1,
        LIBRARY_LOADER_IDLE_S,
        java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.LinkedBlockingQueue()
    ) { Thread(it, "library-load") }.apply { allowCoreThreadTimeOut(true) }

    private fun refresh() {
        // This is the resume path, the most-used interaction in the app.
        // Cards hold no transcript, and only meeting files changed since the
        // last load are read again (MeetingStore.listCards): the list used
        // to parse every meeting file at every resume and hold every
        // transcript, which a large library could not fit in memory.
        libraryLoader.execute {
            val startedMs = android.os.SystemClock.elapsedRealtime()
            val texts = SearchTexts.shared
            val loaded = try {
                // A file read for its card gives the search its text too.
                store.listCards { card, read -> texts.offer(card, read) }
            } catch (_: Throwable) {
                return@execute
            }
            // Counts only, for measuring a large library on a phone.
            android.util.Log.i(
                TAG,
                "library: ${loaded.size} meetings, ${LibraryCards.shared.lastRead} read, " +
                    "${LibraryCards.shared.lastTooLarge} too large, " +
                    "${android.os.SystemClock.elapsedRealtime() - startedMs} ms"
            )
            // Untitled recordings are not a series (MeetingGroups.Untitled).
            val series = try {
                MeetingGroups.series(loaded, untitled = MeetingGroups.Untitled.of(this))
            } catch (_: Throwable) {
                emptyList()
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                allMeetings = loaded
                homeSelection.onLibraryLoaded()
                // Kept text of meetings that changed or went is dropped.
                searchWorker.execute { texts.retain(loaded) }
                librarySeries = series
                searchInput.visibility = if (allMeetings.isEmpty()) View.GONE else View.VISIBLE
                rebuildFilterChips()
                applyFilter()
                prefillSearchTexts()
            }
        }
    }

    /**
     * Reads the text of the listed meetings the search does not keep yet,
     * newest first, on the search worker at background priority, so the
     * first search after a start finds it kept: as much as the budget
     * holds, each file at most once per change of it (SearchTexts.prefill).
     * Stops at the next search on any home screen (which goes on from what
     * is kept), the next prefill, or when this screen goes. A file longer
     * than MeetingFiles.LARGE_READ_BYTES is left to the searches: read here
     * it would hold the one large read at a time (MeetingFiles.largeReads)
     * at background priority while other readers wait for it.
     */
    private fun prefillSearchTexts() {
        val turn = ++searchTextsTurn
        val cards = allMeetings
        searchWorker.execute {
            if (turn != searchTextsTurn || isDestroyed) return@execute
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            try {
                SearchTexts.shared.prefill(
                    cards,
                    { store.loadListed(it, com.meetily.mobile.data.MeetingFiles.LARGE_READ_BYTES) }
                ) {
                    turn != searchTextsTurn || isDestroyed
                }
            } catch (_: Throwable) {
                // Out of memory: what is kept stays; searches read the rest.
            } finally {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
            }
        }
    }

    /** One chip per tag (#tag) and per recurring series (title ×N), as many as [FilterChips] offers. */
    private fun rebuildFilterChips() {
        val tags = try {
            FilterChips.tags(allMeetings, selectedTag)
        } catch (_: OutOfMemoryError) {
            // Thousands of meetings with a hundred tags each: the list without their chips.
            emptyList()
        }
        val series = FilterChips.series(librarySeries, selectedSeriesKey)
        // Drop a stale selection (tag removed, series dissolved).
        if (selectedTag != null && tags.none { it.equals(selectedTag, true) }) {
            selectedTag = null
        }
        if (selectedSeriesKey != null && series.none { it.key == selectedSeriesKey }) {
            selectedSeriesKey = null
        }
        val anyFlagged = allMeetings.any { it.starred }
        if (!anyFlagged) flaggedOnly = false
        filterChips.removeAllViews()
        if (tags.isEmpty() && series.isEmpty() && !anyFlagged) {
            filterChipsScroll.visibility = View.GONE
            return
        }
        filterChipsScroll.visibility = View.VISIBLE
        if (anyFlagged) {
            addFilterChip(getString(R.string.filter_flagged), flaggedOnly) {
                selectedTag = null
                selectedSeriesKey = null
                flaggedOnly = !flaggedOnly
                rebuildFilterChips()
                applyFilter()
            }
        }
        for (tag in tags) {
            addFilterChip(
                label = "#$tag",
                selected = tag.equals(selectedTag, ignoreCase = true)
            ) {
                selectedSeriesKey = null
                flaggedOnly = false
                selectedTag = if (tag.equals(selectedTag, true)) null else tag
                rebuildFilterChips()
                applyFilter()
            }
        }
        for (s in series) {
            addFilterChip(
                label = getString(R.string.series_chip, s.displayName, s.meetings.size),
                selected = s.key == selectedSeriesKey,
                // "Standup ×5" is read out as "Standup times 5".
                description = resources.getQuantityString(
                    R.plurals.a11y_series_chip, s.meetings.size, s.displayName, s.meetings.size
                )
            ) {
                selectedTag = null
                flaggedOnly = false
                selectedSeriesKey = if (s.key == selectedSeriesKey) null else s.key
                rebuildFilterChips()
                applyFilter()
            }
        }
    }

    private fun addFilterChip(
        label: String,
        selected: Boolean,
        description: String? = null,
        onClick: () -> Unit
    ) {
        val density = resources.displayMetrics.density
        val chip = TextView(this).apply {
            text = label
            maxLines = 1
            // A 36dp pill inside a 48dp touch target.
            A11y.pillTouchTarget(
                this,
                if (selected) R.drawable.bg_pill_accent else R.drawable.bg_pill,
                visualHeightPx = (36 * density).toInt(),
                paddingHorizontalPx = (14 * density).toInt(),
                paddingVerticalPx = (7 * density).toInt()
            )
            if (description != null) contentDescription = description
            textSize = 13f
            gravity = android.view.Gravity.CENTER_VERTICAL
            isSelected = selected
            setOnClickListener { onClick() }
        }
        val params = android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = (8 * density).toInt() }
        filterChips.addView(chip, params)
    }

    private val applyFilterNow = Runnable { applyFilter() }

    /**
     * Bumped per filter pass, so only the newest search result is shown,
     * and an older search still reading files stops (read on searchWorker).
     */
    @Volatile
    private var filterGeneration = 0

    /** The count line says "Searching…" once a search has been reading meetings for a moment. */
    private val showSearching = Runnable { meetingCount.setText(R.string.search_searching) }

    private fun applyFilter() {
        val generation = ++filterGeneration
        meetingCount.removeCallbacks(showSearching)
        val typed = searchInput.text.toString().trim()
        val query = HomeSearch.normalizeQuery(typed)
        var filtered = allMeetings
        if (flaggedOnly) {
            filtered = filtered.filter { it.starred }
        }
        selectedTag?.let { tag ->
            filtered = filtered.filter { meeting ->
                meeting.tags.any { it.equals(tag, ignoreCase = true) }
            }
        }
        selectedSeriesKey?.let { key ->
            // As the chip counted them: an untitled recording whose key
            // happens to match is not one of the series.
            val members = librarySeries.firstOrNull { it.key == key }
                ?.meetings?.mapTo(HashSet()) { it.id }.orEmpty()
            filtered = filtered.filter { it.id in members }
        }
        if (query.isBlank()) {
            showFiltered(filtered)
            return
        }
        // The scan covers every transcript in the library, so it runs off the
        // main thread. Meetings whose text is not kept are read from their
        // files one at a time (SearchTexts); a pass that a newer one has
        // replaced stops, and one that finishes late is dropped. A prefill
        // still reading stops for it.
        val candidates = filtered
        searchTextsTurn++
        meetingCount.postDelayed(showSearching, SEARCHING_DELAY_MS)
        searchWorker.execute {
            val result = try {
                SearchTexts.shared.search(candidates, query, { store.loadListed(it) }) {
                    generation != filterGeneration || isDestroyed
                }
            } catch (_: Throwable) {
                // Failed (out of memory): the rows stay as they were, and the
                // count line goes back to counting them.
                runOnUiThread {
                    if (!isFinishing && !isDestroyed && generation == filterGeneration) {
                        meetingCount.removeCallbacks(showSearching)
                        meetingCount.text = countLine(adapter.listedMeetings().size)
                    }
                }
                return@execute
            } ?: return@execute
            runOnUiThread {
                if (isFinishing || isDestroyed || generation != filterGeneration) {
                    return@runOnUiThread
                }
                showFiltered(result.matched, result.moments, typed)
            }
        }
    }

    /**
     * Opens a search hit at its moment: the transcript line it matched, with
     * the search ready in Find in meeting when the line's words matched.
     */
    private fun Intent.putMomentExtras(meetingId: String): Intent {
        val moment = shownMoments[meetingId] ?: return this
        if (moment.segmentIndex < 0) return this
        putExtra(MeetingDetailActivity.EXTRA_SEGMENT, moment.segmentIndex)
        if (moment.inLineText) putExtra(MeetingDetailActivity.EXTRA_QUERY, shownQuery)
        return this
    }

    private fun showFiltered(
        filtered: List<Meeting>,
        moments: Map<String, HomeSearch.Moment> = emptyMap(),
        typed: String = ""
    ) {
        meetingCount.removeCallbacks(showSearching)
        shownMoments = moments
        shownQuery = typed
        adapter.submit(filtered, moments)
        homeSelection.onListShown(filtered)
        emptyState.visibility = if (allMeetings.isEmpty()) View.VISIBLE else View.GONE
        meetingCount.text = countLine(filtered.size)
        // The rows just changed, so whether progress can live inside a card
        // (rather than the fallback banner) may have changed with them.
        syncProgressViews()
    }

    /** The count line for [shown] meetings listed out of the whole library. */
    private fun countLine(shown: Int): String = when {
        allMeetings.isEmpty() -> getString(R.string.empty_body)
        shown != allMeetings.size -> getString(R.string.search_results, shown, allMeetings.size)
        else -> resources.getQuantityString(R.plurals.meeting_count, allMeetings.size, allMeetings.size)
    }

    /**
     * Long-press used to delete immediately, which made the most destructive
     * action the easiest one to hit by accident. This is the full set of
     * things you can do to a meeting, with Delete set apart at the end. A
     * long press now starts multi-select instead; this sheet is the
     * selection bar's More with one meeting selected, and a screen-reader
     * action on every row.
     */
    private fun showMeetingActions(meeting: Meeting) {
        val hasAudio = AudioStore.exists(this, meeting.audioFile)
        // [meeting] is the list's card: it counts what it does not hold.
        val canSummarize = meeting.lineCount() > 0 || meeting.hasNotes()
        val canTopics = meeting.lineCount() >= 8
        val busy = isBusy(meeting.id)
        val recording = isRecording(meeting.id)
        // Only while its words stop short and nothing is working on it.
        val unfinishedAt = ContinueTranscription.offeredAt(this, meeting)
        val items = listOfNotNull(
            unfinishedAt?.let {
                ActionSheet.Item(
                    MeetingDetailActivity.ACTION_CONTINUE_TRANSCRIPTION,
                    getString(R.string.resume_continue),
                    subtitle = ContinueTranscription.fromLabel(this, it)
                )
            },
            ActionSheet.Item(
                MeetingDetailActivity.ACTION_RENAME,
                getString(R.string.rename_meeting)
            ),
            ActionSheet.Item(
                MeetingDetailActivity.ACTION_CHECK_ACCURACY,
                getString(R.string.check_accuracy),
                subtitle = if (hasAudio) null else getString(R.string.no_audio_kept),
                enabled = hasAudio
            ),
            ActionSheet.Item(
                MeetingDetailActivity.ACTION_SUMMARIZE,
                getString(R.string.summarize),
                subtitle = if (canSummarize) null else getString(R.string.no_transcript),
                enabled = canSummarize
            ),
            ActionSheet.Item(
                MeetingDetailActivity.ACTION_TOPICS,
                getString(R.string.topics_title),
                subtitle = if (canTopics) null else getString(R.string.topics_too_short),
                enabled = canTopics
            ),
            ActionSheet.Item(
                MeetingDetailActivity.ACTION_SHARE,
                getString(R.string.share_meeting)
            ),
            ActionSheet.Item(
                ACTION_FLAG,
                getString(
                    if (meeting.starred) R.string.unstar_meeting else R.string.star_meeting
                ),
                subtitle = if (recording) getString(R.string.meeting_busy_flag) else null,
                enabled = !recording
            ),
            ActionSheet.Item(
                ACTION_DELETE,
                getString(R.string.delete_meeting_title),
                subtitle = if (busy) getString(busyDeleteText(meeting.id)) else null,
                enabled = !busy,
                destructive = true,
                separated = true
            )
        )
        ActionSheet.show(this, meeting.title, items) { id ->
            when (id) {
                ACTION_FLAG -> toggleStar(meeting)
                ACTION_DELETE -> confirmDelete(meeting)
                else -> startActivity(
                    Intent(this, MeetingDetailActivity::class.java)
                        .putExtra(MeetingDetailActivity.EXTRA_MEETING_ID, meeting.id)
                        .putExtra(MeetingDetailActivity.EXTRA_TITLE, meeting.title)
                        .putExtra(MeetingDetailActivity.EXTRA_CREATED_AT_MS, meeting.createdAtMs)
                        .putExtra(MeetingDetailActivity.EXTRA_ACTION, id)
                )
            }
        }
    }

    /**
     * Flags a meeting for follow-up. Shown at once, and written against a
     * freshly loaded copy so a list that has been open for a while cannot
     * push stale content back.
     */
    private fun toggleStar(meeting: Meeting) {
        // The recording service rewrites the live meeting from its own copy
        // every few seconds, and that copy has no star — so a star set now
        // would silently vanish at the next autosave.
        if (isRecording(meeting.id)) {
            Toast.makeText(this, R.string.meeting_busy_flag, Toast.LENGTH_SHORT).show()
            return
        }
        val starred = !meeting.starred
        // Under the store's write lock: a plain load-then-save here could
        // interleave with a background writer and undo its work (or lose this).
        // On the library worker, not here: the write waits for whichever
        // writer holds that process-wide lock (an import batch, a
        // recording's snapshot) and then parses and rewrites the whole
        // meeting, which a long one makes a stall the list would freeze for.
        // The value, not a toggle, so taps in a row settle on the last one;
        // a failed write reloads the list, which puts the stored star back.
        libraryLoader.execute {
            val saved = try {
                store.mutateIf(meeting.id) {
                    if (it.starred == starred) {
                        false
                    } else {
                        it.starred = starred
                        true
                    }
                }
            } catch (_: Exception) {
                false
            }
            if (!saved) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) refresh()
                }
            }
        }
        meeting.starred = starred // the list holds this instance
        // Chips first: unflagging the last flagged meeting drops the Flagged
        // filter entirely, and filtering before that would leave the library
        // rendered empty with nothing selected to explain why.
        val wasFlagFiltered = flaggedOnly
        rebuildFilterChips()
        if (wasFlagFiltered) {
            applyFilter() // the flagged set changed, or the filter just went
        } else {
            adapter.refreshMeeting(meeting.id)
        }
    }

    private fun confirmDelete(meeting: Meeting) {
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_meeting_title)
            .setMessage(getString(R.string.delete_meeting_message, meeting.title))
            .setPositiveButton(R.string.delete) { _, _ ->
                // Checked again: a job may have started on this meeting while
                // the dialog was up.
                if (isBusy(meeting.id)) {
                    Toast.makeText(this, busyDeleteText(meeting.id), Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                // Into Recently deleted with its files, on a worker; the
                // busy rule is asked once more there (TrashUi).
                val app = applicationContext
                TrashUi.execute {
                    val batch = TrashUi.moveToTrash(app, listOf(meeting.id))
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        if (batch.busy > 0) {
                            Toast.makeText(this, busyDeleteText(meeting.id), Toast.LENGTH_LONG).show()
                        }
                        refresh()
                        TrashUi.showUndo(this, batch, findViewById(R.id.importButton)) { refresh() }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .showSecure()
    }

    /**
     * True while a recording, import, accuracy check or summary is writing
     * this meeting. Deleting it then did not stick: the job's next write
     * recreated the meeting — with its audio and photos already gone.
     */
    private fun isBusy(meetingId: String): Boolean =
        isRecording(meetingId) ||
            (SummaryService.isRunning && SummaryService.currentMeetingId == meetingId) ||
            (ImportService.isRunning && ImportService.currentMeetingId == meetingId) ||
            ClearVoiceService.isPreparing(meetingId) ||
            PassageService.isRemoving(meetingId) ||
            AlignService.isAligning(meetingId)

    private fun isRecording(meetingId: String): Boolean =
        RecordingService.isRunning && store.activeId() == meetingId

    /** Why [isBusy] holds a delete back, in words that name the job. */
    private fun busyDeleteText(meetingId: String): Int = when {
        ClearVoiceService.isPreparing(meetingId) -> R.string.clearvoice_busy
        PassageService.isRemoving(meetingId) -> R.string.passage_blocked_running
        AlignService.isAligning(meetingId) -> R.string.align_busy_running
        else -> R.string.meeting_busy_delete
    }

    /**
     * True when nothing this app does with a recording would leave the phone
     * under the current settings: on-device transcription, and either no LLM
     * or the embedded one.
     */
    private fun staysOnDevice(): Boolean {
        val settings = AppSettings(this)
        // "whisper" here means any on-device engine (whisper.cpp, Parakeet,
        // Nemotron); anything else is the system recognizer, which on most
        // phones is Google's and may process audio in the cloud. The on-device
        // engine never falls back to it: with no model ready the recording is
        // kept as audio and transcribed on the phone later.
        if (settings.transcriptionEngine != "whisper") return false
        if (!settings.useLlm) return true
        return com.meetily.mobile.llm.EngineRouting.staysOnDevice(settings.llmEngine)
    }

    private fun isNightNow(): Boolean =
        resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

    // Gentle 4s idle pulse on the orb's glow halo (paused off-screen).
    //
    // A few breaths on arrival, then it rests. Running forever rendered a
    // frame on every vsync for as long as the library sat open, which also
    // kept a variable-refresh panel from idling down. Skipped in battery
    // saver.
    private var glowAnimator: android.animation.ValueAnimator? = null

    private fun startIdleGlow() {
        if (glowAnimator != null) return
        val glow = findViewById<View>(R.id.orbGlow)
        val rest = {
            glow.alpha = 0.7f
            glow.scaleX = 1f
            glow.scaleY = 1f
        }
        val power = getSystemService(POWER_SERVICE) as? android.os.PowerManager
        if (power?.isPowerSaveMode == true) {
            rest()
            return
        }
        glowAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2000
            repeatMode = android.animation.ValueAnimator.REVERSE
            repeatCount = IDLE_GLOW_REPEATS
            addUpdateListener { animator ->
                val value = animator.animatedValue as Float
                glow.alpha = 0.5f + 0.4f * value
                val scale = 0.96f + 0.08f * value
                glow.scaleX = scale
                glow.scaleY = scale
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    rest()
                }
            })
            start()
        }
    }

    override fun onPause() {
        super.onPause()
        glowAnimator?.cancel()
        glowAnimator = null
    }

    override fun onDestroy() {
        searchInput.removeCallbacks(applyFilterNow)
        meetingCount.removeCallbacks(showSearching)
        homeSelection.destroy()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        homeSelection.save(outState)
    }

    companion object {
        const val ACTION_IMPORT_PICK = "com.meetily.mobile.ACTION_IMPORT_PICK"

        private const val TAG = "MainActivity"

        /** How long a search may read before the count line says so. */
        private const val SEARCHING_DELAY_MS = 400L

        /**
         * The home search's thread, one for the whole process like the text
         * it keeps (SearchTexts.shared), not one per screen: a rotation makes
         * a new screen, and two searches or prefills reading files side by
         * side would double what they hold. Not libraryLoader, so a query is
         * never stuck behind a library reload. One task at a time, in order;
         * its thread ends after an idle spell.
         */
        private val searchWorker = java.util.concurrent.ThreadPoolExecutor(
            1,
            1,
            LIBRARY_LOADER_IDLE_S,
            java.util.concurrent.TimeUnit.SECONDS,
            java.util.concurrent.LinkedBlockingQueue()
        ) { Thread(it, "library-search") }.apply { allowCoreThreadTimeOut(true) }

        /**
         * Bumped by each search and each prefill started, on any home
         * screen: an earlier prefill stops, also one that another home
         * screen of the process started (one opened from a notification
         * over a stopped one), since both run on [searchWorker]. Written on
         * the main thread only. See [prefillSearchTexts].
         */
        @Volatile
        private var searchTextsTurn = 0

        // Long-press sheet entries handled here rather than on the detail
        // screen; the rest are MeetingDetailActivity.ACTION_* values.
        private const val ACTION_FLAG = "flag"
        private const val ACTION_DELETE = "delete"

        /** Six half-breaths, about 12 s, ending where it started. */
        private const val IDLE_GLOW_REPEATS = 5

        /** Quiet time after the last keystroke before the library is searched. */
        private const val SEARCH_DEBOUNCE_MS = 150L

        /** Idle seconds after which the library-load thread ends (a new one starts on demand). */
        private const val LIBRARY_LOADER_IDLE_S = 30L

        /**
         * Works out the interrupted-work prompt (offerInterruptedWork) one
         * look at a time for the whole process, not per screen: a re-created
         * screen's look waits for its predecessor's, then reads what that one
         * wrote (a dead import turned into a check to offer, an orphan's audio
         * removed) instead of doing the same writes beside it.
         */
        private val interruptedWork = java.util.concurrent.Executors.newSingleThreadExecutor {
            Thread(it, "interrupted-work")
        }
    }
}
