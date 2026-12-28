package com.meetily.mobile

import com.meetily.mobile.data.TranscriptReconcile
import com.meetily.mobile.data.TranscriptResume
import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.data.WordStamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The accuracy check compares two transcripts of the same audio. Getting the
 * alignment wrong would either drown the user in false differences or hide
 * real ones, so the block grouping and the merge are pinned here.
 */
class TranscriptReconcileTest {

    private fun seg(
        audioMs: Long,
        text: String,
        speaker: String? = null,
        highlighted: Boolean = false
    ) = TranscriptSegment(
        timestampMs = 1_000_000L + audioMs,
        text = text,
        speaker = speaker,
        highlighted = highlighted,
        audioMs = audioMs
    )

    @Test
    fun normalize_ignoresCasePunctuationAndSpacing() {
        assertEquals(
            TranscriptReconcile.normalize("Hello,  there!"),
            TranscriptReconcile.normalize("hello there")
        )
        assertEquals(
            TranscriptReconcile.normalize("don't"),
            TranscriptReconcile.normalize("dont")
        )
    }

    @Test
    fun identicalWordsAgreeDespitePunctuation() {
        val current = listOf(seg(0, "Hello there"), seg(5_000, "How are you"))
        val fresh = listOf(seg(0, "hello, there."), seg(5_000, "How are you?"))
        val blocks = TranscriptReconcile.align(current, fresh)
        assertEquals(2, blocks.size)
        assertTrue(TranscriptReconcile.differences(blocks).isEmpty())
    }

    @Test
    fun realWordChangeIsADifference() {
        val current = listOf(seg(0, "Meet Dr. Chen on Tuesday"))
        val fresh = listOf(seg(0, "Meet Dr. Chan on Tuesday"))
        val diffs = TranscriptReconcile.differences(
            TranscriptReconcile.align(current, fresh)
        )
        assertEquals(1, diffs.size)
        assertTrue(diffs[0].currentText.contains("Chen"))
        assertTrue(diffs[0].freshText.contains("Chan"))
    }

    @Test
    fun linesWithoutAnAudioOffsetAnchorOnTheMeetingStart() {
        // System-recognizer meetings carry no audioMs. Anchoring on the first
        // segment instead of the meeting start would shift the whole
        // transcript by however long the room was quiet at the top, and every
        // line would then read as a difference.
        val base = 1_000_000L
        val current = listOf(
            TranscriptSegment(timestampMs = base + 30_000, text = "late start"),
            TranscriptSegment(timestampMs = base + 35_000, text = "second line")
        )
        val fresh = listOf(seg(30_000, "late start"), seg(35_000, "second line"))
        val blocks = TranscriptReconcile.align(current, fresh, base)
        assertTrue(TranscriptReconcile.differences(blocks).isEmpty())
    }

    @Test
    fun aPauseBreaksTheBlockEvenWhenTheTwoPassesDisagreeOnTheOffset() {
        // The two engines never cut at the same millisecond. If a segment's
        // span ran all the way to wherever the next one starts, that
        // millisecond of slack would chain every block into its neighbour and
        // the whole meeting would come back as one undifferentiated block.
        val current = listOf(
            seg(0, "first thought"),
            seg(20_000, "second thought"),
            seg(40_000, "third thought")
        )
        val fresh = listOf(
            seg(120, "first thought"),
            seg(20_140, "second thought"),
            seg(39_880, "third thought")
        )
        val blocks = TranscriptReconcile.align(current, fresh)
        assertEquals(3, blocks.size)
        assertTrue(TranscriptReconcile.differences(blocks).isEmpty())
    }

    @Test
    fun backToBackSpeechStaysInOneBlock() {
        // No pause between them, so they belong together — the second pass
        // split the same words differently.
        val current = listOf(seg(0, "one continuous run of speech"))
        val fresh = listOf(seg(0, "one continuous"), seg(900, "run of speech"))
        val blocks = TranscriptReconcile.align(current, fresh)
        assertEquals(1, blocks.size)
        assertTrue(blocks[0].agrees)
    }

    @Test
    fun everySegmentLandsInExactlyOneBlock() {
        val current = List(5) { seg(it * 3_000L, "line $it") }
        val fresh = List(7) { seg(it * 2_000L, "fresh $it") }
        val blocks = TranscriptReconcile.align(current, fresh)
        assertEquals(
            (0..4).toList(),
            blocks.flatMap { it.currentIndices }.sorted()
        )
        assertEquals(
            (0..6).toList(),
            blocks.flatMap { it.freshIndices }.sorted()
        )
    }

    @Test
    fun mergeKeepsCurrentWhereNothingIsAccepted() {
        val current = listOf(seg(0, "original", speaker = "Alice"))
        val fresh = listOf(seg(0, "replacement"))
        val blocks = TranscriptReconcile.align(current, fresh)
        val merged = TranscriptReconcile.merge(current, fresh, blocks, emptySet())
        assertEquals(listOf("original"), merged.map { it.text })
        assertEquals("Alice", merged[0].speaker)
    }

    @Test
    fun acceptedBlockTakesNewWordsButKeepsTheUsersTags() {
        val current = listOf(seg(0, "hello", speaker = "Alice", highlighted = true))
        val fresh = listOf(seg(0, "hallo"))
        val blocks = TranscriptReconcile.align(current, fresh)
        val merged = TranscriptReconcile.merge(current, fresh, blocks, setOf(0))
        assertEquals(listOf("hallo"), merged.map { it.text })
        assertEquals("Alice", merged[0].speaker)
        assertTrue(merged[0].highlighted)
    }

    @Test
    fun freshSpeakerSurvivesWhenTheOldLineHadNone() {
        val current = listOf(seg(0, "hello"))
        val fresh = listOf(seg(0, "hallo", speaker = "Speaker 2"))
        val blocks = TranscriptReconcile.align(current, fresh)
        val merged = TranscriptReconcile.merge(current, fresh, blocks, setOf(0))
        assertEquals("Speaker 2", merged[0].speaker)
    }

    @Test
    fun aStretchOnlyOneModelHeardCountsAsADifference() {
        val current = listOf(seg(0, "shared line"), seg(30_000, "a cough"))
        val fresh = listOf(seg(0, "shared line"))
        val diffs = TranscriptReconcile.differences(
            TranscriptReconcile.align(current, fresh)
        )
        assertEquals(1, diffs.size)
        assertEquals("a cough", diffs[0].currentText)
        assertEquals("", diffs[0].freshText)
    }

    @Test
    fun acceptingAnEmptyBlockDropsTheLine() {
        val current = listOf(seg(0, "shared line"), seg(30_000, "a cough"))
        val fresh = listOf(seg(0, "shared line"))
        val blocks = TranscriptReconcile.align(current, fresh)
        val drop = TranscriptReconcile.differences(blocks).map { it.ordinal }.toSet()
        val merged = TranscriptReconcile.merge(current, fresh, blocks, drop)
        assertEquals(listOf("shared line"), merged.map { it.text })
    }

    @Test
    fun aWholesaleSwapKeepsLinesTheSecondPassWasSilentOn() {
        // What "Use the new transcript" accepts: every difference the new
        // pass actually has words for. A block it heard nothing in is left
        // alone — dropping a line is a per-span decision, made after looking.
        val current = listOf(
            seg(0, "shared line"),
            seg(20_000, "quiet aside"),
            seg(40_000, "misheard word")
        )
        val fresh = listOf(seg(0, "shared line"), seg(40_000, "misheard ward"))
        val blocks = TranscriptReconcile.align(current, fresh)
        val wholesale = TranscriptReconcile.differences(blocks)
            .filter { it.freshIndices.isNotEmpty() }
            .map { it.ordinal }
            .toSet()
        val merged = TranscriptReconcile.merge(current, fresh, blocks, wholesale)
        assertEquals(
            listOf("shared line", "quiet aside", "misheard ward"),
            merged.map { it.text }
        )
    }

    @Test
    fun theTranscriptStillStopsWhenNothingOfItsEndIsTaken() {
        // The stored transcript stops after its second line. The new pass
        // heard an aside it had missed, its last line otherwise, and more.
        val current = listOf(seg(0, "shared line"), seg(40_000, "so the budget is"))
        val fresh = listOf(
            seg(0, "shared line"), seg(20_000, "quiet aside"), seg(40_000, "so the budget was"),
            seg(60_000, "forty thousand"), seg(80_000, "goodbye all")
        )
        val blocks = TranscriptReconcile.align(current, fresh)
        val (aside, last, more, bye) = TranscriptReconcile.differences(blocks).map { it.ordinal }
        // Stopped right after that line, where the next one begins, or before
        // it: a background that never goes quiet moves the point behind lines
        // already made.
        for (stoppedAt in listOf(45_000L, 60_000L, 30_000L, 1L)) {
            for (taken in listOf(emptySet(), setOf(aside), setOf(aside, last))) {
                assertEquals(
                    "$taken", stoppedAt,
                    TranscriptReconcile.resumeAfter(current, fresh, blocks, taken, stoppedAt)
                )
                val merged = TranscriptReconcile.merge(current, fresh, blocks, taken)
                assertEquals(40_000L, merged.last().audioMs)
            }
            // Some of it is enough: the user went through it and chose.
            for (taken in listOf(setOf(more), setOf(bye), setOf(aside, last, more, bye))) {
                assertNull(
                    "$stoppedAt $taken",
                    TranscriptReconcile.resumeAfter(current, fresh, blocks, taken, stoppedAt)
                )
            }
        }
    }

    @Test
    fun theEndBeginsWhereTheFirstPassStoppedNotAtItsLastLine() {
        // It heard nothing between its last line and the point it stopped at.
        val current = listOf(seg(0, "shared line"))
        val quiet = seg(20_000, "quiet aside")
        val after = seg(60_000, "forty thousand")
        val heardAfter = listOf(seg(0, "shared line"), quiet, after)
        val blocks = TranscriptReconcile.align(current, heardAfter)
        val (aside, more) = TranscriptReconcile.differences(blocks).map { it.ordinal }
        // An aside before the point takes nothing of what comes after it.
        assertEquals(50_000L, TranscriptReconcile.resumeAfter(current, heardAfter, blocks, setOf(aside), 50_000L))
        assertNull(TranscriptReconcile.resumeAfter(current, heardAfter, blocks, setOf(more), 50_000L))
        // With nothing after the point the transcript is complete without it.
        val heardNone = listOf(seg(0, "shared line"), quiet)
        assertNull(
            TranscriptReconcile.resumeAfter(
                current, heardNone, TranscriptReconcile.align(current, heardNone), emptySet(), 50_000L
            )
        )
        // Exactly at the point is after it: the next pass starts there.
        assertEquals(60_000L, TranscriptReconcile.resumeAfter(current, heardAfter, blocks, setOf(aside), 60_000L))
        assertNull(TranscriptReconcile.resumeAfter(current, heardAfter, blocks, setOf(aside), 60_001L))
        assertNull(TranscriptReconcile.resumeAfter(current, heardAfter, blocks, setOf(more), 60_000L))
    }

    @Test
    fun aLastLineThatSeemsToRunPastThePointHidesNoneOfTheEnd() {
        // No word times, so its span is a guess from its length: 10 s here,
        // though it was spoken in 6. The next line falls into its block.
        val long = "word ".repeat(30).trim()
        val current = listOf(seg(0, long))
        val fresh = listOf(seg(0, long), seg(8_000, "forty thousand"))
        val block = TranscriptReconcile.align(current, fresh).single()
        assertEquals(7_000L, TranscriptReconcile.resumeAfter(current, fresh, listOf(block), emptySet(), 7_000L))
        assertNull(TranscriptReconcile.resumeAfter(current, fresh, listOf(block), setOf(0), 7_000L))
        // Made after the point, that line may hold those words: no end is seen.
        assertNull(TranscriptReconcile.resumeAfter(current, fresh, listOf(block), emptySet(), 0L))
    }

    @Test
    fun theEndBeginsAfterTheLastWordMadePastThePoint() {
        // Nothing quiet enough to cut at: each line runs to the length limit,
        // and the point stays before the last one. The next line begins right
        // where that one ends, so both are in its block.
        fun full(audioMs: Long, first: String, last: String) =
            seg(audioMs, "$first $last").copy(words = listOf(WordStamp(0L, first), WordStamp(27_900L, last)))
        val current = listOf(full(0, "one", "two"), full(28_000, "three", "four"))
        val made = listOf(full(0, "one", "two"), full(28_000, "three", "for"))
        val next = full(56_000, "five", "six")
        val bye = seg(90_000, "goodbye all")
        fun after(fresh: List<TranscriptSegment>, taken: Set<Int>): Long? {
            val blocks = TranscriptReconcile.align(current, fresh)
            return TranscriptReconcile.resumeAfter(current, fresh, blocks, taken, 28_000L)
        }
        assertEquals(listOf(1, 2), TranscriptReconcile.align(current, made + next).last().freshIndices)
        assertEquals(28_000L, after(made + next, emptySet()))
        assertNull(after(made + next, setOf(1)))
        // The line after it is of the end too. The block of the last line
        // holds the first of the end and is no choice, the other one is.
        assertEquals(28_000L, after(made + next + bye, emptySet()))
        assertEquals(28_000L, after(made + next + bye, setOf(1)))
        assertNull(after(made + next + bye, setOf(2)))
        // Heard otherwise is no end, taken or not.
        assertNull(after(made, emptySet()))
        assertEquals(28_000L, after(made + bye, setOf(1)))
    }

    @Test
    fun theFirstWordsPastThePointInTheLastLinesBlockAreNoChoice() {
        // The first pass stopped at a short pause: the next line begins there,
        // while the last word before it still counts as being said.
        val last = seg(40_000, "so the budget is").copy(
            words = listOf(WordStamp(0L, "so"), WordStamp(4_700L, "is"))
        )
        val current = listOf(seg(0, "shared line"), last)
        val more = seg(45_000, "forty thousand")
        val bye = seg(60_000, "goodbye all")
        val heard = listOf(seg(0, "shared line"), last.copy(text = "so the budget was"), more)
        for ((fresh, stops) in listOf(heard to null, heard + bye to 45_000L)) {
            val blocks = TranscriptReconcile.align(current, fresh)
            assertEquals(listOf(1, 2), blocks[1].freshIndices)
            fun after(vararg taken: Int) =
                TranscriptReconcile.resumeAfter(current, fresh, blocks, taken.toSet(), 45_000L)
            // It has no more to tell when nothing comes after those words.
            assertEquals(stops, after(1))
            assertEquals(45_000L, after())
            if (stops != null) {
                assertNull(after(2))
                assertNull(after(1, 2))
            }
        }
    }

    @Test
    fun theEndFollowsALineWithoutAnOffsetWhereItWasSaid() {
        // 40 s into the recording, by the clock; the point is 10 s before it.
        val base = 1_000_000L
        val current = listOf(TranscriptSegment(timestampMs = base + 40_000, text = "so the budget is"))
        val fresh = listOf(seg(35_000, "quiet aside"), seg(40_000, "so the budget is"))
        for ((heard, stops) in listOf(fresh to null, fresh + seg(60_000, "forty thousand") to 30_000L)) {
            val blocks = TranscriptReconcile.align(current, heard, base)
            assertEquals(
                stops, TranscriptReconcile.resumeAfter(current, heard, blocks, emptySet(), 30_000L, base)
            )
        }
    }

    @Test
    fun aTranscriptThatReachesTheEndIsComplete() {
        val current = listOf(seg(0, "shared line"), seg(20_000, "goodbye all"))
        for (more in listOf(
            emptyList(),
            // No words, so it is no difference and nobody is asked about it.
            listOf(seg(60_000, "...")),
            // Nor is it an end when the last line's block holds it.
            listOf(seg(20_700, "..."))
        )) {
            val fresh = listOf(seg(0, "shared line"), seg(20_000, "good bye all")) + more
            val blocks = TranscriptReconcile.align(current, fresh)
            assertEquals(1, TranscriptReconcile.differences(blocks).size)
            assertNull(TranscriptReconcile.resumeAfter(current, fresh, blocks, emptySet(), 20_500L))
        }
        // Nor are words the last line already has, in two lines or in one.
        val halves = listOf(seg(0, "shared line"), seg(20_000, "goodbye"), seg(20_600, "all"))
        val blocks = TranscriptReconcile.align(current, halves)
        assertEquals(0, TranscriptReconcile.differences(blocks).size)
        assertNull(TranscriptReconcile.resumeAfter(current, halves, blocks, emptySet(), 20_500L))
    }

    /**
     * The clear-voice copy is cut elsewhere: the check's line begins at 39.8 s
     * and its last word at 45 s, where the first pass stopped.
     */
    private val across = seg(39_800, "so the budgets are").copy(
        words = listOf(0L to "so", 400L to "the", 700L to "budgets", 5_200L to "are")
            .map { (ms, word) -> WordStamp(ms, word) }
    )

    @Test
    fun anAcceptedLineThatRunsPastThePointIsMadeAgainWithTheRest() {
        val current = listOf(seg(0, "shared line"), seg(40_000, "so the budget"))
        val fresh = listOf(
            seg(0, "shared line"), seg(20_000, "quiet aside"), across, seg(60_000, "forty thousand")
        )
        val blocks = TranscriptReconcile.align(current, fresh)
        val (aside, line, more) = TranscriptReconcile.differences(blocks).map { it.ordinal }
        fun after(vararg taken: Int) =
            TranscriptReconcile.resumeAfter(current, fresh, blocks, taken.toSet(), 45_000L)
        for (taken in listOf(intArrayOf(line), intArrayOf(aside, line))) {
            val stops = after(*taken)
            assertEquals(39_800L, stops)
            // What stays has no word that the next pass hears too.
            val kept = TranscriptResume.prefix(
                TranscriptReconcile.merge(current, fresh, blocks, taken.toSet()), stops!!, 1_000_000L
            )
            assertEquals(listOf("shared line", "quiet aside").take(taken.size), kept.map { it.text })
        }
        // Left out, it moves nothing.
        assertEquals(45_000L, after())
        assertEquals(45_000L, after(aside))
        assertNull(after(more))
        assertNull(after(line, more))
    }

    @Test
    fun aLineThatRunsPastThePointCanBeTheWholeEnd() {
        val current = listOf(seg(40_000, "so the budget"))
        val blocks = TranscriptReconcile.align(current, listOf(across))
        // Its last word is not in the transcript, until it is accepted.
        assertEquals(45_000L, TranscriptReconcile.resumeAfter(current, listOf(across), blocks, emptySet(), 45_000L))
        assertNull(TranscriptReconcile.resumeAfter(current, listOf(across), blocks, setOf(0), 45_000L))
        assertNull(TranscriptReconcile.resumeAfter(current, listOf(across), blocks, emptySet(), 45_001L))
    }

    @Test
    fun aLineThatRunsPastThePointIsNoChoiceOfTheEnd() {
        // The first pass heard nothing in the last stretch before it stopped.
        val current = listOf(seg(0, "shared line"))
        val fresh = listOf(seg(0, "shared line"), across, seg(60_000, "forty thousand"))
        val blocks = TranscriptReconcile.align(current, fresh)
        val (line, more) = TranscriptReconcile.differences(blocks).map { it.ordinal }
        assertEquals(39_800L, TranscriptReconcile.resumeAfter(current, fresh, blocks, setOf(line), 45_000L))
        assertNull(TranscriptReconcile.resumeAfter(current, fresh, blocks, setOf(more), 45_000L))
    }

    @Test
    fun aLineAcceptedForOneMadePastThePointIsMadeAgainToo() {
        // The next pass makes the stored line again, so also what took its place.
        val current = listOf(seg(0, "shared line"), seg(45_000, "the budgets are"))
        for ((line, stops) in listOf(across to 39_800L, seg(45_200, "the budget is") to 45_000L)) {
            val fresh = listOf(seg(0, "shared line"), line, seg(60_000, "forty thousand"))
            val blocks = TranscriptReconcile.align(current, fresh)
            val (instead, _) = TranscriptReconcile.differences(blocks).map { it.ordinal }
            assertEquals(stops, TranscriptReconcile.resumeAfter(current, fresh, blocks, setOf(instead), 45_000L))
        }
    }

    @Test
    fun mergedOutputStaysInAudioOrder() {
        val current = List(4) { seg(it * 5_000L, "old $it") }
        val fresh = List(4) { seg(it * 5_000L, "new $it") }
        val blocks = TranscriptReconcile.align(current, fresh)
        val merged = TranscriptReconcile.merge(current, fresh, blocks, setOf(1, 3))
        assertEquals(
            listOf("old 0", "new 1", "old 2", "new 3"),
            merged.map { it.text }
        )
    }

    @Test
    fun emptyFreshPassLeavesEveryLineDisputed() {
        val current = List(3) { seg(it * 4_000L, "line $it") }
        val blocks = TranscriptReconcile.align(current, emptyList())
        assertEquals(3, blocks.size)
        assertEquals(3, TranscriptReconcile.differences(blocks).size)
    }

    @Test
    fun merge_renumbersNewClustersIntoTheStoredScheme() {
        fun clustered(audioMs: Long, text: String, cluster: Int) =
            seg(audioMs, text).copy(clusterId = cluster)
        // The check pass heard the same two voices but numbered them the
        // other way round, and heard a third voice the stored pass did not.
        val current = listOf(
            clustered(0L, "hello there", 1),
            clustered(5_000L, "good morning", 2)
        )
        val fresh = listOf(
            clustered(0L, "hello there", 2),
            clustered(5_000L, "good mourning", 1),
            clustered(10_000L, "one more thing", 7)
        )
        val blocks = TranscriptReconcile.align(current, fresh)
        assertEquals(3, blocks.size)
        val merged = TranscriptReconcile.merge(current, fresh, blocks, setOf(1, 2))
        assertEquals(listOf(1, 2, 3), merged.map { it.clusterId })
        assertEquals("good mourning", merged[1].text)
    }

    @Test
    fun merge_keepsNewClustersWhenTheStoredTranscriptHasNone() {
        val current = listOf(seg(0L, "hello there"))
        val fresh = listOf(seg(0L, "hello their").copy(clusterId = 4))
        val blocks = TranscriptReconcile.align(current, fresh)
        val merged = TranscriptReconcile.merge(current, fresh, blocks, setOf(0))
        assertEquals(4, merged.single().clusterId)
    }
}
