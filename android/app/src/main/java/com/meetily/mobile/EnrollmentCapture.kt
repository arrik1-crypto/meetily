package com.meetily.mobile

import androidx.annotation.StringRes
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * One voiceprint capture in Settings ("Add a voice"), and the rules for
 * whether it may be saved.
 *
 * The capture belongs to the screen that started it. Its stop and discard
 * flags used to be locals of the dialog, so once a rotation or Home took the
 * dialog away nothing could stop the microphone, and the worker went on to
 * save the voiceprint and its audio with nothing on screen to say so. The
 * screen now holds this object and calls [orphan] when it stops or is
 * destroyed.
 *
 * A capture has one fate, decided once: Cancel ([discard]), the screen going
 * away ([orphan]), or the worker claiming the save ([claimSave]). Whichever
 * comes first stands. So a profile is never written after Cancel or behind a
 * screen that has gone, and one that was written is always reported.
 *
 * No Android calls, so the rules can be unit tested.
 */
class EnrollmentCapture {

    /** How a capture ended, which is also what the user is told. */
    enum class Outcome(@StringRes val messageRes: Int?) {
        /** The profile was written. [messageRes] takes the person's name. */
        SAVED(R.string.voice_saved),

        /** Too little audio, or the microphone or the speaker model failed. */
        FAILED(R.string.enroll_failed),

        /** Cancel: the user knows, and nothing is said. */
        DISCARDED(null),

        /** The screen went away while the microphone was open. */
        ORPHANED(R.string.enroll_interrupted)
    }

    private enum class Fate { DISCARDED, ORPHANED, SAVING }

    private val started = AtomicBoolean(false)
    private val fate = AtomicReference<Fate?>(null)

    /** The read loop has to end: Done, Cancel, or the screen going away. */
    @Volatile
    var stopped = false
        private set

    /** The first tap on the dialog's button: true once, when the microphone is to open. */
    fun start(): Boolean = started.compareAndSet(false, true)

    val isStarted: Boolean get() = started.get()

    /** "Done": stop reading and keep what was captured. */
    fun finish() {
        stopped = true
    }

    /** Cancel: stop, and never save. */
    fun discard() {
        fate.compareAndSet(null, Fate.DISCARDED)
        stopped = true
    }

    /**
     * The screen stopped or was destroyed. Only a capture whose microphone
     * is open is ended: a dialog still showing the script has nothing to
     * stop, and stays usable when the screen comes back.
     */
    fun orphan() {
        if (!started.get()) return
        fate.compareAndSet(null, Fate.ORPHANED)
        stopped = true
    }

    /** Nothing has ruled a save out yet; asked before the costly embedding. */
    val mayStillSave: Boolean get() = fate.get() == null

    /**
     * The worker's last step before writing the profile. False when Cancel
     * or the screen going away came first; true makes the save this
     * capture's fate, and neither can undo it afterwards.
     */
    fun claimSave(): Boolean = fate.compareAndSet(null, Fate.SAVING)

    /** [written] is whether the profile store took the sample after [claimSave]. */
    fun outcome(written: Boolean): Outcome = when (fate.get()) {
        Fate.DISCARDED -> Outcome.DISCARDED
        Fate.ORPHANED -> Outcome.ORPHANED
        Fate.SAVING -> if (written) Outcome.SAVED else Outcome.FAILED
        null -> Outcome.FAILED
    }

    /**
     * Whether the read loop goes round again. Bounded by time as well as by
     * samples: a source that delivers too little never fills the buffer, and
     * the loop then ran until something else stopped it.
     */
    fun keepsReading(filled: Int, capacity: Int, elapsedMs: Long, windowMs: Long): Boolean =
        !stopped && filled < capacity && elapsedMs < windowMs + OVERRUN_MS

    companion object {
        /**
         * How far past its window a capture may run. A healthy microphone
         * fills the buffer at the window's end; the allowance covers its
         * start-up delay, so an ordinary capture is never cut short.
         */
        const val OVERRUN_MS = 3_000L

        /** Less audio than this makes no usable voiceprint. */
        const val MIN_SECONDS = 3

        /**
         * Negative read results are terminal for an AudioRecord (a dead
         * source, an invalid state). Taken for "nothing yet", they kept the
         * loop spinning; WhisperRecorder ends its capture on them too.
         */
        fun readFailed(result: Int): Boolean = result < 0

        fun enoughAudio(samples: Int, sampleRate: Int): Boolean =
            samples >= sampleRate * MIN_SECONDS
    }
}
