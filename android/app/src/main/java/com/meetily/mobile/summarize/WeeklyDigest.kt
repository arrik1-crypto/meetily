package com.meetily.mobile.summarize

import com.meetily.mobile.data.LibraryCards
import com.meetily.mobile.data.LibraryScan
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingFiles
import com.meetily.mobile.data.PlainLine
import com.meetily.mobile.data.TranscriptSegment

/**
 * "Your week in meetings": selects the last 7 days, compiles a fully local
 * digest (meetings, open action items by owner, starred highlights), and
 * packs per-meeting context blocks for the optional LLM version. Pure
 * Kotlin — unit-tested.
 */
object WeeklyDigest {

    const val WINDOW_DAYS = 7

    fun weekMeetings(
        all: List<Meeting>,
        nowMs: Long,
        days: Int = WINDOW_DAYS
    ): List<Meeting> {
        val from = nowMs - days * 86_400_000L
        return all.filter { it.createdAtMs in from..nowMs }
            .sortedBy { it.createdAtMs }
    }

    /**
     * The library's ids and dates for [loadWeek], newest first in the order
     * the full listing gave them (MeetingFiles.listingOrder), from the home
     * list's cards (MeetingStore.forEachCard). Pure apart from [scan];
     * unit-tested.
     */
    internal fun dated(scan: LibraryScan): List<Meeting> {
        val found = ArrayList<Pair<Meeting, Int>>()
        scan(setOf("createdAtMs"), { false }) { meeting, index -> found.add(meeting to index) }
        found.sortWith(MeetingFiles.listingOrder({ it.first.createdAtMs }, { it.second }))
        return found.map { it.first }
    }

    /**
     * [weekMeetings], each read with [load], from [dated] copies that need
     * only ids and dates (the function of that name). Only meetings inside
     * the window reach [load], so the digest no longer parses the whole
     * library, word timings and all, to show one week of it.
     *
     * A meeting gone by the time it is loaded is left out. The window is
     * applied again to what [load] returns, so the result is always what
     * [weekMeetings] over a full listing would give.
     */
    fun loadWeek(
        dated: List<Meeting>,
        nowMs: Long,
        days: Int = WINDOW_DAYS,
        load: (String) -> Meeting?
    ): List<Meeting> =
        weekMeetings(
            weekMeetings(dated, nowMs, days).mapNotNull { load(it.id) },
            nowMs,
            days
        )

    /** How many words [m]'s transcript has, as [buildLocal] counts them. */
    fun wordCount(m: Meeting): Int = m.transcriptText().split(WHITESPACE).count { it.isNotBlank() }

    /** The transcript [contextBlocks] quotes for [m] when it has no summary. */
    fun excerptOf(m: Meeting): String = m.transcriptTextWithSpeakers().take(EXCERPT_CHARS)

    /** Highlights [buildLocal] quotes at most, of all the week's meetings together. */
    const val MAX_HIGHLIGHTS = 12

    /**
     * Meetings, and open action items of all of them together, that
     * [buildLocal] lists at most. The digest is one text, which the screen
     * lays out at once, and a restored meeting can hold any number of items.
     */
    const val MAX_LISTED = 300

    private const val EXCERPT_CHARS = 2_000
    private val WHITESPACE = Regex("\\s+")

    /** One meeting as the digest reads it ([reduce]), with what was worked out from its whole transcript. */
    class Reduced(val meeting: Meeting, val words: Int, val excerpt: String)

    /**
     * What the digest reads of [m], so that a week of long meetings is not
     * held whole: a copy with only its first line and its first
     * [MAX_HIGHLIGHTS] highlighted lines, and its [wordCount] and
     * [excerptOf] worked out from the whole transcript first. [buildLocal]
     * and [contextBlocks] given these say exactly what they say given the
     * whole meetings, except that a title longer than a list can show is
     * shortened (LibraryCards.shortTitle): the digest repeats it for every
     * open item and highlight. The copy is display-only.
     */
    fun reduce(m: Meeting): Reduced {
        val kept = ArrayList<TranscriptSegment>()
        var stars = 0
        for ((index, segment) in m.segments.withIndex()) {
            val star = segment.highlighted && stars < MAX_HIGHLIGHTS
            if (star) stars++
            if (index == 0 || star) kept.add(segment)
        }
        val copy = m.copy(title = LibraryCards.shortTitle(m.title), segments = kept).also { it.loadedPartially = true }
        return Reduced(copy, wordCount(m), excerptOf(m))
    }

    /** (owner or null for unassigned) -> open tasks with their meeting title, each one line. */
    fun openActionItems(meetings: List<Meeting>): Map<String?, List<Pair<String, String>>> =
        meetings.flatMap { meeting ->
            meeting.actionItems
                .filter { !it.done && it.task.isNotBlank() }
                .map { item ->
                    item.owner?.let(PlainLine::clean)?.ifBlank { null } to
                        (PlainLine.clean(item.task) to meeting.title)
                }
        }.groupBy({ it.first }, { it.second })

    /**
     * Offline digest text; [formatDate] renders a createdAtMs timestamp, and
     * [more] the line that says how many meetings or open items there are
     * beyond the [MAX_LISTED] listed.
     */
    fun buildLocal(
        meetings: List<Meeting>,
        unassignedLabel: String,
        formatDate: (Long) -> String,
        more: (Int) -> String,
        words: Int = meetings.sumOf { wordCount(it) }
    ): String = buildString {
        append("MEETINGS (").append(meetings.size).append(", ~")
            .append(words).append(" words)\n")
        for (m in meetings.take(MAX_LISTED)) {
            append("• ").append(m.title)
            append(" — ").append(formatDate(m.createdAtMs)).append('\n')
            val line = m.summary.lineSequence()
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                ?: m.segments.firstOrNull()?.text
            if (!line.isNullOrBlank()) {
                append("   ").append(line.take(160)).append('\n')
            }
        }
        if (meetings.size > MAX_LISTED) append(more(meetings.size - MAX_LISTED)).append('\n')

        val open = openActionItems(meetings)
        if (open.isNotEmpty()) {
            append("\nOPEN ACTION ITEMS\n")
            var left = MAX_LISTED
            for ((owner, items) in open) {
                if (left == 0) break
                append((owner ?: unassignedLabel).take(160)).append(":\n")
                for ((task, meetingTitle) in items.take(left)) {
                    append("  – ").append(task.take(160))
                    append(" (").append(meetingTitle).append(")\n")
                }
                left -= minOf(left, items.size)
            }
            val unlisted = open.values.sumOf { it.size } - MAX_LISTED
            if (unlisted > 0) append(more(unlisted)).append('\n')
        }

        val highlights = meetings.flatMap { m ->
            m.highlightedTexts().map { it to m.title }
        }
        if (highlights.isNotEmpty()) {
            append("\nHIGHLIGHTS\n")
            for ((text, meetingTitle) in highlights.take(MAX_HIGHLIGHTS)) {
                append("★ ").append(text.take(200))
                append(" (").append(meetingTitle).append(")\n")
            }
        }
    }

    /** Per-meeting (label, content) blocks for the LLM digest. */
    fun contextBlocks(
        meetings: List<Meeting>,
        formatDate: (Long) -> String,
        excerpt: (Meeting) -> String = ::excerptOf
    ): List<Pair<String, String>> = meetings.map { m ->
        val label = "${m.title} — ${formatDate(m.createdAtMs)}"
        val content = buildString {
            if (m.attendees.isNotEmpty()) {
                append("Attendees: ").append(m.attendeesText()).append('\n')
            }
            if (m.tags.isNotEmpty()) {
                append("Tags: ").append(m.tags.joinToString(", ")).append('\n')
            }
            if (m.summary.isNotBlank()) {
                append("Summary:\n").append(m.summary.take(4_000)).append('\n')
            } else {
                append("Transcript excerpt:\n")
                append(excerpt(m)).append('\n')
            }
            val open = m.actionItems.filter { !it.done && it.task.isNotBlank() }
            if (open.isNotEmpty()) {
                append("Open action items:\n")
                for (item in open) {
                    append("- ").append(PlainLine.clean(item.task))
                    item.owner?.let { append(" (").append(PlainLine.clean(it)).append(')') }
                    append('\n')
                }
            }
            val stars = m.highlightedTexts()
            if (stars.isNotEmpty()) {
                append("Highlighted moments:\n")
                for (star in stars.take(6)) append("- ").append(star.take(200)).append('\n')
            }
        }
        label to content
    }
}
