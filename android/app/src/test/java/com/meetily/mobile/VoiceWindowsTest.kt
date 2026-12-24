package com.meetily.mobile

import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.whisper.AudioWindowExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Which stretches of audio a named voice is learnt from (MeetingDetailActivity.promptVoiceprintUpdate). */
class VoiceWindowsTest {

    private fun lines(vararg audioMs: Long?): List<TranscriptSegment> =
        audioMs.mapIndexed { i, at -> TranscriptSegment(timestampMs = i.toLong(), text = "line $i", audioMs = at) }

    /** As the meeting screen worked them out: for every line named, with a copy of the lines after it. */
    private fun before(segments: List<TranscriptSegment>, indices: List<Int>): List<Pair<Long, Long>> =
        indices.mapNotNull { idx ->
            val segment = segments.getOrNull(idx) ?: return@mapNotNull null
            val start = segment.audioMs ?: return@mapNotNull null
            val end = segments.drop(idx + 1).firstNotNullOfOrNull { it.audioMs }
                ?.takeIf { it > start }
                ?: (start + 8_000L)
            start to end
        }.take(3)

    @Test
    fun aWindowRunsToTheNextLineThatHasAPlaceInTheAudio() {
        val segments = lines(0L, null, null, 4_000L, 4_000L, 9_000L)
        assertEquals(
            listOf(0L to 4_000L, 4_000L to 12_000L, 4_000L to 9_000L),
            AudioWindowExtractor.windowsOf(segments, listOf(0, 1, 3, 4, 5))
        )
        // The last line has no next one.
        assertEquals(listOf(9_000L to 17_000L), AudioWindowExtractor.windowsOf(segments, listOf(5)))
        assertTrue(AudioWindowExtractor.windowsOf(segments, listOf(1, 2, 6, 99)).isEmpty())
        assertTrue(AudioWindowExtractor.windowsOf(emptyList(), listOf(0)).isEmpty())
    }

    @Test
    fun theWindowsAreTheOnesTheScreenWorkedOut() {
        val rnd = Random(9)
        repeat(500) {
            val segments = lines(*Array(rnd.nextInt(12)) { if (rnd.nextInt(3) == 0) null else rnd.nextLong(20) * 500L })
            val indices = List(rnd.nextInt(8)) { rnd.nextInt(14) }
            assertEquals(before(segments, indices), AudioWindowExtractor.windowsOf(segments, indices))
        }
    }

    /** [items], counting how many times one is asked for. */
    private class Counted<T>(private val items: List<T>) : AbstractList<T>() {
        var reads = 0
        override val size: Int get() = items.size
        override fun get(index: Int): T {
            reads++
            return items[index]
        }
    }

    @Test
    fun aVoiceOnAThousandLinesCostsThreeOfThem() {
        val segments = Counted(lines(*Array(2_000) { it * 5_000L }))
        val named = Counted((0 until 2_000 step 2).toList())
        assertEquals(
            listOf(0L to 5_000L, 10_000L to 15_000L, 20_000L to 25_000L),
            AudioWindowExtractor.windowsOf(segments, named)
        )
        // Each line and the one after it, and no line named after the third.
        assertEquals(6, segments.reads)
        assertEquals(3, named.reads)
    }
}
