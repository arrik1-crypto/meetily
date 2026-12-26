package com.meetily.mobile

import com.meetily.mobile.data.CopyAside
import com.meetily.mobile.data.ImportSpace
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A photo or a file added to a meeting is copied in from another app, which
 * can stop, fail, or never come to an end. Either the whole file takes its
 * place, or nothing is left of it.
 */
class CopyAsideTest {

    private val root: File = Files.createTempDirectory("copied").toFile()
    private val folder = File(root, "attachments").apply { mkdirs() }
    private val target = File(folder, "m1_1_report.pdf")

    @After
    fun clear() {
        root.deleteRecursively()
    }

    private fun room(limit: Long): (File?) -> ImportSpace.Meter = { ImportSpace.Meter(limit) { Long.MAX_VALUE } }

    private fun bytes(n: Int) = ByteArray(n) { (it * 31 + 7).toByte() }

    /** Everything in the folder and the one inside it, apart from that folder itself. */
    private fun left(): List<String> = folder.walkTopDown().filter { it.isFile }.map { it.name }.toList()

    private fun copy(
        limit: Long = 1L shl 20,
        name: () -> File = { target },
        open: () -> InputStream?
    ): CopyAside.Copied = CopyAside.copy(open, name, room(limit))

    /** Gives [bytes] zeros and then does what [after] does. */
    private open class Source(private val bytes: Long, private val after: () -> Int = { -1 }) : InputStream() {
        var served = 0L
        override fun read(): Int = throw AssertionError("read byte by byte")
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (served >= bytes) return after()
            val n = minOf(len.toLong(), bytes - served).toInt()
            served += n
            return n
        }
    }

    @Test
    fun aWholeCopyTakesItsPlace() {
        val content = bytes(200 * 1024 + 123)
        var closed = false
        val copied = copy {
            object : ByteArrayInputStream(content) {
                override fun close() {
                    // Not in the folder a backup reads before it is whole.
                    assertFalse(target.exists())
                    closed = true
                }
            }
        }
        assertEquals(target, copied.file)
        assertFalse(copied.noSpace)
        assertTrue(closed)
        assertArrayEquals(content, target.readBytes())
        assertEquals(listOf(target.name), left())
    }

    @Test(timeout = 60_000)
    fun aSourceThatNeverEndsStopsWhereTheRoomDoes() {
        val limit = 3L shl 20
        val endless = Source(Long.MAX_VALUE)
        val copied = copy(limit) { endless }
        assertNull(copied.file)
        assertTrue(copied.noSpace)
        assertEquals(emptyList<String>(), left())
        // Read no further than the first piece there was no room for.
        assertTrue("${endless.served}", endless.served <= limit + (1L shl 20))
    }

    @Test
    fun aFullPhoneTakesNothing() {
        val copied = copy(limit = 0L) { ByteArrayInputStream(bytes(10)) }
        assertNull(copied.file)
        assertTrue(copied.noSpace)
        assertEquals(emptyList<String>(), left())
    }

    @Test
    fun theRoomIsThatOfTheFolderItIsWrittenIn() {
        // A folder that does not exist has no room to report.
        var asked: File? = null
        CopyAside.copy({ ByteArrayInputStream(bytes(10)) }, { target }) { dir ->
            asked = dir
            assertTrue(dir!!.isDirectory)
            ImportSpace.Meter(Long.MAX_VALUE) { Long.MAX_VALUE }
        }
        assertEquals(File(folder, CopyAside.DIR), asked)
        assertTrue(target.isFile)
    }

    @Test
    fun aSourceThatFailsLeavesNothing() {
        val failures = listOf<() -> Int>(
            { throw IOException("connection lost") },
            { throw SecurityException("access taken back") },
            { throw IllegalStateException("odd") },
            { throw OutOfMemoryError("a made-up size") },
            { throw StackOverflowError() }
        )
        for (after in listOf(0L, 100_000L)) {
            for (fail in failures) {
                val copied = copy { Source(after, fail) }
                assertNull(copied.file)
                assertFalse(copied.noSpace)
                assertEquals(emptyList<String>(), left())
            }
        }
        // Opening it can fail the same ways, or give nothing.
        for (fail in failures) {
            val copied = copy {
                fail()
                null
            }
            assertNull(copied.file)
            assertEquals(emptyList<String>(), left())
        }
        assertNull(copy { null }.file)
        // So can closing it, when all of it was read.
        val copied = copy {
            object : Source(100L) {
                override fun close() = throw IOException("cut short")
            }
        }
        assertNull(copied.file)
        assertEquals(emptyList<String>(), left())
    }

    @Test
    fun anEmptySourceIsNoFile() {
        val copied = copy { ByteArrayInputStream(ByteArray(0)) }
        assertNull(copied.file)
        assertFalse(copied.noSpace)
        assertEquals(emptyList<String>(), left())
    }

    @Test
    fun aFileThatCannotBeNamedOrMovedIsNotKept() {
        assertNull(copy(name = { throw IllegalArgumentException("no name") }) { Source(10L) }.file)
        assertEquals(emptyList<String>(), left())
        // Its place is taken by a folder with something in it.
        val inside = File(target.apply { mkdirs() }, "kept").apply { writeText("x") }
        assertNull(copy { Source(10L) }.file)
        assertEquals(listOf(inside.name), left())
    }

    @Test(timeout = 60_000)
    fun neitherTheFileNorItsNameWaitsForTheOther() {
        // Another app is asked for both and may be slow with either, while
        // Recap may ask only as long as the screen is there.
        val asked = CountDownLatch(2)
        fun together() {
            asked.countDown()
            assertTrue(asked.await(20, TimeUnit.SECONDS))
        }
        val copied = copy(name = { together(); target }) {
            together()
            Source(10L)
        }
        assertEquals(target, copied.file)
        assertEquals(listOf(target.name), left())
    }

    @Test(timeout = 60_000)
    fun theNameOfAFileThatIsNotGivenIsNotWaitedFor() {
        val answered = CountDownLatch(1)
        val refusals = listOf<() -> InputStream?>({ null }, { throw IOException("gone") })
        for (open in refusals) {
            assertNull(copy(name = { answered.await(); target }, open = open).file)
        }
        answered.countDown()
        assertEquals(emptyList<String>(), left())
    }
}
