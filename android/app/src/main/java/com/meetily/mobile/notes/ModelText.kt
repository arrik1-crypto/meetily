package com.meetily.mobile.notes

import android.os.Build
import android.text.SpannableStringBuilder
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.widget.EmojiCompatConfigurationView
import java.text.Bidi

/**
 * Puts text a model may have written into a view. The screen waits while a
 * text is laid out, and for a few kinds of text, which people hardly ever
 * write, that takes far longer than their length explains. Those are laid out
 * in a simpler way; every other text looks as it always did.
 */
internal object ModelText {

    /** The longest word, and the most stretches of one direction in a line, laid out by ink. */
    internal const val MAX_WORD = 100
    internal const val MAX_STRETCHES_BY_INK = 100

    /** The most stretches of one writing direction, and the most characters, a line is shown with. */
    internal const val MAX_STRETCHES = 300
    internal const val MAX_LINE = 10_000

    /** How many emoji may each get a picture, and a span, from the app's libraries. */
    internal const val MAX_EMOJI = 500

    /**
     * Shows [text] in [view]. Android 15 and later lay a text out by the ink
     * of its glyphs, which takes very long for some ([isSlowByInk]); these are
     * laid out by the widths of their glyphs, as before Android 15. An emoji
     * too new for the phone gets a picture from AppCompat, one span each; a
     * text full of them goes without.
     */
    fun show(view: TextView, text: CharSequence) {
        if (Build.VERSION.SDK_INT >= 35 && isSlowByInk(text)) view.useBoundsForWidth = false
        if (hasManyEmoji(text)) (view as? EmojiCompatConfigurationView)?.isEmojiCompatEnabled = false
        // What an editor holds is saved again, so it gets the text as it is.
        view.text = if (view is EditText) text else inShortLines(text)
    }

    /** [text] with a line ended at each of its [breaks]; [text] itself when it has none. */
    fun inShortLines(text: CharSequence): CharSequence {
        val breaks = breaks(text.toString(), MAX_STRETCHES).toList()
        if (breaks.isEmpty()) return text
        val lines = SpannableStringBuilder(text)
        for ((at, lineEnd) in breaks.asReversed()) lines.insert(at, lineEnd)
        return lines
    }

    /**
     * Where to end the lines of [text] that would take very long to lay out,
     * and what goes in there: where a line has had [most] stretches of
     * left-to-right or right-to-left writing, or [MAX_LINE] characters, since
     * it began or since the place before. The layout goes through a line again
     * for each of its stretches, and the phone's library that finds them
     * counts only so far in one line. They are counted as the layout finds
     * them, and for both directions a line may begin with. That too takes long
     * for a long line, so it is read in pieces that grow until they hold enough.
     */
    fun breaks(text: String, most: Int): Sequence<Pair<Int, String>> = sequence {
        var line = 0
        while (line < text.length) {
            val end = text.indexOf('\n', line).let { if (it < 0) text.length else it }
            var start = line
            var size = MAX_LINE / 16
            // What has fewer characters cannot have more stretches.
            while (end - start > most) {
                val whole = end - start <= size
                val piece = text.substring(start, if (whole) end else start + size)
                // With its line feed, as the layout reads it: without one,
                // Arabic digits among Latin letters are not counted.
                val next = listOf(Bidi.DIRECTION_LEFT_TO_RIGHT, Bidi.DIRECTION_RIGHT_TO_LEFT)
                    .map { Bidi(piece + "\n", it) }
                    .filter { it.runCount > most }
                    .minOfOrNull { it.getRunStart(most) }
                    ?.takeIf { it < piece.length }
                    ?: if (!whole && size == MAX_LINE) afterLastWord(piece) else null
                if (next != null) {
                    start += next
                    yield(start to lineEnd(text, line))
                    size = MAX_LINE / 16
                } else if (whole) {
                    break
                } else {
                    size *= 2
                }
            }
            line = end + 1
        }
    }

    /** A line feed, and a sign that keeps the direction of [text]'s line at [line] for the rest of it. */
    private fun lineEnd(text: String, line: Int): String {
        val beginning = text.substring(line, minOf(line + MAX_STRETCHES, text.length))
        val leftToRight = Bidi(beginning, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).baseIsLeftToRight()
        return if (leftToRight) "\n\u200e" else "\n\u200f"
    }

    /** Where the last space of [line] ends, or [line] itself when it has none. */
    private fun afterLastWord(line: String): Int {
        val space = line.lastIndexOf(' ')
        return when {
            space >= 0 -> space + 1
            line.last().isHighSurrogate() -> line.length - 1
            else -> line.length
        }
    }

    /**
     * True when a word of [text] has more than [MAX_WORD] characters, as a row
     * of emoji does, or a line without spaces in Chinese or Thai, or when a
     * line has more than [MAX_STRETCHES_BY_INK] stretches. The layout keeps
     * the measure of a word of up to 127 characters, and works out that of a
     * longer one again for every line it tries. Of the spaces only these end
     * a word for it.
     */
    fun isSlowByInk(text: CharSequence): Boolean {
        var word = 0
        for (c in text) {
            word = if (c == ' ' || c == '\n' || c in '\u2000'..'\u200a' || c == '\u3000') 0 else word + 1
            if (word > MAX_WORD) return true
        }
        return breaks(text.toString(), MAX_STRETCHES_BY_INK).any()
    }

    /** True for more than [MAX_EMOJI] characters of two halves, as every newer emoji is. */
    fun hasManyEmoji(text: CharSequence): Boolean = text.count { it.isHighSurrogate() } > MAX_EMOJI
}
