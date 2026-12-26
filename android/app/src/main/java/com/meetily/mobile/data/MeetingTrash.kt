package com.meetily.mobile.data

import android.content.Context
import androidx.annotation.WorkerThread
import java.io.File

/**
 * Recently deleted: a meeting the user deletes is kept here for
 * [Trash.KEEP_DAYS] days, then erased for good by the daily clean-up run
 * (RetentionRunner.runAutomatic) or the check at app start (RecapApp),
 * whichever comes first. It can be restored until then, or erased sooner.
 *
 * The meeting's own file is moved, unchanged, out of filesDir/meetings
 * into filesDir/[DIR] (MeetingStore.moveOut, one rename under the store's
 * write lock); the date travels in its name (Trash). Its audio,
 * clear-voice copy, photos, attachments and staged drafts stay where they
 * are until it is restored or erased. A move rather than a flag on the
 * meeting, so that no reader has to remember to leave deleted meetings
 * out: MeetingStore's listings and scans (list, listCards, forEachCard,
 * listPartial, forEachPartial, lightScan), load, loadLight, loadListed,
 * loadStaged and exists only ever look in filesDir/meetings, and every
 * screen, search, job, reminder, digest, export and backup reads meetings
 * through them (BackupManager zips that directory's own files, and leaves
 * out the files deleted meetings name: [held]). A job still holding the
 * meeting cannot write it back (MeetingStore's tombstones, as for a
 * delete), and work queued for it is dropped as it moves here.
 *
 * Erasing goes through one function ([erase]) for the daily purge, "Delete
 * permanently" and "Empty", and that removes the same files as deleting a
 * meeting always has (MeetingAssets.deleteAll), apart from one another
 * meeting names too. Everything here touches
 * files, so worker threads only, apart from [hasAny] and [ids], which only
 * list a small directory.
 */
class MeetingTrash(private val context: Context) {

    private val folder = Trash.Folder(File(context.filesDir, DIR))

    /**
     * A meeting just moved here, and the queued work dropped with it, which
     * [undo] puts back. [hadReminders] says it had a reminder not done,
     * whose alarm the move cancelled; false only when its file showed none.
     */
    class Moved(
        val entry: Trash.Entry,
        val droppedJobs: List<JobQueue.Job>,
        val hadReminders: Boolean = true
    )

    /** One deleted meeting as Recently deleted shows it. */
    data class Item(
        val entry: Trash.Entry,
        /** Blank when its file could not be read. */
        val title: String,
        val createdAtMs: Long,
        val starred: Boolean,
        /** Its file and every file it names: what erasing it frees. */
        val bytes: Long,
        val daysLeft: Int,
        /**
         * When it was deleted, as shown: the date its days count from
         * (Trash.shownDate), or null when the clock cannot say.
         */
        val deletedOnMs: Long?
    )

    enum class Restore { RESTORED, IN_LIBRARY, GONE, FAILED }

    /** Whether anything is waiting here; a directory listing. */
    fun hasAny(): Boolean = folder.hasAny()

    /** The ids of the meetings here; a directory listing. */
    fun ids(): Set<String> = folder.all().mapTo(HashSet()) { it.id }

    /**
     * Moves meeting [id] here, dated [nowMs] or, when the clock is behind
     * what the library has already seen, that (Trash.stampFor), and drops
     * the work queued for it (an accuracy check, a summary, an import's
     * marker): it would only wait for a meeting that is not there, and an
     * import's marker would offer back work for a meeting the user deleted
     * (MainActivity.offerInterruptedWork, which also leaves a deleted
     * meeting's audio alone should the marker outlive the move). Null when
     * there is no such meeting or the move failed. The caller checks first
     * that nothing is writing the meeting (AudioRemoval.isWriting).
     */
    @WorkerThread
    fun moveToTrash(id: String, nowMs: Long = System.currentTimeMillis()): Moved? {
        val entry = synchronized(LOCK) {
            val known = newestKnownMs()
            val stamp = Trash.stampFor(nowMs, known)
            val name = Trash.fileName(id, stamp) ?: return null
            folder.dir.mkdirs()
            val older = folder.entriesFor(id)
            if (!MeetingStore(context).moveOut(id, File(folder.dir, name))) return null
            // The next move made with this instance (a selection, a clean-up
            // run) comes after this one, without listing the library again.
            knownMs = maxOf(known, stamp)
            // Never expected: a meeting is in the library or here, not both.
            // An older copy left here is only a file; the files it names are
            // the ones the meeting just moved here names.
            for (copy in older) folder.fileOf(copy).delete()
            changes++
            Trash.Entry(id, stamp)
        }
        val hadReminders = forgetReminders(entry)
        return Moved(entry, dropJobs(id), hadReminders)
    }

    /**
     * A meeting here reminds of nothing: its action items' alarms are
     * cancelled, and the reminder notifications already showing for it are
     * taken down, since each shows a task's text and the meeting's title
     * (Reminders.forgetMeeting). Restoring it arms the reminders still to
     * come again (TrashActivity, TrashUi). Says whether it had any
     * ([hadReminders]).
     */
    private fun forgetReminders(entry: Trash.Entry): Boolean =
        runCatching {
            val items = folder.read(entry, ACTION_ITEMS)?.actionItems
            com.meetily.mobile.reminders.Reminders.forgetMeeting(context, entry.id, items.orEmpty())
            hadReminders(items)
        }.getOrDefault(true)

    /**
     * The tasks with a reminder of every meeting here, by meeting id. A
     * build before this one kept their alarms when it moved a meeting here,
     * and the first start after the update cancels them
     * (Reminders.rescheduleAllIfCleared). Reads every file here, each only
     * when its turn comes, so one meeting's tasks are held at a time.
     */
    @WorkerThread
    fun remindedTasks(): Sequence<Pair<String, List<String>>> =
        folder.all().asSequence().map { entry ->
            entry.id to folder.read(entry, ACTION_ITEMS)?.actionItems.orEmpty()
                .filter { it.remindAtMs != null }.map { it.task }
        }

    /**
     * Read once per instance; see [newestKnownMs]. One instance serves one
     * delete, selection or clean-up run.
     */
    private var knownMs: Long? = null

    /**
     * The newest time the library is known to have reached: the newest file
     * time of a meeting or of the library directory (MeetingStore), and the
     * newest date and file time here (Trash.Folder.newestTimeMs). A clock
     * that is behind cannot have written them, so Trash.stampFor dates a
     * deletion no earlier. Stats only; read once per instance, so deleting
     * a selection does not list the library once per meeting. Caller holds
     * [LOCK].
     */
    private fun newestKnownMs(): Long = knownMs ?: maxOf(
        MeetingStore(context).newestFileTimeMs(), folder.newestTimeMs()
    ).also { knownMs = it }

    private fun dropJobs(id: String): List<JobQueue.Job> {
        val dropped = JobQueue.load(context).filter { it.meetingId == id }
        for (kind in dropped.mapTo(LinkedHashSet()) { it.kind }) JobQueue.dequeue(context, kind, id)
        return dropped
    }

    /**
     * Puts [entry]'s meeting back in the library, with its files as they
     * were. Its queued work stays dropped; [undo] is the exception. A file
     * that states another meeting's id is not put back ([Restore.FAILED]):
     * the library would not show it (MeetingFiles.own), and here it can
     * still be erased.
     */
    @WorkerThread
    fun restore(entry: Trash.Entry): Restore {
        synchronized(LOCK) {
            val file = folder.fileOf(entry)
            if (!file.isFile) return Restore.GONE
            val store = MeetingStore(context)
            if (store.exists(entry.id)) return Restore.IN_LIBRARY
            if (statesAnother(folder, entry)) return Restore.FAILED
            if (!store.moveIn(file, entry.id)) return Restore.FAILED
            changes++
            return Restore.RESTORED
        }
    }

    /** Undoes [moved] straight after the delete: the meeting and its queued work come back. */
    @WorkerThread
    fun undo(moved: Moved): Restore {
        val result = restore(moved.entry)
        if (result == Restore.RESTORED) {
            for (job in moved.droppedJobs) JobQueue.enqueue(context, job)
        }
        return result
    }

    /** Erases [entries] for good; how many went. */
    @WorkerThread
    fun deleteForever(entries: Collection<Trash.Entry>): Int {
        if (entries.isEmpty()) return 0
        // Who names what is read before the lock is taken: reading the whole
        // library under it held every other move, restore and erase back
        // for as long as it took ([withoutLock]). It is not checked again
        // under the lock below, and need not be: a move or a restore made
        // since only shifts a meeting between the library and here, and it
        // is read in both; an erase made since only makes it keep files
        // nobody names any more, which OrphanSweep frees later.
        val prepared = withoutLock { OrphanFiles.Namers(File(context.filesDir, "meetings"), folder.dir) }
        val erased = synchronized(LOCK) {
            val namers = if (prepared != null) lazyOf(prepared) else namers()
            val erased = entries.count { erase(it, namers) }
            if (erased > 0) changes++
            erased
        }
        if (erased > 0) forgetCards()
        return erased
    }

    /**
     * No card of an erased meeting stays in the home list's cache file
     * (LibraryCards), whose cards hold titles and tags. Outside [LOCK].
     */
    private fun forgetCards() {
        runCatching {
            val cache = MeetingStore.cardsCache(context)
            if (cache != null) {
                LibraryCards.shared.forgetMissing(File(context.filesDir, "meetings"), cache)
            } else {
                // No cache file is written in this process; one an earlier
                // one wrote goes whole.
                context.cacheDir?.let { dir ->
                    val file = File(dir, LibraryCards.FILE_NAME)
                    file.delete()
                    LibraryCards.tmpOf(file).delete()
                }
            }
        }
    }

    /**
     * Who names what in the library and here (OrphanFiles.Namers), read
     * once per batch of erases and only when one needs it. Caller holds
     * [LOCK].
     */
    private fun namers(): Lazy<OrphanFiles.Namers> = lazy(LazyThreadSafetyMode.NONE) {
        OrphanFiles.Namers(File(context.filesDir, "meetings"), folder.dir)
    }

    /**
     * Erases every meeting kept its [Trash.KEEP_DAYS] (Trash.isDue), and
     * dates any undated one (Trash.redated) as a deletion made now would be
     * (Trash.stampFor). Cheap when nothing is due: a directory listing and
     * a stat per meeting. Returns how many went.
     */
    @WorkerThread
    fun purgeDue(nowMs: Long = System.currentTimeMillis()): Int =
        purgeDueLocked(nowMs).also { if (it > 0) forgetCards() }

    private fun purgeDueLocked(nowMs: Long): Int = synchronized(LOCK) {
        // Older copies of a meeting deleted twice (never expected): only the
        // file goes, since the files it names are the newer copy's too.
        val stale = folder.stale()
        for (copy in stale) folder.fileOf(copy).delete()
        var erased = 0
        var redated = false
        val namers = namers()
        for (entry in folder.entries()) {
            // The library is listed only when an entry needs a date.
            val date = if (entry.deletedAtMs < Trash.PLAUSIBLE_FROM_MS) {
                Trash.redated(entry.deletedAtMs, Trash.stampFor(nowMs, newestKnownMs()))
            } else {
                null
            }
            if (date != null) {
                folder.redate(entry, date)
                redated = true
                continue
            }
            val savedAt = folder.fileOf(entry).lastModified()
            if (Trash.isDue(entry.deletedAtMs, savedAt, nowMs) && erase(entry, namers)) erased++
        }
        if (stale.isNotEmpty() || redated || erased > 0) changes++
        erased
    }

    /**
     * The one permanent delete. The meeting's files go exactly as deleting
     * it always removed them (MeetingAssets.deleteAll: photos, attachments,
     * shared clips, audio with its waveform cache and clear-voice copy, the
     * staged accuracy check, staged speaker names, its reminders), then its
     * own file. A file that no longer parses names nothing that can be
     * found: it goes with what is found by its meeting's id alone
     * (MeetingAssets.deleteById) and the reminders showing for it, and the
     * files it named are left to OrphanSweep, which can tell once it is gone
     * that nothing names them. Should the same meeting be back in the
     * library (never expected), those files are its files and stay. So does
     * a file that another meeting, here or in the library, names too and
     * that can be read ([namers]): it is that meeting's as well. Caller
     * holds [LOCK].
     */
    private fun erase(entry: Trash.Entry, namers: Lazy<OrphanFiles.Namers>): Boolean {
        val file = folder.fileOf(entry)
        if (!file.isFile) return false
        val meeting = folder.read(entry, MeetingAssets.FIELDS)
        val store = MeetingStore(context)
        if (meeting != null && !store.exists(entry.id) && !store.exists(meeting.id)) {
            MeetingAssets.deleteAll(context, meeting, namers.value.others(entry.id))
        } else if (meeting == null && !store.exists(entry.id)) {
            runCatching { MeetingAssets.deleteById(context, entry.id) }
            runCatching {
                com.meetily.mobile.reminders.Reminders.forgetMeeting(context, entry.id, emptyList())
            }
        }
        val erased = file.delete()
        // What it named is no longer kept for it by the erases after it.
        if (erased && namers.isInitialized()) namers.value.forget(entry.id)
        return erased
    }

    /**
     * Every meeting here, most recently deleted first, with its title, the
     * bytes erasing it frees and the days it has left. Reads each file
     * without its word timings.
     */
    @WorkerThread
    fun items(nowMs: Long = System.currentTimeMillis()): List<Item> {
        val store = MeetingStore(context)
        return folder.entries().map { entry ->
            val file = folder.fileOf(entry)
            val savedAt = file.lastModified()
            val meeting = folder.read(entry)
            val held = if (meeting != null && !store.exists(entry.id)) Trash.heldBy(meeting) else Trash.Held()
            Item(
                entry = entry,
                title = meeting?.title.orEmpty(),
                createdAtMs = meeting?.createdAtMs ?: 0L,
                starred = meeting?.starred == true,
                bytes = file.length() + bytesOf(held),
                daysLeft = Trash.daysLeft(entry.deletedAtMs, savedAt, nowMs),
                deletedOnMs = Trash.shownDate(entry.deletedAtMs, savedAt, nowMs)
            )
        }
    }

    private fun bytesOf(held: Trash.Held): Long =
        held.audio.sumOf { AudioStore.fileFor(context, it).length() } +
            held.photos.sumOf { PhotoStore.fileFor(context, it).length() } +
            held.attachments.sumOf { AttachmentStore.fileFor(context, it).length() }

    /**
     * The files the meetings here name, which a backup leaves out with
     * them. Not those of a meeting whose id is in the library too (never
     * expected): they are that meeting's files. Nor a file that a meeting
     * in the library names as well (one restored by an older build from a
     * crafted backup could name another meeting's): it is backed up with
     * that meeting. The library is read only when something here names a
     * file.
     */
    @WorkerThread
    fun held(): Trash.Held {
        val store = MeetingStore(context)
        val here = Trash.HeldByAll()
        for (entry in folder.all()) {
            if (store.exists(entry.id)) continue
            val meeting = folder.read(entry) ?: continue
            if (store.exists(meeting.id)) continue
            here.add(meeting)
        }
        val held = here.held()
        if (held == Trash.Held()) return held
        val library = OrphanFiles.namedIn(File(context.filesDir, "meetings"))
        return Trash.Held(
            held.audio - library.audio, held.photos - library.photos, held.attachments - library.attachments
        )
    }

    /**
     * The ids of every meeting in the library and here, and every file they
     * name (OrphanFiles.references); null when any of them cannot be read.
     * Read without [LOCK], which every move, restore and erase waits for: a
     * whole-library read held them all back for as long as it took. A read
     * that a move, restore or erase overlapped is not used, whatever it
     * gave, null included (a meeting moved away after it was listed); it is
     * read once more, and then under [LOCK] as it always was
     * ([readUnchanged]), so a meeting moving between the two while this
     * reads is seen in one of them. A meeting deleted from the library by
     * MeetingStore.delete or deleteReturning (a discarded recording, a
     * failed import) is not counted here, since those never took [LOCK]:
     * one deleted while this reads still makes it null, as it did when
     * this read held [LOCK].
     */
    @WorkerThread
    fun references(): OrphanFiles.References? =
        withoutLock { OrphanFiles.references(File(context.filesDir, "meetings"), folder.dir) }

    /** [read] made as [readUnchanged] makes it, against this class's [LOCK] and [changes]. */
    private fun <T : Any> withoutLock(read: () -> T?): T? = readUnchanged(LOCK, { changes }, read)

    /** What a backup restore must leave alone here; see Trash.RestoreGuard. */
    @WorkerThread
    fun restoreGuard(): Trash.RestoreGuard = synchronized(LOCK) { Trash.RestoreGuard(ids(), held()) }

    companion object {
        /** Under filesDir, beside "meetings". */
        const val DIR = "trash"

        /** The member of a meeting's file that holds its reminders. */
        private val ACTION_ITEMS = setOf("actionItems")

        /**
         * Whether a meeting with action items [items] (null: its file could
         * not be read) needs its reminders armed again when it comes back:
         * one not done has a reminder, or that is not known. Pure —
         * unit-tested.
         */
        fun hadReminders(items: List<ActionItem>?): Boolean =
            items == null || items.any { it.remindAtMs != null && !it.done }

        /**
         * Whether [entry]'s file in [folder] states another id than the one
         * it is kept under. Only the id is read; where that fails, because
         * the file is not as this app writes one, it is read whole as
         * MeetingStore.load reads it, which accepts more. False for a
         * damaged file that neither can read: it goes back as it is. Pure
         * apart from reading the file; unit-tested.
         */
        internal fun statesAnother(folder: Trash.Folder, entry: Trash.Entry): Boolean {
            val meeting = folder.read(entry, emptySet()) ?: folder.read(entry, null)
            return meeting != null && meeting.id != entry.id
        }

        /**
         * One move, restore or erase at a time, process-wide: a restore must
         * not find its files half erased by a purge running beside it.
         * Taken before the store's write lock, never inside it.
         */
        private val LOCK = Any()

        /**
         * Moves, restores and erases made here, process-wide; written under
         * [LOCK]. A read of the library and of Recently deleted made
         * without the lock is used only when this did not change while it
         * ran ([readUnchanged]).
         */
        private var changes = 0L

        /**
         * [read], run without [lock] and used only when [changes] (read
         * under [lock]) did not move while it ran, whatever it gave. When
         * it moved, [read] runs once more the same way; when it moved
         * again, [read] runs under [lock], as it did before it could run
         * without it, so the worst case is the old wait. Null when [read]
         * gives null while nothing moved (a meeting that cannot be read),
         * which is not read again; a null that a move overlapped (a file
         * listed, then moved away before it was read) is read again like
         * any other overlapped read. Pure; unit-tested.
         */
        internal fun <T : Any> readUnchanged(lock: Any, changes: () -> Long, read: () -> T?): T? {
            repeat(2) {
                val before = synchronized(lock) { changes() }
                val value = read()
                // Used whatever it gave when nothing moved meanwhile: a null
                // is then a meeting that cannot be read.
                if (synchronized(lock) { changes() == before }) return value
            }
            return synchronized(lock) { read() }
        }
    }
}
