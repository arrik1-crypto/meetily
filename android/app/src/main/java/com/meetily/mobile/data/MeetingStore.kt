package com.meetily.mobile.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * A pass over the library: MeetingStore.forEachCard, or in a test one over
 * a directory. Its arguments are the fields to read of a file, which cards
 * are not enough, and what is given each meeting and its file's place in
 * the listing (MeetingFiles.listingOrder).
 */
internal typealias LibraryScan =
    (fields: Set<String>, needsFile: (Meeting) -> Boolean, visit: (Meeting, Int) -> Unit) -> Unit

/**
 * Simple file-backed store: one JSON file per meeting under filesDir/meetings.
 * Everything stays on-device, matching Meetily's privacy-first design.
 *
 * Every reader here gives out only the meeting a file is named for
 * (MeetingFiles.own): a file that states another id reads as missing.
 */
class MeetingStore(context: Context) {

    private val dir: File = File(context.filesDir, "meetings").apply { mkdirs() }

    /** Where the home list keeps its cards between runs ([cardsCache]); null: not kept. */
    private val cardsCache: LibraryCards.CacheFile? = cardsCache(context)

    /**
     * Every meeting, newest first. A file that cannot be read is left out,
     * and that includes one nested too deeply or too large to hold in memory
     * (LightJson.orNull): one such file, which a restored backup can bring,
     * must not empty the library or end the process at every listing.
     */
    fun list(): List<Meeting> {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { file ->
            LightJson.orNull { MeetingFiles.own(file, Meeting.fromJson(JSONObject(MeetingFiles.textOf(file)))) }
        }.sortedByDescending { it.createdAtMs }
    }

    /**
     * Every meeting with only [fields] (plus "id") read, newest first when
     * "createdAtMs" is among them. For whole-library scans that need a few
     * short fields, such as the ids in order for an export, and should not
     * pay for transcripts at all. Titles or action items are read with
     * [forEachPartial]: those of a whole library can be more than the heap
     * holds. Display-only ([Meeting.loadedPartially]): load the meeting
     * again before changing it.
     */
    fun listPartial(fields: Set<String>): List<Meeting> = listParsed(keepTop = fields + "id")

    private fun listParsed(keepTop: Set<String>?): List<Meeting> {
        val out = ArrayList<Meeting>()
        // One unreadable file costs that file only; see [list].
        MeetingFiles.forEach(MeetingFiles.list(dir), keepTop) { meeting, _ -> out.add(meeting) }
        return out.sortedByDescending { it.createdAtMs }
    }

    /**
     * The home list: every meeting as a card (Meeting.listed), newest first,
     * as the light listing that came before listed them, without holding a
     * single transcript, and reading only the files that changed since the
     * last call (LibraryCards), or, first in a process, since the cards were
     * last kept in the cache file ([cardsCache]). A file longer than
     * [maxListedBytes] is left out, and a title or tags longer than a list
     * can show are shortened, for display only (LibraryCards.Card). [onRead]
     * is given each card read from its file now, with the light copy it was
     * made from (see LibraryCards.list). Worker threads only.
     */
    fun listCards(onRead: (card: Meeting, read: Meeting) -> Unit = { _, _ -> }): List<Meeting> =
        LibraryCards.shared.list(dir, cardsCache, maxListedBytes(), onRead)

    /**
     * [forEachPartial] from the home list's cards ([listCards]), for work
     * that needs little more of a meeting than its card says: [visit] gets
     * the card, or the meeting read from its file with [fields] (plus "id")
     * where [needsFile] says the card is not enough, where it may show the
     * title or the tags shortened, and where the file has no card (longer
     * than [maxListedBytes], or not readable whole). See
     * LibraryCards.forEach. Display-only copies. Worker threads only.
     */
    internal fun forEachCard(
        fields: Set<String>,
        needsFile: (Meeting) -> Boolean,
        visit: (Meeting, Int) -> Unit
    ) = LibraryCards.shared.forEach(dir, cardsCache, maxListedBytes(), fields + "id", needsFile, visit)

    /**
     * The meeting a home-list card ([listCards]) was read from, read again
     * from that same file as [loadLight] reads one: every member but word
     * timings. A copy that is not a card is read by its id. Display-only;
     * null when the file is gone or cannot be read, or is longer than
     * [maxBytes] (MeetingFiles.readListed).
     */
    fun loadListed(card: Meeting, maxBytes: Long = Long.MAX_VALUE): Meeting? =
        MeetingFiles.readListed(dir, card, maxBytes)

    /**
     * Calls [visit] with every meeting, [fields] (plus "id") read, and its
     * file's place in the listing ([MeetingFiles.listingOrder]), one file
     * in memory at a time, in no particular order. For whole-library work
     * that keeps only a little of each meeting: [listPartial] holds every
     * meeting it read until the last one is read. Display-only copies, like
     * [listPartial]'s. Worker threads only.
     */
    fun forEachPartial(fields: Set<String>, visit: (Meeting, Int) -> Unit) =
        MeetingFiles.forEach(MeetingFiles.list(dir), fields + "id", visit)

    /**
     * The library as listed now, for a reader that reads every meeting once
     * and then a few of them again by their place in this listing (Ask your
     * library keeps only scores while it reads). Worker threads only.
     */
    fun lightScan(): LightScan = LightScan(MeetingFiles.list(dir))

    /** One listing of the library's files; see [lightScan]. */
    class LightScan internal constructor(private val files: Array<File>) {

        /**
         * Calls [visit] with each meeting that can be read, as [loadLight]
         * reads it, and its place in this listing ([MeetingFiles.forEach]):
         * one file in memory at a time.
         */
        fun forEach(visit: (Meeting, Int) -> Unit) = MeetingFiles.forEach(files, null, visit)

        /** The meeting at [index] in this listing, read again; null when it can no longer be read. */
        fun load(index: Int): Meeting? {
            val file = files.getOrNull(index) ?: return null
            return LightJson.orNull { MeetingFiles.read(file, null) }
        }
    }

    /**
     * [id] with every member read but its word timings, which are most of
     * a transcribed meeting's bytes and nearly all of its parse cost.
     * Display-only ([Meeting.loadedPartially]); null when missing,
     * unreadable or too large to hold (LightJson.orNull).
     */
    fun loadLight(id: String): Meeting? {
        val file = fileFor(id) ?: return null
        if (!file.isFile) return null
        return LightJson.orNull { MeetingFiles.read(file, null) }
    }

    /** Whether [id] has a meeting file, without reading it. */
    fun exists(id: String): Boolean = fileFor(id)?.isFile == true

    /**
     * The newest file time in the library: each meeting's last save, and
     * the directory's own time, which a meeting written, moved out or
     * deleted sets. A stat per meeting, no reads. MeetingTrash dates a
     * deletion no earlier (Trash.stampFor).
     */
    internal fun newestFileTimeMs(): Long {
        var newest = dir.lastModified()
        for (file in dir.listFiles() ?: return newest) newest = maxOf(newest, file.lastModified())
        return newest
    }

    /**
     * The file for [id], or null when the id is not a plain file name — which
     * only a crafted backup can produce, and which must never be joined onto
     * this directory (see SafeFiles).
     */
    private fun fileFor(id: String): File? =
        "$id.json".takeIf { SafeFiles.isPlainName(it) }?.let { File(dir, it) }

    fun load(id: String): Meeting? {
        val file = fileFor(id) ?: return null
        if (!file.exists()) return null
        return try {
            MeetingFiles.own(file, Meeting.fromJson(JSONObject(MeetingFiles.textOf(file))))
        } catch (_: Exception) {
            null
        }
    }

    /**
     * [id] with only [fields] (plus "id") read and no word timings, for a
     * caller that needs a title, a path or a count and must not pay for the
     * transcript: one on the main thread, such as a service starting or a
     * receiver. Display-only, like [listPartial]: never save it. Null when
     * the file is missing or unreadable.
     */
    fun loadFields(id: String, fields: Set<String>): Meeting? {
        val file = fileFor(id) ?: return null
        if (!file.exists()) return null
        return try {
            MeetingFiles.own(file, fromFields(MeetingFiles.textOf(file), fields))
        } catch (_: Exception) {
            null
        }
    }

    /**
     * [HEADER_FIELDS] of [id], read from the start of the file only: its
     * title and date. Display-only; null when missing or unreadable.
     */
    fun loadHeader(id: String): Meeting? {
        val file = fileFor(id) ?: return null
        if (!file.exists()) return null
        return try {
            MeetingFiles.own(file, fromHeader(MeetingFiles.textOf(file)))
        } catch (_: Exception) {
            null
        }
    }

    /**
     * [load] for a screen that shows the title and date first. [onHeader]
     * gets a display-only copy ([Meeting.loadedPartially]) with just
     * [HEADER_FIELDS], read from the start of the file before the full parse,
     * which a long meeting's word timings make the slow part. It is not
     * called when the file is missing or its start is unreadable.
     *
     * [cancelled] is asked before each stage, and a true answer ends the read
     * with null: a screen closed mid-read must not hold the worker every
     * other screen reads and saves on through a full parse nobody will see.
     * Blocking: call it on a worker thread.
     */
    fun loadStaged(
        id: String,
        onHeader: ((Meeting) -> Unit)?,
        cancelled: () -> Boolean = { false }
    ): Meeting? {
        val file = fileFor(id) ?: return null
        if (!file.exists()) return null
        val text = try {
            MeetingFiles.textOf(file)
        } catch (_: Exception) {
            return null
        }
        if (cancelled()) return null
        if (onHeader != null) {
            val header = try {
                MeetingFiles.own(file, fromHeader(text))
            } catch (_: Exception) {
                null
            }
            if (header != null) onHeader(header)
        }
        // The full parse is the slow part: seconds for a long meeting on a
        // low-end phone, split between the tokenizing and the building.
        if (cancelled()) return null
        val json = try {
            JSONObject(text)
        } catch (_: Exception) {
            return null
        }
        if (cancelled()) return null
        return try {
            MeetingFiles.own(file, Meeting.fromJson(json))
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Writes [meeting], returning false if nothing reached disk.
     *
     * The result used to be discarded. AtomicJson.write already reports
     * failure honestly; throwing that away meant a full disk or a revoked
     * directory looked identical to success, and callers went on to do the
     * irreversible half of their job — the accuracy-check apply deleted the
     * draft it had just failed to save, and the summary service announced a
     * summary that was never written.
     */
    fun save(meeting: Meeting): Boolean {
        // A light-listing copy is missing its word timings or more; writing it
        // back would erase them with no error. Callers load() before editing.
        if (meeting.loadedPartially) return false
        val file = fileFor(meeting.id) ?: return false
        // Serialize once, outside the lock: Meeting is mutable and shared, so
        // building the JSON twice (as the fallback path used to) could put two
        // different snapshots into the two branches.
        val json = meeting.toJson().toString()
        return AtomicJson.exclusive {
            if (meeting.id in tombstones) {
                // Deleted from the library while some job still held it. The
                // job's write would recreate the meeting with its audio and
                // photos already gone, so a missing file stays missing. A file
                // that is back (restored from a backup) is a live meeting again.
                if (!file.exists()) return@exclusive false
                tombstones.remove(meeting.id)
            }
            AtomicJson.write(dir, file.name, json)
        }
    }

    /**
     * Saves [meeting] after folding back any transcript segment that reached
     * disk stamped later than [segmentsSeenThroughMs] — the newest timestamp
     * the caller had when it last read from disk.
     *
     * Screens hold a Meeting for as long as they are open and write the whole
     * object back on every change, so a plain [save] from a screen can erase
     * a segment appended meanwhile by the recording service (see
     * RecordingService.appendLateSegment). Everything else on the screen's
     * copy still wins — it is the one carrying the user's edits, including
     * the lines it deliberately removed.
     */
    fun saveMerging(meeting: Meeting, segmentsSeenThroughMs: Long): Boolean {
        // Read-modify-write, so it has to exclude other writers for the whole
        // cycle — otherwise a segment that lands between the load and the save
        // is folded into nothing and then overwritten, which is the exact loss
        // this method exists to prevent.
        return AtomicJson.exclusive {
            val onDisk = load(meeting.id)
            if (onDisk != null) {
                MeetingMerge.foldLateSegments(meeting, onDisk, segmentsSeenThroughMs)
            }
            save(meeting)
        }
    }

    /**
     * Writes a screen's edits onto the stored copy, and returns what is now
     * stored — see [MeetingMerge.mergeScreenEdits] for which side owns what.
     *
     * [base] is the copy the screen last received from here, [ours] its
     * current copy. Only the fields the screen changed since [base] are
     * written, so a screen that has been open for an hour cannot put back a
     * summary, an answer or an accepted transcript it never saw. With no
     * edits nothing is written, which makes this the screen's refresh too.
     * [late]: of what was changed on both sides, the stored one stays.
     *
     * Returns null when nothing usable came back: the meeting is gone and
     * the screen has nothing to write, or the write failed.
     */
    fun syncScreenCopy(
        base: Meeting,
        ours: Meeting,
        segmentsSeenThroughMs: Long,
        late: Boolean = false
    ): Meeting? {
        return AtomicJson.exclusive<Meeting?> {
            val onDisk = load(ours.id)
            if (onDisk == null) {
                // Unreadable or deleted underneath. Writing the screen's copy
                // is what saving from a screen has always done here.
                return@exclusive if (ours != base && save(ours)) ours else null
            }
            val merged = MeetingMerge.mergeScreenEdits(base, ours, onDisk, segmentsSeenThroughMs, late)
            if (merged != onDisk && !save(merged)) return@exclusive null
            merged
        }
    }

    /**
     * Saves only what a transcription pass owns — the segments, the audio
     * file, the model and language that produced them, and where an
     * unfinished pass stopped — onto whatever is on disk.
     *
     * An import holds one Meeting object for its whole run and writes the
     * entire thing back every batch, which for an hour of audio is many
     * minutes. The meeting is in the library from the start (its card shows
     * the import progress), so the user can open it and rename it, tag it,
     * star it or take notes while it runs — and the next batch write put all
     * of that back the way it was at construction, with no error and nothing
     * to undo.
     *
     * The write lock does NOT solve this on its own: a lost update is not a
     * torn file. The fix has to be about which side owns which field.
     *
     * A pass that continues an unfinished transcript passes its [seam]: the
     * lines before it are not the pass's to write back. They are shown and
     * editable for the whole run, so what is stored before the seam is
     * kept, with only the pass's speaker relabelling applied, and the
     * pass's own lines follow it (TranscriptResume.continued). Stored lines
     * past where an unfinished pass has got stay after them, without their
     * speaker numbers.
     */
    fun saveTranscription(meeting: Meeting, seam: TranscriptResume.Seam? = null): Boolean {
        return AtomicJson.exclusive {
            val file = fileFor(meeting.id) ?: return@exclusive false
            // The reload is what protects the user's edits, but an import
            // persists after every chunk, and re-reading and re-parsing the
            // whole growing file each time made a long import's IO grow with
            // the square of its length. When nothing but this method has
            // written the file since its last call, the copy it wrote IS
            // what is on disk. The write generation is the authority (it sees
            // same-second writes that a timestamp cannot); mtime and length
            // additionally catch a restore, which replaces the file directly.
            val base = lastTranscribed?.takeIf {
                it.id == meeting.id &&
                    it.generation == AtomicJson.generation(file) &&
                    it.modifiedMs == file.lastModified() &&
                    it.length == file.length()
            }
            val onDisk = base?.meeting ?: load(meeting.id)
            if (onDisk == null) {
                HighlightMarks.apply(
                    meeting.segments,
                    TranscriptResume.marksReached(meeting.highlightMarksMs, meeting.transcriptResumeMs)
                )
                lastTranscribed = null
                return@exclusive save(meeting)
            }
            val segments = if (seam != null) {
                TranscriptResume.continued(
                    onDisk.segments, meeting.segments, seam.resumeMs, seam.baseMs, seam.relabel,
                    seam.reachedMs
                )
            } else {
                meeting.segments
            }
            // Read before the stored lines are replaced below.
            val marksSeamMs = TranscriptResume.placedBefore(onDisk.segments, seam?.resumeMs)
            onDisk.segments.clear()
            onDisk.segments.addAll(segments)
            onDisk.audioFile = meeting.audioFile
            onDisk.transcriptModel = meeting.transcriptModel
            // The pass's language travels with its words. Kept when this
            // pass has none (auto-detect never ran: no speech reached the
            // model), rather than wiping one an earlier pass recorded.
            meeting.language?.let { onDisk.language = it }
            onDisk.translated = meeting.translated
            // Where the words stop, while they do: the next pass carries on
            // from there (TranscriptResume). Null once the pass completes.
            onDisk.transcriptResumeMs = meeting.transcriptResumeMs
            // Highlights tapped while an audio-only recording had no lines to
            // star land on the lines this pass just produced; a mark past
            // where the words stop waits for the pass that reaches it. When a
            // timed line is kept before the seam, an earlier pass already
            // placed every mark before the seam on a kept line, and those are
            // the user's to edit, so a continuing pass leaves those marks
            // alone: a star the user removed there does not come back at
            // every batch. With no such line, the earlier pass starred
            // nothing that is kept, so this pass places them too
            // (TranscriptResume.placedBefore). A mark from the seam on that
            // comes before this pass's first line still resolves to the last
            // kept line, at every save of the run.
            HighlightMarks.apply(
                onDisk.segments,
                TranscriptResume.marksToPlace(
                    onDisk.highlightMarksMs, onDisk.transcriptResumeMs, marksSeamMs
                )
            )
            val saved = save(onDisk)
            lastTranscribed = if (saved) {
                TranscriptionBase(
                    meeting.id, AtomicJson.generation(file),
                    file.lastModified(), file.length(), onDisk
                )
            } else {
                null
            }
            saved
        }
    }

    /**
     * The live recording's periodic snapshot, merged onto the stored copy.
     *
     * The meeting is in the library while it records, and can be starred,
     * tagged, summarised or given a photo or attachment from there. A plain
     * [save] of the service's snapshot reset all of that every few seconds,
     * because the service only knows its own fields. So only what the
     * recording owns is written: the transcript, audio file, model and
     * highlight marks always; title, notes and attendees only when they were
     * changed through the recording screen since the last snapshot. Photos
     * are a union, so one added from the meeting screen keeps its reference.
     *
     * False when it could not be written, or does not fit in memory
     * (AtomicJson.change): the recording goes on, and the next snapshot
     * carries everything this one did.
     */
    fun saveRecordingSnapshot(
        snapshot: Meeting,
        withTitle: Boolean,
        withNotes: Boolean,
        withAttendees: Boolean
    ): Boolean {
        val file = fileFor(snapshot.id) ?: return false
        return AtomicJson.change(file) {
            val onDisk = load(snapshot.id) ?: return@change save(snapshot)
            onDisk.segments.clear()
            onDisk.segments.addAll(snapshot.segments)
            onDisk.audioFile = snapshot.audioFile
            onDisk.transcriptModel = snapshot.transcriptModel
            // Live transcription learns the language with its first chunk;
            // a capture-only session never does, and the pass that later
            // transcribes the audio records its own.
            if (snapshot.language != null) {
                onDisk.language = snapshot.language
                onDisk.translated = snapshot.translated
            }
            onDisk.highlightMarksMs.clear()
            onDisk.highlightMarksMs.addAll(snapshot.highlightMarksMs)
            if (withTitle) onDisk.title = snapshot.title
            if (withNotes) onDisk.notes = snapshot.notes
            if (withAttendees) onDisk.attendees = snapshot.attendees.toMutableList()
            for (photo in snapshot.photos) {
                if (photo !in onDisk.photos) onDisk.photos.add(photo)
            }
            save(onDisk)
        }
    }

    /**
     * Read-modify-write against the stored copy, under the write lock.
     *
     * For background work that owns one field and must not care what a screen
     * did to the rest meanwhile: [block] receives the meeting as it is on
     * disk right now, mutates it, and the result is written before any other
     * writer gets in. Returns false when the meeting is gone, does not fit in
     * memory (AtomicJson.change) or could not be written.
     *
     * Doing this as load-then-save from the caller looks identical and is
     * not: two of those interleave into a lost update, which is exactly how
     * an answer generated over two minutes lands on top of a rename.
     */
    fun mutate(id: String, block: (Meeting) -> Unit): Boolean = mutateIf(id) {
        block(it)
        true
    }

    /**
     * [mutate] for a change that may already be in place: [block] returns
     * whether it changed anything, and the file is written only then. An
     * unchanged meeting keeps its file time, which the automatic clean-up
     * reads as "changed recently" (Retention.RECENT_MS).
     *
     * Returns false when the meeting is gone, does not fit in memory or
     * could not be written, and true otherwise, whether or not anything
     * needed writing.
     */
    fun mutateIf(id: String, block: (Meeting) -> Boolean): Boolean {
        val file = fileFor(id) ?: return false
        return AtomicJson.change(file) {
            val target = load(id)
            when {
                target == null -> false
                !block(target) -> true
                else -> save(target)
            }
        }
    }

    /**
     * Removes the meeting file and remembers the id for the life of the
     * process, so a job still holding the meeting (a summary, an import
     * batch, a staged accuracy check) cannot write it back. Ids are random
     * UUIDs, so a remembered one is never legitimately reused. Its home-list
     * card goes too ([forgetCard]).
     */
    fun delete(id: String) {
        val file = fileFor(id) ?: return
        AtomicJson.exclusive {
            tombstones.add(id)
            if (lastTranscribed?.id == id) lastTranscribed = null
            file.delete()
        }
        forgetCard(file)
    }

    /**
     * [delete], returning the meeting as it stood with only [fields] read
     * (no word timings): read and deleted under the write lock, so nothing
     * can be saved onto it in between. Null when it was missing or could not
     * be read, or states another meeting's id, whose files are not this
     * one's to delete; the file is deleted and the id remembered either way.
     */
    fun deleteReturning(id: String, fields: Set<String>): Meeting? {
        val file = fileFor(id) ?: return null
        val meeting = AtomicJson.exclusive {
            val stored = try {
                if (file.isFile) MeetingFiles.own(file, fromFields(MeetingFiles.textOf(file), fields)) else null
            } catch (_: Throwable) {
                null
            }
            tombstones.add(id)
            if (lastTranscribed?.id == id) lastTranscribed = null
            file.delete()
            stored
        }
        forgetCard(file)
        return meeting
    }

    /**
     * No card of a meeting [delete] or [deleteReturning] removed stays in
     * the home list's cards or their cache file (LibraryCards), whose cards
     * hold titles and tags. After the write lock, never inside it. The
     * cache file is read only when no list has read it in this process
     * yet, and written only when the cards it should hold changed.
     */
    private fun forgetCard(file: File) {
        runCatching { LibraryCards.shared.forget(file.name, cardsCache) }
    }

    /** Deletes what saves the process did not live to finish left in the library folder. How many went. */
    fun dropTempLeftovers(): Int = dropTempLeftovers(dir)

    /**
     * Moves the meeting's file, whole and unchanged, to [target] in
     * Recently deleted (MeetingTrash), and remembers the id as [delete]
     * does, so a job still holding the meeting cannot write it back into
     * the library. False, with nothing changed, when there is no such
     * meeting or the move failed.
     */
    internal fun moveOut(id: String, target: File): Boolean {
        val file = fileFor(id) ?: return false
        return AtomicJson.exclusive {
            if (!file.isFile || !file.renameTo(target)) return@exclusive false
            tombstones.add(id)
            if (lastTranscribed?.id == id) lastTranscribed = null
            true
        }
    }

    /**
     * Puts [source], a file [moveOut] moved away, back as the meeting [id],
     * which may then be saved again. Its file time becomes now, which the
     * automatic clean-up reads as changed recently (Retention.RECENT_MS):
     * a meeting restored from Recently deleted is not taken again the next
     * day. False, with nothing changed, when a meeting with that id is in
     * the library already or the move failed.
     */
    internal fun moveIn(source: File, id: String): Boolean {
        val file = fileFor(id) ?: return false
        return AtomicJson.exclusive {
            if (file.exists() || !source.renameTo(file)) return@exclusive false
            tombstones.remove(id)
            if (lastTranscribed?.id == id) lastTranscribed = null
            file.setLastModified(System.currentTimeMillis())
            true
        }
    }

    // --- Active-recording marker, for crash recovery ---------------------
    // The recording service writes the in-progress meeting id here and saves
    // the meeting incrementally. If the process dies mid-recording the marker
    // survives, so the next launch knows a meeting was interrupted (its data
    // is already on disk from the incremental saves).

    private val activeMarker = File(dir, ".active")

    /** Where [markActive] writes before moving the marker into place. */
    private val activeMarkerTmp = File(dir, ".active.tmp")

    /**
     * Written once, as a session starts, and cleared at the end of its
     * Finish (RecordingService.completeFinish) or by Discard. Its readers
     * (RetentionRunner, AudioRemoval, PassageService, HomeSelection,
     * MainActivity.isRecording, MeetingDetailActivity.refuseLineEdit) see it
     * for the life of the session, as in 3.21.0-beta1. Written aside and
     * renamed over the marker, which is atomic on one filesystem: a kill
     * between writeText's truncate and its write left it empty, so the
     * recording was not recovered at all. False when it could not be
     * written; the marker is then as it was.
     */
    fun markActive(id: String): Boolean =
        try {
            activeMarkerTmp.writeText(id)
            activeMarkerTmp.renameTo(activeMarker)
        } catch (_: Exception) {
            false
        }

    fun clearActive() {
        activeMarker.delete()
        activeMarkerTmp.delete()
    }

    fun activeId(): String? {
        if (!activeMarker.exists()) return null
        val text = try {
            activeMarker.readText()
        } catch (_: Exception) {
            ""
        }
        return markerId(text)
    }

    /** What saveTranscription last wrote, so the next batch can skip the reload. */
    private class TranscriptionBase(
        val id: String,
        val generation: Long,
        val modifiedMs: Long,
        val length: Long,
        val meeting: Meeting
    )

    companion object {
        /** Word timings: the member the light listings leave out. */
        private val WORD_TIMINGS = MeetingFiles.WORD_TIMINGS

        /** PackageInfo.lastUpdateTime of the installed app, read once per process ([cardsCache]). */
        @Volatile
        private var installedAt: Long? = null

        /**
         * The home list's cache file (LibraryCards) in the app's cache
         * directory, which holds the cards' titles, dates, tags, audio file
         * names, flags and counts, never a transcript, notes or a summary.
         * It belongs to the installed build, named by when the app was last
         * installed or updated (read once per process): a file another
         * build wrote is not used. Null, and no cache file, when either
         * cannot be read.
         */
        internal fun cardsCache(context: Context): LibraryCards.CacheFile? {
            val cacheDir: File = context.cacheDir ?: return null
            val build = installedAt ?: (lastUpdateTime(context) ?: return null).also { installedAt = it }
            return LibraryCards.CacheFile(File(cacheDir, LibraryCards.FILE_NAME), build)
        }

        @Suppress("DEPRECATION")
        private fun lastUpdateTime(context: Context): Long? = try {
            context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        } catch (_: Exception) {
            null
        }

        /**
         * The longest meeting file the home list reads ([listCards]): a
         * sixteenth of the heap the app may use ([heapBytes]), never more
         * than a restore accepts. Reading a file takes several times its
         * size in memory for a moment (MeetingFiles.textOf); a longer one is
         * left out of the list and its search and counted in the home
         * screen's log line. The app itself can write one that long: a 4 MB
         * caption import made of escaped characters becomes a meeting file
         * of 8 to 24 MB, which a phone whose heap limit is under sixteen
         * times that leaves out. Pure; unit-tested.
         */
        internal fun maxListedBytes(heapBytes: Long = Runtime.getRuntime().maxMemory()): Long =
            minOf(BackupManager.MAX_MEETING_BYTES, heapBytes / 16)

        /** Enough to name and date a meeting (and to match it to a series). */
        val HEADER_FIELDS = setOf("id", "title", "createdAtMs")

        /** [HEADER_FIELDS] plus the action items, for follow-ups and reminders. */
        val ACTION_FIELDS = HEADER_FIELDS + "actionItems"

        /** [loadFields] on a meeting file's [text]. Pure, so it is unit-tested. */
        internal fun fromFields(text: String, fields: Set<String>): Meeting =
            Meeting.fromJson(LightJson.parse(text, fields + "id", WORD_TIMINGS))
                .also { it.loadedPartially = true }

        /** [loadHeader] on a meeting file's [text]. Pure, so it is unit-tested. */
        internal fun fromHeader(text: String): Meeting =
            Meeting.fromJson(LightJson.parseLeading(text, HEADER_FIELDS))
                .also { it.loadedPartially = true }

        /**
         * The meeting the crash-recovery marker's [text] names: its first
         * line, or null for an empty one. A marker a pre-release build left
         * with a second line still names its meeting. Pure, so it is
         * unit-tested.
         */
        fun markerId(text: String): String? =
            text.lineSequence().firstOrNull()?.trim()?.ifBlank { null }

        /**
         * What AiDisclaimers needs to decide the fixed notices of a summary
         * and its action items: the summary (for ones saved before the
         * template was recorded), the template and model that wrote it, and
         * those of the run that wrote the action items.
         */
        val NOTICE_FIELDS = setOf(
            "summary", "summaryTemplate", "summaryModel", "actionItemsTemplate", "actionItemsModel"
        )

        // Process-wide, like the write lock that guards both: every caller
        // builds its own MeetingStore over the same directory.
        private val tombstones = HashSet<String>()
        private var lastTranscribed: TranscriptionBase? = null

        /**
         * Deletes what a save the process did not live to finish left in
         * [dir], the library's folder or one of the staged results beside it
         * (TranscriptDraft, SpeakerSuggestions): AtomicJson's write-aside
         * copy, `<id>.json.tmp`, which holds a meeting's text. Under the
         * lock all of them write under, so never the copy of a save that is
         * running. How many went.
         */
        internal fun dropTempLeftovers(dir: File): Int = AtomicJson.exclusive {
            var removed = 0
            dir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.endsWith(".json.tmp") && file.delete()) removed++
            }
            removed
        }

        /** True when [id] was deleted from the library during this process. */
        fun wasDeleted(id: String): Boolean = AtomicJson.exclusive { id in tombstones }

        /**
         * Forgets a deletion because the meeting has come back on purpose —
         * a backup restore just put its file in place.
         */
        fun forgetDeleted(id: String) {
            AtomicJson.exclusive {
                tombstones.remove(id)
                if (lastTranscribed?.id == id) lastTranscribed = null
            }
        }
    }
}
