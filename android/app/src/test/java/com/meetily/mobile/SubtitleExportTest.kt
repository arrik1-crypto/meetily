package com.meetily.mobile

import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.data.WordStamp
import com.meetily.mobile.export.SubtitleExport
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleExportTest {

    private fun line(
        audioMs: Long?,
        text: String,
        speaker: String? = null,
        words: List<WordStamp>? = null
    ) = TranscriptSegment(
        timestampMs = 1_000L,
        text = text,
        speaker = speaker,
        audioMs = audioMs,
        words = words
    )

    /** Word stamps for [text], one every [stepMs] from [firstMs], relative to the line. */
    private fun timedWords(text: String, firstMs: Long = 0L, stepMs: Long = 300L): List<WordStamp> =
        text.split(" ").mapIndexed { i, word -> WordStamp(firstMs + i * stepMs, word) }

    private fun assertOrdered(cues: List<SubtitleExport.Cue>) {
        var previousEnd = Long.MIN_VALUE
        for (cue in cues) {
            assertTrue("cue ends after it starts: $cue", cue.endMs > cue.startMs)
            assertTrue("cue starts at or after the previous end: $cue", cue.startMs >= previousEnd)
            previousEnd = cue.endMs
        }
    }

    // --- Timestamps -------------------------------------------------------

    @Test
    fun timestamps_srtUsesCommaAndVttUsesDot() {
        assertEquals("00:01:02,345", SubtitleExport.srtTimestamp(62_345L))
        assertEquals("00:01:02.345", SubtitleExport.vttTimestamp(62_345L))
        assertEquals("00:00:00,000", SubtitleExport.srtTimestamp(0L))
        assertEquals("01:00:00.000", SubtitleExport.vttTimestamp(3_600_000L))
    }

    @Test
    fun timestamps_hoursGrowPastTwoDigits() {
        assertEquals("100:00:00,001", SubtitleExport.srtTimestamp(360_000_001L))
        assertEquals("123:04:05.006", SubtitleExport.vttTimestamp(((123L * 60 + 4) * 60 + 5) * 1000 + 6))
    }

    @Test
    fun timestamps_negativeIsZero() {
        assertEquals("00:00:00,000", SubtitleExport.srtTimestamp(-5L))
    }

    // --- Which lines --------------------------------------------------------

    @Test
    fun untimedAndBlankLinesAreLeftOut() {
        val segments = listOf(
            line(null, "typed by hand"),
            line(1_000L, "   "),
            line(2_000L, "spoken")
        )
        assertTrue(SubtitleExport.hasTimedLines(segments))
        assertEquals(1, SubtitleExport.untimedLines(segments))
        val cues = SubtitleExport.cues(segments)
        assertEquals(1, cues.size)
        assertEquals("spoken", cues[0].text)
    }

    @Test
    fun noTimedLines_meansNoSubtitles() {
        val segments = listOf(line(null, "a"), line(null, "b"))
        assertFalse(SubtitleExport.hasTimedLines(segments))
        assertTrue(SubtitleExport.cues(segments).isEmpty())
        assertEquals("", SubtitleExport.srt(emptyList()))
        assertEquals("WEBVTT\n\n", SubtitleExport.vtt(emptyList()))
    }

    // --- Timing ---------------------------------------------------------------

    @Test
    fun shortLine_startsAtFirstWordAndEndsAfterLastWord() {
        val words = listOf(WordStamp(200L, "Hello"), WordStamp(500L, "there"))
        val cues = SubtitleExport.cues(listOf(line(10_000L, "Hello there", words = words)))
        assertEquals(1, cues.size)
        assertEquals(10_200L, cues[0].startMs)
        // Last word at 10 500 plus its tail; at least the minimum display time.
        assertTrue(cues[0].endMs >= 11_100L)
        assertTrue(cues[0].endMs >= cues[0].startMs + SubtitleExport.MIN_CUE_MS)
    }

    @Test
    fun estimatedEnd_isCutAtTheNextLine() {
        val long = "a fairly long sentence that would take a good few seconds to say out loud"
        val cues = SubtitleExport.cues(listOf(line(0L, long), line(1_500L, "next")))
        assertOrdered(cues)
        val firstLineEnd = cues.filter { it.startMs < 1_500L }.maxOf { it.endMs }
        assertTrue(firstLineEnd <= 1_500L)
        assertEquals(1_500L, cues.last().startMs)
    }

    @Test
    fun linesStartingTogether_neverOverlapOrRunBackwards() {
        val cues = SubtitleExport.cues(
            listOf(line(5_000L, "first"), line(5_000L, "second"), line(4_000L, "earlier"))
        )
        assertEquals(listOf("earlier", "first", "second"), cues.map { it.text })
        assertOrdered(cues)
    }

    @Test
    fun cuesAreSortedByAudioTimeNotTranscriptOrder() {
        val cues = SubtitleExport.cues(listOf(line(9_000L, "later"), line(1_000L, "sooner")))
        assertEquals(listOf("sooner", "later"), cues.map { it.text })
    }

    // --- Splitting ------------------------------------------------------------

    @Test
    fun longLineWithWordTimings_splitsAtWordsUsingTheirTimes() {
        val text = (1..40).joinToString(" ") { "word$it" }
        val words = timedWords(text, firstMs = 100L, stepMs = 400L)
        val cues = SubtitleExport.cues(listOf(line(60_000L, text, words = words)))
        assertTrue(cues.size > 1)
        assertOrdered(cues)
        // Nothing lost, nothing repeated, nothing cut inside a word.
        assertEquals(text, cues.joinToString(" ") { it.text })
        for (cue in cues) {
            assertTrue(cue.text.length <= SubtitleExport.MAX_CUE_CHARS)
            assertTrue(cue.endMs - cue.startMs <= SubtitleExport.MAX_CUE_MS)
            // Each cue starts exactly when its first word does.
            val firstWord = cue.text.substringBefore(' ')
            val stamp = words.first { it.text == firstWord }
            assertEquals(60_000L + stamp.ms, cue.startMs)
        }
        assertEquals(60_100L, cues.first().startMs)
    }

    @Test
    fun longLineWithoutWordTimings_sharesTimeByLength() {
        val text = "This is the first sentence of a long line. " +
            "It keeps going with a second sentence that adds more words. " +
            "And a third one to make sure it has to be cut more than once."
        val cues = SubtitleExport.cues(listOf(line(0L, text)))
        assertTrue(cues.size >= 2)
        assertOrdered(cues)
        assertEquals(text.trim(), cues.joinToString(" ") { it.text })
        for (cue in cues) assertTrue(cue.text.length <= SubtitleExport.MAX_CUE_CHARS)
        // Proportional: later pieces start later, from the line's own start.
        assertEquals(0L, cues.first().startMs)
        assertTrue(cues.zipWithNext().all { (a, b) -> b.startMs > a.startMs })
    }

    @Test
    fun longLine_prefersSentenceEnds() {
        val text = "We agreed to ship the update next week. " +
            "Maria will write the release notes and send them round by Friday."
        val cues = SubtitleExport.cues(listOf(line(0L, text)))
        assertEquals(2, cues.size)
        assertEquals("We agreed to ship the update next week.", cues[0].text)
    }

    @Test
    fun speakerName_shrinksTheRoomLeftForText() {
        val text = (1..30).joinToString(" ") { "w$it" }
        val speaker = "Alexandra Featherstonehaugh"
        val cues = SubtitleExport.cues(listOf(line(0L, text, speaker = speaker)))
        for (cue in cues) {
            assertEquals(speaker, cue.speaker)
            assertTrue("$speaker: ${cue.text}".length <= SubtitleExport.MAX_CUE_CHARS)
        }
    }

    @Test
    fun editedLineWithWordsMissingFromText_stillTimesEveryWord() {
        // "Jon" was corrected to "John"; its stamp no longer matches.
        val words = listOf(WordStamp(0L, "Ask"), WordStamp(300L, "Jon"), WordStamp(600L, "today"))
        val cues = SubtitleExport.cues(listOf(line(1_000L, "Ask John today", words = words)))
        assertEquals(1, cues.size)
        assertEquals("Ask John today", cues[0].text)
        assertEquals(1_000L, cues[0].startMs)
    }

    // --- Writing ----------------------------------------------------------------

    @Test
    fun srt_usesCrlfNumbersAndSpeakerPrefix() {
        val cues = listOf(
            SubtitleExport.Cue(1_000L, 2_500L, "Hello", "Ana"),
            SubtitleExport.Cue(3_000L, 4_000L, "Hi", null)
        )
        val srt = SubtitleExport.srt(cues)
        assertEquals(
            "1\r\n00:00:01,000 --> 00:00:02,500\r\nAna: Hello\r\n\r\n" +
                "2\r\n00:00:03,000 --> 00:00:04,000\r\nHi\r\n\r\n",
            srt
        )
        assertFalse(srt.replace("\r\n", "").contains('\n'))
    }

    @Test
    fun srt_wrapsIntoTwoRowsAndDefusesArrows() {
        val text = "this cue is long enough that it has to go over two rows --> see"
        val srt = SubtitleExport.srt(listOf(SubtitleExport.Cue(0L, 5_000L, text, null)))
        val rows = srt.split("\r\n")
        assertEquals("00:00:00,000 --> 00:00:05,000", rows[1])
        assertTrue(rows[2].length <= SubtitleExport.MAX_LINE_CHARS)
        assertTrue(rows[3].length <= SubtitleExport.MAX_LINE_CHARS)
        assertEquals("", rows[4])
        assertFalse(rows[2].contains("-->") || rows[3].contains("-->"))
    }

    @Test
    fun srt_noRunOfDashesLeavesAnArrow() {
        // Taking "-->" out of "--->" once left "-->" standing.
        val arrows = listOf("-->", "--->", "---->", "---------->", "-->-->", "--->--->", "-- -->")
        for (arrow in arrows) {
            val text = "so this is the end of the cue 00:00:01,000 $arrow 00:00:09,000 and a forged one"
            val srt = SubtitleExport.srt(listOf(SubtitleExport.Cue(0L, 5_000L, text, "A $arrow B")))
            val rows = srt.split("\r\n")
            assertEquals("00:00:00,000 --> 00:00:05,000", rows[1])
            assertTrue(arrow, rows.drop(2).none { it.contains("-->") })
            assertTrue(arrow, rows.drop(2).any { it.contains("->") })
        }
        val srt = SubtitleExport.srt(
            listOf(SubtitleExport.Cue(0L, 5_000L, "00:00:01,000 ---> 00:00:09,000 x", null))
        )
        assertEquals("1\r\n00:00:00,000 --> 00:00:05,000\r\n00:00:01,000 -> 00:00:09,000 x\r\n\r\n", srt)
        // One dash and ">" was never an arrow, and is not made into less.
        assertTrue(
            SubtitleExport.srt(listOf(SubtitleExport.Cue(0L, 5_000L, "a -> b", null))).contains("\r\na -> b\r\n")
        )
    }

    @Test
    fun srt_findsEveryArrowThePlainPatternFound() {
        val random = Random(11)
        repeat(20_000) {
            val text = String(CharArray(1 + random.nextInt(12)) { "-->a "[random.nextInt(5)] }).trim()
            if (text.isEmpty()) return@repeat
            val row = text.replace(Regex("\\s+"), " ").replace(Regex("-{2,}>"), "->")
            assertEquals(
                "1\r\n00:00:00,000 --> 00:00:01,000\r\n$row\r\n\r\n",
                SubtitleExport.srt(listOf(SubtitleExport.Cue(0L, 1_000L, text, null)))
            )
        }
    }

    @Test(timeout = 20_000)
    fun srt_readsAVeryLongRunOfDashesOnce() {
        val dashes = "-".repeat(100_000)
        for (cue in listOf(
            SubtitleExport.Cue(0L, 1_000L, dashes, null),
            SubtitleExport.Cue(0L, 1_000L, "word", dashes),
            SubtitleExport.Cue(0L, 1_000L, "$dashes>", dashes)
        )) {
            assertTrue(SubtitleExport.srt(listOf(cue)).contains(if (cue.text.endsWith(">")) "->" else "-".repeat(50_000)))
        }
    }

    @Test
    fun aLineThatFillsTheSecondRowUnderALongName_staysOneCue() {
        // "Name:" fills the first row, the words the second, with the space between them dropped.
        val name = "n".repeat(20) + " " + "m".repeat(20)
        val words = "word ".repeat(8) + "go"
        val cues = SubtitleExport.cues(listOf(line(0L, words, speaker = name)))
        assertEquals(listOf(words), cues.map { it.text })
        assertEquals(listOf(42, 42), SubtitleExport.wrap("$name: $words").map { it.length })
        assertTrue(SubtitleExport.srt(cues).contains("$name:\r\n$words\r\n"))
    }

    @Test(timeout = 20_000)
    fun aNameTooLongForARow_costsItsLengthOnceNotOncePerWord() {
        // Only a file from elsewhere holds such a name; its lines still come out, a word to a cue.
        val name = "a".repeat(100_000)
        val cues = SubtitleExport.cues(listOf(line(0L, "word ".repeat(2_000).trim(), speaker = name)))
        assertEquals(2_000, cues.size)
        assertOrdered(cues)
        // It stands on every cue, so the file would grow with both lengths multiplied.
        assertTrue(cues.all { it.text == "word" && it.speaker == "a".repeat(100) })
        assertTrue(SubtitleExport.srt(cues).length < 400_000)
        // A name that long and no longer is written whole, and no character is cut in two.
        val whole = "Dr " + "b".repeat(97)
        assertEquals(whole, SubtitleExport.cues(listOf(line(0L, "word", speaker = whole))).single().speaker)
        // One of ordinary length stands as it is, a flag made of invisible marks included.
        val flag = "Sam \uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F"
        assertEquals(flag, SubtitleExport.cues(listOf(line(0L, "word", speaker = flag))).single().speaker)
        val pictures = "\uD83D\uDE00".repeat(60)
        val other = "c" + pictures
        assertEquals("c" + pictures.take(98), SubtitleExport.cues(listOf(line(0L, "word", speaker = other))).single().speaker)
    }

    @Test(timeout = 20_000)
    fun wrap_looksUpWhereARunEndsOnce() {
        val run = "a".repeat(1_500_000)
        assertEquals(listOf(750_000, 750_000), SubtitleExport.wrap(run).map { it.length })
        // Where runs and spaces mix each run's own length still decides, before a space and after one.
        val link = "https://example.com/" + "x".repeat(40)
        assertEquals(listOf(32, 32), SubtitleExport.wrap("see $link").map { it.length })
        assertEquals(listOf(31, 32), SubtitleExport.wrap("$link ok").map { it.length })
        assertEquals(listOf("a".repeat(20), "b".repeat(42)), SubtitleExport.wrap("a".repeat(20) + " " + "b".repeat(42)))
    }

    @Test
    fun vtt_hasHeaderVoiceTagsAndEscapes() {
        val cues = listOf(
            SubtitleExport.Cue(61_000L, 62_000L, "Tom & Jerry <3", "R&D <lead>"),
            SubtitleExport.Cue(62_000L, 63_000L, "no speaker", null)
        )
        val vtt = SubtitleExport.vtt(cues)
        assertTrue(vtt.startsWith("WEBVTT\n\n"))
        assertTrue(vtt.contains("00:01:01.000 --> 00:01:02.000\n<v R&amp;D &lt;lead&gt;>Tom &amp; Jerry &lt;3\n\n"))
        assertTrue(vtt.contains("00:01:02.000 --> 00:01:03.000\nno speaker\n\n"))
        assertFalse(vtt.contains("\r"))
    }

    @Test
    fun vtt_voiceTagOnFirstRowOnly() {
        val text = "a cue that is long enough to need a second row of text here"
        val vtt = SubtitleExport.vtt(listOf(SubtitleExport.Cue(0L, 4_000L, text, "Bo")))
        val rows = vtt.split("\n")
        assertTrue(rows[3].startsWith("<v Bo>"))
        assertFalse(rows[4].contains("<v"))
    }

    @Test
    fun wrap_balancesRowsAndNeverBreaksWords() {
        assertEquals(listOf("short"), SubtitleExport.wrap("short"))
        val rows = SubtitleExport.wrap("one two three four five six seven eight nine ten eleven")
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.length <= SubtitleExport.MAX_LINE_CHARS })
        assertEquals("one two three four five six seven eight nine ten eleven", rows.joinToString(" "))
        // A run with no space and no other place to cut is halved rather than left one long row.
        assertEquals(listOf("x".repeat(30), "x".repeat(30)), SubtitleExport.wrap("x".repeat(60)))
        // Words that each fit a row are never cut, even when no space leaves both rows short enough.
        val words = List(5) { "abcdefghij" }.joinToString(" ")
        val tight = SubtitleExport.wrap(words, 20)
        assertEquals(2, tight.size)
        assertEquals(words, tight.joinToString(" "))
        assertTrue(tight.all { row -> row.split(" ").all { it == "abcdefghij" } })
    }

    @Test
    fun wrap_cutsUnspacedTextBetweenCharactersNotBeforePunctuation() {
        // 45 characters, no space; the first of the two even cuts would put "。" first on row two.
        val text = "あ".repeat(22) + "。" + "い".repeat(22)
        val rows = SubtitleExport.wrap(text)
        assertEquals(listOf("あ".repeat(22) + "。", "い".repeat(22)), rows)
    }

    @Test
    fun wrap_keepsThaiMarksWithTheirLetters() {
        // Each "กิ" is a consonant and a vowel mark; the exact middle falls between them.
        val text = "กิ".repeat(25)
        val rows = SubtitleExport.wrap(text)
        assertEquals(2, rows.size)
        assertEquals(text, rows.joinToString(""))
        assertTrue(rows.all { it.length <= SubtitleExport.MAX_LINE_CHARS })
        assertFalse(rows[1].startsWith("ิ"))
    }

    @Test
    fun fitsTwoRows_needsACutThatLeavesBothRowsShortEnough() {
        assertTrue(SubtitleExport.fitsTwoRows("short"))
        assertTrue(SubtitleExport.fitsTwoRows("one two three four five six seven eight nine ten eleven"))
        // 83 characters, but the best space still leaves a row of 47.
        assertFalse(SubtitleExport.fitsTwoRows(List(7) { "abcdefghijk" }.joinToString(" ")))
    }

    // --- Lengths a row can hold ------------------------------------------------

    private fun srtRows(srt: String): List<String> =
        srt.split("\r\n").filter { it.isNotEmpty() && !it.contains(" --> ") && it.toIntOrNull() == null }

    @Test
    fun cueText_alwaysWrapsIntoRowsOfAtMost42() {
        val text = List(7) { "abcdefghijk" }.joinToString(" ")
        for (speaker in listOf(null, "Ana", "Alexandra Featherstonehaugh")) {
            val cues = SubtitleExport.cues(listOf(line(0L, text, speaker = speaker)))
            assertEquals(text, cues.joinToString(" ") { it.text })
            val rows = srtRows(SubtitleExport.srt(cues))
            assertTrue("$speaker: $rows", rows.all { it.length <= SubtitleExport.MAX_LINE_CHARS })
            val vttRows = SubtitleExport.vtt(cues).split("\n")
                .filter { it.isNotEmpty() && it != "WEBVTT" && !it.contains(" --> ") }
                .map { it.replace(Regex("^<v [^>]*>"), "") }
            assertTrue("$speaker: $vttRows", vttRows.all { it.length <= SubtitleExport.MAX_LINE_CHARS })
        }
    }

    // --- Scripts without spaces -------------------------------------------------

    @Test
    fun unspacedLineWithWordTimings_isCutAtItsWords() {
        // 40 timed words of Japanese, one every 600 ms: 24 s and 120 characters with no space.
        val words = (0 until 40).map { WordStamp(it * 600L, "会議で") }
        val text = words.joinToString("") { it.text }
        val cues = SubtitleExport.cues(listOf(line(10_000L, text, words = words)))
        assertTrue(cues.size >= 4)
        assertOrdered(cues)
        // Nothing lost, nothing added: no spaces between the pieces.
        assertEquals(text, cues.joinToString("") { it.text })
        assertTrue(cues.none { it.text.contains(' ') })
        for (cue in cues) {
            assertTrue(cue.endMs - cue.startMs <= SubtitleExport.MAX_CUE_MS)
            assertTrue(SubtitleExport.fitsTwoRows(cue.text))
            // Each cue starts with a word, at that word's time.
            assertTrue(cue.text.startsWith("会議で"))
            assertEquals(0L, (cue.startMs - 10_000L) % 600L)
        }
        // The speech is covered to its end rather than cut off after 7 s.
        assertTrue(cues.last().endMs >= 10_000L + 39 * 600L)
        assertTrue(srtRows(SubtitleExport.srt(cues)).all { it.length <= SubtitleExport.MAX_LINE_CHARS })
    }

    @Test
    fun unspacedLineWithoutWordTimings_isCutBetweenCharacters() {
        val text = "我们今天讨论了新的项目计划。".repeat(8)
        val cues = SubtitleExport.cues(listOf(line(0L, text)))
        assertTrue(cues.size > 1)
        assertOrdered(cues)
        assertEquals(text, cues.joinToString("") { it.text })
        for (cue in cues) {
            assertTrue(SubtitleExport.fitsTwoRows(cue.text))
            assertFalse(cue.text.startsWith("。"))
        }
    }

    @Test
    fun wordsWithoutATime_arePlacedBetweenTheirTimedNeighbours() {
        val words = listOf(WordStamp(0L, "one"), WordStamp(10_000L, "three"), WordStamp(40_000L, "six"))
        val times = mapOf(
            "one" to 0L, "two" to 5_000L, "three" to 10_000L, "four" to 20_588L, "five" to 29_411L, "(six)" to 40_000L
        )
        val cues = SubtitleExport.cues(listOf(line(2_000L, times.keys.joinToString(" "), words = words)))
        assertEquals(times.toList(), cues.map { it.text to it.startMs - 2_000L })
    }

    @Test(timeout = 20_000)
    fun aVeryLongLineWithATimeForEveryCharacter_takesTimeWithItsLength() {
        val words = List(300_000) { WordStamp(it * 200L, "会") }
        val text = words.joinToString("") { it.text }
        val cues = SubtitleExport.cues(listOf(line(0L, text, words = words)))
        assertEquals(text, cues.joinToString("") { it.text })
        var at = 0
        for (cue in cues) {
            assertEquals(at * 200L, cue.startMs)
            at += cue.text.length
        }
    }

    @Test
    fun spacedLineWithAStrayWordStamp_isNotCutInsideAWord() {
        // An edit left a stamp ("ohn") that is found inside "John".
        val words = listOf(WordStamp(0L, "Ask"), WordStamp(300L, "ohn"), WordStamp(600L, "today"))
        val text = "Ask John today " + (1..20).joinToString(" ") { "word$it" }
        val cues = SubtitleExport.cues(listOf(line(0L, text, words = words)))
        assertEquals(text, cues.joinToString(" ") { it.text })
        assertTrue(cues.none { it.text.startsWith("ohn") })
    }

    @Test
    fun endToEnd_fromSegmentsToBothFormats() {
        val segments = listOf(
            line(0L, "Good morning everyone", speaker = "Ana", words = timedWords("Good morning everyone")),
            line(2_000L, "Morning", speaker = "Ben")
        )
        val cues = SubtitleExport.cues(segments)
        val srt = SubtitleExport.srt(cues)
        val vtt = SubtitleExport.vtt(cues)
        assertTrue(srt.startsWith("1\r\n00:00:00,000 --> "))
        assertTrue(srt.contains("Ana: Good morning everyone\r\n"))
        assertTrue(srt.contains("2\r\n00:00:02,000 --> "))
        assertTrue(vtt.contains("<v Ana>Good morning everyone\n"))
        assertTrue(vtt.contains("<v Ben>Morning\n"))
    }
}
