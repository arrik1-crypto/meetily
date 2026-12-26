package com.meetily.mobile.notes

/**
 * Line-based Markdown subset for meeting notes. Storage stays a plain
 * String (Meeting.notes), so old notes, exports, and LLM context are
 * untouched — this parser only drives the rendered view mode.
 *
 * Supported per line: "# / ## / ###" headings, "- " or "* " bullets,
 * "- [ ] " / "- [x] " checklists, everything else a paragraph line.
 * Inline **bold**, *italic*, and `code` are tokenized by [inlineSegments].
 * Past [MAX_BLOCKS] or [MAX_RUNS] the lines stay as they were written.
 */
object NotesMarkdown {

    /**
     * How many blocks, and how many bold, italic or code runs, are drawn as
     * such. The meeting page builds them all while it opens, a view for each
     * block of the notes (three for a checklist line), and each styled run
     * costs more the more there are. 500 of either take a fraction of a
     * second, tens of thousands many seconds. Notes and summaries that
     * people read stay well below both.
     */
    internal const val MAX_BLOCKS = 500
    internal const val MAX_RUNS = 500

    sealed class Block {
        data class Heading(val text: String, val level: Int) : Block()
        data class Bullet(val text: String) : Block()
        data class Check(val text: String, val done: Boolean, val line: Int) : Block()
        data class Para(val text: String) : Block()
        object Gap : Block()

        /** The last block of a text past the limits: all its further lines, as written. */
        data class Rest(val text: String) : Block()
    }

    /** One inline run: plain text with bold/italic/code flags. */
    data class Segment(
        val text: String,
        val bold: Boolean = false,
        val italic: Boolean = false,
        val code: Boolean = false
    )

    private val CHECK = Regex("^- \\[( |x|X)] ?(.*)$")
    private val INLINE = Regex("(\\*\\*(.+?)\\*\\*|\\*([^*\\n]+?)\\*|`([^`\\n]+?)`)")

    fun parse(source: String): List<Block> {
        val blocks = mutableListOf<Block>()
        val lines = source.lines()
        var runs = 0
        for ((index, raw) in lines.withIndex()) {
            val line = raw.trim()
            if (line.isEmpty()) {
                if (blocks.isNotEmpty() && blocks.last() != Block.Gap) {
                    blocks.add(Block.Gap)
                }
                continue
            }
            runs += styledRuns(line.removePrefix("* "))
            if (blocks.size >= MAX_BLOCKS || runs > MAX_RUNS) {
                blocks.add(
                    Block.Rest(lines.subList(index, lines.size).joinToString("\n").trimEnd())
                )
                break
            }
            val check = CHECK.matchEntire(line)
            when {
                check != null -> blocks.add(
                    Block.Check(
                        check.groupValues[2],
                        check.groupValues[1].equals("x", ignoreCase = true),
                        index
                    )
                )
                line.startsWith("### ") -> blocks.add(Block.Heading(line.drop(4).trim(), 3))
                line.startsWith("## ") -> blocks.add(Block.Heading(line.drop(3).trim(), 2))
                line.startsWith("# ") -> blocks.add(Block.Heading(line.drop(2).trim(), 1))
                line.startsWith("- ") -> blocks.add(Block.Bullet(line.drop(2).trim()))
                line.startsWith("* ") -> blocks.add(Block.Bullet(line.drop(2).trim()))
                else -> blocks.add(Block.Para(line))
            }
        }
        while (blocks.isNotEmpty() && blocks.last() == Block.Gap) {
            blocks.removeAt(blocks.size - 1)
        }
        return blocks
    }

    /** Flips the "- [ ]" / "- [x]" marker on [lineIndex] of [source]. */
    fun toggleCheck(source: String, lineIndex: Int): String {
        val lines = source.lines().toMutableList()
        val line = lines.getOrNull(lineIndex) ?: return source
        val match = CHECK.matchEntire(line.trim()) ?: return source
        val done = match.groupValues[1].equals("x", ignoreCase = true)
        val indent = line.takeWhile { it == ' ' || it == '\t' }
        lines[lineIndex] = indent +
            (if (done) "- [ ] " else "- [x] ") +
            match.groupValues[2]
        return lines.joinToString("\n")
    }

    /** How many styled runs [text] has; no longer counted once past [MAX_RUNS]. */
    private fun styledRuns(text: String): Int {
        val match = INLINE.toPattern().matcher(text)
        var runs = 0
        while (runs <= MAX_RUNS && match.find()) runs++
        return runs
    }

    /** Splits [text] into styled runs for rendering. */
    fun inlineSegments(text: String): List<Segment> {
        val segments = mutableListOf<Segment>()
        // One matcher for the whole text: on Android each new one copies it.
        val match = INLINE.toPattern().matcher(text)
        var cursor = 0
        while (match.find()) {
            if (match.start() > cursor) {
                segments.add(Segment(text.substring(cursor, match.start())))
            }
            val bold = match.group(2)
            val italic = match.group(3)
            val code = match.group(4)
            when {
                bold != null -> segments.add(Segment(bold, bold = true))
                italic != null -> segments.add(Segment(italic, italic = true))
                code != null -> segments.add(Segment(code, code = true))
            }
            cursor = match.end()
        }
        if (cursor < text.length) segments.add(Segment(text.substring(cursor)))
        return segments
    }
}
