package com.meetily.mobile.data

import java.util.Locale

/**
 * A guest's name without an e-mail address in it. Some calendars give the
 * address as the name, or beside it, and a guest's address is not kept with
 * a meeting. The words around it are the name; where there are none, the
 * part before the '@' makes one. Pure Kotlin, unit-tested.
 */
internal object GuestName {

    /**
     * [line], one plain line (PlainLine), without the addresses in it, and
     * as it is when it has none: "Team @ Berlin" is a name. Empty when
     * nothing that can be read is left.
     */
    fun of(line: String): String {
        if (AT.none { it in line }) return line
        var made = ""
        var rest = ADDRESS.replace(line) { match ->
            if (isWord(match, line)) return@replace match.value
            if (made.isEmpty()) made = fromAddress(match.value)
            GONE
        }
        if (GONE !in rest) return line
        // Brackets and quotes that held nothing else go with it.
        do {
            val before = rest
            rest = EMPTIED.replace(before, GONE)
        } while (rest != before)
        rest = PlainLine.clean(INSIDE.replace(rest, ""))
            .trimStart { it in BESIDE || it in CLOSING }
            .trimEnd { it in BESIDE || it in OPENING }
        // A name beside its address is often in quotes or brackets itself.
        for ((open, close) in (OPENING + OPENING_QUOTES).zip(CLOSING + CLOSING_QUOTES)) {
            if (rest.length > 2 && rest[0] == open && rest.indexOf(close, 1) == rest.length - 1) {
                rest = rest.substring(1, rest.length - 1).trim()
            }
        }
        return when {
            !readable(rest) -> made
            // Says how the invitation came, not who it is.
            rest.startsWith("via ", ignoreCase = true) -> "$made $rest".trim()
            else -> rest
        }
    }

    /**
     * A name made from [address]: "Jane Doe" from "jane.doe@example.com".
     * Only from what stands before the '@', without a tag ("+news") or
     * another address in it; empty when that has nothing that can be read.
     */
    fun fromAddress(address: String): String {
        val parts = address.split(*AT.toCharArray())
        val name = if (parts.size == 1) {
            address.trim()
        } else {
            val local = parts.dropLast(1).firstOrNull { readable(it) }.orEmpty()
                .substringAfterLast(':').substringAfterLast('/')
                .trim { it == ' ' || it in OPENING || it in CLOSING || it in OPENING_QUOTES }
            TAG.replace(local, "").ifBlank { local }
        }
        return name.split(BETWEEN_WORDS).filter { it.isNotBlank() }.joinToString(" ") { part ->
            part.replaceFirstChar { it.uppercase(Locale.getDefault()) }
        }
    }

    /** Whether [name] spells out [address], a guest's own, with spaces in it or without. */
    fun spells(name: String, address: String): Boolean {
        val own = address.replace(" ", "")
        return own.indexOfAny(AT.toCharArray()) in 1 until own.length - 1 &&
            name.replace(" ", "").contains(own, ignoreCase = true)
    }

    /**
     * Whether [match] is a word of a name, as in "M@tt Smith": only letters
     * around the sign, a capital among them, and other words beside it.
     */
    private fun isWord(match: MatchResult, line: String): Boolean {
        val word = match.value
        return word.length < line.length &&
            word.all { it == '@' || it.isLetter() } && word.any { it.isUpperCase() } &&
            line.getOrElse(match.range.first - 1) { ' ' } == ' ' &&
            line.getOrElse(match.range.last + 1) { ' ' } == ' '
    }

    private fun readable(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val point = text.codePointAt(i)
            if (Character.isLetterOrDigit(point)) return true
            i += Character.charCount(point)
        }
        return false
    }

    /** The sign, and the two wider forms East Asian keyboards write. */
    private const val AT = "@＠﹫"

    /** Brackets and quotes, the other half of each at the same place in the next line. */
    private const val OPENING = "<([{（［＜"
    private const val CLOSING = ">)]}）］＞"
    private const val OPENING_QUOTES = "\"'“‘«"
    private const val CLOSING_QUOTES = "\"'”’»"

    /** Between a name and an address, and of no use without one of them. */
    private const val BESIDE = " ,;|:/-–—·，、；｜："

    // Sets of characters for the patterns below.
    private const val OPENS = "<＜\\p{Ps}"
    private const val CLOSES = ">＞\\p{Pe}"
    private const val COMMAS = " ,;|，、；｜"

    /** What ends an address in running text. */
    private const val ENDS = "$OPENS$CLOSES$COMMAS\"\\p{Pi}”»"

    /**
     * Text on both sides of an '@' without a space, and what is attached to
     * it ("mailto:"). What stands before it may be in double quotes, what
     * follows it in brackets. The wider signs are also written for "at", so
     * they count only before a host with a dot.
     */
    private val ADDRESS = Regex(
        "(?:(?i:mailto): )?(?:\"[^\"]*\"|(?<![^$ENDS])[^$ENDS]+)" +
            "(?:@|[＠﹫](?=[^$ENDS]+[.．。｡][^$ENDS]))" +
            "(?:\\[[^\\] ]*]?|[^$ENDS]+)"
    )

    /** Stands where an address was: a plain line has no line break of its own. */
    private const val GONE = "\n"

    private val EMPTIED =
        Regex("[$OPENS\\p{Pi}\"'][$COMMAS]*\\n[$COMMAS\\n]*[$CLOSES”’»\"']")

    /** Commas and spaces left at the inside of a bracket. */
    private val INSIDE = Regex("(?<=[$OPENS])[$COMMAS\\n]+|[$COMMAS\\n]+(?=[$CLOSES])")

    /** A tag, an address that mail is passed on to, or the home address of a guest account. */
    private val TAG = Regex("[+%=].*|_[^_]*#(?i:ext)#.*")

    private val BETWEEN_WORDS = Regex("[._\\- \"]+")
}
