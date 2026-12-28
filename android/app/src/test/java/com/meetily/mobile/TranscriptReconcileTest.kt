package com.meetily.mobile

import com.meetily.mobile.data.TranscriptReconcile
import com.meetily.mobile.data.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun theEndIsLeftOutWhenNothingOfItIsTaken() {
        // The stored transcript stops after its second line. The new pass
        // heard an aside it had missed, its last line otherwise, and more.
        val current = listOf(seg(0, "shared line"), seg(40_000, "so the budget is"))
        val fresh = listOf(
            seg(0, "shared line"), seg(20_000, "quiet aside"), seg(40_000, "so the budget was"),
            seg(60_000, "forty thousand"), seg(80_000, "goodbye all")
        )
        val blocks = TranscriptReconcile.align(current, fresh)
        val (aside, last, more, bye) = TranscriptReconcile.differences(blocks).map { it.ordinal }
        for (taken in listOf(emptySet(), setOf(aside), setOf(aside, last))) {
            assertTrue("$taken", TranscriptReconcile.endLeftOut(blocks, taken))
            val merged = TranscriptReconcile.merge(current, fresh, blocks, taken)
            assertEquals(40_000L, merged.last().audioMs)
        }
        // Some of it is enough: the user went through it and chose.
        for (taken in listOf(setOf(more), setOf(bye), setOf(aside, last, more, bye))) {
            assertFalse("$taken", TranscriptReconcile.endLeftOut(blocks, taken))
        }
    }

    @Test
    fun aTranscriptThatReachesTheEndLeavesNoneOut() {
        val current = listOf(seg(0, "shared line"), seg(20_000, "goodbye all"))
        for (more in listOf(
            emptyList(),
            // No words, so it is no difference and nobody is asked about it.
            listOf(seg(60_000, "..."))
        )) {
            val fresh = listOf(seg(0, "shared line"), seg(20_000, "good bye all")) + more
            val blocks = TranscriptReconcile.align(current, fresh)
            assertEquals(1, TranscriptReconcile.differences(blocks).size)
            assertFalse(TranscriptReconcile.endLeftOut(blocks, emptySet()))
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
