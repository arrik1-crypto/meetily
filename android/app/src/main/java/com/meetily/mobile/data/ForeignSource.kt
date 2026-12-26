package com.meetily.mobile.data

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Runs the steps an import takes on a file that is still another app's: one
 * that was shared or picked. Opening it, asking its name or its length, and
 * every single read are answered by that app, which can take as long as it
 * likes, and a thread waiting for the answer cannot be called back. So each
 * step has a thread of its own, and the import's worker ([run]) only looks
 * at it every [lookMs]: on Cancel it stops waiting at once, and a source
 * that has brought nothing for [silentAfterMs] is given up. What waits
 * behind the import then starts, whatever the other app does.
 *
 * A step that was given up does no more: it ends at its next [Step.check],
 * closes what it opened, and the file it was writing is deleted. What a step
 * brings is acted on by the worker alone ([run]'s take), so a late one
 * reaches no meeting, no queue and no notification. Its block must be given
 * nothing that belongs to a screen or to one run.
 *
 * Never for Recap's own files: they answer, and need no thread. Pure (java
 * only), so it is unit-tested with sources that never answer. Blocking: call
 * [run] from a worker thread.
 */
class ForeignSource(
    internal val maxStuck: Int = MAX_STUCK,
    internal val silentAfterMs: Long = SILENT_AFTER_MS,
    internal val lookMs: Long = LOOK_MS,
    internal val graceMs: Long = GRACE_MS,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }
) {

    /** How a step ended. */
    sealed class End<out T> {
        class Done<out T>(val value: T) : End<T>()

        /** The step threw [error]. */
        class Failed(val error: Throwable) : End<Nothing>()

        /** Cancel came first. */
        object Cancelled : End<Nothing>()

        /**
         * The other app brought nothing for too long, or too many steps
         * given up earlier are still stuck. Do not ask it anything more.
         */
        object Silent : End<Nothing>()
    }

    /** What a step's block works with, on the step's own thread. */
    interface Step<I> {

        /** The worker no longer waits: nothing this step does counts any more. */
        val stopped: Boolean

        /** Ends the step here once [stopped]: after every call that can wait, before every write. */
        fun check()

        /** As [check]; and something was read, so the time without progress starts again. */
        fun moved()

        /** Hands [item] to the worker, in order; waits while it still has some to deal with. */
        fun give(item: I)

        /**
         * As [check]; and [close] is called, on another thread, when the step
         * is given up while it is stuck. What was named last goes first.
         */
        fun ifStuck(close: Closeable)

        /**
         * [input] as this step reads it: what it brings is progress, nothing
         * is passed on once the step was given up, and a step stuck in a read
         * has it closed, which ends a wait on a pipe. Closed once, whoever
         * is first.
         */
        fun watch(input: InputStream): InputStream
    }

    /** Ends the block of a step that was given up; nobody is told. */
    private class GivenUp : RuntimeException()

    /** Steps given up whose threads have not ended. */
    private val stuck = AtomicInteger(0)

    /** For a test: how many steps are stuck now. */
    internal val stuckNow: Int get() = stuck.get()

    /** [run] for a step that hands over nothing on its way. */
    fun <T> run(
        cancelled: () -> Boolean,
        work: File? = null,
        block: (Step<Nothing>) -> T
    ): End<T> = run<Nothing, T>(cancelled, work, take = {}, block = block)

    /**
     * Runs [block] on a thread of its own and waits for it. [take] gets each
     * thing the block hands over ([Step.give]), in order and on this thread;
     * what it throws ends the step and is thrown on.
     *
     * [work] is the file the block writes, if any: one no other step or run
     * uses. It is the caller's only when the step is Done. Otherwise it is
     * gone, and is deleted again when a step that was given up ends, in case
     * it was created only then.
     */
    fun <I, T> run(
        cancelled: () -> Boolean,
        work: File? = null,
        take: (I) -> Unit,
        block: (Step<I>) -> T
    ): End<T> {
        if (cancelled()) return End.Cancelled
        if (stuck.get() >= maxStuck) return End.Silent
        val step = Running(work, block)
        try {
            daemon("import-source", step)
        } catch (t: Throwable) {
            // No thread to be had.
            return End.Failed(t)
        }
        var ended = false
        try {
            var moves = 0L
            var quietMs = 0L
            var last = nowMs()
            while (true) {
                if (cancelled()) return End.Cancelled
                val look = step.look()
                if (look.items.isNotEmpty()) {
                    for (item in look.items) {
                        if (cancelled()) return End.Cancelled
                        take(item)
                    }
                    // The time spent on them is not the source's.
                    quietMs = 0L
                    last = nowMs()
                    continue
                }
                if (look.end != null) {
                    ended = true
                    if (look.end !is End.Done) remove(work)
                    return look.end
                }
                val now = nowMs()
                if (look.moves != moves) {
                    moves = look.moves
                    quietMs = 0L
                } else {
                    quietMs += (now - last).coerceIn(0L, LONGEST_LOOK_MS)
                }
                last = now
                if (quietMs >= silentAfterMs) return End.Silent
            }
        } finally {
            if (!ended) giveUp(step, work)
        }
    }

    /** Stops waiting for [step]. Never waits itself: what may do that is left to another thread. */
    private fun giveUp(step: Running<*, *>, work: File?) {
        val alive = step.stop()
        remove(work)
        if (!alive) return
        try {
            daemon("import-source-close") {
                try {
                    // One that is only busy ends by itself and closes what
                    // it opened. One still there after this is stuck.
                    if (!step.awaitEnd(graceMs)) step.closeOpened()
                } catch (_: Throwable) {
                    // Nothing leaves this thread either.
                } finally {
                    step.leave()
                }
            }
        } catch (_: Throwable) {
            step.leave()
        }
    }

    /** What the worker sees when it looks at a step. */
    private class Look<out I, out T>(val items: List<I>, val end: End<T>?, val moves: Long)

    private inner class Running<I, T>(
        private val work: File?,
        private val block: (Step<I>) -> T
    ) : Step<I>, Runnable {
        private val lock = ReentrantLock()
        private val changed = lock.newCondition()

        // Under the lock.
        private val given = ArrayDeque<I>()
        private var end: End<T>? = null
        private val opened = ArrayList<Closeable>()

        @Volatile override var stopped = false
            private set

        // Written by the step's thread only.
        @Volatile private var moves = 0L

        /** The threads still in a step that was given up: its own and the closing one. */
        private val inside = AtomicInteger(0)

        // --- The step's thread -------------------------------------------------

        override fun run() {
            // Nothing leaves this thread, whatever the block threw: a crash
            // here would end the process, and a recording running in it.
            try {
                val result: End<T> = try {
                    check()
                    End.Done(block(this))
                } catch (t: Throwable) {
                    End.Failed(t)
                }
                val late = lock.withLock {
                    end = result
                    changed.signalAll()
                    stopped
                }
                if (late) {
                    remove(work)
                    leave()
                }
            } catch (_: Throwable) {
            }
        }

        override fun check() {
            if (stopped) throw GivenUp()
        }

        override fun moved() {
            check()
            moves++
        }

        override fun give(item: I) {
            lock.withLock {
                while (!stopped && given.size >= MAX_WAITING) changed.await()
                check()
                given.addLast(item)
                changed.signalAll()
            }
        }

        override fun ifStuck(close: Closeable) {
            lock.withLock {
                check()
                opened.add(close)
            }
        }

        override fun watch(input: InputStream): InputStream {
            val watched = Watched(input)
            try {
                ifStuck(watched)
            } catch (t: Throwable) {
                try {
                    watched.close()
                } catch (_: Throwable) {
                }
                throw t
            }
            return watched
        }

        private inner class Watched(private val input: InputStream) : InputStream() {
            private val closed = AtomicBoolean(false)

            override fun read(): Int {
                check()
                return counted(input.read()) { it >= 0 }
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                check()
                return counted(input.read(b, off, len)) { it > 0 }
            }

            private inline fun counted(got: Int, brought: (Int) -> Boolean): Int {
                if (brought(got)) moved() else check()
                return got
            }

            override fun close() {
                if (closed.compareAndSet(false, true)) input.close()
            }
        }

        // --- The worker ----------------------------------------------------------

        /** What there is now, or as soon as there is something, or after [lookMs]. */
        fun look(): Look<I, T> = lock.withLock {
            if (given.isEmpty() && end == null) changed.await(lookMs, TimeUnit.MILLISECONDS)
            val items = given.toList()
            if (items.isNotEmpty()) {
                given.clear()
                changed.signalAll()
            }
            // Its end counts once everything handed over before it is dealt with.
            Look(items, end.takeIf { items.isEmpty() }, moves)
        }

        /** No more is wanted of this step; true when its thread has not ended. */
        fun stop(): Boolean = lock.withLock {
            stopped = true
            given.clear()
            changed.signalAll()
            val alive = end == null
            if (alive) {
                inside.set(2)
                stuck.incrementAndGet()
            }
            alive
        }

        // --- The closing thread --------------------------------------------------

        /** Whether the step ended within [ms]. */
        fun awaitEnd(ms: Long): Boolean = lock.withLock {
            var left = TimeUnit.MILLISECONDS.toNanos(ms)
            while (end == null && left > 0L) left = changed.awaitNanos(left)
            end != null
        }

        fun closeOpened() {
            for (each in lock.withLock { opened.asReversed().toList() }) {
                try {
                    each.close()
                } catch (_: Throwable) {
                }
            }
        }

        /** One of the two threads is done; a step holds a place among the stuck ones until both are. */
        fun leave() {
            if (inside.decrementAndGet() == 0) stuck.decrementAndGet()
        }
    }

    companion object {
        /** For every step on another app's file: they share one limit. */
        val shared = ForeignSource()

        /**
         * How long a source may bring nothing before it is given up. Long,
         * because the app behind a cloud folder may fetch a big file whole
         * before it hands over the first byte.
         */
        const val SILENT_AFTER_MS = 10 * 60_000L

        /**
         * How many steps given up may be stuck at a time. A source that never
         * answers keeps its thread until its app ends; past this many, a file
         * of another app is refused at once rather than adding to them.
         */
        const val MAX_STUCK = 4

        /** How often the worker looks, and so how soon it sees Cancel. */
        private const val LOOK_MS = 100L

        /**
         * The most one look adds to the time without progress. A longer gap
         * means that the phone slept or Recap was frozen in the background,
         * and that is not the source's doing.
         */
        private const val LONGEST_LOOK_MS = 1_000L

        /** How long a step given up has to end by itself before what it opened is closed for it. */
        private const val GRACE_MS = 1_000L

        /** Things handed over that the worker has not dealt with yet, at most. */
        private const val MAX_WAITING = 8

        private fun daemon(name: String, body: Runnable) {
            Thread(body, name).apply { isDaemon = true }.start()
        }

        private fun remove(work: File?) {
            try {
                work?.delete()
            } catch (_: Throwable) {
            }
        }
    }
}
