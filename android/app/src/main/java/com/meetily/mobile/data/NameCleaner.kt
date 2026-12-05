package com.meetily.mobile.data

/**
 * A name that comes from outside Recap (a speaker in a caption file, the
 * file name another app's provider reports) made safe to show, to store and
 * to pass on: one line of bounded length, with nothing in it that changes
 * how the text around it reads or that nobody sees. The rule is
 * [PlainLine]'s, the one a calendar's names and titles follow, so the same
 * name or title reads the same from either. Pure, so it is unit-tested.
 */
object NameCleaner {

    /** Longer than any real name of a person; a speaker name is cut here. */
    const val MAX_CHARS = 60

    /**
     * [raw] on one line and at most [maxChars] chars long ([PlainLine.of]).
     * Control characters and line or paragraph separators count as spaces,
     * runs of spaces become one and those at either end go; format
     * characters go (the marks that set text direction, the byte-order
     * mark, zero-width spaces, tag characters), except the two joiners
     * inside the text; half of a surrogate pair goes. The cut never splits
     * a surrogate pair. Reading stops once enough is collected, so the cost
     * follows [maxChars], not the length of [raw]; Int.MAX_VALUE is no cut.
     */
    fun clean(raw: String, maxChars: Int = MAX_CHARS): String = PlainLine.of(raw, maxChars)
}
