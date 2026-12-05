package com.meetily.mobile.export

/**
 * Text from a meeting (its title, names, transcript lines, notes, anything a
 * model wrote) as it goes into a Markdown file, with the parts that act on
 * their own taken apart. An imported caption file keeps Markdown and HTML as
 * they were written, and a model writes what its input leads it to; a notes
 * app that opens the export must still fetch nothing and show no link whose
 * address hides behind other words.
 *
 * One backslash each, so the file reads as it was written:
 *
 *  - images and embeds: "![" becomes "!\["
 *  - inline links: "](" becomes "]\("
 *  - reference links: "][" becomes "]\[", and the "]:" of a link definition
 *    becomes "]\:" wherever it stands (a label may run over lines and sit
 *    inside a quote or a list), so no "[words]" finds an address either
 *  - autolinks and raw HTML: "<" becomes "\<", unless a space follows it,
 *    where it can open neither
 *
 * Emphasis, headings, lists, checkboxes and ordinary punctuation stay as
 * they are, and so does an address written out: it is what it says it is.
 * A "<" that already has its backslash is left alone, so the backslash
 * added here can never be the one that frees it. Pure Kotlin, unit-tested.
 *
 * Code is not told apart from other text. Inside `code` and inside fenced
 * or indented code blocks the same backslashes are added, and a renderer
 * shows them there, since Markdown reads no escapes in code: `List<String>`
 * is shown as `List\<String>`. Backticks themselves are never touched.
 * Leaving code alone would need code spans, fences, tags and autolinks
 * matched exactly as the renderer matches them, across lines, quotes,
 * lists and the export's other fields; text that looked like code here but
 * not to the renderer would carry live HTML.
 */
object InertMarkdown {

    fun of(text: String): String {
        if (text.none { it == '<' || it == ']' || it == '[' }) return text
        val out = StringBuilder(text.length + 8)
        // Backslashes directly before the current character: with an odd
        // number of them Markdown already reads it as itself.
        var backslashes = 0
        for (i in text.indices) {
            val ch = text[i]
            val before = if (i > 0) text[i - 1] else ' '
            val acts = when (ch) {
                '<' -> i + 1 >= text.length || !text[i + 1].isWhitespace()
                '[' -> before == '!' || before == ']'
                '(', ':' -> before == ']'
                else -> false
            }
            if (acts && backslashes % 2 == 0) out.append('\\')
            out.append(ch)
            backslashes = if (ch == '\\') backslashes + 1 else 0
        }
        return out.toString()
    }
}
