package com.meetily.mobile

import com.meetily.mobile.whisper.CapturePause
import com.meetily.mobile.whisper.CapturePause.Failure
import com.meetily.mobile.whisper.CapturePause.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Drives [CapturePause] the way WhisperRecorder's read loop does, against a
 * fake record that fails the test on a read while stopped (Android answers
 * that read with stale audio, then nothing at once, which ends a recording),
 * while another thread taps Pause and Resume at random and then finishes.
 */
class CapturePauseLoopTest {

    /** Stands in for the AudioRecord: only its state matters here. */
    private class FakeRecord(private val startsFail: (Int) -> Boolean) {
        @Volatile var recording = true
        val readsWhileStopped = AtomicInteger(0)
        val starts = AtomicInteger(0)
        val stops = AtomicInteger(0)

        fun read(): Int {
            if (!recording) readsWhileStopped.incrementAndGet()
            Thread.sleep(1) // a 100 ms blocking read, shortened
            return 1600
        }

        fun stop() {
            stops.incrementAndGet()
            recording = false
        }

        fun start(): Boolean {
            val n = starts.incrementAndGet()
            if (startsFail(n)) return false
            recording = true
            return true
        }
    }

    /** The loop's use of CapturePause, step for step. */
    private fun runLoop(
        c: CapturePause,
        record: FakeRecord,
        running: AtomicBoolean,
        dropped: AtomicInteger,
        kept: AtomicInteger,
        resumeFailed: AtomicInteger
    ) {
        while (running.get()) {
            when (c.next()) {
                Step.EXIT -> break
                Step.READ -> Unit
                Step.STOP -> {
                    record.stop()
                    c.stopped(System.nanoTime())
                    continue
                }
                Step.WAIT -> {
                    c.await(CapturePause.WAIT_MS)
                    continue
                }
                Step.START -> {
                    if (record.start()) {
                        c.started(System.nanoTime(), 16_000)
                    } else if (c.startFailed() == Failure.RETRY) {
                        c.await(5L)
                    } else {
                        resumeFailed.incrementAndGet()
                    }
                    continue
                }
            }
            record.read()
            if (c.pauseRequested) dropped.incrementAndGet() else kept.incrementAndGet()
        }
        record.stop()
    }

    @Test
    fun randomPausesNeverReadAStoppedRecordAndFinishAlwaysEndsTheLoop() {
        repeat(20) { round ->
            val random = Random(round.toLong())
            val c = CapturePause(stopsCapture = true)
            // Every third start fails, to take the retry path too.
            val record = FakeRecord { it % 3 == 0 }
            val running = AtomicBoolean(true)
            val dropped = AtomicInteger()
            val kept = AtomicInteger()
            val failed = AtomicInteger()
            val loop = Thread { runLoop(c, record, running, dropped, kept, failed) }
            loop.start()
            var paused = false
            repeat(40) {
                Thread.sleep(random.nextInt(4).toLong())
                paused = !paused
                if (paused) c.pause() else c.resume()
            }
            // Finish, the way WhisperRecorder.finish() does: running false,
            // then end() to wake a paused loop.
            val asked = System.nanoTime()
            running.set(false)
            c.end()
            loop.join(4_000)
            val tookMs = (System.nanoTime() - asked) / 1_000_000
            assertFalse("round $round: the loop is still running", loop.isAlive)
            assertTrue("round $round: finish took $tookMs ms", tookMs < 1_000)
            assertEquals("round $round: read a stopped record", 0, record.readsWhileStopped.get())
            assertFalse(record.recording)
        }
    }

    @Test
    fun finishWhilePausedEndsTheLoopWithoutAnotherRead() {
        val c = CapturePause(stopsCapture = true)
        val record = FakeRecord { false }
        val running = AtomicBoolean(true)
        val kept = AtomicInteger()
        val loop = Thread { runLoop(c, record, running, AtomicInteger(), kept, AtomicInteger()) }
        loop.start()
        Thread.sleep(20)
        c.pause()
        // Polled rather than timed, so that a loaded machine cannot fail it:
        // once the record is stopped, every frame read before is counted.
        assertTrue("the record was not stopped", within(2_000L) { record.stops.get() == 1 })
        val readsAtPause = kept.get()
        Thread.sleep(50)
        assertEquals("nothing is read while paused", readsAtPause, kept.get())
        assertEquals(1, record.stops.get())
        running.set(false)
        c.end()
        loop.join(2_000)
        assertFalse(loop.isAlive)
        assertEquals(0, record.readsWhileStopped.get())
    }

    @Test
    fun aRestartThatNeverWorksEndsPausedAndSaysSo() {
        val c = CapturePause(stopsCapture = true)
        val record = FakeRecord { true }
        val running = AtomicBoolean(true)
        val failed = AtomicInteger()
        val loop = Thread {
            runLoop(c, record, running, AtomicInteger(), AtomicInteger(), failed)
        }
        loop.start()
        c.pause()
        assertTrue("the record was not stopped", within(2_000L) { record.stops.get() == 1 })
        c.resume()
        assertTrue("no failure was reported", within(2_000L) { failed.get() >= 1 })
        // Paused again: no further tries and no second report.
        Thread.sleep(50)
        assertEquals(1, failed.get())
        assertEquals(CapturePause.MAX_STARTS, record.starts.get())
        assertTrue(c.pauseRequested)
        running.set(false)
        c.end()
        loop.join(2_000)
        assertFalse(loop.isAlive)
        assertEquals(0, record.readsWhileStopped.get())
    }

    /** Polls [done] about every millisecond for up to [timeoutMs]; true once it holds. */
    private fun within(timeoutMs: Long, done: () -> Boolean): Boolean {
        val until = System.nanoTime() + timeoutMs * 1_000_000L
        while (!done()) {
            if (System.nanoTime() > until) return false
            Thread.sleep(1)
        }
        return true
    }
}
