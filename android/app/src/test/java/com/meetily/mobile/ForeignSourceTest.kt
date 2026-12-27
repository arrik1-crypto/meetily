package com.meetily.mobile

import com.meetily.mobile.data.ForeignSource
import com.meetily.mobile.data.ForeignSource.End
import com.meetily.mobile.data.ImportSpace
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * ForeignSource against sources that end, throw, wait for ever, and go on
 * after they were given up. Time without progress is an injected clock, but
 * for one test of the real one, and the looks are mostly a few milliseconds
 * apart, so a test here waits for a fifth of a second at most.
 */
class ForeignSourceTest {

    @get:Rule
    val temp = TemporaryFolder()

    /** A wait that never ends is what this is about: it fails its test, not the whole run. */
    @get:Rule
    val limit: Timeout = Timeout.seconds(60)

    /** Lets every fake source that is still waiting go on. */
    private val release = CountDownLatch(1)

    /** Whatever left a thread uncaught; on a phone it would have ended the process. */
    private val escaped = CopyOnWriteArrayList<Throwable>()
    private var handlerBefore: Thread.UncaughtExceptionHandler? = null

    @Before
    fun watchThreads() {
        handlerBefore = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> escaped.add(e) }
    }

    @After
    fun letGo() {
        release.countDown()
        Thread.setDefaultUncaughtExceptionHandler(handlerBefore)
        assertTrue("left a thread: $escaped", escaped.isEmpty())
    }

    /**
     * A clock that stands still until a step or the worker moves it. A test
     * that uses it does not depend on how fast the machine is.
     */
    private class HandClock {
        private val now = AtomicLong(0)
        private val asked = AtomicInteger(0)

        /** For the worker, which asks after each look that found nothing, and after taking something. */
        fun read(): Long {
            asked.incrementAndGet()
            return now.get()
        }

        fun advance(ms: Long) {
            now.addAndGet(ms)
        }

        /** Holds [step] until the worker has dealt with the time as it is now, or has given the step up. */
        fun untilCounted(step: ForeignSource.Step<*>) {
            // The next look sees that time, and at the one after it is dealt with.
            val from = asked.get()
            while (asked.get() < from + 2 && !step.stopped) Thread.sleep(1)
        }
    }

    private fun source(
        maxStuck: Int = ForeignSource.MAX_STUCK,
        silentAfterMs: Long = ForeignSource.SILENT_AFTER_MS,
        graceMs: Long = 1L,
        nowMs: () -> Long = { 0L }
    ) = ForeignSource(maxStuck, silentAfterMs, lookMs = 1L, graceMs = graceMs, nowMs = nowMs)

    private fun eventually(what: String, met: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (!met()) {
            assertTrue(what, System.nanoTime() < until)
            Thread.sleep(1)
        }
    }

    /** Cancel once [this] has counted down: the step has got as far as the test wants. */
    private fun CountDownLatch.reached(): () -> Boolean = { count == 0L }

    // --- A step that ends -------------------------------------------------------

    @Test
    fun aStepThatEndsGivesItsValueFromAThreadOfItsOwn() {
        val source = source()
        val file = temp.newFile("work")
        var ran: Thread? = null
        val end = source.run({ false }, file) { step ->
            ran = Thread.currentThread()
            assertFalse(step.stopped)
            file.writeText("whole")
            42
        }
        assertEquals(42, (end as End.Done).value)
        assertNotEquals(Thread.currentThread(), ran)
        // The process can end while one of these is stuck.
        assertTrue(ran!!.isDaemon)
        assertEquals("whole", file.readText())
        assertEquals(0, source.stuckNow)
    }

    @Test
    fun whatAStepThrowsIsReportedAndItsFileGoes() {
        val file = temp.newFile("work")
        for (error in listOf(IOException("gone"), OutOfMemoryError("made up"))) {
            file.writeText("half")
            val end = source().run({ false }, file) { throw error }
            assertSame(error, (end as End.Failed).error)
            assertFalse(file.exists())
        }
    }

    @Test
    fun whatIsHandedOverArrivesInOrderOnTheWaitingThreadAndBeforeTheEnd() {
        val here = Thread.currentThread()
        val got = ArrayList<Int>()
        val end = source().run<Int, String>(
            { false },
            take = {
                assertSame(here, Thread.currentThread())
                got.add(it)
            }
        ) { step ->
            for (i in 0 until 500) step.give(i)
            "done"
        }
        assertEquals("done", (end as End.Done).value)
        assertEquals((0 until 500).toList(), got)

        // What came before a failure counts too.
        got.clear()
        val failed = source().run<Int, Unit>({ false }, take = { got.add(it) }) { step ->
            step.give(1)
            step.give(2)
            throw IOException("the stream broke off")
        }
        assertTrue(failed is End.Failed)
        assertEquals(listOf(1, 2), got)

        // And what still waits when the step has ended: a recording's last sound.
        got.clear()
        val busy = CountDownLatch(1)
        val ended = CountDownLatch(1)
        val late = source().run<Int, String>(
            { false },
            take = {
                got.add(it)
                busy.countDown()
                ended.await()
                Thread.sleep(5)
            }
        ) { step ->
            step.give(1)
            busy.await()
            step.give(2)
            ended.countDown()
            "done"
        }
        assertEquals("done", (late as End.Done).value)
        assertEquals(listOf(1, 2), got)
    }

    /** The next look only bounds the wait: the worker is woken by what comes, and by the end. */
    @Test
    fun whatComesIsNotLeftUntilTheNextLook() {
        val worker = Thread.currentThread()
        // One look would last longer than a test may.
        val source = ForeignSource(lookMs = 600_000L, graceMs = 1L, nowMs = { 0L })
        val got = CopyOnWriteArrayList<Int>()
        fun untilItWaits() = eventually("the worker does not wait") {
            worker.state == Thread.State.TIMED_WAITING
        }
        val end = source.run<Int, String>({ false }, take = { got.add(it) }) { step ->
            for (i in 1..3) {
                untilItWaits()
                step.give(i)
                eventually("$i was not taken") { got.size == i }
            }
            untilItWaits()
            "done"
        }
        assertEquals("done", (end as? End.Done)?.value)
        assertEquals(listOf(1, 2, 3), got.toList())
    }

    @Test
    fun aStepDoesNotRunAheadOfTheWorker() {
        val given = AtomicInteger(0)
        var most = 0
        val end = source().run<Int, Unit>(
            { false },
            take = { most = maxOf(most, given.get() - it) }
        ) { step ->
            for (i in 0 until 200) {
                step.give(i)
                given.incrementAndGet()
            }
        }
        assertTrue(end is End.Done)
        // Eight waiting, those the worker took at one look, and the one being handed over.
        assertTrue("ran $most ahead", most <= 17)
    }

    @Test
    fun anErrorOfTheWorkerEndsTheStepAndIsThrownOn() {
        val source = source()
        val file = temp.newFile("work")
        val giving = AtomicReference<Thread>()
        val ended = CountDownLatch(1)
        // Until then the step has handed over all there is room for, and waits.
        val failing: (Int) -> Unit = {
            eventually("the step does not wait") { giving.get().state == Thread.State.WAITING }
            throw IllegalStateException("engine")
        }
        try {
            source.run<Int, Unit>({ false }, file, failing) { step ->
                giving.set(Thread.currentThread())
                try {
                    while (true) step.give(1)
                } finally {
                    ended.countDown()
                }
            }
            fail("the worker's own error was swallowed")
        } catch (e: IllegalStateException) {
            assertEquals("engine", e.message)
        }
        assertTrue(ended.await(20, TimeUnit.SECONDS))
        assertFalse(file.exists())
        eventually("still counted as stuck") { source.stuckNow == 0 }
    }

    // --- Cancel -------------------------------------------------------------------

    @Test
    fun cancelledBeforeTheStartNothingIsAsked() {
        val asked = AtomicBoolean(false)
        val end = source().run({ true }) { asked.set(true) }
        assertSame(End.Cancelled, end)
        Thread.sleep(5)
        assertFalse(asked.get())
    }

    @Test
    fun cancelEndsTheWaitForASourceThatNeverAnswers() {
        val source = source()
        val file = temp.newFile("work")
        val waiting = CountDownLatch(1)
        val end = source.run(waiting.reached(), file) {
            waiting.countDown()
            release.await()
        }
        // Here at all is the point: the source has not let go yet.
        assertSame(End.Cancelled, end)
        assertFalse(file.exists())
        assertEquals(1, source.stuckNow)
        release.countDown()
        eventually("the place was not given back") { source.stuckNow == 0 }
    }

    /**
     * Cancel at every point of a copy: whatever had been read or written by
     * then, the wait ends as cancelled, no file is left and the source is
     * closed.
     */
    @Test
    fun cancelAtAnyPointOfACopyLeavesNothing() {
        for (after in 0..6) {
            val source = source()
            val file = File(temp.root, "copy-$after")
            val reads = AtomicInteger(0)
            val closed = AtomicBoolean(false)
            val slow = object : InputStream() {
                override fun read(): Int = throw AssertionError("not one by one")
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    // Endless, so that only Cancel can end it.
                    reads.incrementAndGet()
                    b.fill(7, off, off + len)
                    return len
                }
                override fun close() = closed.set(true)
            }
            val end = source.run({ reads.get() > after }, file) { step ->
                step.watch(slow).use { input ->
                    file.outputStream().use {
                        ImportSpace.copy(input, it, ImportSpace.Meter(Long.MAX_VALUE) { Long.MAX_VALUE }) {
                            step.stopped
                        }
                    }
                }
            }
            assertSame(End.Cancelled, end)
            eventually("the step went on after $after reads") { source.stuckNow == 0 }
            assertTrue(closed.get())
            assertFalse("left a file after $after reads", file.exists())
        }
    }

    @Test
    fun cancelBetweenTwoThingsHandedOverStopsThere() {
        for (after in 0..4) {
            val got = ArrayList<Int>()
            val end = source().run<Int, Unit>({ got.size > after }, take = { got.add(it) }) { step ->
                for (i in 0 until 100) step.give(i)
            }
            assertSame(End.Cancelled, end)
            assertEquals((0..after).toList(), got)
        }
    }

    /** It is not stuck, so it takes no place among those that are; but its file is wanted no more. */
    @Test
    fun aStepThatHadEndedWhenCancelCameTakesNoPlace() {
        val source = source(maxStuck = 1)
        repeat(3) { n ->
            val file = File(temp.root, "whole $n")
            val thread = AtomicReference<Thread>()
            val cancel = AtomicBoolean(false)
            val end = source.run<Int, Unit>(
                { cancel.get() }, file,
                take = {
                    // Dealt with until the step's thread has gone, and only then cancelled.
                    thread.get().join(20_000)
                    assertFalse(thread.get().isAlive)
                    cancel.set(true)
                }
            ) { step ->
                thread.set(Thread.currentThread())
                file.writeText("whole")
                step.give(n)
            }
            assertSame(End.Cancelled, end)
            assertFalse(file.exists())
            assertEquals(0, source.stuckNow)
        }
    }

    // --- What a step that was given up may still do ------------------------------

    /** It answers after all: what it brings then is not written, handed on or kept. */
    @Test
    fun aSourceThatAnswersLateReachesNothing() {
        // With bytes, with none, and as at its end, which closing it can look like.
        for (answer in listOf(10, 0, -1)) answersLate(answer)
    }

    private fun answersLate(answer: Int) {
        val source = source()
        val file = File(temp.root, "late")
        val got = CopyOnWriteArrayList<Int>()
        val waiting = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        val written = AtomicInteger(0)
        val afterwards = AtomicBoolean(false)
        val ended = CountDownLatch(1)
        val late = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (written.get() == 0) {
                    written.incrementAndGet()
                    return 10
                }
                waiting.countDown()
                goOn.await()
                return answer
            }
        }
        val end = source.run<Int, Unit>(waiting.reached(), file, take = { got.add(it) }) { step ->
            try {
                val input = step.watch(late)
                file.outputStream().use { out ->
                    val buffer = ByteArray(10)
                    while (true) {
                        val n = input.read(buffer)
                        if (afterwards.get()) written.set(-1)
                        step.give(n)
                        out.write(buffer, 0, n)
                    }
                }
            } finally {
                ended.countDown()
            }
        }
        assertSame(End.Cancelled, end)
        val before = got.toList()
        afterwards.set(true)
        goOn.countDown()
        assertTrue(ended.await(20, TimeUnit.SECONDS))
        eventually("still counted as stuck") { source.stuckNow == 0 }
        // The read that was waiting did not even return to the step.
        assertEquals(1, written.get())
        assertEquals(before, got.toList())
        assertFalse(file.exists())
    }

    @Test
    fun everyWayOnIsClosedOnceTheStepWasGivenUp() {
        val source = source()
        val waiting = CountDownLatch(1)
        val refused = CopyOnWriteArrayList<String>()
        val seen = AtomicBoolean(false)
        val lateStreamClosed = AtomicBoolean(false)
        val lateReads = AtomicInteger(0)
        val ended = CountDownLatch(1)
        source.run<Int, Unit>(waiting.reached(), take = { fail("handed on: $it") }) { step ->
            val opened = step.watch(object : InputStream() {
                override fun read(): Int = lateReads.incrementAndGet()
            })
            waiting.countDown()
            release.await()
            seen.set(step.stopped)
            fun refuses(what: String, go: () -> Unit) {
                try {
                    go()
                } catch (_: RuntimeException) {
                    refused.add(what)
                }
            }
            refuses("check") { step.check() }
            refuses("moved") { step.moved() }
            refuses("read") { opened.read() }
            refuses("read") { opened.read(ByteArray(8)) }
            refuses("give") { step.give(1) }
            refuses("ifStuck") { step.ifStuck { } }
            refuses("watch") {
                step.watch(object : InputStream() {
                    override fun read(): Int = 1
                    override fun close() = lateStreamClosed.set(true)
                })
            }
            ended.countDown()
        }
        release.countDown()
        assertTrue(ended.await(20, TimeUnit.SECONDS))
        assertTrue(seen.get())
        assertEquals(
            listOf("check", "moved", "read", "read", "give", "ifStuck", "watch"), refused.toList()
        )
        assertEquals("the source was asked again", 0, lateReads.get())
        assertTrue("a source opened too late stays open", lateStreamClosed.get())
    }

    @Test
    fun aFileMadeOnlyAfterTheStepWasGivenUpGoesToo() {
        val source = source()
        val file = File(temp.root, "made late")
        val waiting = CountDownLatch(1)
        source.run(waiting.reached(), file) {
            waiting.countDown()
            release.await()
            // Between a look at the flag and the next one.
            file.writeText("too late")
        }
        assertFalse(file.exists())
        release.countDown()
        eventually("still counted as stuck") { source.stuckNow == 0 }
        assertFalse(file.exists())
    }

    @Test
    fun whatAStepThrowsAfterItWasGivenUpGoesNowhere() {
        val source = source()
        val waiting = CountDownLatch(4)
        val throwing = listOf<() -> Throwable>(
            { IOException("late") }, { IllegalStateException("late") },
            { OutOfMemoryError("late") }, { StackOverflowError("late") }
        )
        for (each in throwing) {
            val one = CountDownLatch(1)
            val end = source.run(one.reached()) {
                one.countDown()
                waiting.countDown()
                release.await()
                throw each()
            }
            assertSame(End.Cancelled, end)
        }
        release.countDown()
        eventually("still counted as stuck") { source.stuckNow == 0 }
        // letGo() looks at what left a thread.
    }

    // --- No progress ----------------------------------------------------------------

    @Test
    fun aSourceThatBringsNothingForTenMinutesIsGivenUp() {
        assertEquals(10 * 60 * 1000L, ForeignSource.SILENT_AFTER_MS)
        val looks = AtomicInteger(0)
        val source = ForeignSource(lookMs = 0L, graceMs = 1L, nowMs = { looks.incrementAndGet() * 1_000L })
        val file = temp.newFile("work")
        val end = source.run({ false }, file) { release.await() }
        assertSame(End.Silent, end)
        assertFalse(file.exists())
        // One look a second: not before 600 of them.
        assertTrue("given up after ${looks.get()} s", looks.get() in 600..602)
    }

    /** What it brought before does not hold for ever. */
    @Test
    fun aSourceThatStopsHalfWayIsGivenUpToo() {
        val waiting = CountDownLatch(1)
        val looks = AtomicInteger(0)
        val source = source(silentAfterMs = 5_000L, nowMs = {
            if (waiting.count > 0L) 0L else looks.incrementAndGet() * 1_000L
        })
        val file = File(temp.root, "half")
        val half = object : InputStream() {
            var reads = 0
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (reads++ < 3) return len
                waiting.countDown()
                release.await()
                return -1
            }
        }
        // Cancelled only if it is not given up long after it should be.
        val end = source.run({ looks.get() > 1_000 }, file) { step ->
            step.watch(half).use { input ->
                file.outputStream().use {
                    ImportSpace.copy(input, it, ImportSpace.Meter(Long.MAX_VALUE) { Long.MAX_VALUE }) {
                        step.stopped
                    }
                }
            }
        }
        assertSame(End.Silent, end)
        assertFalse(file.exists())
    }

    /** By the clock a phone has: the ten minutes are neither moments nor days. */
    @Test
    fun theTimeWithoutProgressIsRealTime() {
        val source = ForeignSource(silentAfterMs = 200L, lookMs = 1L, graceMs = 1L)
        val from = System.nanoTime()
        fun tookMs() = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - from)
        val end = source.run({ tookMs() > 30_000L }) { release.await() }
        assertSame(End.Silent, end)
        assertTrue("given up after ${tookMs()} ms", tookMs() >= 190L)
    }

    @Test
    fun progressStartsTheTimeAgain() {
        // Three seconds without progress would be too long, and the source
        // takes two or so for each of its thirty steps.
        val clock = AtomicLong(0)
        val moves = AtomicInteger(0)
        val source = source(silentAfterMs = 3_000L, nowMs = { clock.get() })
        val end = source.run({ false }) { step ->
            repeat(30) {
                Thread.sleep(3)
                clock.addAndGet(900)
                Thread.sleep(3)
                clock.addAndGet(900)
                step.moved()
                moves.incrementAndGet()
                // Let the worker see it before time passes again.
                Thread.sleep(3)
            }
            "whole"
        }
        assertEquals("whole", (end as? End.Done)?.value)
        assertEquals(30, moves.get())
    }

    /**
     * How a step ends that reads twenty times with [read], from a source that
     * lets two seconds go by before each [answer], when five without progress
     * are too many.
     */
    private fun twentySlowReads(answer: Int, read: (InputStream) -> Unit): End<String> {
        val clock = HandClock()
        return source(silentAfterMs = 5_000L, nowMs = clock::read).run({ false }) { step ->
            fun slowly(): Int {
                repeat(2) {
                    clock.advance(1_000L)
                    clock.untilCounted(step)
                }
                return answer
            }
            val input = step.watch(object : InputStream() {
                override fun read(): Int = slowly()
                override fun read(b: ByteArray, off: Int, len: Int): Int = slowly()
            })
            repeat(20) { read(input) }
            "read"
        }
    }

    @Test
    fun bytesCountAsProgressAndAnEmptyReadDoesNot() {
        val buffer = ByteArray(8)
        assertEquals("read", (twentySlowReads(1) { it.read(buffer) } as? End.Done)?.value)
        assertSame(End.Silent, twentySlowReads(0) { it.read(buffer) })
        // Read one by one, 0 is a byte like any other, and -1 is none.
        assertEquals("read", (twentySlowReads(0) { it.read() } as? End.Done)?.value)
        assertSame(End.Silent, twentySlowReads(-1) { it.read() })
    }

    @Test
    fun whatIsHandedOverCountsAsProgress() {
        // As above, with a decoder's pieces of sound for the bytes.
        val clock = HandClock()
        val source = source(silentAfterMs = 5_000L, nowMs = clock::read)
        val end = source.run<Int, String>({ false }, take = {}) { step ->
            repeat(20) {
                repeat(2) {
                    clock.advance(1_000L)
                    clock.untilCounted(step)
                }
                step.give(it)
            }
            "heard"
        }
        assertEquals("heard", (end as? End.Done)?.value)
    }

    @Test
    fun theWorkersOwnTimeIsNotTheSources() {
        // One second without progress is too long here, and a minute of
        // transcription goes by for every piece of sound.
        val clock = HandClock()
        val source = source(silentAfterMs = 1_000L, nowMs = clock::read)
        val end = source.run<Int, String>(
            { false },
            take = { clock.advance(60_000L) }
        ) { step ->
            repeat(20) {
                step.give(it)
                // The worker is done with it, and has looked and found no more.
                clock.untilCounted(step)
            }
            "heard"
        }
        assertEquals("heard", (end as? End.Done)?.value)
    }

    @Test
    fun aPhoneThatSleptDoesNotCostTheSourceItsTime() {
        // Hours pass between two looks; each counts as a second at most.
        val looks = AtomicInteger(0)
        val source = source(
            silentAfterMs = 5_000L,
            nowMs = { looks.incrementAndGet() * 3_600_000L }
        )
        val end = source.run({ false }) { release.await() }
        assertSame(End.Silent, end)
        assertTrue("given up after ${looks.get()} looks", looks.get() >= 6)

        // Nor does a clock that goes back an hour: that look counts for
        // nothing, and puts off nothing either.
        val times = AtomicInteger(0)
        val back = source(
            silentAfterMs = 5_000L,
            nowMs = { times.incrementAndGet().let { if (it == 1) 3_600_000L else it * 1_000L } }
        )
        assertSame(End.Silent, back.run({ false }) { release.await() })
        assertEquals(7, times.get())
    }

    // --- How many may be stuck -------------------------------------------------------

    @Test
    fun onlyAFewStuckStepsAreAllowedAtATime() {
        assertTrue(ForeignSource.MAX_STUCK in 2..8)
        val source = source(maxStuck = 3)
        val first = CountDownLatch(1)
        repeat(3) { n ->
            val waiting = CountDownLatch(1)
            val end = source.run(waiting.reached()) {
                waiting.countDown()
                if (n == 0) first.await() else release.await()
            }
            assertSame(End.Cancelled, end)
            assertEquals(n + 1, source.stuckNow)
        }
        // Full: a source that would answer is not asked, and nothing waits.
        val asked = AtomicBoolean(false)
        val file = temp.newFile("not touched")
        assertSame(End.Silent, source.run({ false }, file) { asked.set(true) })
        assertFalse(asked.get())
        // One comes back, and there is room again.
        first.countDown()
        eventually("the place was not given back") { source.stuckNow == 2 }
        assertEquals("read", (source.run({ false }) { "read" } as End.Done).value)
    }

    @Test
    fun stepsUnderWayOrEndedTakeNoPlace() {
        val source = source(maxStuck = 1)
        repeat(20) { n -> assertEquals(n, (source.run({ false }) { n } as End.Done).value) }
        // Side by side, as an import and a batch being added are.
        val both = CountDownLatch(2)
        val ends = CopyOnWriteArrayList<End<Boolean>>()
        val workers = List(2) {
            Thread {
                ends.add(
                    source.run({ false }) {
                        both.countDown()
                        both.await(20, TimeUnit.SECONDS)
                    }
                )
            }.apply { start() }
        }
        workers.forEach { it.join(20_000) }
        assertEquals(listOf(true, true), ends.map { (it as? End.Done)?.value })
        assertEquals(0, source.stuckNow)
    }

    // --- Freeing a stuck step ----------------------------------------------------------

    /** A pipe: closing it, on Android, ends the read that is waiting on it. */
    private inner class Pipe : InputStream() {
        val closed = CountDownLatch(1)
        val closes = AtomicInteger(0)
        val waiting = CountDownLatch(1)
        override fun read(): Int = -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            waiting.countDown()
            closed.await()
            throw IOException("closed by another thread")
        }

        override fun close() {
            closes.incrementAndGet()
            closed.countDown()
        }
    }

    @Test
    fun aStepStuckInAReadIsFreedByClosingItsSource() {
        // A tenth of a second, and not a hundred seconds.
        val source = source(graceMs = 100L)
        val pipe = Pipe()
        val end = source.run(pipe.waiting.reached()) { step ->
            step.watch(pipe).use { it.read(ByteArray(8)) }
        }
        assertSame(End.Cancelled, end)
        eventually("still stuck") { source.stuckNow == 0 }
        // By the closing thread, and then not again by the step itself.
        assertEquals(1, pipe.closes.get())
    }

    @Test
    fun aStepThatEndsByItselfClosesItsOwnSource() {
        val source = source(graceMs = 10_000L)
        val pipe = Pipe()
        val closer = CopyOnWriteArrayList<String>()
        val signalled = AtomicBoolean(false)
        val reading = CountDownLatch(1)
        val busy = object : InputStream() {
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reading.countDown()
                Thread.sleep(1)
                return len
            }
            override fun close() {
                closer.add(Thread.currentThread().name)
                pipe.close()
            }
        }
        val end = source.run(reading.reached()) { step ->
            step.ifStuck { signalled.set(true) }
            step.watch(busy).use {
                val buffer = ByteArray(8)
                while (true) it.read(buffer)
            }
            @Suppress("UNREACHABLE_CODE")
            0
        }
        assertSame(End.Cancelled, end)
        // Well before the ten seconds a stuck one would be given.
        eventually("still stuck") { source.stuckNow == 0 }
        assertEquals(listOf("import-source"), closer.toList())
        assertFalse("a step that was not stuck was signalled", signalled.get())
    }

    /** Opening is cancelled the same way: by what was registered for it. */
    @Test
    fun aStepStuckInOpeningIsSignalled() {
        val source = source()
        val waiting = CountDownLatch(1)
        val signal = CountDownLatch(1)
        val end = source.run(waiting.reached()) { step ->
            step.ifStuck { signal.countDown() }
            waiting.countDown()
            signal.await()
        }
        assertSame(End.Cancelled, end)
        eventually("still stuck") { source.stuckNow == 0 }
    }

    @Test
    fun whatAStuckStepOpenedIsClosedLastFirstAndEachIsTried() {
        val source = source()
        val waiting = CountDownLatch(1)
        val closed = CopyOnWriteArrayList<String>()
        val end = source.run(waiting.reached()) { step ->
            step.ifStuck { closed.add("first") }
            step.ifStuck {
                closed.add("second")
                throw IOException("refuses to close")
            }
            step.ifStuck { closed.add("third") }
            waiting.countDown()
            release.await()
        }
        assertSame(End.Cancelled, end)
        eventually("only $closed closed") { closed.size == 3 }
        assertEquals(listOf("third", "second", "first"), closed.toList())
    }

    /**
     * A stuck copy still holds its deleted file open. It is emptied all the
     * same (SourceFile.copy names it after its source, which may not even
     * close), so the room it took is free again at once.
     */
    @Test
    fun theSpaceOfAStuckCopyComesBackThoughItsSourceNeverCloses() {
        val source = source()
        val file = File(temp.root, "big")
        val waiting = CountDownLatch(1)
        var held: java.nio.channels.FileChannel? = null
        val neverCloses = object : InputStream() {
            var reads = 0
            override fun read(): Int = -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (reads++ < 3) return len
                waiting.countDown()
                release.await()
                return -1
            }
            override fun close() = release.await()
        }
        val end = source.run(waiting.reached(), file) { step ->
            step.watch(neverCloses).use { input ->
                file.outputStream().use { out ->
                    held = out.channel
                    step.ifStuck { out.channel.truncate(0L) }
                    ImportSpace.copy(input, out, ImportSpace.Meter(Long.MAX_VALUE) { Long.MAX_VALUE }) {
                        step.stopped
                    }
                }
            }
        }
        assertSame(End.Cancelled, end)
        assertFalse(file.exists())
        eventually("its space is still taken") { held!!.size() == 0L }
        assertEquals(1, source.stuckNow)
    }

    /** Closing can wait on the other app as well: never the worker's wait. */
    @Test
    fun aCloseThatWaitsHoldsUpNobody() {
        val source = source(maxStuck = 1)
        val closing = CountDownLatch(1)
        val waiting = CountDownLatch(1)
        val tried = CountDownLatch(1)
        val end = source.run(waiting.reached()) { step ->
            step.ifStuck {
                tried.countDown()
                closing.await()
            }
            waiting.countDown()
            tried.await()
        }
        assertSame(End.Cancelled, end)
        assertTrue("nothing was closed", tried.await(20, TimeUnit.SECONDS))
        // The step itself has ended; its closing thread has not, and counts.
        Thread.sleep(5)
        assertEquals(1, source.stuckNow)
        assertSame(End.Silent, source.run({ false }) { "not asked" })
        closing.countDown()
        eventually("the place was not given back") { source.stuckNow == 0 }
    }

    /** On a phone, what leaves the closing thread ends the process as well. */
    @Test
    fun aClosingThreadThatFailsTakesNothingWithIt() {
        fun closing() = Thread.getAllStackTraces().keys.filter { it.name == "import-source-close" }.toSet()
        val source = source(graceMs = 60_000L)
        val others = closing()
        val waiting = CountDownLatch(1)
        val end = source.run(waiting.reached()) {
            waiting.countDown()
            release.await()
        }
        assertSame(End.Cancelled, end)
        eventually("nobody waits for the step") { (closing() - others).size == 1 }
        val closer = (closing() - others).single()
        closer.interrupt()
        closer.join(20_000)
        assertFalse(closer.isAlive)
        // letGo() looks at what left a thread. The step still counts, and
        // its place comes back with it.
        assertEquals(1, source.stuckNow)
        release.countDown()
        eventually("the place was not given back") { source.stuckNow == 0 }
    }

    @Test
    fun aSourceIsReadAsItIs() {
        val bytes = ByteArray(200_000) { (it * 31).toByte() }
        val file = File(temp.root, "copy")
        val closes = AtomicInteger(0)
        val end = source().run({ false }, file) { step ->
            val input = object : java.io.ByteArrayInputStream(bytes) {
                override fun close() {
                    closes.incrementAndGet()
                }
            }
            step.watch(input).use { src ->
                assertEquals(bytes[0].toInt(), src.read().toByte().toInt())
                file.outputStream().use {
                    it.write(bytes, 0, 1)
                    ImportSpace.copy(src, it, ImportSpace.Meter(Long.MAX_VALUE) { Long.MAX_VALUE }) {
                        step.stopped
                    }
                }
            }
        }
        assertEquals(ImportSpace.End.DONE, (end as End.Done).value)
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(1, closes.get())
    }

    @Test
    fun anInterruptedWorkerLeavesNoStepBehind() {
        val source = source()
        val file = temp.newFile("work")
        val waiting = CountDownLatch(1)
        var thrown: Throwable? = null
        val worker = Thread {
            try {
                source.run({ false }, file) {
                    waiting.countDown()
                    release.await()
                }
            } catch (t: Throwable) {
                thrown = t
            }
        }.apply { start() }
        assertTrue(waiting.await(20, TimeUnit.SECONDS))
        worker.interrupt()
        worker.join(20_000)
        assertNotNull(thrown)
        assertFalse(file.exists())
        assertEquals(1, source.stuckNow)
    }

    @Test
    fun theAppsOwnInstanceIsOneForAll() {
        assertSame(ForeignSource.shared, ForeignSource.shared)
        assertNull((ForeignSource.shared.run({ false }) { null } as End.Done).value)
    }

    @Test
    fun theAppsOwnInstanceKeepsToTheLimits() {
        val shared = ForeignSource.shared
        assertEquals(ForeignSource.MAX_STUCK, shared.maxStuck)
        assertEquals(ForeignSource.SILENT_AFTER_MS, shared.silentAfterMs)
        // What makes Cancel work at once, and frees a stuck step soon after.
        assertTrue("${shared.lookMs}", shared.lookMs in 1L..1_000L)
        assertTrue("${shared.graceMs}", shared.graceMs in 1L..5_000L)
    }
}
