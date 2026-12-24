package com.meetily.mobile

import com.meetily.mobile.whisper.AacEncoder
import com.meetily.mobile.whisper.MeetingAudioWriter
import com.meetily.mobile.whisper.MeetingAudioWriter.Failure
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The real [MeetingAudioWriter], thread and file included, over an encoder
 * that fails or hangs on demand. In the default mode its file is the only
 * copy of the meeting: 3.24 kept every one of these failures to itself, and
 * the recording ran on over a writer that was dead.
 *
 * The stand-in encoder puts the samples themselves in the file, and the
 * recording is a running count, so what is in the file can be checked
 * sample by sample.
 */
class MeetingAudioWriterTest {

    private lateinit var dir: File
    private lateinit var out: File

    /** Lets hung encoders go, so that no thread outlives its test. */
    private val letGo = CountDownLatch(1)

    @Before
    fun setUp() {
        dir = File.createTempFile("writer", "").apply { delete(); mkdirs() }
        out = File(dir, "meeting.aac")
    }

    @After
    fun tearDown() {
        letGo.countDown()
        dir.deleteRecursively()
    }

    private open class Copier(
        private val leadIn: Int = 0,
        /** How many samples stay inside: two frames and the one being filled, as in an encoder. */
        private val holds: Int = 3 * FRAME
    ) : AacEncoder {
        private val samples = ArrayDeque<Short>().apply { repeat(leadIn) { add(LEAD_IN) } }
        private var ending = false
        override var drained = false
        var calls = 0

        override fun feed(pcm: ShortArray, offset: Int): Int {
            calls++
            // Like a codec's buffer: not always a whole chunk at once.
            val n = minOf(700, pcm.size - offset)
            for (i in 0 until n) samples.add(pcm[offset + i])
            return n
        }

        override fun endInput(): Boolean {
            ending = true
            return true
        }

        override fun next(): ByteArray? {
            if (!ending && samples.size < holds) return null
            if (samples.isEmpty()) {
                drained = ending
                return null
            }
            val bytes = ByteArray(FRAME * 2)
            for (i in 0 until FRAME) {
                val v = if (samples.isEmpty()) PADDING else samples.removeFirst()
                bytes[2 * i] = v.toInt().toByte()
                bytes[2 * i + 1] = (v.toInt() shr 8).toByte()
            }
            return bytes
        }

        override fun release() {}
    }

    private val failures = CopyOnWriteArrayList<Failure>()
    private val spaceReadings = CopyOnWriteArrayList<Long>()
    private val encoders = AtomicInteger(0)

    private fun writer(
        freeBytes: () -> Long = { PLENTY },
        openFile: (File) -> FileOutputStream = { FileOutputStream(it) },
        target: File = out,
        timing: MeetingAudioWriter.Timing = FAST,
        encoder: (Int) -> AacEncoder
    ) = MeetingAudioWriter(
        target,
        onFailed = { failures.add(it) },
        onFreeSpace = { spaceReadings.add(it) },
        newEncoder = { encoder(encoders.incrementAndGet()) },
        freeBytes = freeBytes,
        openFile = openFile,
        timing = timing
    )

    private var next = 0L

    /** The next [n] frames of the recording: a running count, sample by sample. */
    private fun MeetingAudioWriter.record(n: Int, frameSize: Int = 1_600) {
        repeat(n) {
            write(FloatArray(frameSize) { ((next++ % CYCLE).toInt() + 0.5f) / 32767f })
        }
    }

    private fun within(ms: Long, what: String, done: () -> Boolean) {
        val until = System.nanoTime() + ms * 1_000_000
        while (!done()) {
            if (System.nanoTime() > until) fail("not within $ms ms: $what")
            Thread.sleep(2)
        }
    }

    /** The samples of every ADTS frame in [file]; fails on anything that is not one. */
    private fun samplesIn(file: File): List<Int> {
        val bytes = file.readBytes()
        val samples = ArrayList<Int>(bytes.size / 2)
        var at = 0
        while (at < bytes.size) {
            assertTrue("no ADTS header at $at", at + 7 <= bytes.size)
            assertEquals("sync at $at", 0xFF, bytes[at].toInt() and 0xFF)
            assertEquals("sync at $at", 0xF1, bytes[at + 1].toInt() and 0xFF)
            val length = ((bytes[at + 3].toInt() and 3) shl 11) or
                ((bytes[at + 4].toInt() and 0xFF) shl 3) or ((bytes[at + 5].toInt() and 0xFF) shr 5)
            assertTrue("a cut frame at $at", length > 7 && at + length <= bytes.size)
            for (i in at + 7 until at + length step 2) {
                samples.add((bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8))
            }
            at += length
        }
        return samples
    }

    /**
     * Checks that the file is the recording from its first sample, with
     * nothing left out and never more than [mayRepeat] samples heard twice
     * in a row, and returns how many samples of it are there.
     */
    private fun recordedIn(file: File, mayRepeat: Int = 0): Long {
        var expected = 0L
        for (v in samplesIn(file)) {
            if (v == PADDING.toInt() || v == LEAD_IN.toInt()) continue
            val back = Math.floorMod(expected - v, CYCLE.toLong())
            if (back != 0L) {
                assertTrue("after sample $expected comes $v", back <= mayRepeat)
                expected -= back
            }
            expected++
        }
        return expected
    }

    @Test
    fun aHealthyRecordingIsInTheFileOnce() {
        val w = writer { Copier() }
        w.record(100)
        assertTrue(w.finish())
        assertEquals(next, recordedIn(out))
        assertEquals(1, encoders.get())
        assertTrue(failures.isEmpty())
    }

    @Test
    fun anEncoderThatOpensOnlyLaterLosesNothing() {
        val w = writer { n ->
            if (n <= 3) throw IOException("no codec")
            Copier()
        }
        w.record(100)
        within(5_000, "the fourth try") { encoders.get() == 4 }
        w.record(50)
        assertTrue(w.finish())
        assertEquals(next, recordedIn(out))
        assertTrue(failures.isEmpty())
    }

    @Test
    fun anEncoderThatDiesInTheMiddleLosesNothing() {
        // Three deaths in one recording, taking audio and giving it back in
        // turn, each with up to three frames still inside the encoder.
        val w = writer { n ->
            object : Copier(leadIn = 2_048) {
                override fun feed(pcm: ShortArray, offset: Int): Int {
                    if (n in 1..2 && calls == 40 * n) throw IllegalStateException("codec died")
                    return super.feed(pcm, offset)
                }

                override fun next(): ByteArray? {
                    if (n == 3 && calls == 50) throw IllegalStateException("codec died")
                    return super.next()
                }
            }
        }
        w.record(250)
        assertTrue(w.finish())
        assertEquals(4, encoders.get())
        // The lead-in, and what of a frame was in by then.
        assertEquals(next, recordedIn(out, mayRepeat = 2_112 + FRAME))
        assertTrue(failures.isEmpty())
    }

    @Test
    fun anEncoderThatStopsTakingAudioIsReplaced() {
        val w = writer { n ->
            object : Copier() {
                override fun feed(pcm: ShortArray, offset: Int): Int =
                    if (n == 1 && calls >= 60) 0.also { Thread.sleep(2) } else super.feed(pcm, offset)

                override fun next(): ByteArray? = if (n == 1 && calls >= 60) null else super.next()
            }
        }
        w.record(200)
        within(5_000, "a second encoder") { encoders.get() == 2 }
        assertTrue(w.finish())
        assertEquals(next, recordedIn(out, mayRepeat = 2_112 + FRAME))
        assertTrue(failures.isEmpty())
    }

    /** 3.24 waited on such an encoder for ever, and held all it had taken. */
    @Test
    fun anEncoderThatOnlyTakesAudioIsReported() {
        val w = writer {
            object : Copier() {
                override fun next(): ByteArray? = null
            }
        }
        var mostHeld = 0
        var sent = 0
        while (failures.isEmpty() && sent < 6_000) {
            w.record(1)
            sent++
            mostHeld = maxOf(mostHeld, heldBy(w))
            Thread.sleep(1)
        }
        assertEquals(listOf(Failure.NOT_SAVED), failures.toList())
        assertEquals(4, encoders.get())
        // Four times 150 ms at a frame a millisecond, not the whole meeting.
        assertTrue("$mostHeld of $sent held", mostHeld < 2_500)
        assertFalse(w.finish())
    }

    @Test
    fun anEncoderThatStopsGivingAudioBackIsReplaced() {
        val w = writer { n ->
            object : Copier() {
                var given = 0
                override fun next(): ByteArray? =
                    if (n == 1 && given == 60) null else super.next()?.also { given++ }
            }
        }
        val until = System.nanoTime() + 5_000_000_000L
        while (encoders.get() < 2 && System.nanoTime() < until) {
            w.record(1)
            Thread.sleep(1)
        }
        assertEquals(2, encoders.get())
        assertTrue(w.finish())
        assertEquals(next, recordedIn(out, mayRepeat = 2_112 + FRAME))
        assertTrue(failures.isEmpty())
    }

    @Test
    fun anEncoderThatStoppedGivingBackIsNotTakenForDoneAtFinish() {
        val w = writer { n ->
            object : Copier() {
                var given = 0
                override fun next(): ByteArray? =
                    if (n == 1 && given == 5) null else super.next()?.also { given++ }
            }
        }
        // 2 s of audio, of which it gives back a third of a second.
        w.record(20)
        assertTrue(w.finish())
        assertEquals(2, encoders.get())
        assertEquals(next, recordedIn(out, mayRepeat = 2_112 + FRAME))
    }

    @Test
    fun aLongDelayIsNoStall() {
        // Nearly 3 s inside the encoder, so that nothing comes out for twice
        // the time a stalled one is given.
        val w = writer { Copier(holds = 46_400) }
        repeat(60) {
            w.record(1)
            Thread.sleep(10)
        }
        assertTrue(w.finish())
        assertEquals(1, encoders.get())
        assertEquals(next, recordedIn(out))
        assertTrue(failures.isEmpty())
    }

    @Test
    fun anEncoderThatNeverOpensIsReportedOnceAndNothingMoreIsTaken() {
        val w = writer { throw IOException("no codec") }
        w.record(100)
        within(5_000, "the report") { failures.isNotEmpty() }
        assertEquals(4, encoders.get())
        w.record(1_000)
        Thread.sleep(100)
        assertEquals(listOf(Failure.NOT_SAVED), failures.toList())
        assertEquals("frames still held", 0, queueOf(w).size)
        assertFalse(w.finish())
        assertEquals(1, failures.size)
    }

    @Test
    fun aFourthDeathIsReportedAndKeepsWhatWasRecorded() {
        val w = writer { n ->
            object : Copier() {
                override fun feed(pcm: ShortArray, offset: Int): Int {
                    if (calls == 60) throw IllegalStateException("codec $n died")
                    return super.feed(pcm, offset)
                }
            }
        }
        w.record(290)
        within(5_000, "the report") { failures.isNotEmpty() }
        val atReport = out.length()
        assertEquals(listOf(Failure.NOT_SAVED), failures.toList())
        assertEquals(4, encoders.get())
        assertFalse(w.finish())
        assertEquals("closed before it was reported", atReport, out.length())
        // 60 feeds, a third of a frame each on average, four times over, less
        // what stayed inside each encoder and what was fed again.
        val kept = recordedIn(out, mayRepeat = 2_112 + FRAME)
        assertTrue("$kept", kept > 4 * (60 * 1_600 / 3 - 3 * FRAME - 2_112 - FRAME))
    }

    @Test
    fun aHungEncoderIsReportedAndFinishStillReturns() {
        val w = writer {
            object : Copier() {
                override fun feed(pcm: ShortArray, offset: Int): Int {
                    if (calls == 100) letGo.await()
                    return super.feed(pcm, offset)
                }
            }
        }
        // The thread hangs in the encoder: only the full queue shows it.
        val until = System.nanoTime() + 10_000_000_000L
        while (failures.isEmpty() && System.nanoTime() < until) {
            w.record(5)
            Thread.sleep(1)
        }
        assertEquals(1, encoders.get())
        // Capture runs on until its owner stops it, for longer than it takes
        // to be found stuck again.
        val on = System.nanoTime() + 3 * 200_000_000L
        while (System.nanoTime() < on) {
            w.record(5)
            Thread.sleep(1)
        }
        assertEquals(listOf(Failure.NOT_SAVED), failures.toList())
        assertEquals("frames still held", 0, queueOf(w).size)
        val asked = System.nanoTime()
        assertFalse(w.finish())
        val tookMs = (System.nanoTime() - asked) / 1_000_000
        assertTrue("finish took $tookMs ms", tookMs < 2_900)
        // 100 feeds, less what the encoder kept to itself. The last block of
        // it was still in memory when the thread hung.
        val kept = recordedIn(out)
        assertTrue("$kept", kept >= 100 * 1_600 / 3 - 3 * FRAME)
        letGo.countDown()
        Thread.sleep(50)
        assertEquals(1, failures.size)
    }

    @Test
    fun aQueueThatFillsButMovesAgainIsNotStuck() {
        val w = writer(timing = timing(stuckMs = 1_000)) {
            object : Copier() {
                override fun feed(pcm: ShortArray, offset: Int): Int {
                    Thread.sleep(5)
                    return super.feed(pcm, offset)
                }
            }
        }
        // Slower than the audio, and dropping for longer than the limit in
        // all, but never for that long on end.
        val until = System.nanoTime() + 1_600_000_000L
        while (System.nanoTime() < until) {
            w.write(FloatArray(100))
            Thread.sleep(0, 200_000)
        }
        assertTrue("the queue never filled", queueOf(w).size > 250)
        assertTrue(failures.isEmpty())
        w.finish()
    }

    @Test
    fun aFullPhoneIsReportedAtOnceWithoutARetry() {
        val full = File("/dev/full")
        assertTrue("needs /dev/full", full.exists())
        val w = writer(freeBytes = { 4_096L }, target = full) { Copier() }
        w.record(100)
        within(5_000, "the report") { failures.isNotEmpty() }
        assertEquals(listOf(Failure.STORAGE_FULL), failures.toList())
        assertEquals(1, encoders.get())
        assertFalse(w.finish())
        assertEquals(1, failures.size)
    }

    /** A phone with room for [capacity] bytes of the recording: what fits is written, then it fails. */
    private class Phone(@Volatile var capacity: Long) {
        fun open(file: File): FileOutputStream = object : FileOutputStream(file) {
            override fun write(b: ByteArray, off: Int, len: Int) {
                val fits = (capacity - channel.position()).coerceIn(0L, len.toLong()).toInt()
                super.write(b, off, fits)
                if (fits < len) throw IOException("No space left on device")
            }
        }
    }

    @Test
    fun whatWasEncodedOnAFullPhoneIsSavedOnceThereIsRoom() {
        // Full after one block and a half, and within the first one.
        for (capacity in listOf(100_000L, 1_000L)) {
            failures.clear()
            val encoded = AtomicInteger(0)
            val phone = Phone(capacity)
            val w = writer(freeBytes = { 0L }, openFile = phone::open) {
                object : Copier() {
                    override fun next(): ByteArray? = super.next()?.also { encoded.incrementAndGet() }
                }
            }
            w.record(100)
            within(5_000, "the report") { failures.isNotEmpty() }
            assertEquals(listOf(Failure.STORAGE_FULL), failures.toList())
            assertTrue("nothing to be kept", w.holdsAudio)
            assertTrue(samplesIn(out).size < encoded.get() * FRAME)
            assertEquals(capacity > 65_536, samplesIn(out).isNotEmpty())
            phone.capacity = Long.MAX_VALUE
            assertFalse(w.finish())
            assertEquals(encoded.get() * FRAME, samplesIn(out).size)
            assertFalse(w.holdsAudio)
        }
    }

    @Test
    fun aPhoneStillFullAtFinishKeepsWholeFramesAndDoesNotWait() {
        val w = writer(freeBytes = { 0L }, openFile = Phone(100_000)::open) { Copier() }
        w.record(100)
        within(5_000, "the report") { failures.isNotEmpty() }
        val kept = samplesIn(out).size
        assertTrue("$kept", kept > 0)
        val asked = System.nanoTime()
        assertFalse(w.finish())
        assertTrue((System.nanoTime() - asked) / 1_000_000 < 2_900)
        assertEquals(kept, samplesIn(out).size)
        assertEquals(1, failures.size)
    }

    @Test
    fun aFileThatCannotBeOpenedOnAFullPhoneIsReportedAtOnce() {
        val w = writer(freeBytes = { 0L }, target = File(dir, "gone/meeting.aac")) { Copier() }
        within(5_000, "the report") { failures.isNotEmpty() }
        assertEquals(listOf(Failure.STORAGE_FULL), failures.toList())
        assertEquals(1, encoders.get())
        assertFalse(w.holdsAudio)
        assertFalse(w.finish())
    }

    @Test
    fun aWriteThatFailsWithRoomLeftIsMadeAgain() {
        val writes = AtomicInteger(0)
        val w = writer(
            openFile = { file ->
                object : FileOutputStream(file) {
                    override fun write(b: ByteArray, off: Int, len: Int) {
                        if (writes.incrementAndGet() == 2) {
                            super.write(b, off, len / 3)
                            throw IOException("interrupted")
                        }
                        super.write(b, off, len)
                    }
                }
            }
        ) { Copier() }
        w.record(150)
        assertTrue(w.finish())
        assertTrue("the write that failed was not made", writes.get() >= 3)
        assertEquals(2, encoders.get())
        assertEquals(next, recordedIn(out, mayRepeat = 2_112 + FRAME))
        assertTrue(failures.isEmpty())
    }

    @Test
    fun finishEndsAWaitForTheNextTry() {
        val w = writer(timing = timing(retryWaitMs = 60_000)) { n ->
            if (n == 1) throw IOException("no codec")
            Copier()
        }
        w.record(100)
        within(5_000, "the first try") { encoders.get() == 1 }
        val asked = System.nanoTime()
        assertTrue(w.finish())
        assertTrue((System.nanoTime() - asked) / 1_000_000 < 2_900)
        assertEquals(next, recordedIn(out))
    }

    @Test
    fun anEncoderThatNeverSaysItIsDoneDoesNotHoldFinishUp() {
        val w = writer {
            object : Copier() {
                override fun endInput(): Boolean = true
            }
        }
        w.record(100)
        val asked = System.nanoTime()
        assertTrue(w.finish())
        assertTrue((System.nanoTime() - asked) / 1_000_000 < 2_900)
        // All but the frames it never gave back.
        assertTrue(recordedIn(out) >= next - 3 * FRAME)
        assertTrue(failures.isEmpty())
    }

    @Test
    fun theFreeSpaceIsReadWhileRecordingAndNotAfterFinish() {
        val w = writer(freeBytes = { 12_345L }, timing = timing(lookAtSpaceMs = 20)) { Copier() }
        within(5_000, "three readings") { spaceReadings.size >= 3 }
        assertEquals(12_345L, spaceReadings.first())
        w.finish()
        val read = spaceReadings.size
        Thread.sleep(80)
        assertEquals(read, spaceReadings.size)
    }

    @Test
    fun theDefaultWaitsFitTheQueue() {
        val t = MeetingAudioWriter.Timing()
        assertEquals(3, t.retryWaitsMs.size)
        assertEquals(10_000L, t.stuckMs)
        assertEquals(60_000L, t.lookAtSpaceMs)
        // The queue holds 300 frames of 100 ms. An encoder that stalls, and
        // the next two after it, are replaced before a frame is dropped.
        val untilFourth = 3 * t.stallMs + t.retryWaitsMs.sum()
        assertTrue("$untilFourth", untilFourth < MeetingAudioWriter.QUEUE_CAP * 100L)
        // completeFinish waits 3 s for the file to close.
        assertTrue(t.finishStallMs < 3_000L)
    }

    private fun Any.field(name: String): Any? =
        javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

    private fun queueOf(w: MeetingAudioWriter) = w.field("queue") as BlockingQueue<*>

    /** How many pieces of audio [w] keeps for a next encoder. */
    private fun heldBy(w: MeetingAudioWriter): Int =
        (w.field("feed")!!.field("chunks") as Collection<*>).size

    private companion object {
        const val FRAME = MeetingAudioWriter.FRAME_SAMPLES
        const val CYCLE = 30_011
        const val PADDING: Short = -2
        const val LEAD_IN: Short = -3
        const val PLENTY = 10_000_000_000L

        fun timing(stuckMs: Long = 200, retryWaitMs: Long = 20, lookAtSpaceMs: Long = 60_000) =
            MeetingAudioWriter.Timing(
                stuckMs = stuckMs, stallMs = 150, finishStallMs = 300,
                retryWaitsMs = List(3) { retryWaitMs }, lookAtSpaceMs = lookAtSpaceMs
            )

        val FAST = timing()
    }
}
