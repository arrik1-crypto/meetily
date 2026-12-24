package com.meetily.mobile

/**
 * Which texts typed on the recording screen the stored meeting still lacks:
 * a snapshot writes the title, notes and attendees only when they were
 * changed there (MeetingStore.saveRecordingSnapshot). They used to be
 * crossed off as a snapshot was handed over, so one that failed on a full
 * phone took them with it: every later one, the last at Finish included,
 * left the old text in the meeting, also once there was room again.
 *
 * Each is owed until a snapshot that carried it is written. One per session,
 * used only on its save thread, where the snapshots are written in order:
 * what is typed while one is being written comes with the next. Pure, so it
 * is unit-tested.
 */
internal class OwedEdits {
    private var title = false
    private var notes = false
    private var attendees = false

    /**
     * Writes a snapshot with [save], told which texts to write: those that
     * changed since the last snapshot was made, and those still owed. When
     * it returns false or throws, they stay owed.
     */
    fun write(
        withTitle: Boolean,
        withNotes: Boolean,
        withAttendees: Boolean,
        save: (title: Boolean, notes: Boolean, attendees: Boolean) -> Boolean
    ) {
        title = title || withTitle
        notes = notes || withNotes
        attendees = attendees || withAttendees
        if (!save(title, notes, attendees)) return
        title = false
        notes = false
        attendees = false
    }
}
