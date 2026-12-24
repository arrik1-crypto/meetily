package com.meetily.mobile

import com.meetily.mobile.whisper.EncoderFeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a new encoder is fed after one that died: everything that may not have come out. */
class EncoderFeedTest {

    private fun pcm(start: Int, size: Int) = ShortArray(size) { (start + it).toShort() }

    /** Feeds everything waiting, and returns the samples in the order fed. */
    private fun EncoderFeed.feedAll(piece: Int = 1_000): List<Int> {
        val fed = ArrayList<Int>()
        while (!isEmpty) {
            val n = minOf(piece, chunk.size - offset)
            for (i in 0 until n) fed.add(chunk[offset + i].toInt())
            fed(n)
        }
        return fed
    }

    @Test
    fun whatCameOutIsNotFedAgainButTheLeadInMayBe() {
        val feed = EncoderFeed(leadInSamples = 100)
        for (i in 0 until 10) feed.add(pcm(i * 50, 50))
        assertEquals((0 until 500).toList(), feed.feedAll(piece = 30))
        repeat(3) { feed.cameOut(128) }
        feed.rewind()
        // 384 came out, of which up to 100 may have been the lead-in.
        assertEquals((284 until 500).toList(), feed.feedAll())
    }

    @Test
    fun aChunkFedInPartIsFedAgainFromWhereItCameOut() {
        val feed = EncoderFeed(leadInSamples = 100)
        feed.add(pcm(0, 10_000))
        feed.fed(4_000)
        feed.cameOut(3_000)
        feed.rewind()
        assertEquals((2_900 until 10_000).toList(), feed.feedAll())
    }

    @Test
    fun nothingOutMeansEverythingAgain() {
        val feed = EncoderFeed(leadInSamples = 100)
        feed.add(pcm(0, 200))
        feed.add(pcm(200, 200))
        feed.feedAll()
        // Fewer than the lead-in: none of it is the recording yet.
        feed.cameOut(64)
        feed.rewind()
        assertEquals((0 until 400).toList(), feed.feedAll())
    }

    @Test
    fun moreFramesOutThanFedNeverSkipsAhead() {
        val feed = EncoderFeed(leadInSamples = 0)
        feed.add(pcm(0, 200))
        feed.fed(50)
        feed.cameOut(500)
        feed.rewind()
        assertEquals((50 until 200).toList(), feed.feedAll())
    }

    @Test
    fun aSecondDeathCountsFromTheSecondEncoder() {
        val feed = EncoderFeed(leadInSamples = 10)
        for (i in 0 until 10) feed.add(pcm(i * 100, 100))
        feed.feedAll()
        feed.cameOut(510)
        feed.rewind()
        assertEquals((500 until 1_000).toList(), feed.feedAll())
        feed.cameOut(260)
        feed.rewind()
        assertEquals((750 until 1_000).toList(), feed.feedAll())
        feed.clear()
        assertTrue(feed.isEmpty)
    }

    @Test
    fun whatIsOwedIsWhatThisEncoderTookAndDidNotGiveBack() {
        val feed = EncoderFeed(leadInSamples = 100)
        feed.add(pcm(0, 5_000))
        assertEquals(0, feed.owed)
        feed.fed(3_000)
        feed.cameOut(1_024)
        assertEquals(1_976, feed.owed)
        // The next one starts with nothing, whatever is waiting to be fed again.
        feed.rewind()
        assertEquals(0, feed.owed)
        feed.fed(500)
        assertEquals(500, feed.owed)
        feed.clear()
        assertEquals(0, feed.owed)
    }
}
