package com.meetily.mobile.export

import com.meetily.mobile.data.PlainLine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Turns action items into portable formats: an iCalendar file of VTODOs
 * (importable by task and calendar apps) and a plain-text checklist for the
 * share sheet. No accounts, no OAuth — files and text any app can take.
 * Pure Kotlin — unit-tested.
 */
object TaskExport {

    data class Item(
        val task: String,
        val owner: String?,
        val dueMs: Long?,
        val meetingTitle: String?
    )

    /**
     * One line per item. What it is made of is made one line first
     * (PlainLine): a line break kept in a task, as versions before took them
     * from a model's reply, read as one more item.
     */
    fun text(items: List<Item>): String = buildString {
        for (item in items) {
            append("- [ ] ").append(PlainLine.clean(item.task))
            if (!item.owner.isNullOrBlank()) {
                append(" — ").append(PlainLine.clean(item.owner))
            }
            if (!item.meetingTitle.isNullOrBlank()) {
                append(" (").append(PlainLine.clean(item.meetingTitle)).append(')')
            }
            append('\n')
        }
    }.trimEnd('\n')

    /**
     * RFC 5545 VCALENDAR with one VTODO per item. [nowMs] feeds DTSTAMP and
     * the deterministic UIDs, so callers control time (testable). [text]
     * words each task's description (ExportText).
     */
    fun ics(items: List<Item>, nowMs: Long, text: ExportText = ExportText()): String {
        val stamp = utc(nowMs)
        val lines = mutableListOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//Recap//Action items//EN"
        )
        for ((index, item) in items.withIndex()) {
            val summary = buildString {
                append(item.task)
                if (!item.owner.isNullOrBlank()) {
                    append(" (").append(item.owner).append(')')
                }
            }
            lines.add("BEGIN:VTODO")
            lines.add("UID:recap-$nowMs-$index-${(item.task.hashCode().toLong() and 0xffffffffL)}@meetily.mobile")
            lines.add("DTSTAMP:$stamp")
            lines.add(fold("SUMMARY:" + escape(summary)))
            if (!item.meetingTitle.isNullOrBlank()) {
                lines.add(
                    fold("DESCRIPTION:" + escape(text.fromMeeting + " " + item.meetingTitle))
                )
            }
            if (item.dueMs != null) {
                lines.add("DUE:" + utc(item.dueMs))
            }
            lines.add("STATUS:NEEDS-ACTION")
            lines.add("END:VTODO")
        }
        lines.add("END:VCALENDAR")
        return lines.joinToString("\r\n") + "\r\n"
    }

    /**
     * TEXT value escaping per RFC 5545: backslash, semicolon, comma, newline.
     * Any other character an app may take for the end of a line is written as
     * a newline too, so a value never starts a line of the file, and the
     * control characters, which the format does not allow, are left out.
     */
    fun escape(value: String): String = buildString(value.length) {
        for ((i, c) in value.withIndex()) {
            when (c) {
                '\\', ';', ',' -> append('\\').append(c)
                '\n' -> if (i == 0 || value[i - 1] != '\r') append("\\n")
                '\r', '\u000B', '\u000C', '\u0085', '\u2028', '\u2029' -> append("\\n")
                else -> if (c == '\t' || !c.isISOControl()) append(c)
            }
        }
    }

    /**
     * Folds long content lines; continuations start with a space. RFC 5545
     * measures the 75-octet limit in UTF-8 OCTETS, so this walks code points
     * (never splitting a surrogate pair) and counts encoded bytes.
     */
    fun fold(line: String): String {
        val sb = StringBuilder()
        var octets = 0
        var first = true
        var index = 0
        while (index < line.length) {
            val codePoint = line.codePointAt(index)
            val charCount = Character.charCount(codePoint)
            val cpOctets = when {
                codePoint < 0x80 -> 1
                codePoint < 0x800 -> 2
                codePoint < 0x10000 -> 3
                else -> 4
            }
            val limit = if (first) 74 else 73
            if (octets + cpOctets > limit) {
                sb.append("\r\n ")
                first = false
                octets = 0
            }
            sb.appendCodePoint(codePoint)
            octets += cpOctets
            index += charCount
        }
        return sb.toString()
    }

    private fun utc(ms: Long): String {
        val fmt = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(ms))
    }
}
