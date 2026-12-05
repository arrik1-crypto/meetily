package com.meetily.mobile.data

import android.content.Context
import java.io.File

/**
 * Everything a meeting leaves on disk outside its own JSON file, and its
 * reminders.
 *
 * Delete is the one affordance a user has for "make this go away", and it has
 * to mean it: a deleted meeting's photos, audio, waveform cache, attachments
 * and staged accuracy-check draft are all still user content, and the backup
 * writer zips whole directories rather than following references — so anything
 * missed here does not merely leak space, it is re-exported into every future
 * backup of a meeting the user believes is gone.
 *
 * Kept as one function so a future asset kind can only be added in one place.
 */
object MeetingAssets {

    /**
     * The members of a meeting's file that [deleteAll] reads: the files it
     * names (Trash.ENTRY_FIELDS) and its action items, whose reminders go.
     */
    val FIELDS: Set<String> = Trash.ENTRY_FIELDS + "actionItems"

    /**
     * Deletes [meeting]'s files and what is kept under its id. With
     * [others], the other meetings in the library and in Recently deleted
     * (OrphanFiles.Namers), whatever one of them names too stays ([Shared]):
     * a meeting file can name another meeting's recording or photo (one
     * restored by an older build from a crafted backup), and erasing it
     * must not take that meeting's files. Null when no other meeting can
     * name them (a recording discarded while it is made).
     */
    fun deleteAll(context: Context, meeting: Meeting, others: OrphanFiles.References? = null) {
        val shared = Shared(others)
        for (photo in meeting.photos) {
            if (!shared.photo(photo)) PhotoStore.delete(context, photo)
        }
        for (attachment in meeting.attachmentsList) {
            if (!shared.attachment(attachment.file)) AttachmentStore.delete(context, attachment.file)
        }
        // Shared clips are cut from the audio file and named after it, so
        // they go first, while the name is still in hand.
        if (!shared.clipsOf(meeting.audioFile)) {
            com.meetily.mobile.export.ClipExporter.deleteFor(context, meeting.audioFile)
        }
        // Also removes the .peaks waveform sidecar and the clear-voice copy
        // named after the recording.
        AudioStore.delete(context, meeting.audioFile) { shared.audio(it) }
        if (meeting.clearVoiceFile?.let { shared.audio(it) } != true) {
            deleteStaleClearVoice(context, meeting.audioFile, meeting.clearVoiceFile)
        }
        if (!shared.id(meeting.id)) deleteById(context, meeting.id)
        // Its reminders' alarms carry a task's text, and one already posted
        // shows it with the meeting's title until it is swiped away. Both
        // went when it was moved to Recently deleted; a meeting deleted by
        // a build before that still has them.
        com.meetily.mobile.reminders.Reminders.forgetMeeting(context, meeting.id, meeting.actionItems)
    }

    /**
     * Which of a meeting's files and ids [others] (OrphanFiles.Namers.others)
     * name too, which [deleteAll] leaves; nothing when [others] is null.
     * Their names include the waveform cache and clear-voice copy named
     * after a recording (Trash.heldBy), so those stay with it. Pure.
     */
    internal class Shared(private val others: OrphanFiles.References?) {
        fun photo(name: String): Boolean = others != null && name in others.held.photos

        fun attachment(name: String): Boolean = others != null && name in others.held.attachments

        fun audio(name: String): Boolean = others != null && name in others.held.audio

        /**
         * True when another meeting's recording has the stem of [audioFile]:
         * shared clips are found by a recording's name without its
         * extension (ClipExporter.deleteFor), so they could be its clips.
         */
        fun clipsOf(audioFile: String?): Boolean {
            if (others == null || audioFile.isNullOrBlank()) return false
            val stem = audioFile.substringBeforeLast('.')
            return others.held.audio.any { it.substringBeforeLast('.') == stem }
        }

        /** What is kept under a meeting's id (deleteById) is that meeting's too. */
        fun id(id: String): Boolean = others != null && id in others.ids
    }

    /**
     * What [deleteAll] removes by the meeting's id alone: the staged accuracy
     * check, staged speaker names, passage leftovers and a share left in the
     * cache. On its own for a meeting whose file cannot be read: the files
     * it named cannot be found from here, and OrphanSweep removes them once
     * nothing names them.
     */
    fun deleteById(context: Context, meetingId: String) {
        TranscriptDraft.delete(context, meetingId)
        // Staged speaker names, left behind when the meeting is deleted
        // before its suggestions were reviewed.
        SpeakerSuggestions.delete(context, meetingId)
        deletePassageLeftovers(context, meetingId)
        // A long meeting shared as a file left the whole of it in the cache.
        com.meetily.mobile.export.MeetingShareFile.deleteFor(context, meetingId)
    }

    /**
     * What a passage removal (PassageService) left of meeting [meetingId]
     * when the process died part-way through its swap: the marker naming
     * the recording and the file that was to replace it, in
     * PassageSwap.WORK_DIR. One of the two holds the passage. A meeting
     * that was not in the library when the leftovers were next looked at
     * keeps both (PassageSwap.Leftover.KEEP_BOTH), so deleting it for good
     * takes both, with their clips and clear-voice copies, and the marker.
     */
    fun deletePassageLeftovers(context: Context, meetingId: String) {
        val markerName = PassageSwap.markerName(meetingId)
        if (!SafeFiles.isPlainName(markerName)) return
        val marker = File(File(AudioStore.dir(context), PassageSwap.WORK_DIR), markerName)
        if (!marker.isFile) return
        val names = try {
            PassageSwap.markerNames(marker.readText())
        } catch (_: Exception) {
            null
        }
        if (names != null) {
            for (name in listOf(names.first, names.second)) {
                com.meetily.mobile.export.ClipExporter.deleteFor(context, name)
                AudioStore.delete(context, name)
            }
        }
        marker.delete()
    }

    /**
     * Deletes [clearVoiceFile] when it is a clear-voice copy that was not
     * made from [audioFile] (one AudioStore.delete would not find by name),
     * such as a copy left from an earlier recording. Only a copy's name is
     * ever taken, so stored data cannot point this at any other file.
     */
    fun deleteStaleClearVoice(context: Context, audioFile: String?, clearVoiceFile: String?) {
        if (clearVoiceFile.isNullOrBlank() || !ClearVoice.isCopyName(clearVoiceFile)) return
        if (ClearVoice.copyOf(audioFile, clearVoiceFile) != null) return
        AudioStore.fileFor(context, clearVoiceFile).delete()
    }
}
