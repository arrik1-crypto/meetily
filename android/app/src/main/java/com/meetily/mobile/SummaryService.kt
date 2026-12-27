package com.meetily.mobile

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.SpeakerSuggestions
import com.meetily.mobile.llm.EngineRun
import com.meetily.mobile.llm.LocalLlm
import com.meetily.mobile.summarize.ActionItems
import com.meetily.mobile.summarize.AiProvenance
import com.meetily.mobile.summarize.ExtractiveSummarizer
import com.meetily.mobile.summarize.LlmClient
import com.meetily.mobile.summarize.OutputLanguage
import com.meetily.mobile.summarize.SummaryTemplates

/**
 * Owns a summary generation run, so a multi-minute on-device generation
 * survives rotation, navigation, and the screen turning off — the meeting
 * page is a thin observer (the ImportService pattern). The service loads a
 * fresh copy of the meeting, generates, saves the result itself, and only
 * then reports done: the summary can no longer be lost to a destroyed
 * activity.
 */
class SummaryService : Service() {

    interface Observer {
        /** [percent] is -1 while progress is indeterminate. */
        fun onSummaryProgress(meetingId: String, percent: Int, stage: String)

        /**
         * The result is already saved when this fires. [failed] is true when
         * a run changed nothing: a notes enhancement that failed, or a summary
         * regeneration that failed and kept the existing summary (see
         * [lastFailure]).
         */
        fun onSummaryDone(meetingId: String, failed: Boolean)
    }

    inner class SummaryBinder : Binder() {
        val service: SummaryService get() = this@SummaryService
    }

    private val observers = java.util.concurrent.CopyOnWriteArraySet<Observer>()

    /** Registers [observer]; catches it up with the current state. */
    fun addObserver(observer: Observer) {
        observers.add(observer)
        if (isRunning) observer.onSummaryProgress(currentMeetingId, percent, stage)
    }

    fun removeObserver(observer: Observer) {
        observers.remove(observer)
    }

    @Volatile private var stage = ""

    @Volatile var percent = -1
        private set
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var wakeLockAcquiredMs = 0L
    private val main = Handler(Looper.getMainLooper())

    /** This run was deferred until the phone was charging; see [PowerWatch]. */
    private var chargingOnly = false

    /** Kept so a stopped run can be requeued with the template it was given. */
    private var runTemplateKey = ""

    /** Queued by AutoSummary, so its consent is re-checked; see runGeneration. */
    private var runAuto = false

    /**
     * Who decided this run's fate: still running, stopped by the unplug, or
     * committed to saving. One atomic value rather than a flag the main thread
     * sets and the worker reads, so a stop that lands after the worker has
     * committed is ignored instead of announcing — and requeueing — a summary
     * that was just saved.
     */
    private val unplugState = java.util.concurrent.atomic.AtomicInteger(RUN_ACTIVE)

    /** The charger came out mid-run, so this summary is not being written. */
    private val stoppedByUnplug: Boolean
        get() = unplugState.get() == RUN_STOPPED

    /**
     * Set by onTimeout. The worker is unwinding and the instance must refuse
     * new runs until finishRun lands, as in ImportService.
     */
    @Volatile private var timedOut = false

    /** The newest start this instance was handed; see ImportService.lastStartId. */
    private var lastStartId = 0

    /**
     * The thread running this instance's current job. A stop names it, so
     * an unplug or a timeout ends this job's generation and not an Ask or
     * a title that holds, or is waiting for, the on-device model.
     */
    @Volatile private var worker: Thread? = null

    private val powerWatch = PowerWatch { stopForUnplug() }

    override fun onBind(intent: Intent?): IBinder = SummaryBinder()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action != ACTION_START) return START_NOT_STICKY
        val meetingId = intent.getStringExtra(EXTRA_MEETING_ID).orEmpty()
        val templateKey = intent.getStringExtra(EXTRA_TEMPLATE).orEmpty()
        if (isRunning || timedOut || meetingId.isBlank()) {
            refuseStart(startId)
            return START_NOT_STICKY
        }
        val startChargingOnly = intent.getBooleanExtra(EXTRA_CHARGING_ONLY, false)
        val startAuto = intent.getBooleanExtra(EXTRA_AUTO, false)
        // What the foreground notification is built from, so set before it.
        currentMode = intent.getStringExtra(EXTRA_MODE) ?: MODE_SUMMARY
        currentMeetingId = meetingId
        // The title only, from the head of the file: this is the main
        // thread, before startForeground.
        currentTitle = MeetingStore(this).loadHeader(meetingId)?.title.orEmpty()
        percent = -1
        stage = getString(
            when (currentMode) {
                MODE_NOTES -> R.string.enhancing_notes
                MODE_SPEAKERS -> R.string.suggest_analyzing
                else -> R.string.summarizing
            }
        )
        try {
            createChannel()
            startForegroundCompat()
        } catch (_: Exception) {
            // Android 15+ refuses a dataSync foreground start once the day's
            // allowance is used up and the app has not been opened since
            // (ForegroundServiceStartNotAllowedException), for example when
            // an import finishing in the background drains a queued summary
            // after a long model download. Uncaught, that crashed the app.
            abandonStart(startId, meetingId, templateKey, startChargingOnly, startAuto)
            return START_NOT_STICKY
        }
        isRunning = true
        // Closes JobGate's "a start is on its way" window; see
        // JobGate.canStartBatch.
        JobGate.onBatchStarted()
        chargingOnly = startChargingOnly
        runTemplateKey = templateKey
        runAuto = startAuto
        unplugState.set(RUN_ACTIVE)
        lastStopped = false
        lastFailure = null
        lastFailureHint = com.meetily.mobile.security.LocalNetworkAccess.Hint.NONE
        lastLocalNetworkText = null
        // finishRun clears the abort flag when a stopped run ends; clearing it
        // here as well means nothing left over can kill this run's first
        // decode.
        LocalLlm.clearAbort()
        acquireWakeLock()
        // This run's engine, decided here once: every step uses it, and what
        // is said about the run names it, whatever is chosen meanwhile.
        val engine = EngineRun.begin(this)
        // Only the deferred summary pass is watched. A summary the user
        // tapped for themselves while plugged in is theirs to wait for, and
        // notes/speaker runs are seconds rather than minutes. And only on
        // device: the stop cannot reach an HTTP request, so for an endpoint
        // it saved no battery and threw away a finished (and paid-for)
        // summary, only to upload the transcript again on the next charge.
        powerWatch.arm(
            this,
            chargingOnly && currentMode == MODE_SUMMARY && engine.onDevice
        )
        // Only a summary run is worth resuming after a process death: notes
        // enhancement and speaker suggestions are quick, and re-running them
        // unasked would be more surprising than useful.
        if (currentMode == MODE_SUMMARY) {
            com.meetily.mobile.data.JobQueue.markRunning(
                this, com.meetily.mobile.data.JobQueue.KIND_SUMMARY, meetingId, templateKey
            )
        }
        when (currentMode) {
            MODE_NOTES -> runNotesEnhance(meetingId, engine)
            MODE_SPEAKERS -> runSpeakerSuggest(meetingId, engine)
            else -> runGeneration(meetingId, templateKey, engine)
        }
        return START_NOT_STICKY
    }

    /**
     * Notes-enhancement run (same lifecycle as a summary run): expands the
     * user's rough notes with transcript context via the configured LLM,
     * keeping the pre-enhancement notes on the meeting for revert.
     */
    private fun runNotesEnhance(meetingId: String, engine: EngineRun) {
        val store = MeetingStore(this)
        val settings = AppSettings(this)
        Thread {
            val meeting = store.load(meetingId)
            if (meeting == null || meeting.notes.isBlank()) {
                main.post { finishRun(meetingId, failed = meeting != null) }
                return@Thread
            }
            val listener: (Int, Int) -> Unit = { section, total ->
                if (total > 0) {
                    setProgress(
                        progressPercent(section, total),
                        getString(R.string.summary_stage_condense, section, total)
                    )
                } else {
                    setProgress(88, getString(R.string.notes_stage_writing))
                }
            }
            LocalLlm.stageListener = listener
            var failed = false
            var unsaved = false
            try {
                val enhanced = LlmClient.enhanceNotes(
                    settings.llmBaseUrl, settings.llmApiKey, settings.llmModel,
                    settings.localOnlyLlm, engine,
                    meeting.notes, meeting.transcriptTextWithSpeakers(),
                    OutputLanguage.clauseFor(
                        OutputLanguage.Kind.NOTES, settings.summaryLanguage,
                        meeting.language, meeting.translated
                    )
                )
                if (enhanced.isBlank()) throw RuntimeException("empty result")
                // Onto the copy on disk, as one locked read-modify-write: the
                // user may have edited elsewhere meanwhile (a star, a speaker
                // name), and a load here and a save later put the older copy
                // back over an edit saved in between.
                unsaved = !store.mutate(meetingId) { target ->
                    // Keep the OLDEST original across repeat enhancements, so
                    // Revert always restores the user's own notes.
                    if (target.notesOriginal.isBlank()) {
                        target.notesOriginal = target.notes
                    }
                    target.notes = enhanced.trim()
                }
                if (unsaved) throw RuntimeException("not saved")
            } catch (e: Exception) {
                failed = true // original notes stay untouched
                // The notification says why when the endpoint failed, in its
                // fixed words (see runGeneration), and when the notes could
                // not be stored.
                lastFailure = LocalNetworkUi.savedFailureText(this, e)
                    ?: if (unsaved) getString(R.string.notes_save_failed) else null
            } finally {
                // Only our own: a timed-out worker finishing late must not
                // wipe the listener of a newer run waiting on the model.
                if (LocalLlm.stageListener === listener) LocalLlm.stageListener = null
            }
            main.post { finishRun(meetingId, failed) }
        }.apply {
            name = "notes-enhance-service"
            worker = this
            failOnError(this, meetingId)
            start()
        }
    }

    /**
     * Speaker attribution across the whole transcript. Nothing is written to
     * the meeting: the proposals are staged for the user to accept or reject
     * when they next open it, which is what lets this run happen in the
     * background at all.
     */
    private fun runSpeakerSuggest(meetingId: String, engine: EngineRun) {
        val store = MeetingStore(this)
        val settings = AppSettings(this)
        Thread {
            val meeting = store.load(meetingId)
            if (meeting == null || meeting.segments.isEmpty()) {
                main.post { finishRun(meetingId, failed = meeting != null) }
                return@Thread
            }
            val lines = meeting.segments.map { it.text to it.speaker }
            val attendees = meeting.attendees.toList()
            var failed = false
            try {
                val suggestions = LlmClient.suggestSpeakersWindowed(
                    settings.llmBaseUrl, settings.llmApiKey, settings.llmModel,
                    settings.localOnlyLlm, engine, lines, attendees
                ) { window, total ->
                    setProgress(
                        progressPercent(window, total),
                        getString(R.string.speakers_stage_window, window, total)
                    )
                }
                // Filtered again at review time against the meeting as it
                // then stands; this pass only avoids staging obvious noise.
                // The segments are passed so the file records which
                // transcript these indices belong to; stillMatch() checks it
                // at review time.
                SpeakerSuggestions.save(
                    this,
                    meetingId,
                    SpeakerSuggestions.applicable(suggestions, meeting.segments),
                    meeting.segments
                )
            } catch (e: Exception) {
                failed = true
                lastFailure = LocalNetworkUi.savedFailureText(this, e)
            }
            main.post { finishRun(meetingId, failed) }
        }.apply {
            name = "speaker-suggest-service"
            worker = this
            failOnError(this, meetingId)
            start()
        }
    }

    private fun runGeneration(meetingId: String, templateKey: String, engine: EngineRun) {
        val store = MeetingStore(this)
        val settings = AppSettings(this)
        Thread {
            val meeting = store.load(meetingId)
            if (meeting == null) {
                main.post { finishRun(meetingId) }
                return@Thread
            }
            // What this run is summarising. An accuracy check can be accepted
            // while the model works; the save compares against this to decide
            // whether the result is already out of date.
            val startFingerprint =
                com.meetily.mobile.data.MeetingMerge.transcriptFingerprint(meeting.segments)
            // Effective template = instructions + the user's depth setting +
            // shared output rules (custom templates get the rules too).
            val template = SummaryTemplates.personalised(
                SummaryTemplates.effective(
                    SummaryTemplates.byKey(this, templateKey), settings.summaryDepth,
                    OutputLanguage.clauseFor(
                        OutputLanguage.Kind.SUMMARY, settings.summaryLanguage,
                        meeting.language, meeting.translated
                    )
                ),
                settings.userName
            )
            // Recorded with the summary: the language a model was asked to
            // write in. A summary picked from the transcript is in its words.
            val askedLanguage = OutputLanguage.target(
                settings.summaryLanguage, meeting.language, meeting.translated
            )
            // English word lists and action phrases only where they fit.
            val englishHeuristics = com.meetily.mobile.data.MeetingLanguage
                .englishHeuristics(meeting.transcriptLanguage())
            // An automatic summary may have waited hours for a charger. If the
            // consent it was queued under has since been withdrawn — the
            // engine switched to an endpoint, or auto-summary turned off —
            // nothing is sent anywhere. JobGate checks this at drain; this
            // covers a settings change between then and now.
            if (runAuto && !settings.autoSummaryAllowed) {
                main.post { finishRun(meetingId, quiet = true) }
                return@Thread
            }
            val useLlm = settings.useLlm && settings.llmConfigured
            // Recorded with the summary: its fixed disclaimer and any AI
            // output report go by what wrote it, not by later settings.
            val modelUsed = AiProvenance.modelKey(
                useLlm, engine.onDevice, settings.localLlmModel, settings.llmModel
            )
            val rawTranscript = meeting.transcriptText()
            val speakerTranscript = meeting.transcriptTextWithSpeakers()
            val notes = meeting.notes + photoTextBlock(meeting)
            val highlights = meeting.highlightedTexts()

            // Map-reduce progress from the local engine surfaces as stages:
            // sections map onto 0-85%, the final write sits near the end,
            // and everything else stays indeterminate.
            val listener: (Int, Int) -> Unit = { section, total ->
                if (total > 0) {
                    setProgress(
                        progressPercent(section, total),
                        getString(R.string.summary_stage_condense, section, total)
                    )
                } else {
                    setProgress(88, getString(R.string.summary_stage_writing))
                }
            }
            LocalLlm.stageListener = listener
            var parsedItems: List<com.meetily.mobile.data.ActionItem>? = null
            var generationFailed = false
            var llmFailure: String? = null
            var localNetworkText: String? = null
            var localNetworkHint = com.meetily.mobile.security.LocalNetworkAccess.Hint.NONE
            val result = try {
                if (useLlm) {
                    val raw = LlmClient.summarize(
                        settings.llmBaseUrl, settings.llmApiKey, settings.llmModel,
                        settings.localOnlyLlm, engine, speakerTranscript, notes,
                        meeting.attendees.toList(), highlights, template
                    )
                    val (clean, items) = ActionItems.splitLlmOutput(raw)
                    parsedItems = items
                    clean
                } else {
                    ExtractiveSummarizer.summarize(
                        rawTranscript, notes, highlights, template.extractiveActionsOnly,
                        englishHeuristics
                    )
                }
            } catch (e: Exception) {
                generationFailed = true
                // A local AI server never reached is said plainly; on Android
                // 17 with a build targeting it, that can be the permission.
                localNetworkHint = LocalNetworkUi.hint(this, e)
                // What heads the saved fallback and goes in the notification
                // is the endpoint's fixed sentence, never the error's text:
                // that can quote the API key, the address in full or the
                // server's own words, and it stays in the meeting, its
                // backups and its exports.
                val endpointUsed = useLlm && !engine.onDevice
                localNetworkText = LocalNetworkUi.savedFailureText(this, e)
                    ?: if (endpointUsed) {
                        LocalNetworkUi.endpointFailedText(this, settings.llmBaseUrl)
                    } else {
                        null
                    }
                llmFailure = localNetworkText
                    ?: (if (endpointUsed) null else e.message)
                    ?: getString(R.string.platform_error_unknown)
                val fallback = ExtractiveSummarizer.summarize(
                    rawTranscript, notes, highlights, template.extractiveActionsOnly,
                    englishHeuristics
                )
                // The hint is a whole sentence, so it heads the fallback on
                // its own rather than inside the usual parentheses.
                val header = localNetworkText?.let {
                    getString(R.string.platform_lan_fallback_header, it)
                } ?: getString(R.string.llm_failed_fallback, llmFailure)
                header + "\n\n" + fallback
            } finally {
                // Only our own: a timed-out worker finishing late must not
                // wipe the listener of a newer run waiting on the model.
                if (LocalLlm.stageListener === listener) LocalLlm.stageListener = null
            }
            // A generation that returned normally is a real summary, whatever
            // arrived meanwhile: keep it, and let a late unplug stop go.
            // Otherwise commit only if no stop got here first.
            val committed = if (generationFailed) {
                unplugState.compareAndSet(RUN_ACTIVE, RUN_COMMITTED)
            } else {
                unplugState.set(RUN_COMMITTED)
                true
            }
            if (!committed || (generationFailed && timedOut)) {
                // Nothing is written. The catch above has already turned the
                // stopped generation into the extractive fallback, and saving
                // THAT would quietly downgrade the meeting's summary as the
                // price of unplugging a cable — or of Android's time limit.
                main.post { finishRun(meetingId) }
                return@Thread
            }
            if (llmFailure != null) {
                // Whichever way this ends, kept or written as the on-device
                // fallback, the screens and the notification give the
                // endpoint's failure sentence (localNetworkText, set for any
                // failure of the endpoint), and the way to the permission
                // when a local server was out of reach for want of it.
                lastLocalNetworkText = localNetworkText
                lastFailureHint = localNetworkHint
                // A failed regeneration must not cost the user what they had.
                // Saving the fallback here replaced a good summary with an
                // error line and swapped curated action items for regex
                // matches — every tick lost, every reminder cancelled — and
                // then announced "Summary ready". The fallback is only worth
                // writing onto a meeting that has nothing yet.
                val current = store.load(meetingId) ?: meeting
                if (com.meetily.mobile.data.SummaryAlternatives.hasAny(current) ||
                    current.actionItems.isNotEmpty()
                ) {
                    lastFailure = llmFailure
                    main.post { finishRun(meetingId, failed = true) }
                    return@Thread
                }
            }
            val finalItems = parsedItems
                ?: ActionItems.fromMeetingContent(
                    meeting.segments.toList(), notes, englishHeuristics
                )

            // Save onto a FRESH copy, as one read-modify-write under the store
            // lock: the user may have edited the meeting (notes, tags, speaker
            // names) while the model was thinking, and an accuracy check can
            // save a new transcript at any moment. A plain load-then-save
            // could lose that transcript, or have this summary lost under it.
            val droppedReminders = mutableListOf<String>()
            val saved = store.mutate(meetingId) { target ->
                // A failed generation saved its extractive fallback.
                val wroteModel = if (generationFailed) AiProvenance.EXTRACTIVE else modelUsed
                // Skipped when a model wrote this summary but its item list
                // never arrived (no marker, or an array cut off at the reply
                // limit): regex guesses in its place cost the ticks and
                // reminders of the items the meeting has, so they stay.
                if (!ActionItems.keepExisting(
                        useLlm && !generationFailed, parsedItems, target.actionItems
                    )
                ) {
                    /*
                     * Carry the user's state across a regeneration.
                     *
                     * The list was replaced wholesale, which threw away every tick
                     * the user had made and every reminder they had set — and worse,
                     * left the alarms armed, so a notification still fired for an
                     * item that no longer existed. Items are matched on normalised
                     * task text, but a match keeps the OLD exact text: an armed
                     * alarm and ReminderReceiver both key on the exact string, so a
                     * re-cased task from the model would orphan its alarm.
                     */
                    val previous = target.actionItems.associateBy { ActionItems.matchKey(it.task) }
                    val merged = finalItems.map { fresh ->
                        val old = previous[ActionItems.matchKey(fresh.task)]
                        if (old == null) {
                            fresh
                        } else {
                            fresh.copy(
                                task = old.task, done = old.done, remindAtMs = old.remindAtMs
                            )
                        }
                    }
                    // Anything the new summary dropped takes its alarm with it,
                    // cancelled after the write so the lock stays short.
                    val keptKeys = merged.map { ActionItems.matchKey(it.task) }.toSet()
                    for (gone in target.actionItems) {
                        if (ActionItems.matchKey(gone.task) !in keptKeys && gone.remindAtMs != null) {
                            droppedReminders.add(gone.task)
                        }
                    }
                    target.actionItems = merged.toMutableList()
                    // Which run wrote the items, kept with them: a switch to
                    // another summary later leaves them as this run wrote them,
                    // with this run's notices (AiDisclaimers).
                    target.actionItemsTemplate =
                        com.meetily.mobile.data.SummaryAlternatives.key(template.key)
                    target.actionItemsModel = wroteModel
                }
                // The summary shown until now is kept under its template
                // unless this run made the same template again; the new one
                // is shown (SummaryAlternatives). Up to date only if the
                // transcript is still the one that was summarised. Clearing
                // the flag unconditionally hid the "out of date" hint when a
                // check was accepted during the run.
                com.meetily.mobile.data.SummaryAlternatives.adoptRun(
                    target,
                    com.meetily.mobile.data.SavedSummary(
                        template = template.key,
                        model = wroteModel,
                        language = if (wroteModel == AiProvenance.EXTRACTIVE) {
                            meeting.transcriptLanguage()
                        } else {
                            askedLanguage
                        },
                        text = result,
                        createdAtMs = System.currentTimeMillis(),
                        stale = com.meetily.mobile.data.MeetingMerge
                            .transcriptFingerprint(target.segments) != startFingerprint
                    )
                )
            }
            if (saved) {
                for (task in droppedReminders) {
                    runCatching {
                        com.meetily.mobile.reminders.Reminders
                            .cancelActionItem(this, meetingId, task)
                    }
                }
            } else {
                android.util.Log.e(
                    "SummaryService",
                    "summary for $meetingId could not be written to disk"
                )
                lastFailure = getString(R.string.summary_save_failed)
                // Nothing was written, so that is the news, not the server.
                lastLocalNetworkText = null
                lastFailureHint = com.meetily.mobile.security.LocalNetworkAccess.Hint.NONE
            }

            main.post { finishRun(meetingId, failed = !saved) }
        }.apply {
            name = "summary-service"
            worker = this
            failOnError(this, meetingId)
            start()
        }
    }

    /**
     * What a run's own handlers leave alone, too little memory for a meeting
     * of very many hours above all, ends the run as failed, as in the other
     * background services. It would end Recap otherwise, and a recording
     * that goes on beside the run.
     */
    private fun failOnError(thread: Thread, meetingId: String) {
        thread.setUncaughtExceptionHandler { _, error ->
            if (error is OutOfMemoryError) lastFailure = getString(R.string.platform_error_memory)
            main.post { finishRun(meetingId, failed = true) }
        }
    }

    /**
     * A renewable slice rather than one fixed grant.
     *
     * A local summary is a map-reduce over however many sections the
     * transcript has, with no wall-clock budget anywhere in LocalLlm, so a
     * long meeting outlives any single lock. When it expired the device
     * suspended with the screen off and the run stalled indefinitely behind a
     * progress bar that still looked alive — and because JobQueue still had
     * the job marked running, every queued import sat behind it. Renewing
     * from the progress callback keeps the lock alive exactly as long as work
     * is happening, and no longer. Same shape as ImportService.
     */
    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val lock = wakeLock ?: pm.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK, "meetily:summary"
            ).also {
                it.setReferenceCounted(false)
                wakeLock = it
            }
            lock.acquire(WAKE_LOCK_MS)
            wakeLockAcquiredMs = System.currentTimeMillis()
        } catch (_: Exception) {
        }
    }

    private fun renewWakeLockIfStale() {
        // Released by onTimeout; a worker still unwinding must not take it back.
        if (timedOut) return
        if (System.currentTimeMillis() - wakeLockAcquiredMs >= WAKE_LOCK_RENEW_MS) {
            acquireWakeLock()
        }
    }

    /**
     * Turns down a start without breaking the startForegroundService
     * contract; see ImportService.refuseStart.
     */
    private fun refuseStart(startId: Int) {
        if (isRunning && !timedOut) return // already foreground; the run stops itself
        try {
            createChannel()
            startForegroundCompat()
        } catch (_: Exception) {
            // Foreground time already exhausted; nothing more can be done.
        }
        stopForegroundCompat()
        // A timed-out run's own finish stops the service, with this start's id.
        if (!isRunning) stopSelfResult(startId)
    }

    /**
     * Android would not let this run go foreground (onStartCommand). Nothing
     * has started: a summary goes back on the queue with the flags it came
     * with, so it runs once the app is opened again (which also resets the
     * limit); notes and speaker runs, asked for on the spot, are reported
     * as not done.
     */
    private fun abandonStart(
        startId: Int,
        meetingId: String,
        templateKey: String,
        startChargingOnly: Boolean,
        startAuto: Boolean
    ) {
        // The start arrived, so JobGate is not waiting for it any more.
        JobGate.onBatchStarted()
        val requeued = currentMode == MODE_SUMMARY
        if (requeued) {
            com.meetily.mobile.data.JobQueue.enqueue(
                this,
                com.meetily.mobile.data.JobQueue.Job(
                    com.meetily.mobile.data.JobQueue.KIND_SUMMARY,
                    meetingId,
                    templateKey,
                    System.currentTimeMillis(),
                    chargingOnly = startChargingOnly,
                    // Only AutoSummary queues summaries nobody asked for.
                    required = !startAuto,
                    auto = startAuto
                )
            )
            if (startChargingOnly) ChargingJobService.schedule(this)
        }
        val body = getString(
            if (requeued) R.string.summary_fgs_exhausted_queued else R.string.fgs_timeout_summary
        )
        lastStopped = false
        lastFailure = body
        lastFailureHint = com.meetily.mobile.security.LocalNetworkAccess.Hint.NONE
        lastLocalNetworkText = null
        observers.forEach { it.onSummaryDone(meetingId, true) }
        postNotStartedNotification(meetingId, body)
        currentMeetingId = ""
        currentTitle = ""
        currentMode = MODE_SUMMARY
        percent = -1
        stopSelfResult(startId)
    }

    private fun setProgress(newPercent: Int, text: String) {
        percent = newPercent
        stage = text
        renewWakeLockIfStale()
        main.post {
            if (isRunning) {
                observers.forEach {
                    it.onSummaryProgress(currentMeetingId, newPercent, text)
                }
                updateNotification(text)
            }
        }
    }

    /**
     * Android 15 caps a dataSync foreground service at six hours per day for
     * apps targeting SDK 35 and kills an app that does not stop when told.
     * A local LLM summarising a long meeting is squarely in that budget once
     * an import has already spent part of it, and nothing overrode this — so
     * the outcome was a crash rather than a stop. See ImportService.onTimeout.
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    override fun onTimeout(startId: Int, fgsType: Int) {
        if (!isRunning) {
            stopForegroundCompat()
            stopSelfResult(lastStartId)
            return
        }
        timedOut = true
        powerWatch.disarm(this)
        // The worker is one long native call; without this it went on
        // generating after the service stopped, next to whatever heavy job
        // the gate let in once isRunning was cleared.
        worker?.let { LocalLlm.requestAbort(it) }
        // Reported as a failure, because that is what it is from the user's
        // side: no summary, and re-running it is the way to get one.
        postTimeoutNotification(currentMeetingId)
        try {
            wakeLock?.release()
        } catch (_: Exception) {
        }
        // isRunning deliberately NOT cleared: as in ImportService.onTimeout,
        // the worker is still unwinding and finishRun clears it when the run
        // is genuinely over, so no second heavy job starts beside it.
        stopForegroundCompat()
    }

    /**
     * Ends a charging-deferred run because the phone came off power, and puts
     * the job back on the queue still marked as waiting for a charger — so
     * plugging back in picks it up exactly as the original deferral would.
     */
    private fun stopForUnplug() {
        // Loses to a worker that has already committed its result.
        if (!isRunning || !unplugState.compareAndSet(RUN_ACTIVE, RUN_STOPPED)) return
        setProgress(percent, getString(R.string.unplugged_stopped_title))
        // The generation is one long native call; this is what ends it.
        worker?.let { LocalLlm.requestAbort(it) }
    }

    /** [quiet]: nothing ran (withdrawn consent), so nothing is announced. */
    private fun finishRun(meetingId: String, failed: Boolean = false, quiet: Boolean = false) {
        // The worker has returned by now, so the stop an unplug or a timeout
        // raised has done its job. Left raised it outlived the run: every
        // other on-device feature — Ask, catch-up, titles, briefs — failed
        // with "generation was stopped" until the next summary started.
        LocalLlm.clearAbort()
        // And the model itself goes. The gate exists so a multi-GB LLM is
        // never resident beside Whisper, and the job drained next is often
        // exactly that. The generation has returned, so this frees at once.
        LocalLlm.release()
        try {
            wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        wakeLockAcquiredMs = 0L
        powerWatch.disarm(this)
        val wasTimedOut = timedOut
        if (currentMode == MODE_SUMMARY) {
            com.meetily.mobile.data.JobQueue.finished(
                this, com.meetily.mobile.data.JobQueue.KIND_SUMMARY, meetingId
            )
            // After finished(), so the marker and the requeued job are never
            // both in the queue for the same meeting.
            if (stoppedByUnplug) requeueForCharging(meetingId)
        }
        lastStopped = stoppedByUnplug
        observers.forEach { it.onSummaryDone(meetingId, failed) }
        if (stoppedByUnplug) {
            postUnpluggedNotification(currentTitle)
        } else if (!wasTimedOut && !quiet) {
            // Always announce completion — on-device runs take minutes, and
            // the user asked to see the finish from anywhere. A timeout has
            // already said what happened.
            postDoneNotification(meetingId, failed)
        }
        unplugState.set(RUN_ACTIVE)
        chargingOnly = false
        runAuto = false
        timedOut = false
        isRunning = false
        currentMeetingId = ""
        currentTitle = ""
        currentMode = MODE_SUMMARY
        percent = -1
        // Start the next queued job while this service is still foreground —
        // that is what makes the start legal on Android 12+, and it is what
        // keeps two heavy engines from ever overlapping. Not after a timeout:
        // the foreground is already gone and the dataSync budget spent.
        if (!wasTimedOut) JobGate.drain(this)
        // False when drain just started another job on this same class; its
        // pending start keeps the service, and the notification is replaced.
        if (stopSelfResult(lastStartId)) stopForegroundCompat()
    }

    // --- Notifications ------------------------------------------------------

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.summary_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply { setShowBadge(false) }
            )
        }
    }

    private fun buildNotification(text: String): Notification {
        // What a lock screen that hides notification contents shows in its
        // place: the same job and progress under the title used for a
        // meeting without a name, never the meeting's own. [text] is a
        // stage of the work and names nothing.
        val publicVersion = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sparkle)
            .setContentTitle(
                getString(
                    when (currentMode) {
                        MODE_NOTES -> R.string.enhancing_notes
                        MODE_SPEAKERS -> R.string.suggest_analyzing
                        else -> R.string.summary_notif_title
                    }
                )
            )
            .setContentText(text)
            .setProgress(100, percent.coerceAtLeast(0), percent < 0)
            .setOngoing(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sparkle)
            .setContentTitle(
                when {
                    currentMode == MODE_NOTES && currentTitle.isNotBlank() ->
                        getString(R.string.notes_notif_title_named, currentTitle)
                    currentMode == MODE_NOTES ->
                        getString(R.string.enhancing_notes)
                    currentMode == MODE_SPEAKERS && currentTitle.isNotBlank() ->
                        getString(R.string.speakers_notif_title_named, currentTitle)
                    currentMode == MODE_SPEAKERS ->
                        getString(R.string.suggest_analyzing)
                    currentTitle.isNotBlank() ->
                        getString(R.string.summary_notif_title_named, currentTitle)
                    else -> getString(R.string.summary_notif_title)
                }
            )
            .setContentText(text)
            .setProgress(100, percent.coerceAtLeast(0), percent < 0)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openMeetingIntent(currentMeetingId, 6))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .build()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            manager.notify(NOTIF_ID, buildNotification(text))
        } catch (_: SecurityException) {
        }
    }

    private fun postDoneNotification(meetingId: String, failed: Boolean) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val title = when {
            currentMode == MODE_NOTES && failed -> getString(R.string.notes_failed_notif)
            currentMode == MODE_NOTES -> getString(R.string.notes_done_notif)
            currentMode == MODE_SPEAKERS && failed ->
                getString(R.string.speakers_failed_notif)
            currentMode == MODE_SPEAKERS ->
                if (SpeakerSuggestions.isPending(this, meetingId)) {
                    getString(R.string.speakers_done_notif)
                } else {
                    getString(R.string.suggest_none)
                }
            failed -> getString(R.string.summary_failed_notif)
            else -> getString(R.string.summary_done_notif)
        }
        val text = when {
            // Notes and speakers: why an endpoint request failed, in its
            // fixed words, that the memory ran out, or that the notes could
            // not be stored; nothing for any other failure.
            currentMode != MODE_SUMMARY -> if (failed) lastFailure else null
            failed -> lastFailure
            // Written on the phone because a local server was out of reach:
            // "Summary ready" alone would hide that.
            else -> lastLocalNetworkText
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sparkle)
            .setContentTitle(title)
            .setContentText(text)
            // The local network hints run to two sentences.
            .setStyle(text?.let { NotificationCompat.BigTextStyle().bigText(it) })
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(openMeetingIntent(meetingId, 7))
            // The text can be a failure reason that names the AI server,
            // or a local network hint: a lock screen that hides
            // notification contents shows the title alone, a fixed phrase
            // such as "Summary not updated" that names nothing.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_sparkle)
                    .setContentTitle(title)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .build()
            )
            .build()
        try {
            manager.notify(NOTIF_DONE_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    /**
     * Puts the stopped summary back on the queue, still marked as waiting for
     * power — and still marked automatic, so its consent is re-checked when
     * it runs. Plugging back in wakes it through exactly the path the
     * original deferral used — see ChargingJobService.
     */
    private fun requeueForCharging(meetingId: String) {
        com.meetily.mobile.data.JobQueue.enqueue(
            this,
            com.meetily.mobile.data.JobQueue.Job(
                com.meetily.mobile.data.JobQueue.KIND_SUMMARY,
                meetingId,
                runTemplateKey,
                System.currentTimeMillis(),
                chargingOnly = true,
                auto = runAuto
            )
        )
        ChargingJobService.schedule(this)
    }

    /**
     * Android's daily foreground-service limit ended the run. Not
     * postDoneNotification: for a summary that says "Summary ready", and
     * none was written.
     */
    private fun postTimeoutNotification(meetingId: String) {
        postNotStartedNotification(meetingId, getString(R.string.fgs_timeout_summary))
    }

    /** As [postTimeoutNotification], with [body] saying what happens next. */
    private fun postNotStartedNotification(meetingId: String, body: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val title = when (currentMode) {
            MODE_NOTES -> getString(R.string.notes_failed_notif)
            MODE_SPEAKERS -> getString(R.string.speakers_failed_notif)
            else -> getString(R.string.summary_timeout_notif)
        }
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sparkle)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(openMeetingIntent(meetingId, 7))
            .build()
        try {
            manager.notify(NOTIF_DONE_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    private fun postUnpluggedNotification(title: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sparkle)
            .setContentTitle(getString(R.string.unplugged_stopped_title))
            .setContentText(getString(R.string.unplugged_stopped_summary, title))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(getString(R.string.unplugged_stopped_summary, title))
            )
            .setAutoCancel(true)
            .setSilent(true)
            .setContentIntent(openMeetingIntent(currentMeetingId, 7))
            // The body names the meeting: a lock screen that hides
            // notification contents shows the title alone.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_sparkle)
                    .setContentTitle(getString(R.string.unplugged_stopped_title))
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .build()
            )
            .build()
        try {
            manager.notify(NOTIF_DONE_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    private fun openMeetingIntent(meetingId: String, code: Int): PendingIntent =
        PendingIntent.getActivity(
            this, code,
            Intent(this, MeetingDetailActivity::class.java)
                .putExtra(MeetingDetailActivity.EXTRA_MEETING_ID, meetingId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun startForegroundCompat() {
        val notification = buildNotification(stage)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID, notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun photoTextBlock(meeting: com.meetily.mobile.data.Meeting): String {
        // Blank entries only record that OCR found nothing in that photo.
        val texts = meeting.photoTexts.values.filter { it.isNotBlank() }
        if (texts.isEmpty()) return ""
        return "\n\n[Text captured from attached photos and whiteboards]\n" +
            texts.joinToString("\n---\n").take(4_000)
    }

    companion object {
        private const val WAKE_LOCK_MS = 30 * 60 * 1000L
        private const val WAKE_LOCK_RENEW_MS = 10 * 60 * 1000L

        @Volatile var isRunning = false
            private set

        @Volatile var currentMeetingId = ""
            private set

        @Volatile var currentTitle = ""
            private set

        /** What the current run produces: a summary or enhanced notes. */
        @Volatile var currentMode = MODE_SUMMARY
            private set

        /** Condensation covers 0-85%; section N reports as it starts. */
        fun progressPercent(section: Int, total: Int): Int =
            if (total <= 0) -1 else ((section - 1) * 85 / total).coerceIn(0, 85)

        const val ACTION_START = "com.meetily.mobile.summary.START"
        const val EXTRA_MEETING_ID = "meeting_id"
        const val EXTRA_TEMPLATE = "template"
        const val EXTRA_MODE = "mode"
        const val EXTRA_CHARGING_ONLY = "charging_only"
        /** Queued by AutoSummary; see JobQueue.Job.auto. */
        const val EXTRA_AUTO = "auto"
        const val MODE_SUMMARY = "summary"
        const val MODE_NOTES = "notes"
        const val MODE_SPEAKERS = "speakers"

        /**
         * Whether the run observers were just told about ended because the
         * charger came out, rather than finishing. Read alongside
         * currentMode/currentTitle, which are also still set at that point:
         * without it the home screen toasts "summary ready" for a summary
         * that was deliberately stopped and never written.
         */
        @Volatile
        var lastStopped = false
            internal set

        /**
         * Why the summary run observers were just told about failed, when it
         * did; null otherwise. The meeting itself was left untouched.
         */
        @Volatile
        var lastFailure: String? = null
            internal set

        /**
         * Whether [lastFailure] is a local AI server out of reach, and the
         * local network permission the likely reason (LocalNetworkUi).
         */
        @Volatile
        var lastFailureHint = com.meetily.mobile.security.LocalNetworkAccess.Hint.NONE
            internal set

        /**
         * Why the AI endpoint failed the summary run observers were just told
         * about, in the endpoint's fixed words (LocalNetworkUi.savedFailureText:
         * a local server out of reach, a refusal, an error status), for a
         * failed run and for one that wrote the on-device fallback instead;
         * null when the endpoint was not why. [lastFailureHint] says whether
         * the local network permission is the way out.
         */
        @Volatile
        var lastLocalNetworkText: String? = null
            internal set
        private const val CHANNEL_ID = "summary"
        private const val NOTIF_ID = 50
        private const val RUN_ACTIVE = 0
        private const val RUN_STOPPED = 1
        private const val RUN_COMMITTED = 2
        private const val NOTIF_DONE_ID = 51

        fun start(
            context: Context,
            meetingId: String,
            templateKey: String,
            mode: String = MODE_SUMMARY,
            /** This run only got to start because the phone is charging. */
            chargingOnly: Boolean = false,
            /** Queued by AutoSummary; consent is re-checked before it runs. */
            auto: Boolean = false
        ) {
            val intent = Intent(context, SummaryService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_MEETING_ID, meetingId)
                .putExtra(EXTRA_TEMPLATE, templateKey)
                .putExtra(EXTRA_MODE, mode)
                .putExtra(EXTRA_CHARGING_ONLY, chargingOnly)
                .putExtra(EXTRA_AUTO, auto)
            androidx.core.content.ContextCompat.startForegroundService(context, intent)
        }
    }
}
