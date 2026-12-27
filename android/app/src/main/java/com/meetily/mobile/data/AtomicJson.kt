package com.meetily.mobile.data

import java.io.File
import java.io.FileOutputStream

/**
 * Write-a-JSON-file-or-leave-the-old-one-alone, for the meeting store.
 *
 * Split out of MeetingStore so it can be hammered by a real unit test: the
 * store itself needs a Context for filesDir, this needs a directory.
 *
 * The store used to write `<id>.json.tmp` and rename it, which is atomic
 * against READERS but not against other writers. The temp path is derived
 * from the meeting id, so every thread saving the SAME meeting used the same
 * temp file, and writeText truncates. Two overlapping saves could therefore
 * rename a half-written blob over a good meeting, and a meeting that no
 * longer parses is dropped by MeetingStore.list() — it disappears from the
 * library with no error anywhere.
 *
 * That is not hypothetical. During a recording, RecordingService's
 * "meeting-save" executor writes the whole meeting every 2.5 seconds while
 * appendLateSegment writes the same meeting from its own raw thread, and
 * those two collide exactly when a recording ends with chunks still
 * transcribing. SummaryService and the meeting screen add two more writers.
 */
internal object AtomicJson {

    /**
     * One lock for every writer in the process. It has to be static: each
     * caller builds its own MeetingStore over the same directory, so an
     * instance field would guard nothing.
     *
     * Coarser than a per-file lock, and deliberately so — these are small
     * JSON files written a few times a second at worst, and the contended
     * window is one write plus one rename. A per-id lock map would need its
     * own eviction and buys nothing measurable here.
     */
    private val lock = Any()

    /**
     * Writes attempted per file path since the process started, guarded by
     * [lock]. Lets a read-modify-write caller tell "nothing has touched this
     * file since my own last write" apart from "someone else wrote it",
     * which a file timestamp cannot do: mtime can be whole seconds, and a
     * star toggled in the same second as an import batch would be missed.
     * Written under [lock]; [writesStarted] reads it without.
     */
    private val generations = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Writes over per file path, failed ones included: the number in
     * [generations] each write had once it was over. Written under [lock],
     * read without it ([writesFinished]).
     */
    private val finished = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** How many writes to [file] this process has attempted. See [generations]. */
    fun generation(file: File): Long = synchronized(lock) { generations[file.path] ?: 0L }

    /**
     * [generation] without waiting for the lock, for a reader that must not
     * stall behind a writer: an import batch or a recording snapshot holds
     * the lock through a whole load, merge and save. A write counts here
     * before it touches the file. See LibraryCards.
     */
    fun writesStarted(file: File): Long = generations[file.path] ?: 0L

    /**
     * How many of [writesStarted] are over, failed ones included, read
     * without the lock. Read before [writesStarted], a difference between
     * the two means a write was under way, or ran, in between.
     */
    fun writesFinished(file: File): Long = finished[file.path] ?: 0L

    /**
     * Replaces [name] in [dir] with [json]. Returns false if the content
     * could not be written at all; the previous file is then untouched,
     * unless the rename failed and then the write in place did too.
     */
    fun write(dir: File, name: String, json: String): Boolean = synchronized(lock) {
        val file = File(dir, name)
        val tmp = File(dir, "$name.tmp")
        // Before the write counts as begun: the one step of it that can take
        // more memory than there is, and nothing is touched yet ([change]).
        val bytes = json.toByteArray(Charsets.UTF_8)
        val generation = (generations[file.path] ?: 0L) + 1
        generations[file.path] = generation
        // Every way out, a throw included, marks this write over.
        try {
            try {
                writeSynced(tmp, bytes)
            } catch (_: Exception) {
                tmp.delete()
                return false
            }
            if (tmp.renameTo(file)) return true
            // Rename failed (it does on some devices when the target exists).
            // Writing in place is not atomic, so a crash mid-write loses the
            // meeting — but refusing to save loses it for certain.
            return try {
                writeSynced(file, bytes)
                true
            } catch (_: Exception) {
                false
            } finally {
                tmp.delete()
            }
        } finally {
            finished[file.path] = generation
        }
    }

    /**
     * Writes [bytes] and forces them to storage before returning, as
     * android.util.AtomicFile does before its rename.
     *
     * Without the sync, the rename can reach the disk before the data does —
     * f2fs, the userdata filesystem on many phones, has no ext4-style
     * flush-on-rename. A forced reboot inside the writeback window then
     * leaves a zero-length meeting file, which list() drops without a trace
     * even though its audio survived. The recording service saves every few
     * seconds, so during a recording the file is almost always in that
     * window. One sync of a small JSON file costs a few milliseconds.
     */
    fun writeSynced(target: File, bytes: ByteArray) {
        FileOutputStream(target).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
    }

    /**
     * Runs [block] with the write lock held, so a read-modify-write cycle
     * cannot interleave with another one. See MeetingStore.saveMerging.
     */
    fun <T> exclusive(block: () -> T): T = synchronized(lock) { block() }

    /**
     * [exclusive] for one change to [file], which [block] reads and writes
     * whole. False when [block] says so, and also when the memory ran out
     * before anything was written: a meeting of very many hours, or one from
     * a crafted backup, must not end the app with the tap that stars it, nor
     * a recording with one of its snapshots.
     *
     * False means that the file is as it was, and callers go by that: some
     * then delete what the change would have named. So lack of memory once a
     * write has begun ([writesStarted]) is thrown on.
     */
    fun change(file: File, block: () -> Boolean): Boolean = exclusive {
        val writes = writesStarted(file)
        try {
            block()
        } catch (e: OutOfMemoryError) {
            if (writesStarted(file) != writes) throw e
            false
        }
    }
}
