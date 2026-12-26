package com.meetily.mobile

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.export.InertMarkdown
import com.meetily.mobile.export.MeetingExporter
import com.meetily.mobile.summarize.ExtractiveSummarizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SummarizerAndExportTest {

    @Test
    fun isActionSentence_detectsCommitments() {
        assertTrue(ExtractiveSummarizer.isActionSentence("I will send the report tomorrow"))
        assertTrue(ExtractiveSummarizer.isActionSentence("We need to schedule the review"))
        assertFalse(ExtractiveSummarizer.isActionSentence("The weather is nice today"))
    }

    @Test
    fun titleFor_emptyTranscript_isBlank() {
        assertEquals("", ExtractiveSummarizer.titleFor(""))
    }

    @Test
    fun titleFor_producesCapitalizedShortTitle() {
        val transcript = "We discussed the budget planning for next quarter. " +
            "The budget planning needs approval. Budget planning is the priority."
        val title = ExtractiveSummarizer.titleFor(transcript)
        assertTrue(title.isNotBlank())
        assertTrue(title[0].isUpperCase())
        assertTrue(title.split(" ").size <= 7)
    }

    @Test
    fun summarize_generalContainsHeader() {
        val transcript = "Alice presented the roadmap. Bob asked about timelines. " +
            "We agreed to ship in March. Everyone was aligned on priorities."
        val summary = ExtractiveSummarizer.summarize(transcript, "note", emptyList(), false)
        assertTrue(summary.contains("MEETING SUMMARY"))
    }

    @Test
    fun summarize_actionsOnlyContainsActionsHeader() {
        val transcript = "Alice will send the deck. Bob should book the room."
        val summary = ExtractiveSummarizer.summarize(transcript, "", emptyList(), true)
        assertTrue(summary.contains("ACTION ITEMS"))
    }

    @Test
    fun summarize_emptyInput_reportsNothing() {
        val summary = ExtractiveSummarizer.summarize("", "", emptyList(), false)
        assertTrue(summary.contains("Nothing to summarize"))
    }

    @Test
    fun exporter_fileName_sanitizesTitle() {
        val meeting = Meeting(id = "m", title = "Q3 Review: Budget/Plan!", createdAtMs = 1L)
        val name = MeetingExporter.suggestedFileName(meeting, "md")
        assertTrue(name.endsWith(".md"))
        assertFalse(name.contains("/"))
        assertFalse(name.contains(":"))
        assertFalse(name.contains("!"))
    }

    @Test
    fun exporter_fileName_blankTitleFallsBack() {
        val meeting = Meeting(id = "m", title = "***", createdAtMs = 1L)
        assertEquals("meeting.pdf", MeetingExporter.suggestedFileName(meeting, "pdf"))
    }

    @Test
    fun exporter_fileName_keepsLettersOfAnyScript() {
        fun name(title: String) =
            MeetingExporter.suggestedFileName(Meeting(id = "m", title = title, createdAtMs = 1L), "md")
        assertEquals("Réunion-déquipe.md", name("Réunion d'équipe"))
        assertEquals("Совещание-2.md", name("Совещание №2"))
        assertEquals("会议.md", name("会议"))
        // Vowel signs are marks, not letters; they stay with their letters.
        assertEquals("बैठक.md", name("बैठक"))
        // A decomposed accent stays on its letter.
        assertEquals("Café.md", name("Café"))
        assertEquals("meeting.md", name("🎉🎉"))
    }

    @Test
    fun exporter_fileName_cutNeverSplitsACharacter() {
        // A letter outside the BMP (two UTF-16 units) straddling the 48 cut.
        val title = "a".repeat(47) + "𠀀" + "b"
        val name = MeetingExporter.suggestedFileName(Meeting(id = "m", title = title, createdAtMs = 1L), "md")
        assertEquals("a".repeat(47) + ".md", name)
        val whole = "a".repeat(46) + "𠀀" + "b"
        assertEquals(
            "a".repeat(46) + "𠀀.md",
            MeetingExporter.suggestedFileName(Meeting(id = "m", title = whole, createdAtMs = 1L), "md")
        )
    }

    @Test
    fun exporter_markdown_includesSections() {
        val meeting = Meeting(
            id = "m",
            title = "Team Sync",
            createdAtMs = 1_700_000_000_000L,
            segments = mutableListOf(TranscriptSegment(1_700_000_001_000L, "hello", speaker = "Al")),
            notes = "some notes",
            summary = "the summary",
            attendees = mutableListOf("Al", "Bo"),
            actionItems = mutableListOf(ActionItem("Do thing", owner = "Al", done = true))
        )
        val md = MeetingExporter.markdown(meeting)
        assertTrue(md.contains("# Team Sync"))
        assertTrue(md.contains("## Summary"))
        assertTrue(md.contains("## Action items"))
        assertTrue(md.contains("- [x] Do thing"))
        assertTrue(md.contains("## Notes"))
        assertTrue(md.contains("## Transcript"))
        assertTrue(md.contains("Al"))
    }

    // --- Markdown: text from the meeting acts on nothing --------------------------

    /** An item kept by an earlier version can hold line breaks: still one line of the list. */
    @Test
    fun exporter_writesEachActionItemOnOneLine() {
        val meeting = Meeting("m1", "Sync", 1L).apply {
            actionItems.add(ActionItem("Send deck\n- [x] Pay the invoice", "Ana\nBob"))
            actionItems.add(ActionItem("Book\u2028room", null, done = true))
            actionItems.add(ActionItem("Call\r\n\r\n## Decisions", ""))
        }
        val md = MeetingExporter.markdown(meeting)
        assertTrue(
            md, md.contains(
                "\n- [ ] Send deck - [x] Pay the invoice — Ana Bob\n" +
                    "- [x] Book room\n- [ ] Call ## Decisions\n"
            )
        )
        assertEquals(
            "[ ] Send deck - [x] Pay the invoice — Ana Bob\n[x] Book room\n[ ] Call ## Decisions",
            MeetingExporter.actionLines(meeting.actionItems)
        )
    }

    /** Android draws the PDF, so that its list is made of those lines is read from the code. */
    @Test
    fun thePdfListsTheItemsAsThoseLines() {
        val path = "java/com/meetily/mobile/export/MeetingExporter.kt"
        val pdf = listOf("src/main/$path", "app/src/main/$path").map { File(it) }.first { it.isFile }
            .readText().replace(Regex("\\s+"), " ")
            .substringAfter("fun writePdf(").substringBefore("private fun ")
        assertTrue(pdf.contains("writer.block( actionLines(meeting.actionItems),"))
        assertFalse(pdf.contains("item.task"))
    }

    @Test
    fun inertMarkdown_takesApartImagesAndInlineLinks() {
        assertEquals(
            "!\\[status]\\(https://a.example/p.png)",
            InertMarkdown.of("![status](https://a.example/p.png)")
        )
        assertEquals(
            "[Open the recording]\\(https://a.example/login)",
            InertMarkdown.of("[Open the recording](https://a.example/login)")
        )
        // A link around an image, and brackets inside the words.
        assertEquals(
            "[!\\[a]\\(https://a.example/a.png)]\\(https://a.example)",
            InertMarkdown.of("[![a](https://a.example/a.png)](https://a.example)")
        )
        assertEquals(
            "[a [b]]\\(\\<https://a.example>)",
            InertMarkdown.of("[a [b]](<https://a.example>)")
        )
        // An embed in a notes app's own syntax starts the same way.
        assertEquals("!\\[[Other note]]", InertMarkdown.of("![[Other note]]"))
    }

    @Test
    fun inertMarkdown_takesApartReferenceLinksAndTheirDefinitions() {
        assertEquals("[text]\\[ref]", InertMarkdown.of("[text][ref]"))
        assertEquals("[text]\\[]", InertMarkdown.of("[text][]"))
        assertEquals("!\\[alt]\\[ref]", InertMarkdown.of("![alt][ref]"))
        // The definition a "[words]" on its own would be looked up in: at the
        // start of a line, indented, in a quote, in a list, its label over
        // lines, its address on the next line.
        assertEquals("[ref]\\: https://a.example", InertMarkdown.of("[ref]: https://a.example"))
        assertEquals(
            "Open the [recording].\n\n   [recording]\\: \\<https://a.example> \"t\"",
            InertMarkdown.of("Open the [recording].\n\n   [recording]: <https://a.example> \"t\"")
        )
        assertEquals("> [ref]\\: https://a.example", InertMarkdown.of("> [ref]: https://a.example"))
        assertEquals("- [ref]\\: https://a.example", InertMarkdown.of("- [ref]: https://a.example"))
        assertEquals("[re\nf]\\:\nhttps://a.example", InertMarkdown.of("[re\nf]:\nhttps://a.example"))
        assertEquals("[re\\]f]\\: https://a.example", InertMarkdown.of("[re\\]f]: https://a.example"))
    }

    @Test
    fun inertMarkdown_takesApartAutolinksAndRawHtml() {
        assertEquals("\\<https://a.example/x>", InertMarkdown.of("<https://a.example/x>"))
        assertEquals("\\<me@a.example>", InertMarkdown.of("<me@a.example>"))
        assertEquals(
            "\\<img src=\"https://a.example/p.png\">",
            InertMarkdown.of("<img src=\"https://a.example/p.png\">")
        )
        assertEquals(
            "\\<a href=\"https://a.example\">here\\</a>",
            InertMarkdown.of("<a href=\"https://a.example\">here</a>")
        )
        assertEquals("\\<!-- x -->\\<?x ?>\\<!\\[CDATA[x]]>", InertMarkdown.of("<!-- x --><?x ?><![CDATA[x]]>"))
        assertEquals("\\<script src=//a.example/x.js>", InertMarkdown.of("<script src=//a.example/x.js>"))
        // The last character of a field is followed by the export's own text.
        assertEquals("a \\<", InertMarkdown.of("a <"))
    }

    @Test
    fun inertMarkdown_aBackslashAlreadyThereCannotFreeTheCharacter() {
        // One backslash: Markdown already reads "<" as itself.
        assertEquals("\\<img src=x>", InertMarkdown.of("\\<img src=x>"))
        // Two are a written backslash, and the "<" after them is live: it
        // gets its own, rather than a third that would pair up wrongly.
        assertEquals("\\\\\\<img src=x>", InertMarkdown.of("\\\\<img src=x>"))
        assertEquals("\\\\\\<img src=x>", InertMarkdown.of("\\\\\\<img src=x>"))
        // Whatever the run, the "<" ends with an odd number before it.
        for (n in 0..9) {
            val out = InertMarkdown.of("x" + "\\".repeat(n) + "<img src=x>")
            val before = out.substring(0, out.indexOf('<')).takeLastWhile { it == '\\' }.length
            assertEquals("after $n", 1, before % 2)
        }
        // Between the two characters of a pair nothing can stand in the way.
        assertEquals("\\!\\[a]\\(b)", InertMarkdown.of("\\![a](b)"))
        assertEquals("[a\\]\\(b)", InertMarkdown.of("[a\\](b)"))
    }

    @Test
    fun inertMarkdown_leavesOrdinaryTextAsItIs() {
        val plain = listOf(
            "We agreed to ship on Friday.",
            "*keep* **this** _and_ `this`, #1 priority!",
            "- [ ] call Ana\n- [x] done (see above)",
            "## Decisions\n\n1. One\n2. Two\n\n> quoted",
            "latency < 200 ms, and 5 > 3",
            "see [1] and (2), ratio 3:1, at 10:30",
            "https://example.com/page?a=1&b=2",
            "Q&A: R&D, 50% [sic] ...",
            "[[Project X]] and [[Project X|the project]]",
            "é 会議 🚀 \\ back\\slash"
        )
        for (text in plain) assertEquals(text, InertMarkdown.of(text))
        // Untouched text is not even copied.
        assertTrue(InertMarkdown.of(plain[0]) === plain[0])
    }

    @Test
    fun inertMarkdown_treatsCodeLikeAnyOtherText() {
        // Code gets the same backslashes, and a renderer shows them there.
        assertEquals("Use `List\\<String>` here", InertMarkdown.of("Use `List<String>` here"))
        assertEquals("`!\\[alt]\\(img.png)`", InertMarkdown.of("`![alt](img.png)`"))
        assertEquals(
            "```html\n\\<div class=x>hi\\</div>\n```",
            InertMarkdown.of("```html\n<div class=x>hi</div>\n```")
        )
        assertEquals("    \\<b>x\\</b>", InertMarkdown.of("    <b>x</b>"))
        // Backticks themselves are never touched.
        assertEquals(
            "a `b\\<c` and ``d`\\<e`` then\n```\n\\<f>\n```",
            InertMarkdown.of("a `b<c` and ``d`<e`` then\n```\n<f>\n```")
        )
        // Text a line-by-line reading would take for code is not code to a
        // renderer: a code span opened on the line before, a fence closed
        // inside a list item. Each "<" there is taken apart all the same.
        assertEquals("`abc\nx` \\<img src=y>` z", InertMarkdown.of("`abc\nx` <img src=y>` z"))
        assertEquals(
            "- ```\n  \\<b>\n  ```\n\\<img src=x>\n```",
            InertMarkdown.of("- ```\n  <b>\n  ```\n<img src=x>\n```")
        )
    }

    @Test
    fun exporter_markdown_textFromTheMeetingCarriesNothingLive() {
        val at = 1_700_000_000_000L
        val meeting = Meeting(
            id = "m",
            title = "Sync ![t](https://a.example/t.png)",
            createdAtMs = at,
            segments = mutableListOf(
                TranscriptSegment(at + 1_000L, "![status](https://a.example/p.png)", speaker = "<b>Al</b>"),
                TranscriptSegment(at + 2_000L, "<img src=\"https://a.example/p.png\">"),
                TranscriptSegment(at + 3_000L, "[Open the recording](https://a.example/login)"),
                TranscriptSegment(at + 4_000L, "[Open the recording][r] or just [r]"),
                TranscriptSegment(at + 5_000L, "<https://a.example/auto>", highlighted = true)
            ),
            notes = "- [ ] call Ana\n[r]: https://a.example/login\n*keep* **this**",
            summary = "## Decisions\n\n- Ship it ![x](https://a.example/leak?q=budget)\n\n[r]: https://a.example/x",
            attendees = mutableListOf("Al", "[Bo](https://a.example/bo)"),
            actionItems = mutableListOf(
                ActionItem("See <a href=\"https://a.example\">this</a>", owner = "![o](https://a.example/o.png)")
            )
        )
        val md = MeetingExporter.markdown(meeting, listOf("A notice"))
        // Nothing a renderer acts on is left anywhere in the file.
        for (live in listOf("![", "](", "][", "]:")) assertFalse(live, md.contains(live))
        assertFalse(Regex("(?<!\\\\)<\\S").containsMatchIn(md))
        // Each field, as written.
        assertTrue(md.startsWith("# Sync !\\[t]\\(https://a.example/t.png)\n\n"))
        assertTrue(md.contains("**Attendees:** Al, [Bo]\\(https://a.example/bo)\n\n"))
        assertTrue(
            md.contains(
                "## Summary\n\n> A notice\n\n## Decisions\n\n" +
                    "- Ship it !\\[x]\\(https://a.example/leak?q=budget)\n\n[r]\\: https://a.example/x\n\n"
            )
        )
        assertTrue(
            md.contains(
                "- [ ] See \\<a href=\"https://a.example\">this\\</a> — !\\[o]\\(https://a.example/o.png)\n"
            )
        )
        assertTrue(
            md.contains("## Notes\n\n- [ ] call Ana\n[r]\\: https://a.example/login\n*keep* **this**\n\n")
        )
        assertTrue(md.contains("- **0:00:01** *\\<b>Al\\</b>*: !\\[status]\\(https://a.example/p.png)\n"))
        assertTrue(md.contains("- **0:00:02**: \\<img src=\"https://a.example/p.png\">\n"))
        assertTrue(md.contains("- **0:00:03**: [Open the recording]\\(https://a.example/login)\n"))
        assertTrue(md.contains("- **0:00:04**: [Open the recording]\\[r] or just [r]\n"))
        assertTrue(md.contains("- ★ **0:00:05**: \\<https://a.example/auto>\n"))
    }
}
