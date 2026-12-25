package com.meetily.mobile.search

import com.meetily.mobile.data.Meeting
import java.util.PriorityQueue

/**
 * Which tags and series the home screen offers as filter chips, and how a
 * row there names its meeting's tags. Each chip is a view, made on the main
 * thread every time the library is read, and a backup can bring any number
 * of tags and series, so only so many are offered: the tags on most
 * meetings and the newest series. What has no chip is found by the search.
 * Pure Kotlin — unit-tested.
 */
internal object FilterChips {

    /** The most chips of each kind, not counting a selected one that would not be among them. */
    const val MAX_TAG_CHIPS = 50
    const val MAX_SERIES_CHIPS = 50

    /** How long a row's tag line gets, "…" aside. */
    const val MAX_TAG_LINE_CHARS = 300

    private class Tag(val key: String, val shown: String) {
        var meetings = 0
        var lastMeeting = -1
    }

    /** The tag to offer first: the one on more meetings, then by name. */
    private val byMeetings = compareByDescending<Tag> { it.meetings }.thenBy { it.key }

    /**
     * The tags of [meetings] to offer, in alphabetical order. Upper and
     * lower case are one tag, written as on the first meeting that has it.
     * Past [MAX_TAG_CHIPS] it is those on most meetings, and [selected],
     * the tag the list is filtered by, while a meeting has it. Reads each
     * tag once and sorts only what it offers.
     */
    fun tags(meetings: List<Meeting>, selected: String?): List<String> {
        val all = HashMap<String, Tag>()
        for ((index, meeting) in meetings.withIndex()) {
            for (shown in meeting.tags) {
                val key = shown.lowercase()
                val tag = all.getOrPut(key) { Tag(key, shown) }
                // Once for a meeting that has it twice.
                if (tag.lastMeeting != index) {
                    tag.lastMeeting = index
                    tag.meetings++
                }
            }
        }
        // The one to give up first is at the head.
        val offered = PriorityQueue(MAX_TAG_CHIPS + 1, byMeetings.reversed())
        for (tag in all.values) {
            offered.add(tag)
            if (offered.size > MAX_TAG_CHIPS) offered.poll()
        }
        if (selected != null && offered.none { it.shown.equals(selected, ignoreCase = true) }) {
            all.values.firstOrNull { it.shown.equals(selected, ignoreCase = true) }?.let { offered.add(it) }
        }
        return offered.sortedBy { it.key }.map { it.shown }
    }

    /** The series of [all] to offer, in its order: the first [MAX_SERIES_CHIPS], and the one called [selectedKey]. */
    fun series(all: List<MeetingGroups.Series>, selectedKey: String?): List<MeetingGroups.Series> =
        all.filterIndexed { index, series -> index < MAX_SERIES_CHIPS || series.key == selectedKey }

    /** [tags] as a row shows them ("#budget #hiring"): those that fit [MAX_TAG_LINE_CHARS], then "…" for the rest. */
    fun tagLine(tags: List<String>): String {
        val line = StringBuilder()
        for (tag in tags) {
            if (line.isNotEmpty()) line.append(' ')
            if (line.length + 1 + tag.length > MAX_TAG_LINE_CHARS) return line.append('…').toString()
            line.append('#').append(tag)
        }
        return line.toString()
    }
}
