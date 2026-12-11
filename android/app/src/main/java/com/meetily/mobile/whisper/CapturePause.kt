package com.meetily.mobile.whisper

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Pause and Resume for [WhisperRecorder]'s microphone capture: Pause stops
 * the AudioRecord and Resume starts it again, so for the whole pause nothing
 * is read and Android's microphone indicator is off. Until 3.24 a pause kept
 * the microphone open and dropped every frame it read, so "Paused" and
 * "recording" looked the same to anyone watching the indicator, and one
 * `if` was all that kept the paused audio out.
 *
 * The service asks ([pause], [resume], [end]) from the main thread or a
 * finishing thread. Only the audio thread touches the AudioRecord, and only
 * as [next] answers, so read() is never called on a stopped record: one that
 * is stopped hands back what it still holds and then returns nothing at once
 * (AudioRecord.cpp, obtainBuffer: "Non-blocking if track is stopped"), which
 * the read loop takes for a dead source and ends the recording on.
 *
 * Device-audio capture ([stopsCapture] false) keeps reading through a pause
 * and dropping the frames, as before: it has no microphone indicator to turn
 * off, and its projection has to stay granted for Resume anyway.
 *
 * No Android calls, so the decisions are unit tested.
 */
internal class CapturePause(private val stopsCapture: Boolean) {

    /** What the read loop does next. */
    enum class Step {
        /** Read the next frame (and drop it if [pauseRequested]). */
        READ,

        /** Pause was asked for: flush the chunk, stop the record, call [stopped]. */
        STOP,

        /** Paused with the record stopped: [await], then ask again. */
        WAIT,

        /** Resume was asked for: start the record, then [started] or [startFailed]. */
        START,

        /** Finish or Discard: leave the loop (it stops and releases the record). */
        EXIT
    }

    /** What a failed restart leads to. */
    enum class Failure {
        /** [await] [RETRY_MS], then [next] says START again. */
        RETRY,

        /** Given up: paused again; tell the service (onResumeFailed). */
        GIVE_UP
    }

    private val lock = ReentrantLock()

    /** Signalled on every request; [await] waits on it. */
    private val changed = lock.newCondition()

    private var pauseWanted = false
    private var ended = false

    /** The record is started before the loop begins (WhisperRecorder.start). */
    private var capturing = true
    private var failedStarts = 0
    private var stoppedAtNanos = 0L

    /** Counts pause, resume and end; [await] ends as soon as it moves. */
    private var requests = 0L

    /** [requests] when [next] last answered: a request after it ends [await] at once. */
    private var decidedAt = 0L

    /** True while a pause is asked for: a frame read now is dropped, as before. */
    val pauseRequested: Boolean
        get() = lock.withLock { pauseWanted }

    /** Main thread: Pause. */
    fun pause() = request { pauseWanted = true }

    /** Main thread: Resume. */
    fun resume() = request { pauseWanted = false }

    /** finish() or destroy(): wakes a loop waiting in a pause so that it leaves. */
    fun end() = request { ended = true }

    private inline fun request(change: () -> Unit) {
        lock.withLock {
            change()
            // A new request is a new chance: the restart tries count from it.
            failedStarts = 0
            requests++
            changed.signalAll()
        }
    }

    /** Audio thread, before every read. */
    fun next(): Step = lock.withLock {
        decidedAt = requests
        when {
            ended -> Step.EXIT
            !stopsCapture -> Step.READ
            capturing -> if (pauseWanted) Step.STOP else Step.READ
            pauseWanted -> Step.WAIT
            else -> Step.START
        }
    }

    /**
     * Audio thread: the record was stopped at [nowNanos] (System.nanoTime).
     * A stop has no failure to report: AudioRecord.stop() throws only for a
     * record that is not initialised, and WhisperRecorder reads only from
     * one that is (it checks before its read loop and releases the record
     * after it).
     */
    fun stopped(nowNanos: Long) = lock.withLock {
        capturing = false
        stoppedAtNanos = nowNanos
    }

    /**
     * Audio thread: the record is recording again at [nowNanos]. Returns
     * the pause's length in samples at [sampleRate], for the speech gate's
     * timeline ([pauseSamples]).
     */
    fun started(nowNanos: Long, sampleRate: Int): Long = lock.withLock {
        capturing = true
        failedStarts = 0
        pauseSamples(stoppedAtNanos, nowNanos, sampleRate)
    }

    /**
     * Audio thread: a restart failed (startRecording threw, or the record is
     * not recording after it). [MAX_STARTS] tries in a row are given up on:
     * the capture is paused again, as if Pause had been tapped, and nothing
     * recorded so far is touched.
     */
    fun startFailed(): Failure = lock.withLock {
        failedStarts++
        if (failedStarts < MAX_STARTS) {
            Failure.RETRY
        } else {
            failedStarts = 0
            pauseWanted = true
            Failure.GIVE_UP
        }
    }

    /**
     * Audio thread: waits until a request comes in after [next]'s last answer
     * (one that came in meanwhile ends the wait at once), or [timeoutMs]
     * passes. The bound means a caller that stopped the loop without [end]
     * (setting running false only) still sees it within [timeoutMs].
     *
     * An interrupt ends the wait like a request: the loop then asks [next]
     * again. Nothing interrupts the audio thread today, and an exception
     * there would end the app. The interrupt flag is not set again, since
     * every later wait would then return at once and the paused loop would
     * spin.
     */
    fun await(timeoutMs: Long) {
        lock.withLock {
            var leftNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            try {
                while (!ended && requests == decidedAt && leftNanos > 0L) {
                    leftNanos = changed.awaitNanos(leftNanos)
                }
            } catch (_: InterruptedException) {
                // A wake-up, as above.
            }
        }
    }

    companion object {
        /** Restart tries before Resume is given up on (about a second in all). */
        const val MAX_STARTS = 3

        /** Between restart tries. */
        const val RETRY_MS = 300L

        /**
         * The longest a paused loop sleeps before it looks at `running`
         * again; [end] wakes it at once. Well inside finish()'s 4 s join.
         */
        const val WAIT_MS = 500L

        /**
         * The furthest [clockStart] moves the clock: a restart takes a
         * fraction of a second, and one that works after two failed tries
         * about one second.
         */
        const val MAX_CLOCK_MOVE_MS = 2_000L

        /**
         * Where the session's clock runs from after a Resume, in
         * SystemClock.elapsedRealtime() milliseconds. Resume restarts the
         * clock at the tap ([resumedAtMs]); the microphone records again a
         * little later ([audioAtMs]). The clock moves to [audioAtMs] when
         * that is 0 to [MAX_CLOCK_MOVE_MS] after the tap, so that it does
         * not run ahead of the audio by a restart's time at every pause.
         * Anything else (a report older than the last Resume, or one that
         * took implausibly long) leaves it at [resumedAtMs].
         */
        fun clockStart(resumedAtMs: Long, audioAtMs: Long): Long =
            if ((audioAtMs - resumedAtMs) in 0L..MAX_CLOCK_MOVE_MS) audioAtMs else resumedAtMs

        /**
         * A pause from [stoppedAtNanos] to [startedAtNanos], in samples at
         * [sampleRate], and never less than one. The speech gate only checks
         * that a chunk does not start where the last one ended
         * (SpeechGateRun.decide), so any gap starts a fresh window grid and
         * model state after a pause: only "not zero" matters. The length is
         * not exact, and need not be: System.nanoTime stops while the phone
         * is in deep sleep, which a long pause with the microphone off can
         * allow, so such a pause measures shorter than it was.
         */
        fun pauseSamples(stoppedAtNanos: Long, startedAtNanos: Long, sampleRate: Int): Long {
            val nanos = (startedAtNanos - stoppedAtNanos).coerceAtLeast(0L)
            return (nanos / 1_000L * sampleRate / 1_000_000L).coerceAtLeast(1L)
        }
    }
}
