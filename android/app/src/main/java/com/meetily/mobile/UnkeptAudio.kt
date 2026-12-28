package com.meetily.mobile

import android.content.Context
import androidx.annotation.WorkerThread
import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.data.BackupManager
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.MeetingTrash
import com.meetily.mobile.data.OpenMeetings

/**
 * Recordings whose audio the user did not ask to keep ("Keep meeting audio"
 * off), but which had to be recorded all the same because their transcript
 * is made from it after the meeting: live transcription off (the default),
 * or a live model that did not load. Without this the switch did nothing in
 * the default mode, and every such recording was kept for good.
 *
 * The recording stays until that transcript exists. A first pass that ends
 * cleanly with words removes it, as Remove audio (keep transcript) would; a
 * pass that fails, is cancelled or stops part-way keeps it, so the meeting
 * can still be transcribed or continued. The switch as it stands when that
 * transcript is made decides: turned back on by then, the recording is kept.
 *
 * A clean first transcript marks the meeting due on disk before its removal
 * starts, so a removal the process did not live to finish is done at the
 * next start or daily run ([retryDue]). Only due meetings are: a marked
 * meeting whose transcript ended with a warning looks finished, and its
 * recording stays. When the user accepts an accuracy check of a marked
 * meeting that is not due, Recap asks whether its recording is to go
 * ([asksAbout]): "Delete recording" makes the meeting due and removes it
 * ([delete]), "Keep it" takes the mark off ([unmark]). It does not ask while
 * the transcript still stops where the first pass did, with nothing taken of
 * what the check heard after that (TranscriptReconcile.endLeftOut).
 *
 * Only meeting ids are kept here, never anything of a meeting's content.
 */
object UnkeptAudio {

    private const val PREFS = "unkept_audio"
    private const val KEY_IDS = "ids"

    /**
     * Marked meetings whose recording is to go: their first transcript ended
     * cleanly, or the user said so after an accuracy check.
     */
    private const val KEY_DUE = "due"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Notes that [meetingId]'s recording is kept only until it is transcribed. */
    @Synchronized
    fun mark(context: Context, meetingId: String) {
        if (meetingId.isBlank()) return
        val ids = prefs(context).getStringSet(KEY_IDS, emptySet()).orEmpty()
        if (meetingId in ids) return
        prefs(context).edit().putStringSet(KEY_IDS, ids + meetingId).apply()
    }

    @Synchronized
    fun isMarked(context: Context, meetingId: String): Boolean =
        meetingId in prefs(context).getStringSet(KEY_IDS, emptySet()).orEmpty()

    /** No longer marked, nor due: an ordinary recording, which stays. */
    @Synchronized
    fun unmark(context: Context, meetingId: String) {
        val ids = prefs(context).getStringSet(KEY_IDS, emptySet()).orEmpty()
        val due = prefs(context).getStringSet(KEY_DUE, emptySet()).orEmpty()
        if (meetingId !in ids && meetingId !in due) return
        prefs(context).edit()
            .putStringSet(KEY_IDS, ids - meetingId)
            .putStringSet(KEY_DUE, due - meetingId)
            .apply()
    }

    /**
     * Notes that [meetingId]'s recording is to go, on disk before it returns
     * unless the phone is full: a removal the process does not live to
     * finish is done by [retryDue]. One small file, written once per
     * meeting, so the main thread may.
     */
    @Synchronized
    private fun markDue(context: Context, meetingId: String) {
        val due = prefs(context).getStringSet(KEY_DUE, emptySet()).orEmpty()
        if (meetingId in due) return
        prefs(context).edit().putStringSet(KEY_DUE, due + meetingId).commit()
    }

    /** Still marked, no longer due: the recording was left as it is (Outcome.LEAVE). */
    @Synchronized
    private fun undue(context: Context, meetingId: String) {
        val due = prefs(context).getStringSet(KEY_DUE, emptySet()).orEmpty()
        if (meetingId !in due) return
        prefs(context).edit().putStringSet(KEY_DUE, due - meetingId).apply()
    }

    /** The marked ids and the due ids, read together. */
    @Synchronized
    private fun marks(context: Context): Pair<Set<String>, Set<String>> =
        prefs(context).getStringSet(KEY_IDS, emptySet()).orEmpty().toSet() to
            prefs(context).getStringSet(KEY_DUE, emptySet()).orEmpty().toSet()

    /**
     * What a marked meeting's transcript does with its recording, once the
     * first pass ends cleanly or an accuracy check is accepted.
     */
    enum class Outcome {
        /** "Keep meeting audio" is on again: kept for good, no longer marked. */
        KEEP,

        /**
         * Removed now, as Remove audio (keep transcript) would; after an
         * accuracy check only when the user says so ([asksAbout]).
         */
        REMOVE,

        /** Left as it is, still marked: the meeting still needs it, or is gone. */
        LEAVE
    }

    /**
     * The decision for a marked meeting whose first transcript just ended,
     * or which has just taken in an accuracy check. [keepAudioNow] is the
     * switch as it is now, not as it was at recording time: turned back on
     * before the transcript was made, it keeps the recording. Otherwise the
     * recording goes only once the meeting has words and a complete
     * transcript (one that stopped part-way still needs the audio to be
     * finished) and there is a recording to remove. [meeting] is null when
     * it could not be read (deleted meanwhile). Pure, so it is unit-tested.
     */
    fun decide(keepAudioNow: Boolean, meeting: Meeting?): Outcome = when {
        keepAudioNow -> Outcome.KEEP
        meeting == null -> Outcome.LEAVE
        meeting.segments.isEmpty() -> Outcome.LEAVE
        meeting.transcriptResumeMs != null -> Outcome.LEAVE
        meeting.audioFile.isNullOrBlank() -> Outcome.LEAVE
        else -> Outcome.REMOVE
    }

    /** What a later look at one marked meeting does ([retryDue]). */
    enum class Recheck {
        /** Its meeting is gone from the library and Recently deleted: the mark goes. */
        FORGET,

        /** Looked at again later. */
        WAIT,

        /** Its recording goes now, as at the end of its first transcript. */
        REMOVE
    }

    /**
     * FORGET a mark whose meeting is in neither the library ([inLibrary])
     * nor Recently deleted ([inTrash]). REMOVE only a recording that is
     * [due] (its first transcript ended cleanly, or the user said so) and
     * that nothing holds ([blocked]: open on screen, being worked on or
     * waited for). Everything else waits, a meeting in Recently deleted
     * among them. A marked meeting that is not due is never removed here:
     * its transcript may have ended with a warning, and then its recording
     * is kept. Pure.
     */
    fun recheck(due: Boolean, inLibrary: Boolean, inTrash: Boolean, blocked: Boolean): Recheck = when {
        !inLibrary && !inTrash -> Recheck.FORGET
        !inLibrary -> Recheck.WAIT
        due && !blocked -> Recheck.REMOVE
        else -> Recheck.WAIT
    }

    /**
     * Called when a first transcript of [meetingId] has finished cleanly
     * (ImportService). Removes the recording off the calling thread if the
     * meeting is marked; anything else leaves it alone.
     */
    fun afterFirstTranscript(context: Context, meetingId: String) {
        val app = context.applicationContext
        if (!isMarked(app, meetingId)) return
        markDue(app, meetingId)
        Thread({
            try {
                removeNow(app, meetingId)
            } catch (_: Throwable) {
                // Still due: the next start or daily run tries again (retryDue).
            }
        }, "unkept-audio").start()
    }

    /**
     * Whether Recap asks what becomes of [meeting]'s recording, now that an
     * accepted accuracy check is stored in it (TranscriptCheckActivity):
     * when it is marked, not due already, and a clean first transcript would
     * remove it now. With the switch on again nothing is asked, and it is no
     * longer marked. Asking notes nothing: after a rotation the same call
     * says the same, until the user has answered.
     */
    fun asksAbout(context: Context, meeting: Meeting): Boolean {
        val (ids, due) = marks(context)
        if (meeting.id !in ids || meeting.id in due) return false
        val outcome = decide(AppSettings(context).saveAudio, meeting)
        if (outcome == Outcome.KEEP) unmark(context, meeting.id)
        return outcome == Outcome.REMOVE
    }

    /** How the removal of a marked meeting's recording ended. */
    enum class Removal {
        /** It went; the meeting is no longer marked. */
        REMOVED,

        /**
         * Still needed: something is using it (AudioRemoval.isBlocked), and
         * it stays due, or its transcript is incomplete or empty again, and
         * it stays marked.
         */
        NEEDED,

        /**
         * The meeting could not be stored without it (a full phone): still
         * due. With no room at all that could not be stored either, and
         * holds until the process ends.
         */
        NOT_SAVED,

        /** "Keep meeting audio" is on again: kept for good, no longer marked. */
        KEPT,

        /** Nothing left to remove: the meeting or its recording went before. */
        GONE
    }

    /**
     * The user's "Delete recording" ([asksAbout]): [meetingId] is due, and
     * its recording goes now, as after a clean first transcript. While
     * something is using it, or when the meeting cannot be stored without
     * it, nothing is deleted and it stays due ([retryDue], and NOT_SAVED for
     * a phone with no room at all).
     */
    @WorkerThread
    fun delete(context: Context, meetingId: String): Removal {
        val app = context.applicationContext
        markDue(app, meetingId)
        return if (AudioRemoval.isBlocked(app, meetingId)) Removal.NEEDED else removeNow(app, meetingId)
    }

    /**
     * Removes the recordings still due (the process died first, something
     * was using them, or their meeting could not be stored), and drops marks
     * whose meeting is gone. From OrphanSweep: at app start and after the
     * daily clean-up. Worker threads only.
     */
    @WorkerThread
    fun retryDue(context: Context) {
        val app = context.applicationContext
        // Read before the flag below: a session marks its meeting before its
        // first save, and is running by then.
        val (ids, due) = marks(app)
        if (ids.isEmpty() && due.isEmpty()) return
        val store = MeetingStore(app)
        if (RecordingService.isRunning || store.activeId() != null || BackupManager.isRestoring()) return
        val trashed = MeetingTrash(app).ids()
        for (id in ids + due) {
            val isDue = id in due
            val inLibrary = store.exists(id)
            // Asked only of a meeting that could go: it reads the queue.
            val blocked = isDue && inLibrary &&
                (OpenMeetings.isOpen(id) || AudioRemoval.isBlocked(app, id))
            when (recheck(isDue, inLibrary, id in trashed, blocked)) {
                Recheck.FORGET -> unmark(app, id)
                Recheck.REMOVE -> removeNow(app, id)
                Recheck.WAIT -> Unit
            }
        }
    }

    @WorkerThread
    private fun removeNow(context: Context, meetingId: String): Removal {
        // The transcript can run hours or days after the meeting (waiting
        // for a charger or for a model), and the user may have turned "Keep
        // meeting audio" back on meanwhile. Deleting the recording for good
        // against the switch as it now stands is not what they asked for:
        // the recording is kept, and no longer marked.
        val keepAudio = AppSettings(context).saveAudio
        // Only the switch decides KEEP, so the meeting is not read for it.
        if (decide(keepAudio, meeting = null) == Outcome.KEEP) {
            unmark(context, meetingId)
            return Removal.KEPT
        }
        val store = MeetingStore(context)
        // Decided only for a meeting that still has its recording.
        var needed = false
        val (cleared, _) = AudioRemoval.clearAndDelete(
            context, store, meetingId, clearResume = false
        ) {
            needed = decide(keepAudio, it) != Outcome.REMOVE
            !needed
        }
        return when (cleared) {
            AudioRemoval.Cleared.REMOVED -> {
                unmark(context, meetingId)
                Removal.REMOVED
            }
            // Left as it is (Outcome.LEAVE): still marked, as before, for a
            // later first transcript; no longer due.
            AudioRemoval.Cleared.UNCHANGED -> {
                undue(context, meetingId)
                if (needed) Removal.NEEDED else Removal.GONE
            }
            // Not in the library, or its save failed: nothing was deleted,
            // and it stays due (retryDue).
            AudioRemoval.Cleared.FAILED ->
                if (store.exists(meetingId)) Removal.NOT_SAVED else Removal.GONE
        }
    }
}
