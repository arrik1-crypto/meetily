package com.meetily.mobile

import com.meetily.mobile.data.Attachment
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.notes.ModelText
import com.meetily.mobile.notes.NotesMarkdown
import com.meetily.mobile.notes.NotesMarkdown.Block
import com.meetily.mobile.notes.NotesMarkdown.MAX_BLOCKS
import com.meetily.mobile.notes.NotesMarkdown.MAX_RUNS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class NotesMarkdownTest {

    @Test
    fun parsesHeadingsBulletsChecksAndParagraphs() {
        val source = """
            # Agenda
            Regular line
            - bullet one
            * bullet two
            - [ ] open task
            - [x] done task
        """.trimIndent()
        val blocks = NotesMarkdown.parse(source)
        assertEquals(Block.Heading("Agenda", 1), blocks[0])
        assertEquals(Block.Para("Regular line"), blocks[1])
        assertEquals(Block.Bullet("bullet one"), blocks[2])
        assertEquals(Block.Bullet("bullet two"), blocks[3])
        assertEquals(Block.Check("open task", false, 4), blocks[4])
        assertEquals(Block.Check("done task", true, 5), blocks[5])
    }

    @Test
    fun toggleCheckFlipsOnlyTheTargetLine() {
        val source = "- [ ] first\n- [ ] second\n- [x] third"
        val toggled = NotesMarkdown.toggleCheck(source, 1)
        assertEquals("- [ ] first\n- [x] second\n- [x] third", toggled)
        val untoggled = NotesMarkdown.toggleCheck(toggled, 2)
        assertEquals("- [ ] first\n- [x] second\n- [ ] third", untoggled)
    }

    @Test
    fun toggleCheckIgnoresNonChecklistLines() {
        val source = "# Heading\nplain"
        assertEquals(source, NotesMarkdown.toggleCheck(source, 0))
        assertEquals(source, NotesMarkdown.toggleCheck(source, 99))
    }

    @Test
    fun inlineSegmentsSplitBoldItalicCode() {
        val segments = NotesMarkdown.inlineSegments("mix **bold** and *slant* plus `mono` end")
        assertEquals(
            listOf("mix ", "bold", " and ", "slant", " plus ", "mono", " end"),
            segments.map { it.text }
        )
        assertTrue(segments[1].bold)
        assertTrue(segments[3].italic)
        assertTrue(segments[5].code)
        assertTrue(segments[0].run { !bold && !italic && !code })
    }

    @Test
    fun plainTextStaysPlain() {
        val segments = NotesMarkdown.inlineSegments("no markers here")
        assertEquals(1, segments.size)
        assertEquals("no markers here", segments[0].text)
    }

    @Test
    fun ordinaryTextIsReadAsItWasBeforeTheLimits() {
        val random = Random(7)
        val pieces = listOf(
            "# ", "## ", "### ", "#", "- ", "* ", "- [ ] ", "- [x] ", "- [X]", "**", "*", "`",
            "a", "b c", " ", "\t", "\n", "\n\n", "\r\n", "| a | b |", "> quoted", "1. one", "é", "\u00a0"
        )
        repeat(20_000) {
            val text = buildString { repeat(random.nextInt(1, 24)) { append(pieces.random(random)) } }
            assertEquals(text, parsedBefore(text), NotesMarkdown.parse(text))
            assertEquals(text, segmentsBefore(text), NotesMarkdown.inlineSegments(text))
        }
    }

    @Test
    fun aTextAtTheLimitsIsStillDrawnWhole() {
        val lines = List(MAX_BLOCKS / 2) { "- [ ] task $it" }.joinToString("\n\n")
        val full = "$lines\n\n\n"
        assertEquals(MAX_BLOCKS - 1, NotesMarkdown.parse(full).size)
        assertEquals(parsedBefore(full), NotesMarkdown.parse(full))
        // The last block of the limit, and blank lines after it; one more stays as written.
        val toTheLimit = "$lines\n## End\n\n"
        assertEquals(MAX_BLOCKS, NotesMarkdown.parse(toTheLimit).size)
        assertEquals(parsedBefore(toTheLimit), NotesMarkdown.parse(toTheLimit))
        assertEquals(
            parsedBefore(toTheLimit) + Block.Gap + Block.Rest("## More"),
            NotesMarkdown.parse(toTheLimit + "## More\n")
        )
        // A star that starts a bullet is no styled run.
        val styled = List(MAX_RUNS) { "* **Item** $it" }.joinToString("\n")
        assertEquals(parsedBefore(styled), NotesMarkdown.parse(styled))
    }

    @Test
    fun linesPastTheLimitStayAsTheyWereWritten() {
        val kinds = mapOf<String, (Int) -> String>(
            "list" to { "- item $it" },
            "nested list" to { "  ".repeat(it % 3) + "* item $it" },
            "checklist" to { if (it % 2 == 0) "- [ ] task $it" else "- [x] task $it" },
            "numbered list" to { "$it. item" },
            "table" to { if (it == 1) "|---|---|" else "| row $it | **b** |" },
            "quote" to { "> line $it" },
            "headings" to { "## Part $it" },
            "words" to { "line $it" },
            "with blank lines" to { if (it % 3 == 2) "" else "line $it" }
        )
        for ((kind, line) in kinds) {
            val lines = List(3 * MAX_BLOCKS + 1, line)
            val source = lines.joinToString("\n")
            val blocks = NotesMarkdown.parse(source)
            val rest = (blocks.last() as Block.Rest).text
            val drawn = lines.size - rest.lines().size
            assertEquals(kind, source, (lines.take(drawn) + rest).joinToString("\n"))
            assertEquals(kind, parsedBefore(lines.take(drawn).joinToString("\n")), blocks.dropLast(1).dropLastWhile { it == Block.Gap })
            assertTrue(kind, blocks.size in MAX_BLOCKS..MAX_BLOCKS + 2)
            assertEquals(kind, 1, blocks.count { it is Block.Rest })
        }
    }

    @Test
    fun aLineWithMoreStyledRunsThanDrawnStaysAsItWasWritten() {
        val line = "*a* ".repeat(MAX_RUNS + 1).trim()
        assertEquals(listOf(Block.Rest(line)), NotesMarkdown.parse(line))
        // Counted over the whole text; a line is drawn whole or as written.
        val first = "**a** ".repeat(MAX_RUNS - 1).trim()
        val source = "# Title\n$first\n- `b` and *c*\n- [ ] *d*"
        assertEquals(
            listOf(Block.Heading("Title", 1), Block.Para(first), Block.Rest("- `b` and *c*\n- [ ] *d*")),
            NotesMarkdown.parse(source)
        )
    }

    @Test(timeout = 20_000)
    fun aVeryLongTextIsReadInTimeWithItsLength() {
        val units = listOf(
            "a\n", "\n", "# a\n", "#", "*", "**", "*a*", "**a**", "*a", "**a", "`", "`a`", "`a", "|", ">", "-",
            "- ", "- [ ] a\n", "- [", "[", "]", "(", " ", "\t", "\r", "\r\n", "\u2028", "_", "~", "\u2600\ufe0f"
        )
        for (unit in units) for (tail in listOf("", "x")) {
            val text = unit.repeat(400_000 / unit.length) + tail
            val blocks = NotesMarkdown.parse(text)
            assertTrue(unit, blocks.size <= MAX_BLOCKS + 2)
            for (block in blocks) {
                if (block is Block.Para) {
                    assertTrue(unit, NotesMarkdown.inlineSegments(block.text).size <= 2 * MAX_RUNS + 1)
                }
            }
            NotesMarkdown.inlineSegments(text)
        }
    }

    /** A new kind of block does not compile without both; this says what they do with it. */
    @Test
    fun bothRenderersShowTheRestAsOnePlainText() {
        val views = main("notes/NotesRenderer.kt")
        assertTrue(
            views.contains("is NotesMarkdown.Block.Rest -> container.addView( textView(context, block.text)")
        )
        assertTrue(main("notes/MarkdownSpans.kt").contains("is NotesMarkdown.Block.Rest -> out.append(block.text)"))
        for (file in listOf("notes/NotesRenderer.kt", "notes/MarkdownSpans.kt")) {
            assertTrue(file, main(file).contains("for (block in NotesMarkdown.parse(source))"))
        }
        // On a phone every new matcher copies the text it reads.
        assertFalse(main("notes/NotesMarkdown.kt").contains("INLINE.findAll"))
    }

    @Test
    fun onlyAVeryLongRowOfSignsIsLaidOutTheOlderWay() {
        val face = "\ud83d\ude00"
        val ordinary = listOf(
            "",
            "A summary with a face $face$face$face, a tick \u2705 and a row of dots ..........",
            "| a | b |\n|" + "-".repeat(300) + "|" + "-".repeat(300) + "|\n| c | d |",
            "\u3053\u308c\u306f\u4f1a\u8b70\u306e\u8981\u7d04\u3067\u3059\u3002".repeat(500),
            "\u0e01\u0e33\u0e25\u0e31\u0e07".repeat(1_000),
            (face.repeat(400) + "a").repeat(20),
            (face.repeat(400) + " ").repeat(20),
            (face.repeat(400) + "\n").repeat(20)
        )
        for (text in ordinary) assertFalse(text.take(40), ModelText.hasLongRow(text))
        // Nothing here ends a row: a variation selector, a joiner, a space without width.
        for (unit in listOf(face, "\u2600\ufe0f", "$face\u200d", "$face\u200b", "\ud83c\uddec\ud83c\udde7", ".")) {
            assertTrue(unit, ModelText.hasLongRow("Text first. " + unit.repeat(1_001) + " and after."))
        }
    }

    /** The text views a reply can be selected in, each filled through ModelText. */
    @Test
    fun everySelectableReplyIsShownThroughModelText() {
        val shown = mapOf(
            "MeetingDetailActivity.kt" to listOf(
                "ModelText.show(summaryView, com.meetily.mobile.notes.MarkdownSpans.render(summary))",
                "ModelText.show(notesInput, m.notes) setNotesMode(",
                "ModelText.show(answerView, entry?.answer ?: getString(R.string.ask_thinking))",
                "ModelText.show(answerView, done.answer)"
            ),
            "RecordingActivity.kt" to listOf("ModelText.show(body, result)"),
            "AskLibraryActivity.kt" to listOf("ModelText.show(answerView, text)"),
            "DigestActivity.kt" to listOf("ModelText.show(digestView, local)", "ModelText.show(digestView, withNotices)"),
            "PreMeetingBriefActivity.kt" to listOf("ModelText.show(output, result.text)")
        )
        for ((file, calls) in shown) for (call in calls) assertTrue("$file: $call", main(file).contains(call))
        assertTrue(
            main("notes/ModelText.kt").contains(
                "if (Build.VERSION.SDK_INT >= 35 && hasLongRow(text)) view.useBoundsForWidth = false view.text = text"
            )
        )
    }

    /** Main code with every run of white space as one space. */
    private fun main(path: String): String =
        listOf("src/main/java/com/meetily/mobile", "app/src/main/java/com/meetily/mobile")
            .map { File(it, path) }.first { it.isFile }.readText().replace(Regex("\\s+"), " ")

    /** As [NotesMarkdown.parse] read a text before it had limits. */
    private fun parsedBefore(source: String): List<Block> {
        val check = Regex("^- \\[( |x|X)] ?(.*)$")
        val blocks = mutableListOf<Block>()
        for ((index, raw) in source.lines().withIndex()) {
            val line = raw.trim()
            val match = check.matchEntire(line)
            when {
                line.isEmpty() -> if (blocks.isNotEmpty() && blocks.last() != Block.Gap) blocks.add(Block.Gap)
                match != null ->
                    blocks.add(Block.Check(match.groupValues[2], match.groupValues[1].lowercase() == "x", index))
                line.startsWith("### ") -> blocks.add(Block.Heading(line.drop(4).trim(), 3))
                line.startsWith("## ") -> blocks.add(Block.Heading(line.drop(3).trim(), 2))
                line.startsWith("# ") -> blocks.add(Block.Heading(line.drop(2).trim(), 1))
                line.startsWith("- ") || line.startsWith("* ") -> blocks.add(Block.Bullet(line.drop(2).trim()))
                else -> blocks.add(Block.Para(line))
            }
        }
        return blocks.dropLastWhile { it == Block.Gap }
    }

    /** As [NotesMarkdown.inlineSegments] split a text with a matcher for every run. */
    private fun segmentsBefore(text: String): List<NotesMarkdown.Segment> {
        val inline = Regex("(\\*\\*(.+?)\\*\\*|\\*([^*\\n]+?)\\*|`([^`\\n]+?)`)")
        val segments = mutableListOf<NotesMarkdown.Segment>()
        var cursor = 0
        for (match in inline.findAll(text)) {
            if (match.range.first > cursor) {
                segments.add(NotesMarkdown.Segment(text.substring(cursor, match.range.first)))
            }
            val (_, bold, italic, code) = match.destructured
            when {
                bold.isNotEmpty() -> segments.add(NotesMarkdown.Segment(bold, bold = true))
                italic.isNotEmpty() -> segments.add(NotesMarkdown.Segment(italic, italic = true))
                code.isNotEmpty() -> segments.add(NotesMarkdown.Segment(code, code = true))
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) segments.add(NotesMarkdown.Segment(text.substring(cursor)))
        return segments
    }

    @Test
    fun attachmentsSurviveJsonRoundTrip() {
        val meeting = Meeting(id = "m1", title = "T", createdAtMs = 1_000L)
        meeting.attachmentsList.add(Attachment("m1_123_deck.pdf", "Q3 deck.pdf"))
        val restored = Meeting.fromJson(meeting.toJson())
        assertEquals(meeting.attachmentsList, restored.attachmentsList)
    }
}
