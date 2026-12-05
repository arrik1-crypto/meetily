package com.meetily.mobile.data

/**
 * Text that was written outside the app (a calendar's guest names and event
 * titles, a title a model wrote, and through [NameCleaner] a caption file's
 * speakers and a shared file's name) as one plain line, before it is kept
 * with a meeting. One rule for all of them, so a name or a title reads the
 * same wherever it came from.
 *
 * Line breaks, tabs, other spaces and control characters become a single
 * space. Format characters go: the direction marks, overrides and isolates
 * that make text read in another order, zero-width spaces, the byte order
 * mark, tag characters. The two joiners (U+200C and U+200D) stay inside the
 * text, where Persian and Indic spelling and joined emoji need them. Half
 * of a surrogate pair goes too. Pure Kotlin, unit-tested.
 */
object PlainLine {

    /** [text] as one line, as described on [PlainLine], whatever its length. */
    fun clean(text: String): String = line(text, Int.MAX_VALUE)

    /**
     * [clean], cut to at most [maxChars] UTF-16 units without splitting a
     * character in two. Reading stops once more than [maxChars] are
     * collected, so the cost follows [maxChars], not the length of [text].
     */
    fun of(text: String, maxChars: Int): String = line(text, maxChars.coerceAtLeast(0))

    private fun line(text: String, maxChars: Int): String {
        // Not sized from maxChars alone: clean passes Int.MAX_VALUE.
        val out = StringBuilder(minOf(text.length, maxChars))
        var i = 0
        // Never "maxChars + 1", for the same reason.
        while (i < text.length && out.length <= maxChars) {
            val point = text.codePointAt(i)
            val size = Character.charCount(point)
            i += size
            when {
                // A surrogate on its own comes back as itself.
                size == 1 && Character.isSurrogate(point.toChar()) -> Unit
                Character.isWhitespace(point) || Character.isSpaceChar(point) ||
                    Character.isISOControl(point) ->
                    if (out.isNotEmpty() && out[out.length - 1] != ' ') out.append(' ')
                // Before any text they join nothing; the trim below would
                // drop them, and left out here they take none of its room.
                point == ZWNJ || point == ZWJ -> if (out.isNotEmpty()) out.appendCodePoint(point)
                Character.getType(point) == Character.FORMAT.toInt() -> Unit
                else -> out.appendCodePoint(point)
            }
        }
        if (out.length > maxChars) {
            val cut = if (maxChars > 0 && Character.isHighSurrogate(out[maxChars - 1])) {
                maxChars - 1
            } else {
                maxChars
            }
            out.setLength(cut)
        }
        return out.trim { it == ' ' || it.code == ZWNJ || it.code == ZWJ }.toString()
    }

    private const val ZWNJ = 0x200C
    private const val ZWJ = 0x200D
}
