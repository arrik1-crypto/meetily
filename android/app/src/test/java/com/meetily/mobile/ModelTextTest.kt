package com.meetily.mobile

import com.meetily.mobile.notes.ModelText
import com.meetily.mobile.notes.ModelText.MAX_EMOJI
import com.meetily.mobile.notes.ModelText.MAX_LINE
import com.meetily.mobile.notes.ModelText.MAX_STRETCHES
import com.meetily.mobile.notes.ModelText.MAX_STRETCHES_BY_INK
import com.meetily.mobile.notes.ModelText.MAX_WORD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.text.Bidi
import kotlin.random.Random

/** Text of a model is shown quickly whatever it holds, and as it is when people write such text. */
class ModelTextTest {

    private val face = "\ud83d\ude00"
    private val hebrew = "\u05d4\u05e6\u05d5\u05d5\u05ea \u05e9\u05dc Google \u05d4\u05e1\u05db\u05d9\u05dd " +
        "\u05dc\u05d3\u05d7\u05d5\u05ea \u05d0\u05ea \u05d4\u05d4\u05e9\u05e7\u05d4 \u05dc-14.3.2025 " +
        "\u05d5\u05dc\u05e2\u05d3\u05db\u05df \u05d0\u05ea \u05d4\u05dc\u05e7\u05d5\u05d7\u05d5\u05ea (12). "
    private val arabic = "\u0648\u0627\u0641\u0642 \u0627\u0644\u0641\u0631\u064a\u0642 \u0639\u0644\u0649 " +
        "\u062a\u0623\u062c\u064a\u0644 \u0627\u0644\u0625\u0637\u0644\u0627\u0642 \u0625\u0644\u0649 " +
        "\u0661\u0664 \u0645\u0627\u0631\u0633\u060c \u0648\u0633\u062a\u0628\u0644\u063a Anna \u0627\u0644\u0639\u0645\u0644\u0627\u0621. "

    @Test
    fun whatPeopleWriteIsShownAsItIs() {
        val texts = listOf(
            "",
            "One line.",
            "The team moves the launch to 14 March (week 11) and tells \"all\" customers. ".repeat(100),
            "- [ ] Send the plan to Anna - by 3 pm\n".repeat(2_000),
            hebrew.repeat(30),
            arabic.repeat(40),
            (hebrew.repeat(5) + "\n" + arabic.repeat(5) + "\n\n").repeat(100),
            "\u3053\u308c\u306f\u4f1a\u8b70\u306e\u8981\u7d04\u3067\u3059\u3002".repeat(500),
            "\u0e01\u0e33\u0e25\u0e31\u0e07".repeat(1_000),
            "Well done $face$face$face, all of you! ".repeat(50),
            "| a | b |\n|" + "-".repeat(300) + "|" + "-".repeat(300) + "|\n| 12.5 | (13) |"
        )
        for (text in texts) {
            assertSame(text.take(40), text, ModelText.inShortLines(text))
            assertFalse(text.take(40), ModelText.hasManyEmoji(text))
        }
        // By ink as well, but for lines without a space, very long words, and paragraphs as full of names and numbers.
        for (at in listOf(0, 1, 2, 3, 6, 9)) assertFalse(texts[at].take(40), ModelText.isSlowByInk(texts[at]))
    }

    @Test
    fun aLineEndsWhereTheDirectionHasChangedTooOften() {
        // Every character is a stretch of its own: letters, and digits of Arabic.
        for (pair in listOf("a\u05d0", "\u05d0a", "a\u0661", "\u05d01")) {
            val full = pair.repeat(MAX_STRETCHES / 2)
            assertEquals(pair, emptyList<Int>(), breaks("Before.\n$full\nAfter."))
            assertEquals(pair, listOf(MAX_STRETCHES), breaks(full + pair[0]))
            assertEquals(pair, listOf(MAX_STRETCHES, 2 * MAX_STRETCHES), breaks(full.repeat(3) + "\n" + full))
            // Counted from the last line feed.
            assertEquals(pair, listOf(full.length + 1 + MAX_STRETCHES), breaks(full + "\n" + full + pair))
        }
        assertTrue(shown("a\u05d0".repeat(20_000)).split('\n').all { it.length < 600 })
        // Long stretches count as one; digits count alone where a line begins from the right.
        assertEquals(emptyList<Int>(), breaks(("Anna Smith " + "\u05d0\u05d1\u05d2 ".repeat(5)).repeat(MAX_STRETCHES / 2 - 1)))
        assertEquals(listOf(MAX_STRETCHES), breaks("1 ".repeat(MAX_STRETCHES)).take(1))
    }

    @Test
    fun aVeryLongLineEndsAfterAWord() {
        val words = "Every word of this text stays whole. ".repeat(1_000).trim()
        val lines = shown(words).split("\n\u200e")
        assertEquals(words, lines.joinToString(""))
        assertEquals(4, lines.size)
        assertTrue(lines.all { it.length <= MAX_LINE })
        assertTrue(lines.dropLast(1).all { it.length > MAX_LINE - 10 && it.endsWith(' ') })
        // Without spaces it ends at the limit, never inside a sign of two halves.
        assertEquals(listOf(MAX_LINE, 2 * MAX_LINE), breaks("\u4f1a".repeat(2 * MAX_LINE + 1)))
        assertEquals(listOf(MAX_LINE - 1, 2 * MAX_LINE - 1), breaks("a" + face.repeat(MAX_LINE)))
        assertEquals(emptyList<Int>(), breaks("a".repeat(MAX_LINE) + "\n" + "b".repeat(MAX_LINE)))
    }

    @Test
    fun theRestOfALineKeepsItsDirection() {
        fun leftToRight(line: String) = Bidi(line, Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).baseIsLeftToRight()
        // Every line would begin with a name or a word of the other direction.
        val fromTheRight = "\u05d0" + "\u05d1 Anna ".repeat(4_000)
        val fromTheLeft = "a" + " \u05d0\u05d1\u05d2 b".repeat(4_000)
        val lines = shown("$fromTheRight\n$fromTheLeft").split('\n')
        val rest = lines.indexOfFirst { it.startsWith("a ") }
        assertTrue(rest > 1 && lines.size > rest + 1)
        lines.forEachIndexed { i, line -> assertEquals(line.take(20), i >= rest, leftToRight(line)) }
        // A long paragraph too, where a word is the first of a line.
        val paragraph = hebrew.replace("Google", "").replace("14.3.2025", "").repeat(400)
        assertTrue(shown(paragraph).split('\n').let { it.size > 2 && it.none(::leftToRight) })
    }

    @Test
    fun noTextIsLostAndNoLineIsLong() {
        val random = Random(11)
        val signs = listOf(
            "a", "Word ", "\u05d0", "\u0628", "\u07c1", "1", "\u0661", "\u066c", " ", ".", ",", "(", "[", ")", "-", "\t", "\r",
            "\n", "\u0301", "\u05b0", "\u200b", "\u200d", "\u200e", "\u200f", "\u202a", "\u202b", "\u202c", "\u202e",
            "\u2066", "\u2067", "\u2069", "\u2028", "\u2029", face, "\ud83a\udd00", "\ud803\ude60", "\u4f1a", "\ud83d", "\ude00"
        )
        repeat(200) {
            val some = List(random.nextInt(1, 6)) { signs.random(random) }
            val text = if (it % 2 == 0) {
                some.joinToString("").repeat(random.nextInt(200, 4_000))
            } else {
                buildString { repeat(random.nextInt(200, 8_000)) { append(some.random(random)) } }
            }
            val name = some.joinToString(" ") { sign -> sign.map { c -> "%04x".format(c.code) }.joinToString("") }
            val breaks = breaks(text)
            assertEquals(name, breaks.distinct().sorted(), breaks)
            for (at in breaks) {
                assertTrue(name, at in 1 until text.length && text[at - 1] != '\n' && text[at] != '\n')
                assertFalse(name, text[at - 1].isHighSurrogate() && text[at].isLowSurrogate())
            }
            for (line in shown(text).split('\n')) {
                assertTrue(name, line.length <= MAX_LINE + 1)
                for (base in listOf(Bidi.DIRECTION_LEFT_TO_RIGHT, Bidi.DIRECTION_RIGHT_TO_LEFT)) {
                    assertTrue(name, Bidi("$line\n", base).runCount <= MAX_STRETCHES + 3)
                }
            }
        }
    }

    @Test
    fun onlyALongWordOrManyStretchesAreSlowByInk() {
        val signs = listOf("a", ".", "\u2600\ufe0f", face, "\u0436\u200b", "\u05d0\u00a0", "\t", "\u0915\u2028", "$face\u1680")
        for (sign in signs) {
            val word = sign.repeat(MAX_WORD).take(MAX_WORD)
            assertFalse(sign, ModelText.isSlowByInk("Text first. $word\n$word\u2003$word\u3000$word and after."))
            assertTrue(sign, ModelText.isSlowByInk("Text first. $word- and after."))
        }
        val line = "\u05d0 a ".repeat(MAX_STRETCHES_BY_INK / 2).trim()
        assertFalse(ModelText.isSlowByInk((line + "\n").repeat(10)))
        assertTrue(ModelText.isSlowByInk("Text first.\n$line \u05d0\nAnd after."))
    }

    @Test
    fun aTextFullOfEmojiGoesWithoutTheirPictures() {
        assertFalse(ModelText.hasManyEmoji("$face ".repeat(MAX_EMOJI) + "\u2600\ufe0f".repeat(MAX_EMOJI)))
        assertTrue(ModelText.hasManyEmoji("$face ".repeat(MAX_EMOJI + 1)))
    }

    /** The tests above follow these numbers wherever they are set; past them the layout was measured to take seconds. */
    @Test
    fun theLimitsAreNoHigherThanMeasured() {
        assertTrue(MAX_WORD <= 100 && MAX_STRETCHES_BY_INK <= 100 && MAX_EMOJI <= 500)
        assertTrue(MAX_STRETCHES <= 300 && MAX_LINE <= 10_000)
    }

    @Test(timeout = 30_000)
    fun aVeryLongTextIsCheckedInTimeWithItsLength() {
        val units = listOf(
            "a", "a ", " ", "\n", "a\n", ".", "1 ", "\u05d0", "\u4f1a", face, "a\u05d0", "a\u0661", "\u05d0 1 ", "a \u05d0\n",
            "(a", "[\u202e", "\u2067\u2069a\u05d0", "$face\u05d0", "\r\u05d0"
        )
        val texts = units.map { it to 200_000 } + ("([a\u05d0" to 2_000_000)
        for ((unit, length) in texts) {
            val text = unit.repeat(length / unit.length)
            assertTrue(unit, shown(text).length >= text.length)
            ModelText.isSlowByInk(text)
            ModelText.hasManyEmoji(text)
        }
    }

    /** Every read-only view and page that shows what a model wrote, and every editor of the notes. */
    @Test
    fun whatAModelWroteIsShownThroughModelText() {
        val shown = mapOf(
            "MeetingDetailActivity.kt" to listOf(
                "ModelText.show(summaryView, com.meetily.mobile.notes.MarkdownSpans.render(summary))",
                "ModelText.show(notesInput, m.notes) setNotesMode(",
                "ModelText.show(answerView, entry?.answer ?: getString(R.string.ask_thinking))",
                "ModelText.show(answerView, done.answer)",
                "ModelText.show(text, item.task)",
                "ModelText.show(owner, ownerLine)"
            ),
            "RecordingActivity.kt" to listOf("ModelText.show(body, result)"),
            "AskLibraryActivity.kt" to listOf("ModelText.show(answerView, text)"),
            "DigestActivity.kt" to listOf("ModelText.show(digestView, local)", "ModelText.show(digestView, withNotices)"),
            "PreMeetingBriefActivity.kt" to listOf(
                "ModelText.show(output, result.text)",
                "ModelText.show( findViewById(R.id.briefLastBody),",
                "ModelText.show(text, item.task)",
                "ModelText.show(meta, metaLine)"
            ),
            "FollowUpsActivity.kt" to listOf("ModelText.show(text, item.task)", "ModelText.show(meta, row.meta)"),
            "notes/NotesRenderer.kt" to listOf("ModelText.show(this, text)"),
            "export/MeetingExporter.kt" to listOf(
                "val shown = ModelText.inShortLines(text) val layout = StaticLayout.Builder .obtain(shown, 0, shown.length,"
            )
        )
        for ((file, calls) in shown) for (call in calls) assertTrue("$file: $call", main(file).contains(call))
        assertFalse(main("MeetingDetailActivity.kt").contains("notesInput.setText("))
        for (put in listOf("text = block", "this.text =", ".text = ", "setText(")) {
            assertFalse(put, main("notes/NotesRenderer.kt").contains(put))
        }
    }

    @Test
    fun anEditorKeepsTheTextAsItIs() {
        val source = main("notes/ModelText.kt")
        val show = source.substringAfter("fun show(").substringBefore("fun inShortLines(")
        assertTrue(show.contains("if (Build.VERSION.SDK_INT >= 35 && isSlowByInk(text)) view.useBoundsForWidth = false"))
        assertTrue(
            show.contains("if (hasManyEmoji(text)) (view as? EmojiCompatConfigurationView)?.isEmojiCompatEnabled = false")
        )
        assertTrue(show.contains("view.text = if (view is EditText) text else inShortLines(text)"))
        // The last break first, so that the places of the others stay right.
        val lines = source.substringAfter("fun inShortLines(").substringBefore("fun breaks(")
        assertTrue(lines.contains("val breaks = breaks(text.toString(), MAX_STRETCHES).toList()"))
        assertTrue(lines.contains("for ((at, lineEnd) in breaks.asReversed()) lines.insert(at, lineEnd) return lines"))
    }

    private fun breaks(text: String): List<Int> = ModelText.breaks(text, MAX_STRETCHES).map { it.first }.toList()

    /** [text] as [ModelText.inShortLines] shows it, without the classes of Android. */
    private fun shown(text: String): String {
        val out = StringBuilder(text.length + 16)
        var from = 0
        for ((at, lineEnd) in ModelText.breaks(text, MAX_STRETCHES)) {
            out.append(text, from, at).append(lineEnd)
            from = at
        }
        return out.append(text, from, text.length).toString()
    }

    /** Main code with every run of white space as one space. */
    private fun main(path: String): String =
        listOf("src/main/java/com/meetily/mobile", "app/src/main/java/com/meetily/mobile")
            .map { File(it, path) }.first { it.isFile }.readText().replace(Regex("\\s+"), " ")
}
