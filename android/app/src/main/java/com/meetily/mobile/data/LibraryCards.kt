package com.meetily.mobile.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32

/**
 * The home list's cards: what the list shows of each meeting (title, date,
 * star, tags, audio, where an unfinished transcript stops, how many lines
 * and speakers it has, whether it has notes and a summary), kept so that a
 * refresh reads again only the meeting files that changed since.
 *
 * The home list used to parse every meeting at every refresh and hold
 * every transcript: hundreds of megabytes for a large library, more than a
 * phone gives an app, and the list then came up with meetings missing or
 * not at all. A card holds no transcript, and a file is read as the light
 * listing that came before read it (MeetingFiles.read, every member but
 * word timings), one at a time, so the list shows exactly the meetings, in
 * exactly the order (MeetingFiles.listingOrder), that listing gave, less
 * any file longer than the list's limit (MeetingStore.maxListedBytes) or
 * whose content takes more memory than one may (MeetingFiles.MAX_TREE_BYTES).
 *
 * A CACHE, never the truth. A card is used only while its file still has
 * the length, time and write count it was read with ([valid]); otherwise
 * the file is read again. It is kept only when it was read while nothing
 * was writing its file and no write began meanwhile: every write this
 * process makes goes through AtomicJson, which counts the writes begun and
 * the writes over ([writesStarted], [writesFinished]). A backup restore
 * replaces files without AtomicJson, so a restore begun since drops every
 * card ([restoresStarted]), nothing read while one runs is kept, no cache
 * file is written while one runs or after one began ([save]), and the
 * restore itself deletes the cache file first (BackupManager, [forgetAll]).
 * A read that fails for want of memory or for an I/O error is no verdict
 * on the file and is not kept; a file that cannot be parsed is kept as
 * having no card, so it is not parsed again at every refresh.
 *
 * The cards can also be kept in a cache file ([CacheFile]), so the first
 * list after the app starts reads only what changed while it was not
 * running. The file names the installed build it was written by, and one
 * from another build is not used: a later version may show a different
 * card for the same bytes. A card from there has no write count, so it is
 * trusted only when its file has the length and time it was read with AND
 * it was read [RACY_MS] or more after that time: File.lastModified counts
 * whole seconds on Android 8 to 13 (libcore UnixFileSystem_md.c), and a
 * file written again within the second it was read in would otherwise look
 * unchanged. Android may clear that directory at any time; a cache file
 * that is missing, damaged (checksum), from another format or build, or
 * too large is ignored and deleted, and the list is read from the files.
 */
internal class LibraryCards(
    private val restoring: () -> Boolean = BackupManager::isRestoring,
    private val restoresStarted: () -> Long = BackupManager::restoresStarted,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val writesStarted: (File) -> Long = AtomicJson::writesStarted,
    private val writesFinished: (File) -> Long = AtomicJson::writesFinished
) {

    /** What a file looked like when its card was read; [generation] is [writesStarted]. */
    data class Stamp(val generation: Long, val length: Long, val modifiedMs: Long)

    /**
     * What the home list shows of one meeting. Immutable: each listing hands
     * out new Meetings.
     *
     * Its title and tags are for display only and kept to what a list can
     * show, read from a meeting file or from the cache file: a title of at
     * most [MAX_TITLE_CHARS] characters and [MAX_TAGS] tags of at most
     * [MAX_TAG_CHARS], the first ones that have [MAX_TAGS_CHARS] between
     * them. A meeting restored from a backup can hold any number of tags of
     * any length, and the home screen holds those of every meeting at once
     * and makes a line and filter chips of them. The
     * meeting's own file keeps them as they are, and is read for whatever
     * changes them (MeetingStore.mutateIf) or needs them whole ([forEach],
     * [mayBeShortened]).
     */
    class Card(
        val id: String,
        title: String,
        val createdAtMs: Long,
        val starred: Boolean,
        tags: List<String>,
        val audioFile: String?,
        val transcriptResumeMs: Long?,
        val lines: Int,
        val speakers: Int,
        val hasNotes: Boolean,
        val hasSummary: Boolean
    ) {
        val title: String = shortTitle(title)
        val tags: List<String> = run {
            var left = MAX_TAGS_CHARS
            tags.take(MAX_TAGS).map { cut(it, MAX_TAG_CHARS) }.takeWhile { left -= it.length; left >= 0 }
        }

        /** Whether the file may say more than [title] and [tags] do; also true of some that just fit. */
        val mayBeShortened: Boolean
            get() = title.length >= MAX_TITLE_CHARS - 1 || tags.size >= MAX_TAGS ||
                tags.any { it.length >= MAX_TAG_CHARS - 1 } ||
                tags.sumOf { it.length } > MAX_TAGS_CHARS - MAX_TAG_CHARS

        /**
         * About what the home list holds for this card, in bytes, as
         * Android's runtime lays it out: the card, the copy a list has of it
         * ([toMeeting]) and their texts. A restore adds them up
         * (BackupManager.MAX_CARDS_BYTES).
         */
        val cost: Long
            get() = 850L + 3 * LightJson.bytesOf(id) + LightJson.bytesOf(title) +
                LightJson.bytesOf(audioFile.orEmpty()) + tags.sumOf { 40L + LightJson.bytesOf(it) }

        /** A display-only copy with this card's fields, read from [fileName]; see Meeting.listed. */
        fun toMeeting(readNumber: Long, fileName: String): Meeting =
            Meeting(id = id, title = title, createdAtMs = createdAtMs).also {
                it.starred = starred
                it.tags = tags.toMutableList()
                it.audioFile = audioFile
                it.transcriptResumeMs = transcriptResumeMs
                it.loadedPartially = true
                it.listed = Meeting.Listed(lines, speakers, hasNotes, hasSummary, readNumber, fileName)
            }

        companion object {
            /** The card of [m], a copy read with every member but word timings. */
            fun of(m: Meeting): Card = Card(
                m.id, m.title, m.createdAtMs, m.starred, m.tags, m.audioFile, m.transcriptResumeMs,
                m.segments.size, m.speakerCount(), m.notes.isNotBlank(), m.summary.isNotBlank()
            )
        }
    }

    /**
     * One file as last read: its card, or null when the file cannot be
     * parsed or is longer than the list's limit. [readNumber] is new for
     * every read of a file (Meeting.Listed).
     */
    class Entry(val stamp: Stamp, val readAtMs: Long, val card: Card?, val readNumber: Long = reads.incrementAndGet())

    /** Where the cards are kept between runs, and the installed build ([build]) they belong to. */
    class CacheFile(val file: File, val build: Long) {
        /** Where a save writes before it renames. */
        val tmp: File get() = tmpOf(file)
    }

    private val lock = Any()

    /** By file name. Guarded by [lock]. */
    private val entries = HashMap<String, Entry>()

    /** [restoresStarted] when [entries] were last known good; guarded by [lock]. */
    private var restoresSeen: Long? = null

    /** Whether the cache file has been read; guarded by [lock]. */
    private var diskRead = false

    /** Whether the cards a save would write have changed since the cache file was read or written; guarded by [lock]. */
    private var dirty = false

    /** One cache file write at a time: two lists ending together share its temp file. */
    private val saveLock = Any()

    /** How many files the last [list] read, for the home screen's log line. */
    @Volatile
    var lastRead = 0
        private set

    /** How many files the last [list] left out for their size, for the same line. */
    @Volatile
    var lastTooLarge = 0
        private set

    /**
     * Every meeting in [dir] as a home-list copy (Meeting.listed), newest
     * first: the meetings and the order the light listing gave, less any
     * file longer than [maxFileBytes], which is not read. [cache] keeps the
     * cards between runs (null: not kept). [onRead] is given the card and
     * the light copy of each meeting this call reads from its file, so the
     * home search can keep its text without reading it again; what it
     * throws is ignored. Worker threads only.
     */
    fun list(
        dir: File,
        cache: CacheFile?,
        maxFileBytes: Long,
        onRead: (card: Meeting, read: Meeting) -> Unit = { _, _ -> }
    ): List<Meeting> {
        val listing = listing(dir, cache, maxFileBytes, onRead)
        lastRead = listing.read
        lastTooLarge = listing.tooLarge
        val listed = ArrayList<Pair<Meeting, Int>>(listing.files.size)
        for (index in listing.files.indices) listing.card(index)?.let { listed.add(it to index) }
        listed.sortWith(MeetingFiles.listingOrder({ it.first.createdAtMs }, { it.second }))
        return listed.map { it.first }
    }

    /**
     * Calls [visit] once with every meeting in [dir] that can be read, and
     * its file's place in the listing (MeetingFiles.listingOrder), in no
     * particular order: as its card, the copy [list] gives, or read from
     * its file now with only [fields] (MeetingFiles.read), when [needsFile]
     * says its card is not enough, when the card may show the title or the
     * tags shortened ([Card.mayBeShortened]), or when the file has no card:
     * longer than [maxFileBytes], or not readable whole. So a reader that
     * asks for [fields] meets the meetings a pass over every file would
     * give it, at the price of the few files it needs. Worker threads only.
     */
    fun forEach(
        dir: File,
        cache: CacheFile?,
        maxFileBytes: Long,
        fields: Set<String>,
        needsFile: (Meeting) -> Boolean,
        visit: (Meeting, Int) -> Unit
    ) {
        val listing = listing(dir, cache, maxFileBytes) { _, _ -> }
        for (index in listing.files.indices) {
            val card = listing.card(index)
            val whole = listing.entries[index]?.card?.mayBeShortened == false
            val meeting = if (card != null && whole && !needsFile(card)) {
                card
            } else {
                // One unreadable file costs that file only (MeetingFiles.forEach).
                LightJson.orNull { MeetingFiles.read(listing.files[index], fields) } ?: continue
            }
            visit(meeting, index)
        }
    }

    /** One look at a directory: its [files] and what is known of each, by the same index; null: not read this time. */
    private class Listing(val files: Array<File>, val entries: Array<Entry?>, val read: Int, val tooLarge: Int) {

        /** The home-list copy of the meeting at [index]; null when its file has no card. */
        fun card(index: Int): Meeting? {
            val entry = entries[index] ?: return null
            return entry.card?.toMeeting(entry.readNumber, files[index].name)
        }
    }

    /** What [list] and [forEach] are made of: every file in [dir] with its card, reading those that changed. */
    private fun listing(
        dir: File,
        cache: CacheFile?,
        maxFileBytes: Long,
        onRead: (card: Meeting, read: Meeting) -> Unit
    ): Listing {
        val restoringNow = restoring()
        val restores = restoresStarted()
        synchronized(lock) {
            val seen = restoresSeen
            if (seen != null && seen != restores) {
                // A restore may have put back a file of the same length and
                // time as the one read before it: nothing read then counts.
                entries.clear()
                diskRead = true
            }
            restoresSeen = restores
            if (!diskRead && !restoringNow && cache != null) {
                diskRead = true
                for ((name, entry) in readDisk(cache)) entries.putIfAbsent(name, entry)
            }
        }
        val files = MeetingFiles.listOrNull(dir)
        val entriesNow = arrayOfNulls<Entry>(files?.size ?: 0)
        var read = 0
        var tooLarge = 0
        for ((index, file) in (files ?: emptyArray()).withIndex()) {
            val entry = entryFor(file, keep = !restoringNow, maxFileBytes, { read++ }, onRead)
            entriesNow[index] = entry
            if (entry != null && entry.card == null && entry.stamp.length > maxFileBytes) tooLarge++
        }
        // A directory that could not be listed is not an empty library:
        // what is kept stays as it is, here and in the cache file.
        if (files != null) {
            val names = files.mapTo(HashSet(files.size * 2)) { it.name }
            synchronized(lock) {
                if (entries.entries.removeAll { (name, entry) -> name !in names && onDisk(entry) }) dirty = true
                entries.keys.retainAll(names)
            }
            if (cache != null) save(cache, restores)
        }
        return Listing(files ?: emptyArray(), entriesNow, read, tooLarge)
    }

    /**
     * [file]'s entry: the one kept when it still matches the file, else the
     * file read again. Null when it could not be read for want of memory or
     * for an I/O error (gone meanwhile, too many open files, a read error),
     * which is no verdict on the file: it is left out of this list only,
     * and the next list tries again.
     */
    private fun entryFor(
        file: File,
        keep: Boolean,
        maxFileBytes: Long,
        onFileRead: () -> Unit,
        onRead: (Meeting, Meeting) -> Unit
    ): Entry? {
        // Writes over first, then begun: a write between the two shows as
        // one under way. Counted before anything is read: a write that
        // starts later changes the count.
        val finished = writesFinished(file)
        val generation = writesStarted(file)
        val busy = generation != finished
        val stamp = Stamp(generation, file.length(), file.lastModified())
        synchronized(lock) {
            val kept = entries[file.name]
            if (kept != null && valid(kept, stamp)) {
                if (kept.stamp.generation != generation && !busy) {
                    // Trusted from the cache file: from now on its write
                    // count decides. Saved the same, so not dirty.
                    entries[file.name] = Entry(stamp, kept.readAtMs, kept.card, kept.readNumber)
                }
                return kept
            }
            if (kept != null) {
                entries.remove(file.name)
                if (onDisk(kept)) dirty = true
            }
        }
        val readAt = nowMs()
        var meeting: Meeting? = null
        val card = if (stamp.length > maxFileBytes) {
            null
        } else {
            onFileRead()
            try {
                Card.of(MeetingFiles.read(file, null).also { meeting = it })
            } catch (_: OutOfMemoryError) {
                return null
            } catch (_: IOException) {
                // Not a verdict on the file (gone meanwhile, too many open
                // files, a read error): left out of this list only, as the
                // light listing did, and never kept, here or on disk.
                return null
            } catch (_: StackOverflowError) {
                null
            } catch (_: Exception) {
                null
            }
        }
        val entry = Entry(stamp, readAt, card)
        if (keep && !busy && writesStarted(file) == generation) {
            synchronized(lock) {
                entries[file.name] = entry
                if (onDisk(entry)) dirty = true
            }
        }
        val light = meeting
        if (card != null && light != null) {
            try {
                onRead(card.toMeeting(entry.readNumber, file.name), light)
            } catch (_: Throwable) {
                // The search's copy only; the card stands.
            }
        }
        return entry
    }

    /**
     * Drops the cards of meetings no longer in [dir], here and in [cache]:
     * Recently deleted calls it after erasing, so that no title of an
     * erased meeting stays behind in the cache. Worker threads only.
     */
    fun forgetMissing(dir: File, cache: CacheFile) = forgetWhere(cache) { !File(dir, it).isFile }

    /**
     * Drops the card of the meeting file named [name], which MeetingStore
     * has just deleted (a discarded recording, a failed import's meeting),
     * here and in [cache] (null: here only), so that its title does not
     * stay behind in the cache until the next list.
     */
    fun forget(name: String, cache: CacheFile?) {
        if (cache == null) {
            synchronized(lock) { entries.remove(name)?.let { if (onDisk(it)) dirty = true } }
            return
        }
        forgetWhere(cache) { it == name }
    }

    /**
     * Drops the cards of the files [gone] names, here and in [cache], with
     * the cache file's temp file. The cache file is written only as a list
     * would write it: against the restores the cards were last checked
     * against ([restoresSeen]), so cards a list read while a restore ran
     * are never written once it is over.
     */
    private fun forgetWhere(cache: CacheFile, gone: (String) -> Boolean) {
        val restores = synchronized(lock) {
            if (!diskRead) {
                diskRead = true
                for ((name, entry) in readDisk(cache)) entries.putIfAbsent(name, entry)
            }
            if (entries.entries.removeAll { (name, entry) -> gone(name) && onDisk(entry) }) dirty = true
            entries.keys.removeAll { gone(it) }
            restoresSeen
        }
        // A save a process death cut off may have left titles in the temp file.
        synchronized(saveLock) { cache.tmp.delete() }
        save(cache, restores ?: restoresStarted())
    }

    /**
     * Forgets every card, here and in [cacheFile] (and its temp file;
     * null: here only): a restore is about to replace files (BackupManager).
     */
    fun forgetAll(cacheFile: File?) {
        synchronized(saveLock) {
            synchronized(lock) {
                entries.clear()
                dirty = false
                diskRead = true
            }
            if (cacheFile != null) {
                cacheFile.delete()
                tmpOf(cacheFile).delete()
            }
        }
    }

    /**
     * Writes the cards that may be trusted next time, when they changed and
     * no restore ran meanwhile. When they cannot be written (a full phone)
     * the cache file goes as well as the temporary one: it holds the cards
     * from before the change, which can be the title and tags of a meeting
     * just erased. The next list tries again.
     */
    private fun save(cache: CacheFile, restores: Long) {
        synchronized(saveLock) {
            val tmp = cache.tmp
            try {
                val bytes = synchronized(lock) {
                    if (!dirty || restores != restoresStarted() || restoring()) return
                    encode(entries.filterValues { onDisk(it) }, cache.build).also { dirty = false }
                }
                cache.file.parentFile?.mkdirs()
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(cache.file)) {
                    cache.file.delete()
                    if (!tmp.renameTo(cache.file)) throw IOException("The cards could not be saved")
                }
            } catch (_: Throwable) {
                tmp.delete()
                cache.file.delete()
                synchronized(lock) { dirty = true }
            }
        }
    }

    /** The cards kept in [cache]; none (and the file deleted) when it cannot be read whole or is another build's. */
    private fun readDisk(cache: CacheFile): Map<String, Entry> {
        val file = cache.file
        if (!file.isFile) return emptyMap()
        val decoded = try {
            if (file.length() > MAX_CACHE_BYTES) null else decode(file.readBytes(), cache.build)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
        if (decoded == null) file.delete()
        return decoded.orEmpty()
    }

    companion object {
        /** In the app's cache directory. */
        const val FILE_NAME = "library-cards"

        /** See the class comment: how long after its file's time a card must have been read to be kept on disk. */
        const val RACY_MS = 2_000L

        /** The write count of a card read in an earlier process: unknown. */
        const val FROM_DISK = -1L

        /**
         * What a [Card] keeps of a title and of the tags: more than a title
         * or the tags of a meeting usually have (Rename takes 120
         * characters, a tag added from the list 40; a title typed while
         * recording and tags typed on the meeting's page have no limit),
         * and little enough for a card of every meeting.
         */
        const val MAX_TITLE_CHARS = 300
        const val MAX_TAGS = 100
        const val MAX_TAG_CHARS = 100

        /**
         * How many characters the tags kept have in all: a hundred short
         * ones, and several times what a row shows (FilterChips.tagLine).
         */
        const val MAX_TAGS_CHARS = 1_000

        private const val MAGIC = 0x52434331 // "RCC1"
        private const val VERSION = 1

        /** The largest cache file read back; a larger one is damaged. */
        private const val MAX_CACHE_BYTES = 32L * 1024 * 1024

        /** Numbers the reads of files (Entry.readNumber), process-wide. */
        private val reads = AtomicLong()

        /** The one the app uses: process-wide, like AtomicJson's lock. */
        val shared = LibraryCards()

        /** Where a save of [cacheFile] writes before it renames. */
        fun tmpOf(cacheFile: File): File = File(cacheFile.path + ".tmp")

        /** [title] as a list can show it: at most [MAX_TITLE_CHARS] characters, the last of them "…" when it was longer. */
        fun shortTitle(title: String): String =
            if (title.length <= MAX_TITLE_CHARS) title else cut(title, MAX_TITLE_CHARS - 1) + "…"

        /** The first [max] characters of [text], one fewer where that would split a character in two. */
        private fun cut(text: String, max: Int): String {
            if (text.length <= max) return text
            return text.substring(0, if (Character.isHighSurrogate(text[max - 1])) max - 1 else max)
        }

        /** Whether [entry] still describes its file, which has [now]. Pure; unit-tested. */
        fun valid(entry: Entry, now: Stamp): Boolean {
            if (entry.stamp.length != now.length || entry.stamp.modifiedMs != now.modifiedMs) return false
            if (entry.stamp.generation == now.generation) return true
            return entry.stamp.generation == FROM_DISK && trustedOnDisk(entry)
        }

        /** Read [RACY_MS] or more after its file's time. Pure; unit-tested. */
        fun trustedOnDisk(entry: Entry): Boolean = entry.readAtMs - entry.stamp.modifiedMs >= RACY_MS

        /** Whether a save writes [entry]: one from the cache file, or one read well after its file's time. */
        private fun onDisk(entry: Entry): Boolean = entry.stamp.generation == FROM_DISK || trustedOnDisk(entry)

        /** [entries] as the cache file holds them for [build], checksum last. Pure; unit-tested. */
        fun encode(entries: Map<String, Entry>, build: Long): ByteArray {
            val buffer = ByteArrayOutputStream()
            val out = DataOutputStream(buffer)
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            out.writeLong(build)
            out.writeInt(entries.size)
            for ((name, entry) in entries) {
                writeString(out, name)
                out.writeLong(entry.stamp.length)
                out.writeLong(entry.stamp.modifiedMs)
                out.writeLong(entry.readAtMs)
                val card = entry.card
                out.writeBoolean(card != null)
                if (card == null) continue
                writeString(out, card.id)
                writeString(out, card.title)
                out.writeLong(card.createdAtMs)
                out.writeBoolean(card.starred)
                out.writeInt(card.tags.size)
                for (tag in card.tags) writeString(out, tag)
                writeString(out, card.audioFile)
                out.writeBoolean(card.transcriptResumeMs != null)
                out.writeLong(card.transcriptResumeMs ?: 0L)
                out.writeInt(card.lines)
                out.writeInt(card.speakers)
                out.writeBoolean(card.hasNotes)
                out.writeBoolean(card.hasSummary)
            }
            out.flush()
            val crc = CRC32().apply { update(buffer.toByteArray()) }.value
            out.writeLong(crc)
            out.flush()
            return buffer.toByteArray()
        }

        /**
         * What [encode] wrote for [build], every card marked [FROM_DISK];
         * null when it is not whole (checksum, magic, version or a length
         * out of range) or was written for another build. Pure; unit-tested.
         */
        fun decode(bytes: ByteArray, build: Long): Map<String, Entry>? {
            if (bytes.size < 28) return null
            val body = bytes.size - 8
            val crc = CRC32().apply { update(bytes, 0, body) }.value
            if (DataInputStream(ByteArrayInputStream(bytes, body, 8)).readLong() != crc) return null
            val input = DataInputStream(ByteArrayInputStream(bytes, 0, body))
            return try {
                if (input.readInt() != MAGIC || input.readInt() != VERSION) return null
                if (input.readLong() != build) return null
                val count = input.readInt()
                if (count < 0 || count > body) return null
                val out = HashMap<String, Entry>()
                repeat(count) {
                    val name = readString(input, body) ?: return null
                    val length = input.readLong()
                    val modified = input.readLong()
                    val readAt = input.readLong()
                    val card = if (!input.readBoolean()) {
                        null
                    } else {
                        val id = readString(input, body) ?: return null
                        val title = readString(input, body) ?: return null
                        val createdAt = input.readLong()
                        val starred = input.readBoolean()
                        val tagCount = input.readInt()
                        if (tagCount < 0 || tagCount > body) return null
                        val tags = ArrayList<String>()
                        repeat(tagCount) { tags.add(readString(input, body) ?: return null) }
                        val audio = readString(input, body)
                        val hasResume = input.readBoolean()
                        val resume = input.readLong()
                        Card(
                            id, title, createdAt, starred, tags, audio, if (hasResume) resume else null,
                            lines = input.readInt(), speakers = input.readInt(),
                            hasNotes = input.readBoolean(), hasSummary = input.readBoolean()
                        )
                    }
                    out[name] = Entry(Stamp(FROM_DISK, length, modified), readAt, card)
                }
                out
            } catch (_: IOException) {
                null
            }
        }

        private fun writeString(out: DataOutputStream, value: String?) {
            if (value == null) {
                out.writeInt(-1)
                return
            }
            val bytes = value.toByteArray(Charsets.UTF_8)
            out.writeInt(bytes.size)
            out.write(bytes)
        }

        /** Null for a null written by [writeString]; throws for a length out of range. */
        private fun readString(input: DataInputStream, limit: Int): String? {
            val size = input.readInt()
            if (size == -1) return null
            if (size < 0 || size > limit) throw IOException("damaged")
            val bytes = ByteArray(size)
            input.readFully(bytes)
            return String(bytes, Charsets.UTF_8)
        }
    }
}
