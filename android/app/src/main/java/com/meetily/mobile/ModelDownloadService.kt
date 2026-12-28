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
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.meetily.mobile.data.HttpRangeTransport
import com.meetily.mobile.data.ResumableDownload
import com.meetily.mobile.licences.ModelTerms
import com.meetily.mobile.llm.LocalLlmModels
import com.meetily.mobile.security.ModelIntegrity
import com.meetily.mobile.security.NotificationUnlock
import com.meetily.mobile.whisper.AlignerModels
import com.meetily.mobile.whisper.DiarizationModels
import com.meetily.mobile.whisper.WhisperModels

/**
 * Foreground (dataSync) service that owns model downloads, so a 466 MB
 * Whisper model keeps downloading when the user leaves Settings or the
 * screen turns off. SettingsActivity binds as a thin observer, mirroring
 * the ImportService/ImportActivity split.
 *
 * Downloads run one at a time (parallel downloads share the same pipe and
 * finish no sooner overall), but further requests QUEUE: the user can tap a
 * whisper model, a speaker model, and an LLM back-to-back and they download
 * consecutively under one notification. Cancel (on the notification, or
 * under the progress bar in Settings) stops the current download and drops
 * the queue.
 */
class ModelDownloadService : Service() {

    interface Observer {
        fun onDownloadProgress(kind: String, key: String, percent: Int)

        /**
         * error == null means the model finished downloading, or the user
         * cancelled it ([cancelled]). When Android's daily time limit stopped
         * it, [cancelled] is false and [error] says so.
         */
        fun onDownloadDone(kind: String, key: String, cancelled: Boolean, error: String?)

        /** A request arrived while another download runs; it waits in line. */
        fun onDownloadQueued(kind: String, key: String) {}
    }

    inner class DownloadBinder : Binder() {
        val service: ModelDownloadService get() = this@ModelDownloadService
    }

    var observer: Observer? = null
        set(value) {
            field = value
            // Late binders catch up immediately — current item and queue.
            if (value != null && isRunning) {
                value.onDownloadProgress(currentKind, currentKey, percent)
                for ((kind, key) in queue) value.onDownloadQueued(kind, key)
            }
        }

    /**
     * One download. Its flags belong to it alone: a cancel, or Android's
     * time limit, marks the run it was aimed at, and the download thread
     * polls only its own run's flag. With one shared flag, a download
     * started on this instance while a cancelled one was still unwinding
     * reset that flag, and the run it was meant to stop carried on.
     */
    private class Run(val kind: String, val key: String) {
        @Volatile var cancelled = false

        /** Stopped by Android's dataSync time limit (onTimeout), not the user. */
        @Volatile var timedOut = false
    }

    /** The download running, or the last one to run. Written on the main thread. */
    @Volatile private var run: Run? = null

    /**
     * onTimeout took the service out of the foreground while its run winds
     * down. A start that arrives meanwhile has to bring it back first: it
     * was made with startForegroundService. Main thread.
     */
    private var leftForeground = false

    /** The current download's progress; see [currentPercent]. */
    var percent: Int
        get() = currentPercent
        private set(value) {
            currentPercent = value
        }
    @Volatile private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var wakeLockAcquiredMs = 0L
    private val main = Handler(Looper.getMainLooper())

    /** Waiting (kind, key) pairs; main-thread confined. */
    private val queue = ArrayDeque<Pair<String, String>>()

    /** (display name, error-or-null) per finished item, for the summary. */
    private val finished = mutableListOf<Pair<String, String?>>()

    /**
     * The user swiped this run's Live Update away: it stays an ordinary
     * notification until the queue is done (LiveUpdates). Main thread.
     */
    private var liveUpdateDismissed = false

    /** Mirrors [queue] into [queuedCount] and [queuedItems]. Main thread. */
    private fun publishQueue() {
        queuedCount = queue.size
        queuedItems = queue.toList()
    }

    override fun onBind(intent: Intent?): IBinder = DownloadBinder()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A Cancel tapped in the notification of a locked phone is left alone
        // (NotificationUnlock): as any start that changes nothing, it keeps
        // the service only for a run under way.
        if (NotificationUnlock.refuses(this, intent)) {
            if (!isRunning) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_CANCEL -> {
                // Cancel means "stop downloading models": current + queued.
                cancelAll()
                // With this start's id: a bare stopSelf() would also drop a
                // start still on its way (a model picked as the last one
                // ended), which then never reaches startForeground.
                if (!isRunning) stopSelfResult(startId)
            }
            ACTION_LIVE_DISMISSED -> {
                if (isRunning) liveUpdateDismissed = true else stopSelfResult(startId)
            }
            ACTION_START -> {
                val kind = intent.getStringExtra(EXTRA_KIND).orEmpty()
                val key = intent.getStringExtra(EXTRA_KEY).orEmpty()
                if (kind.isBlank() || key.isBlank()) return START_NOT_STICKY
                if (isRunning) {
                    if (leftForeground && !reenterForeground()) {
                        // Android's time limit for this kind of work is
                        // still spent: nothing can download now, so nothing
                        // stays parked behind this request.
                        try {
                            PendingModelSelection.onDownloadsDropped(this, listOf(kind to key))
                        } catch (_: Exception) {
                        }
                        observer?.onDownloadDone(
                            kind, key, false, getString(R.string.devicefit_download_not_started)
                        )
                        return START_NOT_STICKY
                    }
                    // Queue behind the current download unless it's already
                    // running or waiting. A cancelled download that is still
                    // unwinding (a stalled read can take a minute to notice)
                    // is not "already running": re-picking that model must
                    // queue, and finishRun starts whatever arrived after the
                    // cancel instead of dropping it.
                    val stopping = run?.cancelled == true
                    val duplicate = (!stopping && currentKind == kind && currentKey == key) ||
                        queue.any { it.first == kind && it.second == key }
                    if (!duplicate) {
                        queue.add(kind to key)
                        publishQueue()
                        observer?.onDownloadQueued(kind, key)
                        updateNotification(displayName(currentKind, currentKey), percent)
                    }
                    return START_NOT_STICKY
                }
                // A run of an earlier session on this instance (a bound
                // Settings keeps it) is over: nothing of it carries over.
                run = null
                currentStopping = false
                leftForeground = false
                finished.clear()
                liveUpdateDismissed = false
                isRunning = true
                currentKind = kind
                currentKey = key
                percent = 0
                createChannel()
                startForegroundCompat(buildNotification(displayName(kind, key), 0))
                try {
                    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                    wakeLock = pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK, "meetily:model-download"
                    ).apply {
                        setReferenceCounted(false)
                        acquire(WAKE_LOCK_TIMEOUT_MS)
                    }
                    wakeLockAcquiredMs = SystemClock.elapsedRealtime()
                } catch (_: Exception) {
                }
                runDownload(kind, key)
            }
        }
        return START_NOT_STICKY
    }

    private fun displayName(kind: String, key: String): String = when (kind) {
        KIND_DIARIZE -> DiarizationModels.byKey(key).displayName
        KIND_LLM -> LocalLlmModels.byKey(key).displayName
        KIND_ALIGN -> AlignerModels.byKey(key).displayName
        // "whisper" kind covers all transcription models; NeMo keys route
        // to their own registry.
        else -> com.meetily.mobile.whisper.TranscriptionModels.displayName(key)
    }

    private fun runDownload(kind: String, key: String) {
        val name = displayName(kind, key)
        val run = Run(kind, key)
        this.run = run
        currentStopping = false
        Thread {
            var error: String? = null
            // Per-run throttle, local to this thread (onProgress is called
            // synchronously by the downloader on it). A fresh instance per
            // run is what lets the NEXT queued item report its own early
            // progress instead of inheriting this one's final percent.
            val throttle = ProgressThrottle(NOTIFY_MIN_MS)
            try {
                val onProgress: (Int) -> Unit = { p ->
                    // Published unthrottled: the observer setter replays this
                    // to late binders, so it must never read stale.
                    percent = p
                    // A cancelled run reports nothing more: Settings and the
                    // notification say it is stopping until it has ended.
                    if (!run.cancelled && throttle.shouldPost(p, SystemClock.uptimeMillis())) {
                        renewWakeLockIfStale()
                        main.post {
                            if (isRunning && !run.cancelled) {
                                observer?.onDownloadProgress(kind, key, p)
                                updateNotification(name, p)
                            }
                        }
                    }
                }
                // A licence that passes use restrictions on must have been
                // accepted first (SettingsActivity asks); refusing here, as
                // an ordinary download error, catches any path that did not.
                ModelTerms.requireAccepted(this, key)
                when (kind) {
                    KIND_DIARIZE -> DiarizationModels.download(
                        this, DiarizationModels.byKey(key), onProgress, { run.cancelled }
                    )
                    KIND_LLM -> LocalLlmModels.download(
                        this, LocalLlmModels.byKey(key), onProgress, { run.cancelled }
                    )
                    KIND_ALIGN -> AlignerModels.download(
                        this, AlignerModels.byKey(key), onProgress, { run.cancelled }
                    )
                    else -> {
                        val nemo = com.meetily.mobile.whisper.NemoModels.byKeyOrNull(key)
                        if (nemo != null) {
                            com.meetily.mobile.whisper.NemoModels.download(
                                this, nemo, onProgress, { run.cancelled }
                            )
                        } else {
                            WhisperModels.download(
                                this, WhisperModels.byKey(key), onProgress, { run.cancelled }
                            )
                        }
                    }
                }
            } catch (e: InterruptedException) {
                // Cancelled: the partial file is kept, so the next attempt
                // resumes from where this one stopped (ResumableDownload).
            } catch (e: ResumableDownload.TooLargeException) {
                // Far larger than the catalogue says this model is: stopped,
                // and nothing of it kept.
                error = getString(R.string.download_error_too_large)
            } catch (e: ModelIntegrity.MismatchException) {
                // Not the file the catalogue pins, and nothing of it kept.
                // Where its publisher has replaced it, only a newer Recap
                // knows the new one.
                error = getString(R.string.download_error_changed)
            } catch (e: Exception) {
                error = e.message ?: getString(R.string.platform_error_network)
            }
            main.post { finishRun(run, name, error) }
        }.apply {
            this.name = "model-download"
            start()
        }
    }

    private fun finishRun(run: Run, name: String, error: String?) {
        val kind = run.kind
        val key = run.key
        val cancelled = run.cancelled
        // A model picked while it was still downloading becomes the live
        // selection only now that it is on disk (or is forgotten if the
        // download failed). Done here rather than in Settings so it happens
        // even when nobody is observing — Settings closed or destroyed —
        // and before the observer refreshes, so it renders the new choice.
        // Not for a cancelled run whose model was picked again since: that
        // request waits in the queue, and its own end settles the pick.
        if (!DownloadRunEnd.leaveToRetry(cancelled, kind, key, queue)) {
            try {
                PendingModelSelection.onDownloadFinished(this, kind, key, cancelled, error)
            } catch (_: Exception) {
            }
            // "Download both" on the first-run setup step switches on-device
            // AI on now that its model is here, or forgets that if it failed.
            try {
                OnDeviceAiSetup.onDownloadFinished(this, kind, key, cancelled, error)
            } catch (_: Exception) {
            }
        }
        // A cancel is the user's own doing, so it reports no error, even when
        // the read it broke ended in one; Android's time limit is explained.
        val userCancelled = cancelled && !run.timedOut
        observer?.onDownloadDone(
            kind, key, userCancelled,
            DownloadRunEnd.reportedError(
                userCancelled, run.timedOut, error, getString(R.string.devicefit_download_timeout)
            )
        )
        // A timed-out run is already in the list, with its explanation (onTimeout).
        if (!cancelled) finished.add(name to error)

        // Chain into the next queued download. Cancel empties the queue on
        // the main thread, as this runs, so anything still queued arrived
        // after the cancel and is a fresh request: start it, and let the
        // cancel end with the run it was aimed at.
        val next = queue.removeFirstOrNull()
        if (next != null) {
            publishQueue()
            currentKind = next.first
            currentKey = next.second
            percent = 0
            // Refresh the wakelock timeout for the new item.
            try {
                wakeLock?.acquire(WAKE_LOCK_TIMEOUT_MS)
                wakeLockAcquiredMs = SystemClock.elapsedRealtime()
            } catch (_: Exception) {
            }
            // Started first, so the notification is the new run's, not the
            // "stopping" of a cancelled one.
            runDownload(next.first, next.second)
            updateNotification(displayName(next.first, next.second), 0)
            return
        }

        try {
            wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        queue.clear()
        publishQueue()
        stopForegroundCompat()
        if (!cancelled) postCompletionNotification()
        leftForeground = false
        currentStopping = false
        isRunning = false
        stopSelf()
    }

    /**
     * Re-arms the wake lock's timeout while bytes are still arriving. A
     * single acquire lapsed after two hours, and the largest on-device models
     * take longer than that on a slow link; with the screen off the download
     * then crawled or died. A download that dies resumes from its partial
     * file, but only if the process gets another chance to run it.
     * Non-reference-counted, so a re-acquire just pushes the timeout out.
     * Called from the download thread.
     */
    private fun renewWakeLockIfStale() {
        val lock = wakeLock ?: return
        if (SystemClock.elapsedRealtime() - wakeLockAcquiredMs < WAKE_LOCK_RENEW_MS) return
        try {
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
            wakeLockAcquiredMs = SystemClock.elapsedRealtime()
        } catch (_: Exception) {
        }
    }

    /**
     * Settings' Cancel under a download's progress: the same as the
     * notification's, which a phone with Recap's notifications turned off
     * never shows. Main thread.
     */
    fun requestCancel() {
        cancelAll()
    }

    /**
     * Cancel: stops the current download and drops the queue. The run is
     * marked at once and its connection broken, so it ends within moments
     * rather than when a stalled connect or read gives up; until it has,
     * the notification says it is stopping. Main thread.
     */
    private fun cancelAll() {
        val current = run
        if (isRunning && current != null && !current.cancelled) {
            current.cancelled = true
            currentStopping = true
            abortConnections()
            updateNotification(displayName(current.kind, current.key), percent)
        }
        dropQueue()
        publishQueue()
    }

    /**
     * Breaks the model download connections open now (HttpRangeTransport),
     * off the main thread, since closing a TLS connection can write to it.
     * Which connections is decided here, so a download started after this
     * call is never touched.
     */
    private fun abortConnections() {
        val disconnect = HttpRangeTransport.abort()
        Thread(disconnect).apply {
            name = "model-download-abort"
            start()
        }
    }

    /**
     * Brings the service back into the foreground after onTimeout took it
     * out, for a start that arrives while the timed-out run winds down.
     * False when Android refuses: its time limit for this kind of work is
     * still spent.
     */
    private fun reenterForeground(): Boolean = try {
        createChannel()
        startForegroundCompat(buildNotification(displayName(currentKind, currentKey), percent))
        leftForeground = false
        true
    } catch (_: Exception) {
        false
    }

    /**
     * Empties the queue for a cancel. The dropped downloads never reach
     * finishRun, so any model picked while waiting in line is un-picked
     * here and the current selection stays. Main thread only.
     */
    private fun dropQueue() {
        if (queue.isEmpty()) return
        val dropped = queue.toList()
        queue.clear()
        try {
            PendingModelSelection.onDownloadsDropped(this, dropped)
        } catch (_: Exception) {
        }
    }

    // --- Notifications ------------------------------------------------------

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.download_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply { setShowBadge(false) }
            )
        }
    }

    private fun buildNotification(name: String, progress: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 4,
            Intent(this, SettingsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancelIntent = PendingIntent.getService(
            this, 5,
            NotificationUnlock.intent(this, ModelDownloadService::class.java, ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // Cancelled and still winding down: no second Cancel to offer.
        val stopping = run?.cancelled == true
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(getString(R.string.download_notif_title, name))
            .setContentText(
                when {
                    stopping -> getString(R.string.devicefit_download_stopping)
                    queue.isEmpty() -> getString(R.string.download_status_running, progress)
                    else -> getString(R.string.download_status_queued, progress, queue.size)
                }
            )
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
        // Needs the phone unlocked (NotificationUnlock). Settings' own
        // Cancel sends the same action unmarked and is never held back.
        if (!stopping) {
            builder.addAction(
                NotificationUnlock.button(0, getString(android.R.string.cancel), cancelIntent)
            )
        }
        // Only ever started from the user's pick in Settings or the first-run
        // setup: a Live Update on Android 16 (LiveUpdates). One bar per model;
        // the models waiting behind it vary too much in size to share one.
        val live = isRunning && LiveUpdates.requestsPromotion(
            LiveUpdates.Job.MODEL_DOWNLOAD, userStarted = true,
            sdkInt = Build.VERSION.SDK_INT, dismissed = liveUpdateDismissed
        )
        LiveUpdateBar.setBar(this, builder, live, LiveUpdates.progress(progress), progress)
        if (live) {
            LiveUpdateBar.requestPromotion(
                builder,
                PendingIntent.getService(
                    this, 6,
                    Intent(this, ModelDownloadService::class.java).setAction(ACTION_LIVE_DISMISSED),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        }
        return builder.build()
    }

    private fun updateNotification(name: String, progress: Int) {
        // Out of the foreground after onTimeout: posting would put back an
        // ongoing notification that no service owns any more.
        if (leftForeground) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            manager.notify(NOTIF_ID, buildNotification(name, progress))
        } catch (_: SecurityException) {
        }
    }

    /**
     * Android 15 caps a dataSync foreground service at six hours per day for
     * apps targeting SDK 35 and kills an app that does not stop when told.
     * Reachable here on a slow connection with several multi-hundred-megabyte
     * models queued. See ImportService.onTimeout.
     *
     * The stop used to be silent: the ongoing notification went, and the
     * summary named only models that had finished before, if any. Now the
     * summary names the model Android stopped and those that never started,
     * with what to do, and Settings hears it as that model's error.
     *
     * Leaving the foreground is the prompt part. isRunning stays set until
     * the run has wound down and finishRun stops the service, as in
     * ImportService: cleared here, a download started meanwhile ran beside
     * the one still unwinding, whose end then tore down the new one's
     * foreground and wake lock.
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    override fun onTimeout(startId: Int, fgsType: Int) {
        val current = run
        if (!isRunning || current == null) {
            stopForegroundCompat()
            stopSelf()
            return
        }
        if (!current.timedOut) {
            current.cancelled = true
            current.timedOut = true
            currentStopping = true
            finished.add(
                displayName(current.kind, current.key) to getString(R.string.devicefit_download_timeout)
            )
            abortConnections()
            // The current download's finishRun drops its pick too, but the
            // process may not live to run it; un-pick it now so the working
            // model stays.
            try {
                PendingModelSelection.onDownloadsDropped(this, listOf(current.kind to current.key))
            } catch (_: Exception) {
            }
        }
        // Dropped with the run, so named in the summary as never started.
        for ((kind, key) in queue) {
            finished.add(displayName(kind, key) to getString(R.string.devicefit_download_timeout_queued))
        }
        dropQueue()
        publishQueue()
        postCompletionNotification()
        leftForeground = true
        stopForegroundCompat()
    }

    private fun postCompletionNotification() {
        if (finished.isEmpty()) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setAutoCancel(true)
            .setSilent(true)
        if (finished.size == 1) {
            val (name, error) = finished.first()
            if (error == null) {
                builder.setContentTitle(getString(R.string.download_done_notif, name))
            } else {
                builder.setContentTitle(getString(R.string.download_failed_notif, name))
                    .setContentText(error)
                    // One line would cut off what to do about it.
                    .setStyle(NotificationCompat.BigTextStyle().bigText(error))
            }
        } else {
            // Queued batch: one summary with a line per model.
            val lines = finished.map { (name, error) ->
                if (error == null) getString(R.string.download_line_ok, name)
                else getString(R.string.download_line_fail, name, error)
            }
            val failures = finished.count { it.second != null }
            builder.setContentTitle(
                if (failures == 0) getString(R.string.download_batch_done, finished.size)
                else getString(R.string.download_batch_partial, failures)
            )
                .setContentText(lines.joinToString("  ·  "))
                .setStyle(
                    NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n"))
                )
        }
        try {
            manager.notify(NOTIF_DONE_ID, builder.build())
        } catch (_: SecurityException) {
        }
    }

    private fun startForegroundCompat(notification: Notification) {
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

    companion object {
        @Volatile var isRunning = false
            private set

        @Volatile var currentKind = ""
            private set

        @Volatile var currentKey = ""
            private set

        /** Downloads waiting behind the current one. */
        @Volatile var queuedCount = 0
            private set

        /**
         * The (kind, key) pairs waiting behind the current download, in
         * order: a snapshot for the free-space check, which has to leave room
         * for them too.
         */
        @Volatile var queuedItems: List<Pair<String, String>> = emptyList()
            private set

        /**
         * How far the current download is, percent: for the free-space check
         * of a download that would wait behind it, from any screen.
         */
        @Volatile var currentPercent = 0
            private set

        /**
         * The current download was cancelled, or Android stopped it, and is
         * still winding down: it is not "the download running" any more.
         */
        @Volatile var currentStopping = false
            private set

        /** True while [key] of [kind] is the download running, and not stopping. */
        fun isDownloading(kind: String, key: String): Boolean =
            isRunning && !currentStopping && currentKind == kind && currentKey == key

        const val ACTION_START = "com.meetily.mobile.download.START"
        const val ACTION_CANCEL = "com.meetily.mobile.download.CANCEL"

        /** The user swiped the run's Live Update away (its delete intent). */
        const val ACTION_LIVE_DISMISSED = "com.meetily.mobile.download.LIVE_DISMISSED"
        const val EXTRA_KIND = "kind"
        const val EXTRA_KEY = "model_key"
        const val KIND_WHISPER = "whisper"
        const val KIND_DIARIZE = "diarize"
        const val KIND_LLM = "llm"

        /** The word re-timing model (AlignerModels), downloaded and unpacked. */
        const val KIND_ALIGN = "align"

        /**
         * Starts the download of [key] of [kind], or queues it behind the one
         * running. Callers have already applied the licence gate
         * (licences.ModelTerms) and the free-space check (ModelSpaceCheck):
         * see SettingsActivity.pickModel and OnboardingActivity.
         *
         * Returns false when Android refused to start the service. From
         * Android 12 a foreground service cannot be started while the app is
         * in the background (ForegroundServiceStartNotAllowedException, an
         * IllegalStateException), which a free-space check finishing after
         * the user left could otherwise reach. The caller then un-parks the
         * pick and asks the user to try again.
         */
        fun start(context: Context, kind: String, key: String): Boolean = try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ModelDownloadService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_KIND, kind)
                    .putExtra(EXTRA_KEY, key)
            )
            true
        } catch (_: IllegalStateException) {
            false
        }

        /**
         * Floor between posted progress updates. 500 ms keeps the UI and the
         * notification comfortably under the system's per-package update
         * shedding threshold, so every notification we pay to build is one
         * the user actually sees.
         */
        private const val NOTIFY_MIN_MS = 500L
        private const val CHANNEL_ID = "model_download"
        private const val NOTIF_ID = 46
        private const val NOTIF_DONE_ID = 47
        private const val WAKE_LOCK_TIMEOUT_MS = 2 * 60 * 60 * 1000L
        private const val WAKE_LOCK_RENEW_MS = 10 * 60 * 1000L
    }
}
