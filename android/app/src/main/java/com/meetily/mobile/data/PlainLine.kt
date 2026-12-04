package com.meetily.mobile.data

/**
 * Text that was written outside the app (a calendar's guest names and event
 * titles, a title a model wrote) as one plain line, before it is kept with a
 * meeting.
 *
 * Line breaks, tabs, other spaces and control characters become a single
 * space. Format characters go: the direction overrides and isolates that
 * make text read in another order, zero-width spaces, the byte order mark.
 * The two joiners (U+200C and U+200D) stay inside the text, where Persian
 * and Indic spelling and joined emoji need them. Half of a surrogate pair
 * goes too. Pure Kotlin, unit-tested.
 */
object PlainLine {

    /** [text] as one line, as described on [PlainLine], whatever its length. */
    fun clean(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val point = text.codePointAt(i)
            val size = Character.charCount(point)
            i += size
            when {
                // A surrogate on its own comes back as itself.
                size == 1 && Character.isSurrogate(point.toChar()) -> Unit
                Character.isWhitespace(point) || Character.isSpaceChar(point) ||
                    Character.isISOControl(point) ->
                    if (out.isNotEmpty() && out[out.length - 1] != ' ') out.append(' ')
                point == ZWNJ || point == ZWJ -> out.appendCodePoint(point)
                Character.getType(point) == Character.FORMAT.toInt() -> Unit
                else -> out.appendCodePoint(point)
            }
        }
        return out.trim { it == ' ' || it.code == ZWNJ || it.code == ZWJ }.toString()
    }

    /**
     * [clean], cut to at most [maxChars] UTF-16 units without splitting a
     * character in two.
     */
    fun of(text: String, maxChars: Int): String {
        val line = clean(text)
        if (line.length <= maxChars) return line
        val cut = if (maxChars > 0 && Character.isHighSurrogate(line[maxChars - 1])) {
            maxChars - 1
        } else {
            maxChars.coerceAtLeast(0)
        }
        return line.substring(0, cut).trim { it == ' ' || it.code == ZWNJ || it.code == ZWJ }
    }

    private const val ZWNJ = 0x200C
    private const val ZWJ = 0x200D
}
