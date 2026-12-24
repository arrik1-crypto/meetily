package com.meetily.mobile.whisper

import com.meetily.mobile.data.RecordingSpace
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Encodes the live 16 kHz mono float capture into an ADTS AAC file on its
 * own thread. ADTS (rather than an .m4a container) is deliberate: every
 * frame is self-describing, so a crash mid-meeting still leaves a playable
 * file — matching the transcript's crash-safe incremental saves.
 *
 * Feed [write] from the audio thread (it never blocks; overflow drops the
 * frame rather than stalling capture) and call [finish] once at the end.
 *
 * In the default mode this file is the only copy of the meeting, so trouble
 * is never kept quiet. An encoder that cannot be opened, dies or stops
 * working is replaced by a new one that carries on in the same file (the
 * frames stand alone), up to [Timing.retryWaitsMs].size times a recording;
 * the queue holds what is captured meanwhile, and what the old encoder had
 * not given back is fed again ([EncoderFeed]). When that does not help, the
 * phone is full, or the writer's thread hangs, [onFailed] says so once and
 * nothing more is taken. The file then holds what was encoded up to there,
 * apart from a last block of up to about 8 s on a full phone, or behind a
 * thread that hangs: that one stays in memory, and [finish] writes it if the
 * phone has room for it by then.
 */
class MeetingAudioWriter internal constructor(
    private val outFile: File,
    /** The writer gave up. Called once at most, on its thread or the audio thread. */
    private val onFailed: (Failure) -> Unit,
    /** The free space, about once a minute while recording. Writer thread. */
    private val onFreeSpace: (Long) -> Unit,
    private val newEncoder: () -> AacEncoder,
    private val freeBytes: () -> Long,
    openFile: (File) -> FileOutputStream,
    private val timing: Timing
) {
    constructor(
        outFile: File,
        onFailed: (Failure) -> Unit,
        onFreeSpace: (Long) -> Unit
    ) : this(
        outFile, onFailed, onFreeSpace,
        newEncoder = { PhoneAacEncoder() },
        freeBytes = { outFile.parentFile?.usableSpace ?: 0L },
        openFile = { FileOutputStream(it) },
        timing = Timing()
    )

    /** Why no more audio is being saved. */
    enum class Failure {
        /** The file could not be written, and hardly any space is free. */
        STORAGE_FULL,

        /** Anything else: the encoder, the file, or a thread that hangs. */
        NOT_SAVED
    }

    /** The waits, in one place so that the tests need not sit through them. */
    internal class Timing(
        /** The queue full and dropping for this long means the thread hangs. */
        val stuckMs: Long = 10_000L,
        /**
         * An encoder that neither takes nor gives anything for this long is
         * replaced; one that owes much already ([OWED_AT_MOST]), when it
         * gives nothing.
         */
        val stallMs: Long = 5_000L,
        /** The same once Finish was tapped, when somebody is waiting for the file. */
        val finishStallMs: Long = 2_000L,
        /**
         * Before each retry. A crashed media service needs a second or two to
         * come back. Together with [stallMs] well inside the queue's 30 s.
         */
        val retryWaitsMs: List<Long> = listOf(500L, 2_000L, 5_000L),
        val lookAtSpaceMs: Long = RecordingSpace.LOOK_EVERY_MS
    )

    private val queue = LinkedBlockingQueue<FloatArray>(QUEUE_CAP)
    @Volatile private var running = true
    private val failure = AtomicReference<Failure?>(null)

    /** When [queue] was first found full without a gap since; 0 when it was not. */
    @Volatile private var fullSinceNanos = 0L

    /**
     * Loudness of exactly the frames that went into the file, for the Audio
     * tab's waveform. Without it a live recording had no waveform until the
     * tab decoded the whole file again — seconds of full-core CPU an hour.
     * Filled on the encoder thread only.
     */
    private val loudness = com.meetily.mobile.data.Waveform.collector()

    // The encoder thread's own, except AdtsFile.close (see [finish]).
    private val file = AdtsFile(outFile, openFile)
    private val feed = EncoderFeed(LEAD_IN_SAMPLES)
    private var lookedAtSpaceNanos = System.nanoTime()

    // Last: the thread uses everything above.
    private val thread = Thread {
        try {
            encodeAll()
        } catch (_: Throwable) {
            giveUp(Failure.NOT_SAVED)
        }
    }.apply {
        name = "meeting-audio-writer"
        start()
    }

    /** Non-blocking; drops the frame if the encoder can't keep up. */
    fun write(frame: FloatArray) {
        if (!running || failure.get() != null) return
        if (queue.offer(frame)) {
            fullSinceNanos = 0L
            // Given up between the check and the offer: nothing reads it any more.
            if (failure.get() != null) queue.clear()
            return
        }
        // The thread itself may hang in the encoder or the file, and then
        // only the queue shows it.
        val now = System.nanoTime()
        val since = fullSinceNanos
        if (since == 0L) {
            fullSinceNanos = now
        } else if (now - since >= nanos(timing.stuckMs)) {
            giveUp(Failure.NOT_SAVED)
        }
    }

    private fun giveUp(reason: Failure) {
        if (!failure.compareAndSet(null, reason)) return
        queue.clear()
        onFailed(reason)
    }

    /**
     * Flushes and closes the file. Blocking (bounded); call off the audio
     * thread. Returns true if the file was written successfully.
     */
    fun finish(): Boolean {
        running = false
        val gaveUp = failure.get() != null
        try {
            thread.join(if (gaveUp) HUNG_JOIN_MS else 20_000L)
        } catch (_: InterruptedException) {
        }
        // Given up on, for a full phone or a thread that hangs: the last
        // block it had encoded is still in memory, and is written from here.
        if (failure.get() != null) file.close(HUNG_JOIN_MS)
        return failure.get() == null && outFile.length() > 0
    }

    /**
     * Something of the recording is encoded and not in the file yet, so
     * there is something to keep even while the file is empty: [finish]
     * writes it, unless the phone is still full.
     */
    val holdsAudio: Boolean get() = file.holdsFrames

    /**
     * Caches the waveform of the finished file. Call after [finish] returned
     * true; does nothing if the encoder thread is somehow still running, as
     * the histogram is then still being written.
     */
    fun saveWaveform(context: android.content.Context): Boolean {
        if (thread.isAlive || !outFile.exists()) return false
        return com.meetily.mobile.data.Waveform.saveFrom(context, outFile.name, loudness)
    }

    /** One encoder after another until everything is in the file, or [giveUp]. */
    private fun encodeAll() {
        var retries = 0
        while (true) {
            val trouble = try {
                encode()
                null
            } catch (t: Throwable) {
                t
            }
            if (trouble == null || failure.get() != null) {
                if (!file.close(HUNG_JOIN_MS)) giveUp(Failure.NOT_SAVED)
                return
            }
            val full = trouble is AdtsFile.Unwritable && RecordingSpace.isFull(freeBytes())
            if (full || retries == timing.retryWaitsMs.size) {
                // Closed before anybody hears of it, so that what was
                // recorded is in the file by then. Not on a full phone,
                // whose owner is asked to free up space before Finish: the
                // block that did not fit is kept until then.
                if (!full) file.close(HUNG_JOIN_MS)
                giveUp(if (full) Failure.STORAGE_FULL else Failure.NOT_SAVED)
                return
            }
            waitBeforeRetry(timing.retryWaitsMs[retries])
            retries++
            feed.rewind()
        }
    }

    /** Ends early once Finish is tapped: the file is waited for then. */
    private fun waitBeforeRetry(waitMs: Long) {
        val until = System.nanoTime() + nanos(waitMs)
        while (running && failure.get() == null && System.nanoTime() < until) Thread.sleep(20)
    }

    /**
     * Encodes with one encoder until the recording is finished and all of it
     * written, or the writer has given up. Throws on any trouble; [feed] and
     * [file] then hold what the next encoder needs.
     */
    private fun encode() {
        val encoder = newEncoder()
        try {
            file.open()
            var inputDone = false
            var movedNanos = System.nanoTime()
            while (failure.get() == null) {
                lookAtSpace()
                var moved = false
                // It took audio, or there was none to take, as in a pause.
                var inputFlows = false
                if (!inputDone) {
                    if (feed.isEmpty) {
                        val next = queue.poll(50, TimeUnit.MILLISECONDS)
                        if (next != null) {
                            loudness.add(next)
                            feed.add(toPcm16(next))
                        } else if (!running && queue.isEmpty()) {
                            inputDone = encoder.endInput()
                            moved = inputDone
                        } else {
                            inputFlows = true
                        }
                    }
                    if (!feed.isEmpty) {
                        val taken = encoder.feed(feed.chunk, feed.offset)
                        if (taken > 0) {
                            feed.fed(taken)
                            inputFlows = true
                        }
                    }
                }
                // No stall, unless it only ever takes: everything it has
                // not given back is held (EncoderFeed), without a bound.
                if (inputFlows && feed.owed <= OWED_AT_MOST) moved = true
                val frame = encoder.next()
                if (frame != null) {
                    feed.cameOut(FRAME_SAMPLES)
                    file.add(frame)
                    moved = true
                }
                if (encoder.drained) break
                val now = System.nanoTime()
                if (moved) {
                    movedNanos = now
                } else if (now - movedNanos >= nanos(if (running) timing.stallMs else timing.finishStallMs)) {
                    // Everything is in, and the encoder never says it is
                    // done: at most its last frames are missing.
                    if (!running && feed.isEmpty && queue.isEmpty() && feed.owed <= LAST_FRAMES) break
                    throw IllegalStateException("the encoder stopped working")
                }
            }
            feed.clear()
            file.flush()
        } finally {
            try {
                encoder.release()
            } catch (_: Throwable) {
            }
        }
    }

    private fun lookAtSpace() {
        val now = System.nanoTime()
        if (!running || now - lookedAtSpaceNanos < nanos(timing.lookAtSpaceMs)) return
        lookedAtSpaceNanos = now
        onFreeSpace(freeBytes())
    }

    private fun nanos(ms: Long): Long = TimeUnit.MILLISECONDS.toNanos(ms)

    private fun toPcm16(samples: FloatArray): ShortArray {
        val out = ShortArray(samples.size)
        for (i in samples.indices) {
            val v = (samples[i] * 32767f).toInt().coerceIn(-32768, 32767)
            out[i] = v.toShort()
        }
        return out
    }

    internal companion object {
        const val SAMPLE_RATE = 16_000

        // ~100 ms frames; 300 entries ≈ 30 s of headroom before drops.
        const val QUEUE_CAP = 300

        /** Samples in one AAC-LC frame. */
        const val FRAME_SAMPLES = 1_024

        /** The most an AAC encoder puts ahead of the audio; see [EncoderFeed]. */
        const val LEAD_IN_SAMPLES = 2_112

        /**
         * How much audio an encoder may keep to itself, 3 s: one that works
         * holds two or three frames, and has given some back long before.
         * Past this only a frame counts as a sign that it works.
         */
        const val OWED_AT_MOST = 3L * SAMPLE_RATE

        /** The same at the end of the recording, half a second. */
        const val LAST_FRAMES = SAMPLE_RATE / 2L

        /** How long a thread or a lock that may hang is waited for at the end. */
        private const val HUNG_JOIN_MS = 1_000L
    }
}
