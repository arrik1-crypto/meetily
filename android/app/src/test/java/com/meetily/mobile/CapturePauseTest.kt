package com.meetily.mobile

import com.meetily.mobile.whisper.CapturePause
import com.meetily.mobile.whisper.CapturePause.Failure
import com.meetily.mobile.whisper.CapturePause.Step
import com.meetily.mobile.whisper.SpeechDetector
import com.meetily.mobile.whisper.SpeechGate
import com.meetily.mobile.whisper.SpeechGateRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Pause and Resume of the microphone capture (WhisperRecorder's read loop
 * acts only on [CapturePause]'s answers): a pause stops the record and the
 * loop waits; Resume starts it again; Finish and Discard wake a paused loop
 * so that it leaves; a restart that keeps failing goes back to paused.
 */
class CapturePauseTest {

    private val rate = 16_000

    @Test
    fun aRecordingReadsUntilPauseThenStopsAndWaits() {
        val c = CapturePause(stopsCapture = true)
        assertEquals(Step.READ, c.next())
        assertFalse(c.pauseRequested)
        c.pause()
        // The frame read when the pause lands is dropped, as before.
        assertTrue(c.pauseRequested)
        assertEquals(Step.STOP, c.next())
        c.stopped(0L)
        assertEquals(Step.WAIT, c.next())
        assertEquals(Step.WAIT, c.next())
    }

    @Test
    fun resumeStartsTheRecordAgainAndReadingCarriesOn() {
        val c = pausedAndStopped()
        c.resume()
        assertFalse(c.pauseRequested)
        assertEquals(Step.START, c.next())
        c.started(2_000_000_000L, rate)
        assertEquals(Step.READ, c.next())
    }

    @Test
    fun pauseAndResumeBeforeTheLoopLooksNeverStopsTheRecord() {
        // A double tap inside one 100 ms read: as before, nothing is dropped
        // and nothing is stopped.
        val c = CapturePause(stopsCapture = true)
        c.pause()
        c.resume()
        assertEquals(Step.READ, c.next())
    }

    @Test
    fun finishWhileRecordingLeavesTheLoop() {
        val c = CapturePause(stopsCapture = true)
        c.end()
        assertEquals(Step.EXIT, c.next())
    }

    @Test
    fun finishWhilePausedLeavesTheLoop() {
        val c = pausedAndStopped()
        c.end()
        assertEquals(Step.EXIT, c.next())
    }

    @Test
    fun finishWinsOverAResumeAskedForAtTheSameTime() {
        val c = pausedAndStopped()
        c.resume()
        c.end()
        assertEquals(Step.EXIT, c.next())
    }

    @Test
    fun endWakesAPausedLoopAtOnce() {
        val c = pausedAndStopped()
        assertEquals(Step.WAIT, c.next())
        val woke = CountDownLatch(1)
        val waiter = Thread {
            c.await(60_000L)
            woke.countDown()
        }
        waiter.start()
        Thread.sleep(50)
        val asked = System.nanoTime()
        c.end()
        assertTrue("a paused loop must wake on end()", woke.await(2, TimeUnit.SECONDS))
        val tookMs = (System.nanoTime() - asked) / 1_000_000
        assertTrue("woke after $tookMs ms", tookMs < 1_000)
        assertEquals(Step.EXIT, c.next())
        waiter.join(1_000)
    }

    @Test
    fun resumeWakesAPausedLoopAtOnce() {
        val c = pausedAndStopped()
        assertEquals(Step.WAIT, c.next())
        val woke = CountDownLatch(1)
        val waiter = Thread {
            c.await(60_000L)
            woke.countDown()
        }
        waiter.start()
        Thread.sleep(50)
        c.resume()
        assertTrue(woke.await(2, TimeUnit.SECONDS))
        assertEquals(Step.START, c.next())
        waiter.join(1_000)
    }

    @Test
    fun aRequestBetweenTheAnswerAndTheWaitIsNotMissed() {
        val c = pausedAndStopped()
        assertEquals(Step.WAIT, c.next())
        // Resume lands after next() answered WAIT and before the loop waits:
        // the wait must end at once rather than sleep its full bound.
        c.resume()
        val began = System.nanoTime()
        c.await(10_000L)
        assertTrue((System.nanoTime() - began) / 1_000_000 < 1_000)
        assertEquals(Step.START, c.next())
    }

    @Test
    fun theWaitIsBoundedWithoutAnyRequest() {
        // A caller that stops the loop by `running = false` alone still gets
        // the loop back within the bound.
        val c = pausedAndStopped()
        assertEquals(Step.WAIT, c.next())
        val began = System.nanoTime()
        c.await(100L)
        val tookMs = (System.nanoTime() - began) / 1_000_000
        assertTrue("waited $tookMs ms", tookMs in 90..2_000)
    }

    @Test
    fun aFailedRestartIsTriedAgainThenGivenUpAsPaused() {
        val c = pausedAndStopped()
        c.resume()
        repeat(CapturePause.MAX_STARTS - 1) {
            assertEquals(Step.START, c.next())
            assertEquals(Failure.RETRY, c.startFailed())
        }
        assertEquals(Step.START, c.next())
        assertEquals(Failure.GIVE_UP, c.startFailed())
        // Paused again: nothing is read, and the loop waits for the user.
        assertTrue(c.pauseRequested)
        assertEquals(Step.WAIT, c.next())
        // Resume tapped again: a fresh set of tries.
        c.resume()
        repeat(CapturePause.MAX_STARTS - 1) {
            assertEquals(Step.START, c.next())
            assertEquals(Failure.RETRY, c.startFailed())
        }
        assertEquals(Step.START, c.next())
        c.started(5_000_000_000L, rate)
        assertEquals(Step.READ, c.next())
    }

    @Test
    fun aRequestDuringTheTriesStartsTheCountAgain() {
        val c = pausedAndStopped()
        c.resume()
        assertEquals(Step.START, c.next())
        assertEquals(Failure.RETRY, c.startFailed())
        assertEquals(Step.START, c.next())
        assertEquals(Failure.RETRY, c.startFailed())
        // Pause and Resume again before the last try.
        c.pause()
        assertEquals(Step.WAIT, c.next())
        c.resume()
        assertEquals(Step.START, c.next())
        assertEquals(Failure.RETRY, c.startFailed())
    }

    @Test
    fun pauseDuringTheTriesStopsTrying() {
        val c = pausedAndStopped()
        c.resume()
        assertEquals(Step.START, c.next())
        assertEquals(Failure.RETRY, c.startFailed())
        c.pause()
        assertEquals(Step.WAIT, c.next())
    }

    @Test
    fun anInterruptEndsTheWaitLikeARequestAndIsNotSetAgain() {
        // Nothing interrupts the audio thread, but an exception there would
        // end the app, and a flag set again would make every later wait
        // return at once: a paused loop spinning.
        val c = pausedAndStopped()
        assertEquals(Step.WAIT, c.next())
        var thrown: Throwable? = null
        var flagAfter = true
        var secondWaitMs = -1L
        val waiter = Thread {
            try {
                c.await(60_000L)
                flagAfter = Thread.currentThread().isInterrupted
                val began = System.nanoTime()
                c.await(100L)
                secondWaitMs = (System.nanoTime() - began) / 1_000_000
            } catch (t: Throwable) {
                thrown = t
            }
        }
        waiter.isDaemon = true
        waiter.start()
        Thread.sleep(50)
        waiter.interrupt()
        waiter.join(5_000)
        assertFalse("the wait did not end on the interrupt", waiter.isAlive)
        assertEquals(null, thrown)
        assertFalse("the interrupt flag was set again", flagAfter)
        assertTrue("the next wait took $secondWaitMs ms", secondWaitMs in 90..2_000)
        // Not a request: still paused.
        assertEquals(Step.WAIT, c.next())
    }

    @Test
    fun deviceAudioKeepsReadingThroughAPauseAndDropsTheFrames() {
        val c = CapturePause(stopsCapture = false)
        c.pause()
        assertEquals(Step.READ, c.next())
        assertTrue(c.pauseRequested)
        c.resume()
        assertEquals(Step.READ, c.next())
        assertFalse(c.pauseRequested)
        c.end()
        assertEquals(Step.EXIT, c.next())
    }

    @Test
    fun thePauseIsMeasuredInSamplesAndNeverZero() {
        assertEquals(32_000L, CapturePause.pauseSamples(1_000_000_000L, 3_000_000_000L, rate))
        assertEquals(1L, CapturePause.pauseSamples(5L, 5L, rate))
        assertEquals(1L, CapturePause.pauseSamples(10L, 5L, rate))
        // Ten hours does not overflow.
        assertEquals(576_000_000L, CapturePause.pauseSamples(0L, 36_000_000_000_000L, rate))
        val c = pausedAndStopped(stoppedAt = 1_000_000_000L)
        c.resume()
        assertEquals(Step.START, c.next())
        assertEquals(16_000L, c.started(2_000_000_000L, rate))
    }

    @Test
    fun evenTheShortestPauseStartsTheSpeechGateAfresh() {
        // The gate restarts its window grid and model state only when a chunk
        // does not start where the last one ended (SpeechGateRun.decide). A
        // pause with no frame dropped (the loop saw it before a read) adds
        // only the measured length, which must therefore never be 0.
        val resets = ArrayList<Boolean>()
        val run = SpeechGateRun(SpeechDetector { windows, reset ->
            resets += reset
            FloatArray(windows.size / SpeechGate.WINDOW) { 0.9f }
        })
        val chunk = FloatArray(SpeechGate.WINDOW * 4)
        run.keep(chunk, 0L)
        val gap = CapturePause.pauseSamples(7L, 7L, rate)
        run.keep(chunk, chunk.size + gap)
        assertEquals(listOf(true, true), resets)
    }

    @Test
    fun theClockRunsFromWhereTheAudioBeganAfterAResume() {
        // Resume tapped at 10 s, the microphone recording again at 10.25 s:
        // the clock, which places the marks, runs from 10.25 s.
        assertEquals(10_250L, CapturePause.clockStart(10_000L, 10_250L))
        assertEquals(10_000L, CapturePause.clockStart(10_000L, 10_000L))
        assertEquals(12_000L, CapturePause.clockStart(10_000L, 10_000L + CapturePause.MAX_CLOCK_MOVE_MS))
        // Ten cycles of 250 ms each no longer add 2.5 s of clock over audio.
        var clockOverAudioMs = 0L
        repeat(10) { cycle ->
            val tap = 60_000L * (cycle + 1)
            clockOverAudioMs += CapturePause.clockStart(tap, tap + 250L) - tap - 250L
        }
        assertEquals(0L, clockOverAudioMs)
    }

    @Test
    fun theClockStaysPutForAnOldOrImplausibleReport() {
        // The audio began before the tap the clock runs from: a report from
        // an earlier Resume, overtaken by a Pause and a Resume.
        assertEquals(10_000L, CapturePause.clockStart(10_000L, 9_999L))
        assertEquals(10_000L, CapturePause.clockStart(10_000L, 0L))
        // Longer than any restart takes.
        assertEquals(10_000L, CapturePause.clockStart(10_000L, 10_001L + CapturePause.MAX_CLOCK_MOVE_MS))
        assertEquals(10_000L, CapturePause.clockStart(10_000L, Long.MAX_VALUE))
    }

    private fun pausedAndStopped(stoppedAt: Long = 0L): CapturePause {
        val c = CapturePause(stopsCapture = true)
        c.pause()
        assertEquals(Step.STOP, c.next())
        c.stopped(stoppedAt)
        return c
    }
}
