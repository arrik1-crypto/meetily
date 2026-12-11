package com.meetily.mobile.data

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
     * The meeting files in [dir], in the order the directory lists them,
     * which is the order MeetingStore's listings have always started from.
     * Empty when it cannot be listed.
     */
    fun list(dir: File): Array<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") } ?: emptyArray()

    /**
     * The meeting in [file] with only [keepTop] read (every member when
     * null) and no word timings. Display-only ([Meeting.loadedPartially]).
     * Throws as LightJson.parse does; see [forEach] for the catching.
     */
    fun read(file: File, keepTop: Set<String>?): Meeting =
        Meeting.fromJson(LightJson.parse(file.readText(), keepTop, WORD_TIMINGS))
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
