package com.meetily.mobile

import com.meetily.mobile.data.TarExtract
import com.meetily.mobile.whisper.AlignerModels
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Taking the word re-timing model's files out of its tar archive. The
 * archive is not trusted, whatever was compared before, so nothing in it
 * may write outside the directory given, or anything but the files asked
 * for.
 */
class TarExtractTest {

    private lateinit var root: File
    private lateinit var out: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("tar-test").toFile()
        out = File(root, "out").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private val wanted = listOf(
        TarExtract.Wanted("meta.json", 1024),
        TarExtract.Wanted("lexicon.txt", 1024)
    )

    /** A tar writer for the tests: [entries] are (name, type, data). */
    private fun tar(vararg entries: Triple<String, Char, ByteArray>, posix: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        for ((name, type, data) in entries) {
            out.write(header(name, data.size.toLong(), type, posix))
            out.write(data)
            val pad = (512 - data.size % 512) % 512
            out.write(ByteArray(pad))
        }
        out.write(ByteArray(1024))
        return out.toByteArray()
    }

    private fun header(name: String, size: Long, type: Char, posix: Boolean): ByteArray {
        val h = ByteArray(512)
        fun put(offset: Int, text: String) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            System.arraycopy(bytes, 0, h, offset, bytes.size)
        }
        put(0, name.take(100))
        put(100, "0000644\u0000")
        put(108, "0000000\u0000")
        put(116, "0000000\u0000")
        put(124, String.format("%011o", size) + "\u0000")
        put(136, "00000000000\u0000")
        h[156] = type.code.toByte()
        if (posix) {
            put(257, "ustar\u0000")
            put(263, "00")
        } else {
            put(257, "ustar  \u0000")
        }
        for (i in 148 until 156) h[i] = ' '.code.toByte()
        val sum = h.sumOf { it.toInt() and 0xff }
        put(148, String.format("%06o", sum) + "\u0000 ")
        return h
    }

    private fun file(name: String, text: String) = Triple(name, '0', text.toByteArray())
    private fun dir(name: String) = Triple(name, '5', ByteArray(0))

    private fun extract(bytes: ByteArray, cancelled: () -> Boolean = { false }): Set<String> =
        TarExtract.extract(ByteArrayInputStream(bytes), out, wanted, cancelled)

    private fun assertUnsafe(bytes: ByteArray) {
        try {
            extract(bytes)
            fail("accepted an unsafe archive")
        } catch (_: TarExtract.UnsafeArchiveException) {
        }
    }

    @Test
    fun takesTheWantedFilesFromTheArchivesFolder() {
        val bytes = tar(
            dir("model/"),
            file("model/meta.json", "{\"a\":1}"),
            file("model/en.wav", "RIFF....".repeat(100)),
            file("model/lexicon.txt", "ask æ s k\n")
        )
        assertEquals(setOf("meta.json", "lexicon.txt"), extract(bytes))
        assertEquals("{\"a\":1}", File(out, "meta.json").readText())
        assertEquals("ask æ s k\n", File(out, "lexicon.txt").readText())
        // Nothing else is written, here or beside it.
        assertEquals(setOf("meta.json", "lexicon.txt"), out.list()!!.toSet())
        assertEquals(setOf("out"), root.list()!!.toSet())
    }

    @Test
    fun takesFilesAtTheTopToo() {
        assertEquals(setOf("meta.json"), extract(tar(file("meta.json", "{}"))))
    }

    @Test
    fun leavesFilesDeeperDownAlone() {
        val bytes = tar(file("model/sub/meta.json", "{}"), file("./model/lexicon.txt", "x y"))
        assertEquals(setOf("lexicon.txt"), extract(bytes))
        assertFalse(File(out, "meta.json").exists())
    }

    @Test
    fun readsPosixPrefixesAndBlocksOfExactSize() {
        val exact = "x".repeat(512)
        val bytes = tar(file("model/lexicon.txt", exact), file("model/meta.json", "{}"), posix = true)
        assertEquals(setOf("lexicon.txt", "meta.json"), extract(bytes))
        assertEquals(exact, File(out, "lexicon.txt").readText())
    }

    @Test
    fun refusesParentDirectories() {
        assertUnsafe(tar(file("model/../meta.json", "{}")))
        assertUnsafe(tar(file("../lexicon.txt", "x")))
        // Refused even when it names nothing wanted.
        assertUnsafe(tar(file("model/../../etc/passwd", "x")))
    }

    @Test
    fun refusesAbsoluteAndWindowsPaths() {
        assertUnsafe(tar(file("/meta.json", "{}")))
        assertUnsafe(tar(file("model\\meta.json", "{}")))
        assertUnsafe(tar(file("C:meta.json", "{}")))
    }

    @Test
    fun refusesLinksAndDevices() {
        assertUnsafe(tar(Triple("model/meta.json", '2', ByteArray(0))))
        assertUnsafe(tar(Triple("model/meta.json", '1', ByteArray(0))))
        assertUnsafe(tar(Triple("model/dev", '3', ByteArray(0))))
        assertUnsafe(tar(Triple("model/sparse", 'S', ByteArray(0))))
    }

    @Test
    fun refusesAWantedFileTwice() {
        assertUnsafe(tar(file("a/meta.json", "{}"), file("b/meta.json", "{}")))
    }

    @Test
    fun refusesAFileOverItsCap() {
        assertUnsafe(tar(file("model/meta.json", "x".repeat(1025))))
    }

    @Test
    fun followsGnuLongNamesAndChecksThem() {
        val long = "model/" + "d".repeat(120) + "/../../lexicon.txt"
        assertUnsafe(tar(Triple("././@LongLink", 'L', long.toByteArray()), file("short", "x")))
        val fine = "m".repeat(150) + "/lexicon.txt"
        assertEquals(
            setOf("lexicon.txt"),
            extract(tar(Triple("././@LongLink", 'L', fine.toByteArray()), file("short", "x")))
        )
    }

    @Test
    fun followsPaxPathsAndChecksThem() {
        val evil = "21 path=../meta.json\n"
        assertUnsafe(tar(Triple("PaxHeader", 'x', evil.toByteArray()), file("harmless", "{}")))
        val renamed = "24 path=model/meta.json\n"
        assertEquals(
            setOf("meta.json"),
            extract(tar(Triple("PaxHeader", 'x', renamed.toByteArray()), file("other.bin", "{}")))
        )
        assertEquals("model/meta.json", TarExtract.paxRecord(renamed, "path"))
        assertNull(TarExtract.paxRecord("12 size=100\n", "path"))
    }

    @Test
    fun aDamagedHeaderFails() {
        val bytes = tar(file("model/meta.json", "{}"))
        bytes[10] = (bytes[10] + 1).toByte()
        try {
            extract(bytes)
            fail("checksum not checked")
        } catch (e: IOException) {
            assertFalse(e is TarExtract.UnsafeArchiveException)
        }
    }

    @Test
    fun aFileThatCannotBeWrittenIsNotTheArchivesFault() {
        // Where lexicon.txt goes, a full disk: every write fails with ENOSPC.
        val full = File("/dev/full")
        assumeTrue(full.exists())
        Files.createSymbolicLink(File(out, "lexicon.txt").toPath(), full.toPath())
        val bytes = tar(file("model/meta.json", "{}"), file("model/lexicon.txt", "ask æ s k\n"))
        val failed = try {
            extract(bytes)
            null
        } catch (e: IOException) {
            e
        }
        assertTrue(failed is TarExtract.WriteFailedException)
        // The user is told what the write said.
        assertEquals(failed!!.cause!!.message, failed.message)
        // So the downloaded archive is kept for another try.
        assertTrue(AlignerModels.keepsArchive(failed))
    }

    @Test
    fun aFileThatCannotBeCreatedIsNotTheArchivesFaultEither() {
        File(out, "meta.json").mkdirs()
        try {
            extract(tar(file("model/meta.json", "{}")))
            fail("wrote over a directory")
        } catch (e: TarExtract.WriteFailedException) {
            assertTrue(AlignerModels.keepsArchive(e))
        }
    }

    @Test
    fun damageAndUnsafeEntriesAreTheArchivesFault() {
        val whole = tar(file("model/meta.json", "{}"), file("model/lexicon.txt", "x".repeat(700)))
        try {
            extract(whole.copyOf(512 + 512 + 512 + 300))
            fail("read a truncated archive")
        } catch (e: IOException) {
            assertFalse(e is TarExtract.WriteFailedException)
            assertFalse(AlignerModels.keepsArchive(e))
        }
        assertFalse(AlignerModels.keepsArchive(TarExtract.UnsafeArchiveException("unsafe")))
        assertFalse(AlignerModels.keepsArchive(EOFException("short")))
    }

    @Test
    fun aTruncatedArchiveFails() {
        val bytes = tar(file("model/lexicon.txt", "x".repeat(900)))
        for (cut in listOf(0, 100, 600, 1000)) {
            try {
                extract(bytes.copyOf(cut))
                fail("cut at $cut accepted")
            } catch (_: EOFException) {
            }
        }
    }

    @Test
    fun stopsWhenCancelled() {
        try {
            extract(tar(file("model/meta.json", "{}")), cancelled = { true })
            fail("not cancelled")
        } catch (_: InterruptedException) {
        }
    }

    @Test
    fun refusesAnUnwantedEntryOverItsCapBeforeReadingIt() {
        // A header alone: the cap is checked before a byte of the entry is read.
        val over = header("model/en.wav", TarExtract.MAX_OTHER_BYTES + 1, '0', posix = false)
        assertUnsafe(over)
        val dirOver = header("model/", TarExtract.MAX_OTHER_BYTES + 1, '5', posix = false)
        assertUnsafe(dirOver)
        // A global pax record is header data, held to the same cap as the others.
        assertUnsafe(header("pax", 64L * 1024 + 1, 'g', posix = true))
        // At the cap, an unwanted entry is read past (the archive then ends early here).
        try {
            extract(header("model/en.wav", TarExtract.MAX_OTHER_BYTES, '0', posix = false))
            fail("an archive ending inside an entry was accepted")
        } catch (_: EOFException) {
        }
    }

    /** Counts the bytes [extract] takes from [bytes]. */
    private class Counting(bytes: ByteArray) : InputStream() {
        private val inner = ByteArrayInputStream(bytes)
        var read = 0L

        override fun read(): Int = inner.read().also { if (it >= 0) read++ }

        override fun read(b: ByteArray, off: Int, len: Int): Int =
            inner.read(b, off, len).also { if (it > 0) read += it }
    }

    @Test
    fun aCancelIsHeardWhileAnUnwantedEntryIsReadPast() {
        val big = ByteArray(1024 * 1024)
        val bytes = tar(Triple("model/en.wav", '0', big), file("model/meta.json", "{}"))
        val input = Counting(bytes)
        var asked = 0
        try {
            // Not at the first header; from the next question on.
            TarExtract.extract(input, out, wanted, cancelled = { asked++ > 0 })
            fail("not cancelled")
        } catch (_: InterruptedException) {
        }
        // Stopped inside the entry, not at the header after it.
        assertTrue("read ${input.read} bytes", input.read < 512L + big.size)
        assertFalse(File(out, "meta.json").exists())
    }

    @Test
    fun aCancelIsHeardWhileAWantedFileIsWritten() {
        val bytes = tar(file("model/lexicon.txt", "x".repeat(1000)))
        var asked = 0
        try {
            TarExtract.extract(
                ByteArrayInputStream(bytes), out,
                listOf(TarExtract.Wanted("lexicon.txt", 1024)),
                cancelled = { asked++ > 0 }
            )
            fail("not cancelled")
        } catch (_: InterruptedException) {
        }
    }

    @Test
    fun namesAreCheckedComponentByComponent() {
        assertEquals(listOf("model", "meta.json"), TarExtract.components("./model//meta.json"))
        assertEquals(listOf("model"), TarExtract.components("model/"))
        assertNull(TarExtract.components("model/../x"))
        assertNull(TarExtract.components("/x"))
        assertNull(TarExtract.components("a\\b"))
        assertNull(TarExtract.components("a\u0000b"))
        assertTrue(TarExtract.components("a..b/c")!!.contains("a..b"))
    }

    /**
     * A tar stream made as it is read, so an archive of hundreds of
     * megabytes costs no memory: each entry is (name, type, size) and its
     * data is zeros, as a compressed stream of nothing unpacks. [read]
     * counts the bytes taken from it.
     */
    private inner class ZeroTar(entries: List<Triple<String, Char, Long>>) : InputStream() {
        private val parts: Iterator<Pair<ByteArray?, Long>> = (
            entries.asSequence().flatMap { (name, type, size) ->
                sequenceOf(header(name, size, type, posix = false) to 0L, null to (size + 511) / 512 * 512)
            } + sequenceOf(ByteArray(1024) to 0L)
            ).iterator()
        private var bytes: ByteArray? = null
        private var at = 0
        private var zeros = 0L
        var read = 0L

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (true) {
                val current = bytes
                if (current != null && at < current.size) {
                    val n = minOf(len, current.size - at)
                    System.arraycopy(current, at, b, off, n)
                    at += n
                    read += n
                    return n
                }
                if (zeros > 0L) {
                    val n = minOf(len.toLong(), zeros).toInt()
                    java.util.Arrays.fill(b, off, off + n, 0)
                    zeros -= n
                    read += n
                    return n
                }
                if (!parts.hasNext()) return -1
                val (next, pad) = parts.next()
                bytes = next
                at = 0
                zeros = pad
            }
        }
    }

    private val mb = 1024L * 1024

    /** [count] entries no caller wants, each at the cap for one such entry. */
    private fun unwanted(count: Int, type: Char = '0'): List<Triple<String, Char, Long>> =
        List(count) { Triple(if (type == '5') "model/d$it/" else "model/junk$it.bin", type, TarExtract.MAX_OTHER_BYTES) }

    @Test
    fun entriesTogetherMayHoldUpToTheTotalCap() {
        // Eight entries of 64 MB are the cap exactly; an empty wanted file adds nothing.
        assertEquals(TarExtract.MAX_TOTAL_BYTES, 8 * TarExtract.MAX_OTHER_BYTES)
        val input = ZeroTar(unwanted(8) + Triple("model/meta.json", '0', 0L))
        assertEquals(setOf("meta.json"), TarExtract.extract(input, out, wanted))
    }

    @Test
    fun anArchiveOfManyAllowedEntriesStopsAtTheTotalCap() {
        // Each entry is within its own cap; there are simply a great many,
        // as a few kilobytes of compressed zeros can hold.
        val input = ZeroTar(unwanted(20))
        try {
            TarExtract.extract(input, out, wanted)
            fail("read past ${20 * 64} MB of entries nobody wants")
        } catch (_: TarExtract.UnsafeArchiveException) {
        }
        // Stopped at the ninth header, before its data: the cap bounds the reading.
        assertTrue("read ${input.read} bytes", input.read <= TarExtract.MAX_TOTAL_BYTES + mb)
    }

    @Test
    fun directoriesAndHeaderRecordsCountTowardsTheTotal() {
        val dirs = ZeroTar(unwanted(20, type = '5'))
        try {
            TarExtract.extract(dirs, out, wanted)
            fail("read past ${20 * 64} MB of directory entries")
        } catch (_: TarExtract.UnsafeArchiveException) {
        }
        assertTrue("read ${dirs.read} bytes", dirs.read <= TarExtract.MAX_TOTAL_BYTES + mb)
        // Global pax records, each at its own cap of 64 KB.
        val records = ZeroTar(List(9_000) { Triple("pax", 'g', 64L * 1024) })
        try {
            TarExtract.extract(records, out, wanted)
            fail("read past ${9_000 * 64 / 1024} MB of header records")
        } catch (_: TarExtract.UnsafeArchiveException) {
        }
        assertTrue("read ${records.read} bytes", records.read <= TarExtract.MAX_TOTAL_BYTES + 8 * mb)
    }

    @Test
    fun aWantedFilePastTheTotalIsNotWritten() {
        // Wanted and unwanted bytes count together: the cap is on the archive.
        val input = ZeroTar(unwanted(8) + Triple("model/lexicon.txt", '0', 1L))
        try {
            TarExtract.extract(input, out, wanted)
            fail("unpacked more than the total cap")
        } catch (_: TarExtract.UnsafeArchiveException) {
        }
        assertFalse(File(out, "lexicon.txt").exists())
    }

    @Test
    fun anArchiveOfTooManyEntriesIsRefused() {
        fun empties(count: Int, type: Char) = List(count) { Triple("model/e$it", type, 0L) }
        // At the cap it is read to its end.
        assertEquals(emptySet<String>(), TarExtract.extract(ZeroTar(empties(TarExtract.MAX_ENTRIES, '0')), out, wanted))
        for (type in listOf('0', '5')) {
            val input = ZeroTar(empties(TarExtract.MAX_ENTRIES * 3, type))
            try {
                TarExtract.extract(input, out, wanted)
                fail("read ${TarExtract.MAX_ENTRIES * 3} entries of type $type")
            } catch (_: TarExtract.UnsafeArchiveException) {
            }
            assertTrue("read ${input.read} bytes", input.read <= (TarExtract.MAX_ENTRIES + 1) * 512L)
        }
        // Header records for a later entry are headers too.
        val records = ZeroTar(List(TarExtract.MAX_ENTRIES * 3) { Triple("pax", 'g', 0L) })
        try {
            TarExtract.extract(records, out, wanted)
            fail("read ${TarExtract.MAX_ENTRIES * 3} header records")
        } catch (_: TarExtract.UnsafeArchiveException) {
        }
    }

    @Test
    fun readsGnuBinarySizes() {
        val h = ByteArray(512)
        h[124] = 0x80.toByte()
        h[133] = 0x01
        h[134] = 0x00
        h[135] = 0x10
        assertEquals(0x10010L, TarExtract.parseSize(h))
        val octal = ByteArray(512)
        "00000001212\u0000".toByteArray().copyInto(octal, 124)
        assertEquals(650L, TarExtract.parseSize(octal))
    }
}
