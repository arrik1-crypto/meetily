package com.meetily.mobile

import android.app.Activity
import android.content.Context
import android.text.format.Formatter
import androidx.annotation.WorkerThread
import androidx.appcompat.app.AlertDialog
import com.meetily.mobile.data.AudioStore
import com.meetily.mobile.data.BackupManager
import com.meetily.mobile.data.ClearVoice
import com.meetily.mobile.data.JobQueue
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingAssets
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.SafeFiles
import com.meetily.mobile.data.TranscriptDraft
import com.meetily.mobile.data.Trash
import com.meetily.mobile.export.ClipExporter

/**
 * "Remove audio (keep transcript)": a meeting's recording goes, with its
 * waveform cache, its clear-voice copy and every clip cut from it, and
 * everything else stays — transcript, summary, notes, photos, attachments.
 *
 * Shared by the meeting's menu (MeetingDetailActivity, whose own copy also
 * drops the reference through its merge save), the Storage screen's largest
 * recordings, the home list's multi-select and the automatic clean-up rule,
 * so the safety checks and the confirmation's wording are the same
 * everywhere. A meeting with no transcript yet is not offered by
 * multi-select or the clean-up rule: its recording is all it holds. Nor is
 * one whose transcription is unfinished (TranscriptResume): without its
 * audio the rest can never be transcribed, and only a confirmation that
 * says so, for that one meeting, may take it.
 */
object AudioRemoval {

    /**
     * True when a recording, import, accuracy check or summary is writing
     * [meetingId]'s content right now: transcript, summary, notes or speaker
     * tags. An edit to them made meanwhile would be overwritten (recording
     * and import write the transcript back whole on every save). This is
     * Find & replace's rule (MeetingReplace). A passage being removed
     * (PassageService) counts: it rewrites the transcript and the audio.
     */
    fun isWritingContent(context: Context, meetingId: String): Boolean =
        (RecordingService.isRunning && MeetingStore(context).activeId() == meetingId) ||
            (ImportService.isRunning && ImportService.currentMeetingId == meetingId) ||
            (SummaryService.isRunning && SummaryService.currentMeetingId == meetingId) ||
            PassageService.isRemoving(meetingId)

    /**
     * [isWritingContent], or a clear-voice copy of [meetingId] being made.
     * Their next write would put the audio reference back (RecordingService
     * and ImportService write it on every save), and the copy reads the
     * recording and writes its own reference when it ends
     * (ClearVoiceService). Words being re-timed (AlignService) count too:
     * the run reads the recording and saves into the meeting when it ends.
     * The rule for removing the audio, deleting the meeting and cleaning it
     * up. Neither touches the content's wording, which is why Find &
     * replace asks [isWritingContent] instead.
     */
    fun isWriting(context: Context, meetingId: String): Boolean =
        isWritingContent(context, meetingId) || ClearVoiceService.isPreparing(meetingId) ||
            AlignService.isAligning(meetingId)

    /**
     * Meetings whose audio something is still waiting for: a queued or
     * interrupted accuracy check or import (both read the audio), and a
     * staged accuracy check not yet reviewed (TranscriptCheckActivity plays
     * the audio beside the comparison). Reads the job queue once.
     */
    fun waitingForAudio(context: Context, meetingIds: Collection<String>): Set<String> {
        val jobs = JobQueue.load(context)
        val waiting = HashSet<String>()
        for (job in jobs) {
            if (job.meetingId.isNotBlank() &&
                (job.kind == JobQueue.KIND_CHECK || job.kind == JobQueue.KIND_IMPORT)
            ) {
                waiting.add(job.meetingId)
            }
        }
        for (id in meetingIds) {
            if (TranscriptDraft.isPending(context, id)) waiting.add(id)
        }
        return waiting.filterTo(HashSet()) { it in meetingIds }
    }

    /** True when the audio of [meetingId] may not be removed right now. */
    fun isBlocked(context: Context, meetingId: String): Boolean =
        isWriting(context, meetingId) || meetingId in waitingForAudio(context, listOf(meetingId))

    /**
     * True when the clear-voice copy of [meetingId] may not be deleted right
     * now: something is writing the meeting (an accuracy check running on
     * the copy among them), or a queued or interrupted check is to
     * transcribe the copy. Reads the job queue once.
     */
    fun copyInUse(context: Context, meetingId: String): Boolean =
        isWriting(context, meetingId) || JobQueue.load(context).any {
            it.kind == JobQueue.KIND_CHECK && it.meetingId == meetingId && it.clearVoice
        }

    /**
     * Asks before removing the audio of [count] meetings, freeing [bytes],
     * and says exactly what stops working. [skipped] selected meetings the
     * removal does not apply to are named as left out. [untranscribed] is
     * one meeting with no transcript yet, whose recording is all it holds:
     * the question then says so instead of promising a transcript is kept.
     * [unfinishedAtMs] is where one meeting's unfinished transcript stops:
     * the question adds that it can then never be completed, naming that
     * point unless it is 0 (stopped before any pause). (Multi-select
     * and the automatic clean-up leave both kinds of meeting out.)
     * [clearVoiceCopies] of the meetings have a clear-voice copy, which goes
     * with the recording and is counted in [bytes]; the question says so.
     * [onConfirm] runs on the main thread.
     */
    fun confirm(
        activity: Activity,
        count: Int,
        bytes: Long,
        skipped: Int = 0,
        untranscribed: Boolean = false,
        unfinishedAtMs: Long? = null,
        clearVoiceCopies: Int = 0,
        onConfirm: () -> Unit
    ) {
        val size = Formatter.formatShortFileSize(activity, bytes.coerceAtLeast(0L))
        val title = when {
            untranscribed && count == 1 -> activity.getString(R.string.storage_remove_audio_only_title)
            count == 1 && skipped == 0 -> activity.getString(R.string.storage_remove_audio_title)
            else -> activity.resources.getQuantityString(
                R.plurals.storage_remove_audio_title_many, count, count
            )
        }
        var message = activity.getString(
            if (untranscribed && count == 1) R.string.storage_remove_audio_only_message
            else R.string.storage_remove_audio_message,
            size
        )
        if (unfinishedAtMs != null && count == 1 && !untranscribed) {
            message += "\n\n" + if (com.meetily.mobile.data.TranscriptResume.canContinue(unfinishedAtMs)) {
                activity.getString(
                    R.string.resume_remove_audio_warning,
                    com.meetily.mobile.data.TranscriptResume.clock(unfinishedAtMs)
                )
            } else {
                // Stopped before any pause it could carry on from (resume
                // point 0): its lines run past 0:00, so name no time.
                activity.getString(R.string.resume_remove_audio_warning_restart)
            }
        }
        if (clearVoiceCopies > 0) {
            message += "\n\n" + activity.resources.getQuantityString(
                R.plurals.clearvoice_remove_audio_note, clearVoiceCopies, clearVoiceCopies
            )
        }
        if (skipped > 0) {
            message += "\n\n" + activity.resources.getQuantityString(
                R.plurals.storage_bulk_skipped, skipped, skipped
            )
        }
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(R.string.storage_remove_audio_confirm) { _, _ -> onConfirm() }
            .setNegativeButton(android.R.string.cancel, null)
            .showSecure()
    }

    /**
     * Removes the audio of [meetingId] through the store's write lock, then
     * its files. Returns the bytes freed, or less than 0 when nothing was
     * removed: [NOT_SAVED], or -1 when the meeting is gone, has no audio, or
     * became busy since it was offered. Worker threads only.
     *
     * The reference goes first: files deleted under a reference that failed
     * to save would leave a meeting pointing at audio that is not there. A
     * process death between the two is noted beforehand ([willRemove]) and
     * finished at the next start ([settlePending]).
     */
    @WorkerThread
    fun remove(context: Context, store: MeetingStore, meetingId: String): Long {
        if (isBlocked(context, meetingId)) return -1L
        val (cleared, bytes) = clearAndDelete(context, store, meetingId, clearResume = true) { true }
        return when {
            cleared == Cleared.REMOVED -> bytes
            cleared == Cleared.FAILED && store.exists(meetingId) -> NOT_SAVED
            else -> -1L
        }
    }

    /**
     * What [remove] returns when the meeting is there and could not be
     * stored without its audio (a full phone, or too little memory for it):
     * the recording stays.
     */
    const val NOT_SAVED = -2L

    /**
     * Gives [shown], a screen's copy of a meeting whose recording was
     * dropped for a removal that could not be stored, what it named before:
     * the recording [name], the [copy] made from it and the point where the
     * transcript stops ([resumeMs]). Without it the copy's next save would
     * be a removal of its own (MeetingMerge), after the user has read that
     * the audio stays. Nothing is changed, and false returned, once the copy
     * names a recording again.
     */
    internal fun giveBack(shown: Meeting, name: String, copy: String?, resumeMs: Long?): Boolean {
        if (shown.audioFile != null) return false
        shown.audioFile = name
        shown.clearVoiceFile = copy
        shown.transcriptResumeMs = resumeMs
        return true
    }

    /** How [clearAndDelete] ended. */
    enum class Cleared {
        /** The reference was cleared and the files deleted. */
        REMOVED,

        /** The meeting has no audio, or the caller did not want it removed: nothing written. */
        UNCHANGED,

        /** The meeting is not in the library, or its save failed: nothing deleted. */
        FAILED
    }

    /**
     * Clears the audio reference of [meetingId] when [wanted] says so for the
     * stored meeting (and its resume point when [clearResume]), then deletes
     * the files; the bytes freed with REMOVED. The removal is noted
     * ([willRemove]) inside the store's lock, before the save that clears
     * the reference, and the note goes once the files have. Worker threads
     * only.
     */
    @WorkerThread
    internal fun clearAndDelete(
        context: Context,
        store: MeetingStore,
        meetingId: String,
        clearResume: Boolean,
        wanted: (Meeting) -> Boolean
    ): Pair<Cleared, Long> {
        var name: String? = null
        var copy: String? = null
        // Written only when there is a reference to clear, so a meeting with
        // none keeps its file time (the clean-up's "changed recently").
        val saved = store.mutateIf(meetingId) { meeting ->
            val audio = meeting.audioFile
            if (audio.isNullOrBlank() || !wanted(meeting)) {
                false
            } else {
                name = audio
                copy = meeting.clearVoiceFile
                willRemove(context, audio)
                meeting.audioFile = null
                // Nothing can continue its transcript now; it keeps what it has.
                if (clearResume) meeting.transcriptResumeMs = null
                // The clear-voice copy is made from the recording and goes
                // with it (deleteFiles).
                meeting.clearVoiceFile = null
                true
            }
        }
        val removed = name
        if (removed.isNullOrBlank()) return (if (saved) Cleared.UNCHANGED else Cleared.FAILED) to 0L
        if (!saved) {
            // Nothing was deleted. The note stays for the next settle, which
            // forgets it while a meeting still names the recording.
            removing.remove(removed)
            return Cleared.FAILED to 0L
        }
        // Playing on in the background (MeetingPlayback): asked to stop
        // before its file goes, not only told afterwards (AudioDeletions).
        MeetingPlayback.stopMeeting(meetingId)
        val bytes = deleteFiles(context, removed, copy)
        didRemove(context, removed)
        return Cleared.REMOVED to bytes
    }

    // --- Removals a process did not live to finish -------------------------

    /**
     * The recordings whose reference a removal is about to clear, or has
     * cleared, and whose files it has not deleted yet: written before the
     * save that clears the reference, taken off once the files went. One
     * left by a process that died in between is finished, or forgotten, by
     * [settlePending]. Only recording file names, which are made from
     * meeting ids; nothing of a meeting's content.
     */
    private const val PENDING_PREFS = "audio_removal_pending"
    private const val KEY_PENDING = "names"

    /** Removals this process is doing now, which [settlePending] leaves to it. */
    private val removing: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Guards the read-modify-write of the stored set. */
    private val journalLock = Any()

    private fun journal(context: Context) =
        context.applicationContext.getSharedPreferences(PENDING_PREFS, Context.MODE_PRIVATE)

    private fun pendingNames(context: Context): Set<String> =
        synchronized(journalLock) { journal(context).getStringSet(KEY_PENDING, emptySet()).orEmpty().toSet() }

    /**
     * Notes that the recording [audio] is about to lose its reference and
     * then its files. On disk before it returns only when there is room for
     * it: on a full phone the write fails, and the save that would clear the
     * reference normally fails with it, so nothing is removed. Worker
     * threads only.
     */
    @WorkerThread
    fun willRemove(context: Context, audio: String) {
        if (audio.isBlank()) return
        // Before the stored note, so a settle running beside it never takes
        // this one for an earlier process's (see forgetSettled).
        removing.add(audio)
        synchronized(journalLock) {
            val prefs = journal(context)
            val names = prefs.getStringSet(KEY_PENDING, emptySet()).orEmpty()
            // Also when it is in there: the write of an earlier try may have
            // failed on a full phone, and then only Android's memory has it.
            // Android writes nothing when the file is up to date.
            prefs.edit().putStringSet(KEY_PENDING, names + audio).commit()
        }
    }

    /**
     * The removal of [audio] is over: its files went, or the stored meeting
     * still names it. Not called when neither is known, so the next process
     * settles it.
     */
    fun didRemove(context: Context, audio: String) {
        synchronized(journalLock) { dropNote(context, audio) }
        removing.remove(audio)
    }

    /** Caller holds [journalLock]. */
    private fun dropNote(context: Context, audio: String) {
        val prefs = journal(context)
        val names = prefs.getStringSet(KEY_PENDING, emptySet()).orEmpty()
        if (audio in names) prefs.edit().putStringSet(KEY_PENDING, names - audio).apply()
    }

    /** [dropNote] for a settled removal, unless this process has begun the same one since. */
    private fun forgetSettled(context: Context, audio: String) {
        synchronized(journalLock) {
            if (audio !in removing) dropNote(context, audio)
        }
    }

    /** Whether a removal an earlier process began may wait to be settled. One preference read. */
    fun hasPending(context: Context): Boolean = pendingNames(context).any { it !in removing }

    /** What [settlePending] does with one removal an earlier process left. */
    enum class Settle {
        /** Nothing names the recording or what goes with it: the files go. */
        DELETE,

        /** Something still names it: its reference was never cleared, and nothing is deleted. */
        FORGET
    }

    /**
     * The files [deleteFiles] removes from the audio folder for the
     * recording [audio] (clips aside, which no meeting names). Pure.
     */
    internal fun removedWith(audio: String): List<String> =
        if (ClearVoice.isCopyName(audio)) {
            listOf(audio, "$audio.peaks")
        } else {
            listOf(audio, "$audio.peaks", ClearVoice.copyNameFor(audio), ClearVoice.partNameFor(audio))
        }

    /**
     * The removal of [audio] a process did not live to finish: FORGET when
     * [held] (every meeting in the library and in Recently deleted, and work
     * under way) names any file the removal would delete, else DELETE. Pure.
     */
    fun settleFor(audio: String, held: Trash.Held): Settle =
        if (removedWith(audio).any { it in held.audio }) Settle.FORGET else Settle.DELETE

    /**
     * Finishes or forgets every removal an earlier process left ([willRemove]
     * with no [didRemove]); how many recordings went. Null, with every note
     * left for a later try, when nothing can be decided: [held] is null (a
     * meeting that cannot be read may name anything), or a restore is
     * running or began while this ran. Worker threads only.
     */
    @WorkerThread
    fun settlePending(context: Context, held: () -> Trash.Held?): Int? {
        val names = pendingNames(context).filter { it !in removing }
        if (names.isEmpty()) return 0
        if (BackupManager.isRestoring()) return null
        val restores = BackupManager.restoresStarted()
        val named = held() ?: return null
        var removed = 0
        for (audio in names) {
            if (SafeFiles.isPlainName(audio) && settleFor(audio, named) == Settle.DELETE) {
                // Asked again just before each: a restore may name it from now on.
                if (BackupManager.isRestoring() || BackupManager.restoresStarted() != restores) return null
                if (audio in removing) continue
                deleteFiles(context, audio)
                removed++
            }
            forgetSettled(context, audio)
        }
        return removed
    }

    /**
     * Deletes the audio file [name], its waveform sidecar, its clear-voice
     * copy and the clips cut from either. Returns the bytes the recording
     * and the copy held. [clearVoiceFile] is the copy the meeting named,
     * when it was not made from [name] (ClearVoice.copyOf): it goes too.
     * Call once nothing refers to [name] any more.
     */
    @WorkerThread
    fun deleteFiles(context: Context, name: String, clearVoiceFile: String? = null): Long {
        val bytes = AudioStore.bytesWithCopy(context, name)
        // Clips are named after the audio file, so they go while the name is
        // still in hand (see MeetingAssets.deleteAll).
        ClipExporter.deleteFor(context, name)
        // Also the copy named after it (AudioStore.delete).
        AudioStore.delete(context, name)
        MeetingAssets.deleteStaleClearVoice(context, name, clearVoiceFile)
        return bytes
    }
}
