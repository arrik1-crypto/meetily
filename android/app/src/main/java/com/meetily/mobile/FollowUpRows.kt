package com.meetily.mobile

import com.meetily.mobile.data.Meeting

/**
 * The rows of the Follow-ups list and which of them were ticked off on this
 * screen. The list recycles its row views, so what a row shows is asked
 * here each time one is filled in. Main thread only. Pure; unit-tested.
 */
internal class FollowUpRows {

    /**
     * One action item: the meeting it is in, its place among that meeting's
     * items, and its task. A meeting can hold the same task twice, and only
     * the one ticked is done.
     */
    data class Item(val meetingId: String, val index: Int, val task: String)

    /** One row: [item], and the finished line under its task. */
    data class Row(val item: Item, val meta: String)

    var rows: List<Row> = emptyList()
        private set

    /** Ticked off here since [rows] were read, or while they were. */
    private val ticked = HashSet<Item>()

    fun isTicked(item: Item): Boolean = item in ticked

    fun tick(item: Item) {
        ticked.add(item)
    }

    /** A copy of what is ticked now, for a read that starts now or an export. */
    fun ticks(): Set<Item> = ticked.toSet()

    /**
     * Shows [next], read after the ticks in [written] were written to their
     * meetings: those are forgotten, so an item reopened in its meeting is
     * open again here too, and one ticked while the read ran stays ticked.
     * False when no row looks any different, so the list can be left alone.
     */
    fun load(next: List<Row>, written: Set<Item>): Boolean {
        val forgotten = ticked.removeAll(written)
        if (!forgotten && next == rows) return false
        rows = next
        return true
    }

    companion object {
        /**
         * The rows for the items not done in [meetings], in their order
         * (newest meetings first). [date] and [dateTime] write a meeting's
         * date and a reminder's time; a row carries the finished text, so
         * that a phone set to another time zone meanwhile is a change too.
         */
        fun of(meetings: List<Meeting>, date: (Long) -> String, dateTime: (Long) -> String): List<Row> {
            val out = ArrayList<Row>()
            for (meeting in meetings) {
                for ((index, item) in meeting.actionItems.withIndex()) {
                    if (item.done) continue
                    val meta = buildString {
                        if (!item.owner.isNullOrBlank()) {
                            append(item.owner)
                            append(" · ")
                        }
                        append(meeting.title)
                        append(" · ")
                        append(date(meeting.createdAtMs))
                        item.remindAtMs?.let {
                            append(" · ⏰ ")
                            append(dateTime(it))
                        }
                    }
                    out.add(Row(Item(meeting.id, index, item.task), meta))
                }
            }
            return out
        }
    }
}
