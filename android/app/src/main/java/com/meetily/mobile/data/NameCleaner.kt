package com.meetily.mobile.data

/**
 * A name that comes from outside Recap (a speaker in a caption file, the
 * file name another app's provider reports) made safe to show, to store and
 * to pass on: one line of bounded length, with nothing in it that changes
 * how the text around it reads. Pure, so it is unit-tested.
 */
object NameCleaner {

    /** Longer than any real name of a person; a speaker name is cut here. */
    const val MAX_CHARS = 60

    /**
     * [raw] on one line and at most [maxChars] chars long. Control
     * characters and line or paragraph separators count as spaces, runs of
     * spaces become one and those at either end go; the marks that set text
     * direction and the byte-order mark are dropped. The cut never splits a
     * surrogate pair. Reading stops once enough is collected, so the cost
     * follows [maxChars], not the length of [raw].
     */
    fun clean(raw: String, maxChars: Int = MAX_CHARS): String {
        val sb = StringBuilder()
        var spaceDue = false
        for (ch in raw) {
            // Never "maxChars + 1": callers pass Int.MAX_VALUE for no cut.
            if (sb.length > maxChars) break
            if (isDirectionMark(ch)) continue
            if (isSpace(ch)) {
                spaceDue = sb.isNotEmpty()
                continue
            }
            if (spaceDue) {
                sb.append(' ')
                spaceDue = false
            }
            sb.append(ch)
        }
        if (sb.length > maxChars) sb.setLength(maxChars.coerceAtLeast(0))
        if (sb.isNotEmpty() && Character.isHighSurrogate(sb[sb.length - 1])) sb.setLength(sb.length - 1)
        while (sb.isNotEmpty() && sb[sb.length - 1] == ' ') sb.setLength(sb.length - 1)
        return sb.toString()
    }

    private fun isSpace(ch: Char): Boolean =
        Character.isISOControl(ch) || ch == '\u2028' || ch == '\u2029' || ch.isWhitespace()

    /**
     * Left-to-right and right-to-left marks, the embeddings, overrides and
     * isolates with their terminators, and the byte-order mark.
     */
    private fun isDirectionMark(ch: Char): Boolean =
        ch == '\u200E' || ch == '\u200F' || ch in '\u202A'..'\u202E' ||
            ch in '\u2066'..'\u2069' || ch == '\uFEFF'
}
