package com.meetily.mobile

import com.meetily.mobile.data.ImportSpace
import com.meetily.mobile.data.ImportSpace.End
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The space budget of an import's copy: a reserve stays free, a source that
 * states too large a size is refused before a byte is copied, one that never
 * ends or misstates its size stops at the budget, and Cancel is seen within
 * one read.
 */
class ImportSpaceTest {

    private val mb = 1024L * 1024

    private fun plenty() = ImportSpace.Meter(Long.MAX_VALUE) { Long.MAX_VALUE }

    // --- The budget ----------------------------------------------------------

    @Test
    fun theReserveStaysFree() {
        assertEquals(100 * mb, ImportSpace.RESERVE_BYTES)
        assertEquals(0L, ImportSpace.budget(0L))
        assertEquals(0L, ImportSpace.budget(ImportSpace.RESERVE_BYTES - 1))
        assertEquals(0L, ImportSpace.budget(ImportSpace.RESERVE_BYTES))
        assertEquals(1L, ImportSpace.budget(ImportSpace.RESERVE_BYTES + 1))
        assertEquals(400 * mb, ImportSpace.budget(500 * mb))
        // Space that could not be read comes back as none, or less.
        assertEquals(0L, ImportSpace.budget(-1L))
    }

    @Test
    fun aStatedSizeOverTheBudgetDoesNotFit() {
        // No size stated (a pipe, some providers): the copy itself is metered.
        assertTrue(ImportSpace.fits(-1L, 10L))
        assertTrue(ImportSpace.fits(0L, 0L))
        assertTrue(ImportSpace.fits(10L, 10L))
        assertFalse(ImportSpace.fits(11L, 10L))
        assertFalse(ImportSpace.fits(1L, 0L))
    }

    @Test
    fun noUsableDirectoryMeansNoBudget() {
        val meter = ImportSpace.meterFor(null)
        assertEquals(0L, meter.limit)
        assertFalse(meter.take(1))
        assertTrue(meter.exhausted)
    }

    // --- The meter -----------------------------------------------------------

    @Test
    fun theMeterTakesUpToItsLimitAndThenStaysShut() {
        val meter = ImportSpace.Meter(100L) { Long.MAX_VALUE }
        assertTrue(meter.take(60))
        assertTrue(meter.take(40))
        assertFalse(meter.exhausted)
        assertFalse(meter.take(1))
        assertTrue(meter.exhausted)
        assertFalse(meter.take(0))
        assertFalse(meter.take(1))
    }

    @Test
    fun theMeterNoticesSpaceUsedBySomethingElse() {
        var free = 500 * mb
        var asked = 0
        val meter = ImportSpace.Meter(Long.MAX_VALUE) {
            asked++
            free
        }
        val step = (ImportSpace.RECHECK_BYTES / 4).toInt()
        // Three steps stay under the interval: the space is not asked for.
        repeat(3) { assertTrue(meter.take(step)) }
        assertEquals(0, asked)
        assertTrue(meter.take(step))
        assertEquals(1, asked)
        // A recording filled the phone meanwhile: seen at the next look.
        free = ImportSpace.RESERVE_BYTES - 1
        repeat(3) { assertTrue(meter.take(step)) }
        assertEquals(1, asked)
        assertFalse(meter.take(step))
        assertEquals(2, asked)
        assertTrue(meter.exhausted)
    }

    @Test
    fun exactlyTheReserveLeftIsStillEnough() {
        val meter = ImportSpace.Meter(Long.MAX_VALUE) { ImportSpace.RESERVE_BYTES }
        assertTrue(meter.take(ImportSpace.RECHECK_BYTES.toInt()))
        assertFalse(meter.exhausted)
    }

    // --- The copy ------------------------------------------------------------

    private fun bytes(n: Int) = ByteArray(n) { (it * 31 + 7).toByte() }

    @Test
    fun aFileIsCopiedWhole() {
        val source = bytes(200 * 1024 + 123)
        val out = ByteArrayOutputStream()
        val end = ImportSpace.copy(ByteArrayInputStream(source), out, plenty()) { false }
        assertEquals(End.DONE, end)
        assertArrayEquals(source, out.toByteArray())
    }

    @Test
    fun anEmptyFileIsDone() {
        val out = ByteArrayOutputStream()
        assertEquals(End.DONE, ImportSpace.copy(ByteArrayInputStream(ByteArray(0)), out, plenty()) { false })
        assertEquals(0, out.size())
    }

    @Test
    fun theCopyStopsAtTheBudgetWithoutWritingPastIt() {
        val out = ByteArrayOutputStream()
        val meter = ImportSpace.Meter(100 * 1024L) { Long.MAX_VALUE }
        val end = ImportSpace.copy(ByteArrayInputStream(bytes(200 * 1024)), out, meter) { false }
        assertEquals(End.NO_SPACE, end)
        assertTrue("wrote ${out.size()}", out.size() <= 100 * 1024)
        assertTrue(meter.exhausted)
    }

    @Test
    fun aBudgetOfNothingWritesNothing() {
        val out = ByteArrayOutputStream()
        val meter = ImportSpace.Meter(ImportSpace.budget(50 * mb)) { 50 * mb }
        assertEquals(End.NO_SPACE, ImportSpace.copy(ByteArrayInputStream(bytes(10)), out, meter) { false })
        assertEquals(0, out.size())
    }

    @Test
    fun cancelBeforeTheFirstReadCopiesNothing() {
        var reads = 0
        val input = object : InputStream() {
            override fun read(): Int = throw AssertionError("read after cancel")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                reads++
                return -1
            }
        }
        val out = ByteArrayOutputStream()
        assertEquals(End.CANCELLED, ImportSpace.copy(input, out, plenty()) { true })
        assertEquals(0, reads)
        assertEquals(0, out.size())
    }

    @Test
    fun cancelIsSeenWithinOneRead() {
        var asked = 0
        val out = ByteArrayOutputStream()
        val end = ImportSpace.copy(ByteArrayInputStream(bytes(1024 * 1024)), out, plenty()) { ++asked > 3 }
        assertEquals(End.CANCELLED, end)
        // Three reads went through before the fourth question said stop.
        assertEquals(3 * 64 * 1024, out.size())
    }

    /** A source that never ends: a pipe someone keeps feeding. */
    private class Endless : InputStream() {
        var served = 0L
        override fun read(): Int = 0
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            served += len
            return len
        }
    }

    private class Counting : java.io.OutputStream() {
        var written = 0L
        override fun write(b: Int) {
            written++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            written += len
        }
    }

    @Test(timeout = 10_000)
    fun aSourceThatNeverEndsStopsAtTheBudget() {
        val out = Counting()
        val limit = 64 * mb
        val end = ImportSpace.copy(Endless(), out, ImportSpace.Meter(limit) { Long.MAX_VALUE }) { false }
        assertEquals(End.NO_SPACE, end)
        assertEquals(limit, out.written)
    }

    @Test(timeout = 10_000)
    fun aSourceThatNeverEndsStopsWhenThePhoneRunsLow() {
        // The budget was measured generously; what is free shrinks as the
        // copy goes (here: by what it writes), down to the reserve.
        val out = Counting()
        val startFree = ImportSpace.RESERVE_BYTES + 40 * mb
        val meter = ImportSpace.Meter(Long.MAX_VALUE) { startFree - out.written }
        assertEquals(End.NO_SPACE, ImportSpace.copy(Endless(), out, meter) { false })
        assertTrue("wrote ${out.written}", out.written <= 40 * mb + ImportSpace.RECHECK_BYTES)
        assertTrue(out.written >= 40 * mb)
    }
}
