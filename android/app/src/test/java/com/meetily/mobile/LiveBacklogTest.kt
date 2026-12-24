package com.meetily.mobile

import com.meetily.mobile.whisper.LiveBacklog
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

/** When live transcription that cannot keep up stops, and when it must not. */
class LiveBacklogTest {

    private fun backlog(audioKept: Boolean) = LiveBacklog(audioKept, keptCap = 90, unkeptCap = 600)

    @Test
    fun withTheAudioKeptItStopsForGoodAtTheShortCap() {
        val b = backlog(audioKept = true)
        assertTrue(b.admits(queued = 60, size = 30))
        assertFalse(b.suspended)
        assertFalse(b.admits(queued = 61, size = 30))
        assertTrue(b.suspended)
        // Also once the queue has emptied: the file has the words.
        assertFalse(b.admits(queued = 0, size = 1))
    }

    @Test
    fun withoutTheAudioItDropsWhatDoesNotFitAndGoesOn() {
        val b = backlog(audioKept = false)
        assertTrue(b.admits(queued = 570, size = 30))
        assertFalse(b.admits(queued = 571, size = 30))
        assertFalse(b.suspended)
        assertTrue(b.admits(queued = 100, size = 30))
    }

    @Test
    fun audioLostInTheMiddleMeansItNeverStopsForThatFile() {
        val b = backlog(audioKept = true)
        assertTrue(b.admits(queued = 60, size = 30))
        assertTrue(b.audioLost())
        // Past the short cap: the words are only here now.
        assertTrue(b.admits(queued = 91, size = 30))
        assertFalse(b.admits(queued = 600, size = 30))
        assertFalse(b.suspended)
        assertTrue(b.admits(queued = 0, size = 30))
    }

    @Test
    fun audioLostAfterItStoppedLeavesItStopped() {
        // The file has what was said since it stopped, and has to be
        // transcribed: Finish goes by suspended.
        val b = backlog(audioKept = true)
        assertFalse(b.admits(queued = 90, size = 30))
        assertFalse(b.audioLost())
        assertTrue(b.suspended)
        assertFalse(b.admits(queued = 0, size = 30))
    }

    @Test
    fun theAnswerAndTheStateNeverDisagreeHoweverTheyMeet() {
        repeat(300) {
            val b = backlog(audioKept = true)
            val go = CountDownLatch(1)
            val wentOn = AtomicBoolean()
            val audio = Thread {
                go.await()
                b.admits(queued = 91, size = 1)
            }.apply { start() }
            val main = Thread {
                go.await()
                wentOn.set(b.audioLost())
            }.apply { start() }
            go.countDown()
            audio.join()
            main.join()
            // Told that live goes on, it does; told that it stopped, it did.
            assertTrue(b.suspended != wentOn.get())
            assertTrue(b.admits(queued = 91, size = 1) == wentOn.get())
        }
    }
}
