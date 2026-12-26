package com.meetily.mobile

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import android.util.Log
import androidx.annotation.WorkerThread
import com.meetily.mobile.data.AudioStore
import com.meetily.mobile.data.BackupManager
import com.meetily.mobile.data.JobQueue
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.MeetingTrash
import com.meetily.mobile.data.OrphanFiles
import com.meetily.mobile.data.PassageSwap
import com.meetily.mobile.data.SpeakerSuggestions
import com.meetily.mobile.data.TranscriptDraft
import com.meetily.mobile.data.Trash
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Finishes what an earlier process left half done (a "Keep meeting audio"
 * removal, a removal of audio, a save of a meeting or of a result waiting
 * for review), then deletes files in the photo, attachment and audio folders
 * that nothing refers to (OrphanFiles). At app start (RecapApp's worker) and
 * after the daily clean-up (RetentionJobService). Worker threads only.
 *
 * The deleting part runs at most once in [MIN_INTERVAL_MS], deletes
 * [OrphanFiles.MAX_PER_PASS] files at most, and only while nothing runs that
 * could name a file meanwhile ([busy]). Immediately before each delete it
 * asks again that nothing runs, that no restore began, that the library,
 * Recently deleted and the job queue are as they were when it read them,
 * and that the file is still the one it judged. Logs counts and reasons,
 * never a name, an id or a title.
 */
object OrphanSweep {

    /** The deleting part runs this far apart at most; the daily job's period is 24 hours. */
    const val MIN_INTERVAL_MS = 20L * 60 * 60 * 1000

    private const val TAG = "OrphanSweep"
    private const val PREFS = "orphan_sweep"
    private const val KEY_LAST = "last_pass_ms"

    /** A removal that could not be decided waits for a pass that is due, not for every start. */
    private const val KEY_SETTLE_WAITS = "settle_waits"

    private val running = AtomicBoolean(false)

    /** Never run, the clock is behind the last pass, or the interval has passed. Pure. */
    internal fun due(lastMs: Long, nowMs: Long): Boolean =
        lastMs <= 0L || nowMs < lastMs || nowMs - lastMs >= MIN_INTERVAL_MS

    @WorkerThread
    fun run(context: Context, nowMs: Long = System.currentTimeMillis()) {
        // It reads every meeting: never on the main thread.
        if (Looper.myLooper() == Looper.getMainLooper()) return
        if (!running.compareAndSet(false, true)) return
        try {
            pass(context.applicationContext, nowMs)
        } catch (_: Throwable) {
            // Nothing here may stop the start-up worker or the daily job.
            // What was deleted passed every check; the rest waits.
        } finally {
            running.set(false)
        }
    }

    private fun pass(app: Context, nowMs: Long) {
        // A recording changes what its meeting names every few seconds.
        if (RecordingService.isRunning) return
        // Each costs a preference read or a folder listing when there is
        // nothing to do.
        runCatching { UnkeptAudio.retryDue(app) }
        runCatching { MeetingStore(app).dropTempLeftovers() }
        runCatching { TranscriptDraft.dropTempLeftovers(app) }
        runCatching { SpeakerSuggestions.dropTempLeftovers(app) }
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val due = due(prefs.getLong(KEY_LAST, 0L), nowMs)
        runCatching { settleRemovals(app, prefs, due) }
        if (!due) return
        if (busy(app)) {
            // Not stamped: the next start looks again.
            Log.i(TAG, "skipped: busy")
            return
        }
        // Stamped before anything is read, so a pass that fails part-way
        // is not tried again at every start.
        prefs.edit().putLong(KEY_LAST, nowMs).apply()
        sweep(app, nowMs)
    }

    /**
     * Removals of audio an earlier process did not live to finish
     * (AudioRemoval.settlePending). One that could not be decided, because
     * a meeting cannot be read, is tried again only when a pass is due.
     */
    private fun settleRemovals(app: Context, prefs: SharedPreferences, due: Boolean) {
        if (!AudioRemoval.hasPending(app)) return
        if (!due && prefs.getBoolean(KEY_SETTLE_WAITS, false)) return
        if (busy(app)) return
        val settled = AudioRemoval.settlePending(app) { named(app) }
        prefs.edit().putBoolean(KEY_SETTLE_WAITS, settled == null).apply()
        if (settled != null && settled > 0) Log.i(TAG, "finished removals: $settled")
    }

    /**
     * Every file a meeting in the library or in Recently deleted names, and
     * every name work under way holds; null when any of them cannot be read.
     */
    private fun named(app: Context): Trash.Held? {
        val claims = claims(app, JobQueue.raw(app)) ?: return null
        val refs = MeetingTrash(app).references() ?: return null
        return Trash.Held(refs.held.audio + claims.names, refs.held.photos, refs.held.attachments)
    }

    private fun claims(app: Context, jobsRaw: String): OrphanFiles.Claims? {
        val jobs = JobQueue.decodeStrict(jobsRaw) ?: return null
        return OrphanFiles.claims(jobs, File(AudioStore.dir(app), PassageSwap.WORK_DIR))
    }

    /**
     * Whether anything runs that changes what is named while it runs: a
     * recording, an import, a check, a summary, a passage removal, a word
     * re-timing, a clear-voice copy, a start on its way, a copy for the
     * queue or a backup restore. The recording marker outlives a process
     * that died mid-recording until the recording is recovered.
     */
    private fun busy(app: Context): Boolean =
        !JobGate.canStartBatch() || JobGate.startOutstanding() ||
            ClearVoiceService.preparingId() != null || MeetingStore(app).activeId() != null ||
            ImportQueue.isStaging() || BackupManager.isRestoring()

    /** What the plan was made from; see [holds]. */
    private class Snapshot(
        val meetingsTime: Long,
        val trashTime: Long,
        val jobsRaw: String,
        val restores: Long
    )

    /**
     * Whether nothing has changed since [snapshot] that could name a file:
     * no restore began or runs, no meeting was saved, moved or deleted (each
     * changes its folder's time), and no job was queued, started or ended.
     */
    private fun holds(app: Context, snapshot: Snapshot, meetingsDir: File, trashDir: File): Boolean =
        !BackupManager.isRestoring() && BackupManager.restoresStarted() == snapshot.restores &&
            meetingsDir.lastModified() == snapshot.meetingsTime &&
            trashDir.lastModified() == snapshot.trashTime &&
            JobQueue.raw(app) == snapshot.jobsRaw

    private fun sweep(app: Context, nowMs: Long) {
        val filesDir = app.filesDir
        val meetingsDir = File(filesDir, "meetings")
        val trashDir = File(filesDir, MeetingTrash.DIR)
        // Taken before anything is listed or read, so a change at any point
        // after it shows before each delete.
        val snapshot = Snapshot(
            meetingsDir.lastModified(), trashDir.lastModified(), JobQueue.raw(app),
            BackupManager.restoresStarted()
        )
        val listed = OrphanFiles.Area.values().associateWith { OrphanFiles.list(File(filesDir, it.dirName)) }
        val claims = claims(app, snapshot.jobsRaw)
        if (claims == null) {
            Log.i(TAG, "skipped: queue or passage marker unreadable")
            return
        }
        val refs = MeetingTrash(app).references()
        if (refs == null) {
            Log.i(TAG, "skipped: a meeting could not be read")
            return
        }
        val plan = OrphanFiles.orphans(listed, refs, claims, nowMs)
        if (plan.isEmpty()) {
            Log.i(TAG, "nothing to remove")
            return
        }
        val removed = IntArray(OrphanFiles.Area.values().size)
        for (item in plan) {
            if (busy(app)) {
                Log.i(TAG, "skipped: busy")
                break
            }
            if (!holds(app, snapshot, meetingsDir, trashDir)) {
                Log.i(TAG, "skipped: library or queue changed")
                break
            }
            val dir = File(filesDir, item.area.dirName)
            if (OrphanFiles.deleteIfUnchanged(dir, item.file, System.currentTimeMillis())) {
                removed[item.area.ordinal]++
            }
        }
        Log.i(
            TAG,
            "removed: photos=${removed[OrphanFiles.Area.PHOTOS.ordinal]} " +
                "attachments=${removed[OrphanFiles.Area.ATTACHMENTS.ordinal]} " +
                "audio=${removed[OrphanFiles.Area.AUDIO.ordinal]}"
        )
    }
}
