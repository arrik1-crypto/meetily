package com.meetily.mobile.search

import android.content.ComponentCallbacks2
import com.meetily.mobile.data.LightJson
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingFiles
import java.lang.ref.SoftReference

/**
 * What the home search reads: each meeting's text (HomeSearch.index) and
 * the light copy its moments are taken from, kept for as many meetings as
 * fit in [budgetBytes] and read from the meeting's file for the rest, one
 * at a time.
 *
 * The home screen used to build and keep this for every meeting at every
 * library load, on top of every transcript, which is what a large library
 * ran out of memory on. Now the list holds cards (Meeting.listed), and the
 * text is kept here, once for the whole process ([shared]), so a new home
 * screen (a rotation, a theme or language change) starts from what the
 * last one kept. It is filled from the files the list reads anyway
 * ([offer]), by a background read of the rest after the list is shown,
 * newest first ([prefill]), and by the searches themselves. A library that
 * fits searches as fast as before; one that does not is searched partly
 * from its files, with the same matches and moments.
 *
 * Each meeting is kept under its card's file and the read of that file the
 * card came from (Meeting.Listed.readNumber), so kept text is never older
 * than the card: a card read again drops it ([retain]). A file is read for
 * this at most once per read of it by the list ([prefill] skips what was
 * read already, kept or not) and once more after each time Android asks
 * for the memory back ([clear]) or takes it before it runs out, apart from
 * searches, which read what is not kept every time.
 *
 * Searches and prefills run on one thread (MainActivity's search worker);
 * [offer] and [clear] may come from any thread. Pure apart from the loads
 * it is given; unit-tested.
 */
class SearchTexts(private val budgetBytes: Long) {

    private class Kept(val readNumber: Long, val meeting: Meeting, val indexed: HomeSearch.Indexed, val cost: Long)

    private class Held {
        /** By card file name. */
        val kept = HashMap<String, Kept>()

        /** Card file name -> the read of it last offered here, kept or not. */
        val seen = HashMap<String, Long>()

        /** What [kept] costs ([costOf]). */
        var used = 0L
    }

    private val lock = Any()

    /**
     * All that is kept, softly held: before the app would run out of
     * memory, Android drops it, whole, as [clear] does. Guarded by [lock],
     * and never held on to while a file is read.
     */
    private var softly = SoftReference(Held())

    /** What is kept now. Caller holds [lock]. */
    private fun held(): Held = softly.get() ?: Held().also { softly = SoftReference(it) }

    /** What came back: the matching cards in list order, and their moments by id. */
    class Result(val matched: List<Meeting>, val moments: Map<String, HomeSearch.Moment>)

    /**
     * The cards of [candidates] (in list order) whose meeting matches
     * [query] (HomeSearch.normalizeQuery), each with its moment. A meeting
     * not kept is read with [load] (MeetingStore.loadListed) and kept when
     * it fits; one that can no longer be read does not match. Null as soon
     * as [cancelled] says so: a newer search has started.
     */
    fun search(
        candidates: List<Meeting>,
        query: String,
        load: (Meeting) -> Meeting?,
        cancelled: () -> Boolean
    ): Result? {
        val matched = ArrayList<Meeting>()
        val moments = HashMap<String, HomeSearch.Moment>()
        for (card in candidates) {
            if (cancelled()) return null
            val key = keyOf(card)
            val readNumber = readNumberOf(card)
            var entry = synchronized(lock) { held().kept[key]?.takeIf { it.readNumber == readNumber } }
            if (entry == null) {
                val meeting = load(card)
                if (meeting == null) {
                    synchronized(lock) { held().seen[key] = readNumber }
                    continue
                }
                entry = kept(readNumber, meeting)
                keep(key, entry)
            }
            if (HomeSearch.matches(entry.indexed.blob, query)) {
                matched.add(card)
                HomeSearch.moment(entry.meeting, entry.indexed, query)?.let { moments[card.id] = it }
            }
        }
        return Result(matched, moments)
    }

    /**
     * Keeps [read], just read from [card]'s file for the list, when it fits
     * the budget; whether it was kept. Noted as read either way, so
     * [prefill] does not read the file again. Any thread.
     */
    fun offer(card: Meeting, read: Meeting): Boolean {
        val key = keyOf(card)
        val readNumber = readNumberOf(card)
        val room = synchronized(lock) {
            val held = held()
            held.seen[key] = readNumber
            held.used < budgetBytes
        }
        if (!room) return false
        return keep(key, kept(readNumber, read))
    }

    /**
     * Reads and keeps the text of [cards] (the list, newest first) that is
     * not kept, until the budget is full or [cancelled] says stop (a search
     * has started, the screen has gone); how many cards it asked [load]
     * for. A card whose file was read already at that read of it, kept or
     * not, is not read again, nor is one [load] gave nothing for (gone,
     * unreadable, or a file the caller leaves to the searches for its
     * size). Search worker only.
     */
    fun prefill(cards: List<Meeting>, load: (Meeting) -> Meeting?, cancelled: () -> Boolean): Int {
        var reads = 0
        for (card in cards) {
            if (cancelled()) break
            val key = keyOf(card)
            val readNumber = readNumberOf(card)
            val full = synchronized(lock) {
                val held = held()
                if (held.seen[key] == readNumber) null else held.used >= budgetBytes
            } ?: continue
            if (full) break
            reads++
            val meeting = load(card)
            if (meeting == null) {
                synchronized(lock) { held().seen[key] = readNumber }
                continue
            }
            if (!keep(key, kept(readNumber, meeting))) break
        }
        return reads
    }

    /** Forgets every meeting whose card is not among [cards] as listed now, or was read again since. */
    fun retain(cards: List<Meeting>) {
        val now = HashMap<String, Long>(cards.size * 2)
        for (card in cards) now[keyOf(card)] = readNumberOf(card)
        synchronized(lock) {
            val held = held()
            val gone = held.kept.entries.filter { now[it.key] != it.value.readNumber }
            for (entry in gone) {
                held.used -= entry.value.cost
                held.kept.remove(entry.key)
            }
            held.seen.entries.removeAll { now[it.key] != it.value }
        }
    }

    /**
     * Drops every text kept (Android asked for memory back), and forgets
     * what was read, so the next [prefill] (after the home screen's next
     * list, in the background) reads it again within the budget. Until
     * then searches read what is not kept, and keep it. From Android 14 on
     * this comes about a minute after the app leaves the screen, or at
     * once when another app is opened, not only when memory is short.
     * Any thread.
     */
    fun clear() {
        synchronized(lock) { softly.clear() }
    }

    /** Keeps [entry] for [key] in place of what was kept for it, when it fits; whether it was kept. */
    private fun keep(key: String, entry: Kept): Boolean = synchronized(lock) {
        val held = held()
        held.seen[key] = entry.readNumber
        held.kept.remove(key)?.let { held.used -= it.cost }
        if (held.used + entry.cost > budgetBytes) return false
        held.kept[key] = entry
        held.used += entry.cost
        true
    }

    /**
     * [meeting] as it is kept. Making its text takes several times that
     * text for a moment, so a long one is made in turn with the large reads.
     */
    private fun kept(readNumber: Long, meeting: Meeting): Kept {
        val long = HomeSearch.lengthOf(meeting) > MeetingFiles.LARGE_READ_BYTES
        val indexed = if (long) MeetingFiles.inTurn { HomeSearch.index(meeting) } else HomeSearch.index(meeting)
        return Kept(readNumber, meeting, indexed, costOf(meeting, indexed))
    }

    companion object {
        /** The one the home screen uses, for the whole process: a quarter of the heap the app may use. */
        val shared: SearchTexts by lazy { SearchTexts(Runtime.getRuntime().maxMemory() / 4) }

        /**
         * The longest file the home screen's [prefill] reads: a
         * thirty-second of the heap the app may use. A longer one is left
         * to the searches: read at background priority it would hold the
         * turn (MeetingFiles.largeReads) for long while others wait for it.
         */
        val PREFILL_FILE_BYTES: Long = Runtime.getRuntime().maxMemory() / 32

        /**
         * Whether Android asking for memory back at [level] (onTrimMemory)
         * drops the kept text: once the app is in the background, and when
         * memory is critically short while it runs (a level Android reports
         * only before version 14). Never merely because the app's screens
         * were hidden. Pure; unit-tested.
         */
        @Suppress("DEPRECATION") // The level that older releases still report.
        fun dropsOnTrim(level: Int): Boolean =
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL

        /**
         * What keeping [meeting] and its [indexed] text costs, in bytes, as
         * Android's runtime lays it out: the characters of every text and
         * the objects of every line and entry. All that the light copy
         * holds counts, searched or not: a meeting can have any number of
         * any of it (a restored backup brings what its file says), and what
         * did not count was kept on top of the budget.
         */
        fun costOf(meeting: Meeting, indexed: HomeSearch.Indexed): Long {
            var cost = MEETING_BYTES + LightJson.bytesOf(indexed.blob)
            fun hold(objects: Long, vararg texts: String?) {
                cost += objects
                for (text in texts) if (text != null) cost += LightJson.bytesOf(text)
            }
            hold(
                0L, meeting.id, meeting.title, meeting.notes, meeting.notesOriginal, meeting.summary,
                meeting.audioFile, meeting.clearVoiceFile, meeting.transcriptModel, meeting.summaryTemplate,
                meeting.summaryModel, meeting.summaryLanguage, meeting.language, meeting.actionItemsTemplate,
                meeting.actionItemsModel, meeting.followsEvent?.title
            )
            for (line in meeting.segments) hold(LINE_BYTES, line.text, line.speaker)
            for (saved in meeting.summaries) hold(LINE_BYTES, saved.text, saved.template, saved.model, saved.language)
            for (item in meeting.actionItems) hold(ENTRY_BYTES, item.task, item.owner)
            for (asked in meeting.qa) hold(ENTRY_BYTES, asked.question, asked.answer)
            for (name in meeting.attendees) hold(ENTRY_BYTES, name)
            for (tag in meeting.tags) hold(ENTRY_BYTES, tag)
            for (name in meeting.photos) hold(ENTRY_BYTES, name)
            for ((name, text) in meeting.photoTexts) hold(ENTRY_BYTES, name, text)
            for (attachment in meeting.attachmentsList) hold(ENTRY_BYTES, attachment.file, attachment.name)
            for (chapter in meeting.chapters) hold(ENTRY_BYTES, chapter.title)
            return cost + ENTRY_BYTES * meeting.highlightMarksMs.size
        }

        /** The most the objects of one meeting take without its texts, lines and entries, their place here included. */
        private const val MEETING_BYTES = 1_000L

        /** The same of one transcript line, or of one summary kept from another template. */
        private const val LINE_BYTES = 150L

        /** The same of one entry of any other list. */
        private const val ENTRY_BYTES = 100L

        /** The file a card was read from; a copy that is not a card, by its id. */
        private fun keyOf(card: Meeting): String = card.listed?.fileName ?: "${card.id}.json"

        private fun readNumberOf(card: Meeting): Long = card.listed?.readNumber ?: -1L
    }
}
