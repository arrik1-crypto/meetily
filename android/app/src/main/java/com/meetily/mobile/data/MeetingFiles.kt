package com.meetily.mobile.data

import org.json.JSONException
import java.io.File

/**
 * Reads the library one meeting file at a time, for every whole-library
 * reader: MeetingStore's listings and the scans that keep only what they
 * need from each meeting (a score, a count, a card).
 *
 * The listings used to read every file and hold every result before
 * anything looked at them, so the memory a listing took grew with the
 * library. Here each meeting is handed over as it is read and is garbage
 * as soon as its reader is done with it. A file that cannot be read costs
 * that file only (LightJson.orNull), as it always has.
 *
 * Split out of MeetingStore so it can be tested on a directory: the store
 * needs a Context for filesDir, this does not.
 */
internal object MeetingFiles {

    /** Word timings: the member every read here leaves out. */
    val WORD_TIMINGS = setOf("words")

    /**
     * A file longer than this, or of which more than this is held once it
     * is read, is read one at a time across the process ([largeReads]): a
     * hundred and twenty-eighth of the heap the app may use. When the app
     * starts, the home list, the home search, the reminder pass, a calendar
     * nudge and the clean-up of files can all read the library, each on a
     * thread of its own. Reading a file takes several times its length in
     * memory for a moment ([textOf]), and when none is left whichever
     * thread asks next gets the error; on the screen's it ends the app.
     */
    val LARGE_READ_BYTES: Long = Runtime.getRuntime().maxMemory() / 128

    /**
     * The most memory that what is read of one file may take
     * (LightJson.parse): a sixth of the heap the app may use, beside the
     * text kept for the home search (a quarter) and the home list (an
     * eighth at most once a restore has added to it,
     * BackupManager.MAX_CARDS_BYTES). A file that would take more counts as
     * one that cannot be read, so it is not listed. An hour of transcript
     * takes about a quarter of a megabyte, and a caption file at the share
     * limit about 11, which fits a phone that gives an app 80 MB; the word
     * timings, which are left out, take none. A restore does not ask for
     * it: a meeting this phone cannot list is still in its next backup, for
     * one that can.
     */
    val MAX_TREE_BYTES: Long = Runtime.getRuntime().maxMemory() / 6

    /**
     * The turn: held while a large file is read ([LARGE_READ_BYTES]) and
     * while a long meeting's search text is made (SearchTexts), so that two
     * of these never overlap. Fair, and not to be taken twice by one
     * thread. Whoever has it takes no lock and waits for nothing, so it may
     * be waited for with a lock held.
     */
    internal val largeReads = java.util.concurrent.Semaphore(1, true)

    /** What [make] gives, made in turn ([largeReads]). Worker threads only, none of which is interrupted to stop it. */
    inline fun <T> inTurn(make: () -> T): T {
        largeReads.acquireUninterruptibly()
        try {
            return make()
        } finally {
            largeReads.release()
        }
    }

    /**
     * The meeting files in [dir], in the order the directory lists them,
     * which is the order MeetingStore's listings have always started from.
     * Empty when it cannot be listed.
     */
    fun list(dir: File): Array<File> = listOrNull(dir) ?: emptyArray()

    /** [list], or null when [dir] cannot be listed (an I/O error, not an empty library). */
    fun listOrNull(dir: File): Array<File>? =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }

    /**
     * [meeting], just read from [file], when it is the meeting that file is
     * named for; otherwise throws, so that the file counts as one that
     * cannot be read. A meeting is only ever stored as `<id>.json`
     * (MeetingStore.save), and whatever is done with one that was read goes
     * by its id: saving it, deleting it, removing its audio. One that states
     * another id would be shown as itself and changed as that other
     * meeting, so no reader of the library gives it out. Where files are
     * only looked at for the names they hold (OrphanFiles, a restore's
     * Library), such a file still counts, and what it names is kept.
     */
    fun own(file: File, meeting: Meeting): Meeting {
        // Not an IOException, which a list takes for no verdict and tries again.
        if (file.name != "${meeting.id}.json") throw JSONException("Not the meeting its file is named for")
        return meeting
    }

    /**
     * The text of [file], letter for letter what File.readText gives,
     * damaged UTF-8 included; for every reader of meeting files. Its buffer
     * has room for the whole file from the start, which has no more letters
     * than bytes. readText's doubles until it has, which took up to eight
     * times the file's length on Android for a moment; this takes up to
     * four.
     */
    fun textOf(file: File): String {
        val text = StringBuilder(file.length().coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
        file.reader().use { reader ->
            val letters = CharArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = reader.read(letters)
                if (read < 0) break
                text.append(letters, 0, read)
            }
        }
        return text.toString()
    }

    /**
     * The meeting in [file] with only [keepTop] read (every member when
     * null) and no word timings. Display-only ([Meeting.loadedPartially]).
     * A file longer than [gateAbove], or one that holds more than
     * [LARGE_READ_BYTES], waits for any other such read to end first
     * ([largeReads]). Throws as LightJson.parse does, and for a file that
     * holds another meeting ([own]); see [forEach] for the catching.
     */
    fun read(file: File, keepTop: Set<String>?, gateAbove: Long = LARGE_READ_BYTES): Meeting =
        own(file, readAny(file, keepTop, gateAbove))

    /** [read] for a file that need not be named for the meeting it holds ([own]). */
    fun readAny(file: File, keepTop: Set<String>?, gateAbove: Long = LARGE_READ_BYTES): Meeting {
        if (file.length() <= gateAbove) {
            try {
                return parse(file, keepTop, LARGE_READ_BYTES)
            } catch (_: LightJson.TooLarge) {
                // Short, but of so many small values that it is read again in turn.
            }
        }
        return inTurn { parse(file, keepTop, MAX_TREE_BYTES) }
    }

    /**
     * The file in [dir] a home-list card was read from (Meeting.Listed);
     * `<id>.json` for a copy that is not a card, which is the same name
     * ([own]). Null for a name that is not a plain file name (SafeFiles).
     * Pure; unit-tested.
     */
    fun fileOf(dir: File, meeting: Meeting): File? {
        val name = meeting.listed?.fileName ?: "${meeting.id}.json"
        return if (SafeFiles.isPlainName(name)) File(dir, name) else null
    }

    /**
     * The meeting a home-list card was read from ([fileOf]), as [read]
     * reads it with every member; null when that file is gone or cannot be
     * read, and, without reading it, when it is longer than [maxBytes].
     */
    fun readListed(dir: File, card: Meeting, maxBytes: Long = Long.MAX_VALUE): Meeting? {
        val file = fileOf(dir, card) ?: return null
        if (!file.isFile || file.length() > maxBytes) return null
        return LightJson.orNull { read(file, null) }
    }

    private fun parse(file: File, keepTop: Set<String>?, maxBytes: Long): Meeting =
        Meeting.fromJson(LightJson.parse(textOf(file), keepTop, WORD_TIMINGS, maxBytes, true))
            .also { it.loadedPartially = true }

    /**
     * Calls [visit] with each meeting of [files] that can be read, as
     * [read] reads it, and the file's index in [files]. One file is in
     * memory at a time: a meeting [visit] does not keep is garbage once
     * it returns. A file that cannot be read is skipped (LightJson.orNull);
     * whatever [visit] throws is not caught.
     */
    inline fun forEach(files: Array<File>, keepTop: Set<String>?, visit: (Meeting, Int) -> Unit) {
        for (index in files.indices) {
            val meeting = LightJson.orNull { read(files[index], keepTop) } ?: continue
            visit(meeting, index)
        }
    }

    /**
     * The listings' order: newest first and, between meetings dated alike,
     * as [list] gave their files. MeetingStore has always sorted with a
     * stable sort on the date alone, which is exactly this; a reader that
     * keeps only some meetings sorts them with it and gets them in the
     * order the full listing would have shown them.
     */
    fun <T> listingOrder(createdAtMs: (T) -> Long, fileIndex: (T) -> Int): Comparator<T> =
        Comparator { a, b ->
            val byDate = createdAtMs(b).compareTo(createdAtMs(a))
            if (byDate != 0) byDate else fileIndex(a).compareTo(fileIndex(b))
        }
}
