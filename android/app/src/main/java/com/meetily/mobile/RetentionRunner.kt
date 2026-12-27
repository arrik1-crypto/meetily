package com.meetily.mobile

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.Formatter
import androidx.annotation.WorkerThread
import androidx.core.app.NotificationCompat
import com.meetily.mobile.data.AudioStore
import com.meetily.mobile.data.JobQueue
import com.meetily.mobile.data.MeetingFiles
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.MeetingTrash
import com.meetily.mobile.data.OpenMeetings
import com.meetily.mobile.data.Retention
import com.meetily.mobile.data.SafeFiles
import com.meetily.mobile.data.SpeakerSuggestions
import com.meetily.mobile.data.TranscriptDraft
import java.io.File

/**
 * Runs the automatic clean-up rule (Retention): stores it, works out what
 * it reaches, applies it, and reports.
 *
 * The rule is saved only once the user has seen what its first run does
 * and said yes (RetentionUi). From then on RetentionJobService runs it once
 * a day, and a run that deleted something says so in a quiet notification.
 * Meetings it deletes go to Recently deleted (MeetingTrash) like a delete by
 * hand, and their 30 days start then; the same daily run erases the ones
 * whose time is up, with or without a rule. Nothing here sends anything
 * anywhere: it moves and deletes files on this phone.
 */
object RetentionRunner {

    /** The app's settings file; see AppSettings. */
    private const val PREFS = "meetily_settings"
    private const val KEY_RULE = "retention_rule"

    /** How many meetings the daily run last held back for review; see [pendingReview]. */
    private const val KEY_REVIEW = "retention_review_pending"

    private const val CHANNEL_ID = "storage_cleanup"
    private const val NOTIF_ID = 7_310

    /**
     * The meeting list's fields a plan reads. The transcript lines are read
     * only to tell whether there are any (the audio rule keeps a recording
     * nothing was transcribed from); forEachPartial leaves out their word
     * timings, which are most of their bytes.
     */
    private val PLAN_FIELDS = MeetingStore.HEADER_FIELDS +
        setOf("starred", "audioFile", "actionItems", "segments", "transcriptResumeMs")

    fun rule(context: Context): Retention.Rule =
        Retention.decode(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_RULE, null)
        )

    /**
     * Saves [rule] and arms or cancels the daily run to match.
     *
     * [arm] false saves an enabled rule with the daily run cancelled, for a
     * caller about to run it by hand: JobScheduler may start a newly armed
     * periodic job at once, and that run would race the one the user is
     * watching. The caller arms it once its own run is done
     * (RetentionJobService.ensureScheduled); failing that, the next app
     * start does.
     */
    fun setRule(context: Context, rule: Retention.Rule, arm: Boolean = true) {
        // A batch held back under the rule being replaced is not this
        // rule's to review, and its notification would open the new rule's
        // review with the old one's words.
        clearPendingReview(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_RULE, Retention.encode(rule))
            .apply()
        if (rule.enabled && arm) {
            RetentionJobService.schedule(context)
        } else {
            RetentionJobService.cancel(context)
            // Recently deleted still needs its daily purge with the rule off.
            if (arm) RetentionJobService.ensureScheduled(context)
        }
    }

    /**
     * How many meetings the daily run held back for the user's review
     * (Retention.needsReview), while the rule is still one that reviews; 0
     * when none wait. Stored, not only notified: with notifications off for
     * Recap or for its clean-up channel, the notification is dropped
     * without a word, every later run stops at the same batch, and the
     * Storage screen (StorageActivity) is then the only way to the review.
     */
    fun pendingReview(context: Context): Int = Retention.waitingForReview(
        rule(context),
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_REVIEW, 0)
    )

    /**
     * Forgets a batch held back for review, and takes away its notification,
     * which would otherwise offer a review of what no longer waits.
     */
    private fun clearPendingReview(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains(KEY_REVIEW)) return
        prefs.edit().remove(KEY_REVIEW).apply()
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(NOTIF_ID)
    }

    /** What [rule] reaches now, with titles for showing it. */
    class Plan(
        val rule: Retention.Rule,
        val selected: List<Retention.Candidate>,
        val titles: Map<String, String>
    ) {
        val audioBytes: Long get() = Retention.audioBytes(selected)
    }

    /** What a run did: meetings reached, and audio bytes freed by it. */
    data class Outcome(val count: Int, val bytes: Long)

    /**
     * The meetings [rule] reaches at [nowMs]. Reads every meeting's header,
     * star, audio reference and action items (no transcripts), and stats
     * its file and audio. Worker threads only.
     */
    @WorkerThread
    fun plan(context: Context, rule: Retention.Rule, nowMs: Long = System.currentTimeMillis()): Plan {
        val store = MeetingStore(context)
        val meetingsDir = File(context.filesDir, "meetings")
        val protectedIds = HashSet(busyIds(context, store))
        // One meeting at a time: only its candidate and title are kept, not
        // its transcript lines, which are read to tell whether it has any.
        val found = ArrayList<Triple<Retention.Candidate, String, Int>>()
        store.forEachPartial(PLAN_FIELDS) { meeting, index ->
            // Waiting for the user: a staged accuracy check or speaker names
            // to review. Both are about this meeting as it is now.
            if (TranscriptDraft.isPending(context, meeting.id) ||
                SpeakerSuggestions.isPending(context, meeting.id)
            ) {
                protectedIds.add(meeting.id)
            }
            val fileName = "${meeting.id}.json"
            val candidate = Retention.Candidate(
                id = meeting.id,
                createdAtMs = meeting.createdAtMs,
                modifiedMs = if (SafeFiles.isPlainName(fileName)) {
                    File(meetingsDir, fileName).lastModified()
                } else {
                    0L
                },
                starred = meeting.starred,
                // With its clear-voice copy, which goes with it.
                audioBytes = AudioStore.bytesWithCopy(context, meeting.audioFile),
                hasFutureReminder = meeting.actionItems.any {
                    !it.done && (it.remindAtMs ?: 0L) > nowMs
                },
                hasTranscript = meeting.segments.isNotEmpty(),
                unfinished = meeting.transcriptResumeMs != null
            )
            found.add(Triple(candidate, meeting.title, index))
        }
        // In the listing's order, as Retention.select has always been given them.
        found.sortWith(MeetingFiles.listingOrder({ it.first.createdAtMs }, { it.third }))
        return Plan(
            rule,
            Retention.select(rule, found.map { it.first }, protectedIds, nowMs),
            found.associate { it.first.id to it.second }
        )
    }

    /**
     * Meetings something is working on or has queued: the recording (or one
     * a crash left marked, not yet recovered), a running import, accuracy
     * check, summary or clear-voice copy, every queued or interrupted job,
     * and every meeting open on a meeting screen (OpenMeetings), whose edits
     * are still to be saved over the stored copy however old that copy is.
     */
    private fun busyIds(context: Context, store: MeetingStore): Set<String> {
        val ids = HashSet<String>(OpenMeetings.ids())
        store.activeId()?.let { ids.add(it) }
        if (ImportService.isRunning) ImportService.currentMeetingId?.let { ids.add(it) }
        if (SummaryService.isRunning) ids.add(SummaryService.currentMeetingId)
        ClearVoiceService.preparingId()?.let { ids.add(it) }
        PassageService.removingId()?.let { ids.add(it) }
        for (job in JobQueue.load(context)) {
            if (job.meetingId.isNotBlank()) ids.add(job.meetingId)
        }
        return ids
    }

    /**
     * Applies [approved], a plan the user saw (or the daily run made). It is
     * worked out again first and only meetings in both are touched, so one
     * starred, edited or given a job since is left alone. One run at a
     * time. Worker threads only.
     *
     * [cancelled] is checked before each meeting: once it is true the run
     * stops there, and the outcome counts what was done before it.
     */
    @Synchronized
    @WorkerThread
    fun apply(context: Context, approved: Plan, cancelled: () -> Boolean = { false }): Outcome {
        val rule = approved.rule
        if (!rule.enabled) return Outcome(0, 0L)
        // A batch held back for review is answered by this run: the user's
        // own (the review), or a daily one that found few enough to go on.
        clearPendingReview(context)
        val still = plan(context, rule).selected.mapTo(HashSet()) { it.id }
        val store = MeetingStore(context)
        val trash = MeetingTrash(context)
        var count = 0
        var bytes = 0L
        for (candidate in approved.selected) {
            if (cancelled()) break
            if (candidate.id !in still) continue
            // Opened since the plan above was made.
            if (OpenMeetings.isOpen(candidate.id)) continue
            when (rule.mode) {
                Retention.Mode.AUDIO -> {
                    val freed = AudioRemoval.remove(context, store, candidate.id)
                    if (freed >= 0L) {
                        count++
                        bytes += freed
                    }
                }
                Retention.Mode.MEETINGS -> {
                    if (AudioRemoval.isWriting(context, candidate.id)) continue
                    // The stored copy: starred since the plan was made? One
                    // too large to read whole is read here too, and must not
                    // keep every meeting after it from its clean-up.
                    val meeting = store.loadLight(candidate.id) ?: continue
                    if (meeting.starred) continue
                    // Into Recently deleted with its files, as a delete by
                    // hand; nothing is freed until it is erased there.
                    if (trash.moveToTrash(meeting.id) != null) count++
                }
                Retention.Mode.OFF -> Unit
            }
        }
        return Outcome(count, bytes)
    }

    /**
     * The daily run. Skipped while a recording, import or summary is going
     * (tomorrow's run catches up), and stopped short of deleting more whole
     * meetings than [Retention.AUTO_MAX_MEETINGS]: that asks first instead.
     *
     * Holds the same lock as [apply] from plan to report, so it never plans
     * or reports around a run the user started: it waits for that run and
     * then sees what is left.
     *
     * [cancelled] is the job's stop signal (RetentionJobService.onStopJob):
     * the run stops between meetings and still reports what it did.
     */
    @Synchronized
    @WorkerThread
    fun runAutomatic(context: Context, cancelled: () -> Boolean = { false }) {
        // Recently deleted first, whatever the rule: what was deleted 30
        // days ago goes for good. Only meetings already there are touched.
        runCatching { MeetingTrash(context).purgeDue() }
        val rule = rule(context)
        if (!rule.enabled) {
            // Still armed while anything waits in Recently deleted.
            if (!MeetingTrash(context).hasAny()) RetentionJobService.cancel(context)
            return
        }
        if (RecordingService.isRunning || ImportService.isRunning || SummaryService.isRunning) return
        val plan = plan(context, rule)
        if (cancelled()) return
        if (Retention.needsReview(rule, plan.selected)) {
            // Kept for the Storage screen too: the notification may never
            // be seen (pendingReview).
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_REVIEW, plan.selected.size)
                .apply()
            notifyReview(context, plan.selected.size)
            return
        }
        if (plan.selected.isEmpty()) {
            // Nothing is due any more (starred or changed since, say).
            clearPendingReview(context)
            return
        }
        val outcome = apply(context, plan, cancelled)
        if (outcome.count > 0) notifyDone(context, rule, outcome)
    }

    private fun notifyDone(context: Context, rule: Retention.Rule, outcome: Outcome) {
        val res = context.resources
        val title = if (rule.mode == Retention.Mode.AUDIO) {
            res.getQuantityString(
                R.plurals.storage_retention_done_audio, outcome.count, outcome.count,
                Formatter.formatShortFileSize(context, outcome.bytes)
            )
        } else {
            res.getQuantityString(R.plurals.storage_retention_done_meetings, outcome.count, outcome.count)
        }
        val text = context.getString(
            if (rule.mode == Retention.Mode.AUDIO) R.string.storage_notif_audio_text
            else R.string.storage_notif_meetings_text,
            rule.days
        )
        post(context, title, text, review = false)
    }

    private fun notifyReview(context: Context, count: Int) {
        post(
            context,
            context.resources.getQuantityString(R.plurals.storage_notif_review_title, count, count),
            context.getString(R.string.storage_notif_review_text),
            review = true
        )
    }

    /** One notification, replaced by the next: low importance, no sound. */
    private fun post(context: Context, title: String, text: String, review: Boolean) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.storage_notif_channel),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val open = PendingIntent.getActivity(
            context,
            NOTIF_ID,
            Intent(context, StorageActivity::class.java)
                .putExtra(StorageActivity.EXTRA_REVIEW_CLEANUP, review)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_delete)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(NOTIF_ID, notification)
        } catch (_: SecurityException) {
            // Notifications are off for the app; the clean-up still happened.
        }
    }
}
