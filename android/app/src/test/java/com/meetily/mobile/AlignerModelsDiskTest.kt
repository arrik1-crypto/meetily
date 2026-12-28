package com.meetily.mobile

import com.meetily.mobile.data.RangeResponse
import com.meetily.mobile.data.RangeTransport
import com.meetily.mobile.data.ResumableDownload
import com.meetily.mobile.data.ResumeLogic
import com.meetily.mobile.data.TarExtract
import com.meetily.mobile.security.ModelIntegrity
import com.meetily.mobile.whisper.AlignerModels
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * The word re-timing model's files on disk: what an unpack that fails
 * leaves, what Settings' row then offers, and what the sweep removes. The
 * archive is src/test/resources/align/model-standin.tar.bz2 (491 bytes),
 * written by Python's tarfile (ustar) and bz2 modules: english-mfa-v3.0.0's
 * layout, with stand-in files just large enough for isDownloaded
 * (final.alimdl 5 MiB of zeros, lexicon.txt 84,000 bytes). It is what
 * [model] pins. Nothing here uses the network: [offline] fails the test
 * that would, and [Release] stands in for upstream.
 */
class AlignerModelsDiskTest {

    private val model = AlignerModels.DEFAULT.copy(sha256 = sha256(standIn()))
    private val offline = RangeTransport { url, _ -> throw AssertionError("fetched $url") }
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("aligner-models").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    private fun standIn(): ByteArray {
        val candidates = listOf(
            "src/test/resources/align/model-standin.tar.bz2",
            "app/src/test/resources/align/model-standin.tar.bz2",
            "android/app/src/test/resources/align/model-standin.tar.bz2"
        )
        val file = candidates.map(::File).firstOrNull { it.exists() }
            ?: throw AssertionError("model-standin.tar.bz2 not found from ${File(".").absolutePath}")
        return file.readBytes()
    }

    private fun sha256(bytes: ByteArray): String =
        ModelIntegrity.toHex(ModelIntegrity.newDigest().digest(bytes))

    /**
     * Another upload of the same files: whole, and other bytes. Its header
     * allows blocks of 800 kB instead of 900; the only one is far smaller.
     */
    private fun anotherUpload(): ByteArray = standIn().also {
        assertEquals('9'.code.toByte(), it[3])
        it[3] = '8'.code.toByte()
    }

    /** Serves [content] whole; [onOpen] looks at the folder first. */
    private class Release(private val content: ByteArray, private val onOpen: () -> Unit = {}) : RangeTransport {
        val asked = mutableListOf<String>()
        override fun open(url: String, headers: Map<String, String>): RangeResponse {
            asked += url
            onOpen()
            return object : RangeResponse {
                override val status = 200
                override val contentLength = content.size.toLong()
                override fun header(name: String): String? = null
                override fun body(): InputStream = ByteArrayInputStream(content)
                override fun close() = Unit
            }
        }
    }

    private fun placeArchive(bytes: ByteArray = standIn()): File =
        File(root, model.fileName).apply { writeBytes(bytes) }

    private val staging: File get() = File(root, model.dirName + ".unpacking")

    /**
     * Unpacks the archive in place, running [inject] on the staging folder
     * before the first entry is read, and returns the failure it causes.
     */
    private fun unpackFailing(inject: (File) -> Unit): IOException {
        var injected = false
        try {
            AlignerModels.download(root, model, {}, {
                if (!injected && staging.isDirectory) {
                    inject(staging)
                    injected = true
                }
                false
            }, offline)
        } catch (e: IOException) {
            assertTrue(injected)
            return e
        }
        throw AssertionError("unpacked although a file could not be written")
    }

    @Test
    fun theStandInUnpacksAndItsArchiveGoes() {
        val archive = placeArchive()
        val progress = mutableListOf<Int>()
        AlignerModels.download(root, model, { progress += it }, transport = offline)
        assertTrue(AlignerModels.isDownloaded(root, model))
        assertFalse(archive.exists())
        assertFalse(AlignerModels.hasKeptArchive(root, model))
        assertEquals(100, progress.last())
    }

    @Test
    fun aDownloadThatCouldNotBeUnpackedIsKeptAndCanBeDeleted() {
        val archive = placeArchive()
        val size = archive.length()
        // final.alimdl cannot be created: a write that failed, not damage.
        val e = unpackFailing { File(it, "final.alimdl").mkdirs() }
        assertTrue(e is TarExtract.WriteFailedException)
        // Kept, whole, for the next try; nothing half-unpacked is left.
        assertTrue(archive.isFile)
        assertEquals(size, archive.length())
        assertFalse(staging.exists())
        assertFalse(AlignerModels.isDownloaded(root, model))
        // Settings' row offers to unpack it or delete it, sized by what is
        // on disk, and the space check asks only for the unpacked files.
        assertTrue(AlignerModels.hasKeptArchive(root, model))
        assertEquals(size, AlignerModels.bytesOnDisk(root))
        assertEquals(model.unpackedMb, AlignerModels.spaceNeededMb(root, model))
        assertTrue(AlignerModels.spaceNeededMb(root, model) < AlignerModels.spaceNeededMb(model))
        // Delete download takes the space back.
        AlignerModels.delete(root, model)
        assertFalse(archive.exists())
        assertFalse(AlignerModels.hasKeptArchive(root, model))
        assertEquals(0L, AlignerModels.bytesOnDisk(root))
        assertEquals(AlignerModels.spaceNeededMb(model), AlignerModels.spaceNeededMb(root, model))
    }

    @Test
    fun aFullDiskWhileUnpackingKeepsTheDownloadToo() {
        // Where lexicon.txt goes, a full disk: every write fails with ENOSPC.
        val full = File("/dev/full")
        assumeTrue(full.exists())
        val archive = placeArchive()
        val e = unpackFailing {
            Files.createSymbolicLink(File(it, "lexicon.txt").toPath(), full.toPath())
        }
        assertTrue(e is TarExtract.WriteFailedException)
        assertTrue(archive.isFile)
        assertTrue(AlignerModels.hasKeptArchive(root, model))
        assertEquals(model.unpackedMb, AlignerModels.spaceNeededMb(root, model))
        // The link went with the staging folder; /dev/full is untouched.
        assertFalse(staging.exists())
        assertTrue(full.exists())
        AlignerModels.delete(root, model)
        assertEquals(0L, AlignerModels.bytesOnDisk(root))
    }

    @Test
    fun aKeptDownloadIsOnlyUnpackedNextTime() {
        val archive = placeArchive()
        unpackFailing { File(it, "lexicon.txt").mkdirs() }
        assertTrue(AlignerModels.hasKeptArchive(root, model))
        val progress = mutableListOf<Int>()
        AlignerModels.download(root, model, { progress += it }, transport = offline)
        assertTrue(AlignerModels.isDownloaded(root, model))
        assertFalse(archive.exists())
        assertFalse(AlignerModels.hasKeptArchive(root, model))
        // Nothing fetched: the progress starts at the unpacking share.
        assertTrue(progress.isNotEmpty())
        assertTrue(progress.all { it >= 90 })
        assertEquals(100, progress.last())
    }

    @Test
    fun aDamagedDownloadIsDeletedNotKept() {
        // Published like that: it is the pinned one all the same.
        val damaged = standIn().let { it.copyOf(it.size - 24) }
        val archive = placeArchive(damaged)
        val failed = try {
            AlignerModels.download(root, model.copy(sha256 = sha256(damaged)), {}, transport = offline)
            null
        } catch (e: IOException) {
            e
        }
        assertTrue(failed != null && failed !is TarExtract.WriteFailedException)
        assertFalse(archive.exists())
        assertFalse(AlignerModels.hasKeptArchive(root, model))
        assertFalse(staging.exists())
        assertEquals(AlignerModels.spaceNeededMb(model), AlignerModels.spaceNeededMb(root, model))
    }

    @Test
    fun aKeptDownloadThatIsNotThePinnedOneIsFetchedAgain() {
        // It would unpack, as it does where it is the pinned one.
        val archive = placeArchive(anotherUpload())
        AlignerModels.download(root, model.copy(sha256 = sha256(anotherUpload())), {}, transport = offline)
        assertTrue(AlignerModels.isDownloaded(root, model))
        AlignerModels.delete(root, model)

        placeArchive(anotherUpload())
        assertTrue(AlignerModels.hasKeptArchive(root, model))
        val progress = mutableListOf<Int>()
        // Gone before the first byte arrives: the space check asked only
        // for the unpacked files.
        val release = Release(standIn()) { assertFalse(archive.exists()) }
        AlignerModels.download(root, model, { progress += it }, transport = release)
        assertEquals(listOf(model.url), release.asked)
        assertTrue(AlignerModels.isDownloaded(root, model))
        assertFalse(archive.exists())
        assertEquals(0, progress.first())
        assertEquals(100, progress.last())
    }

    @Test
    fun aKeptDownloadThatIsNotThePinnedOneIsNotOfferedAgain() {
        placeArchive(anotherUpload())
        val gone = RangeTransport { _, _ -> throw IOException("no connection") }
        try {
            AlignerModels.download(root, model, {}, transport = gone)
            fail("unpacked another upload")
        } catch (e: IOException) {
            assertEquals("no connection", e.message)
        }
        // The row offers the download, sized as one.
        assertFalse(AlignerModels.hasKeptArchive(root, model))
        assertFalse(AlignerModels.isDownloaded(root, model))
        assertEquals(AlignerModels.spaceNeededMb(model), AlignerModels.spaceNeededMb(root, model))
        assertEquals(0L, AlignerModels.bytesOnDisk(root))
    }

    @Test
    fun aDownloadThatIsNotThePinnedOneIsNeverUnpacked() {
        // Upstream has replaced the archive since this Recap was released.
        try {
            AlignerModels.download(root, model, {}, transport = Release(anotherUpload()))
            fail("unpacked another upload")
        } catch (_: ModelIntegrity.MismatchException) {
        }
        assertFalse(AlignerModels.isDownloaded(root, model))
        assertFalse(AlignerModels.hasKeptArchive(root, model))
        assertFalse(staging.exists())
        assertEquals(0L, AlignerModels.bytesOnDisk(root))
    }

    @Test
    fun aCancelWhileAKeptDownloadIsComparedDeletesNothing() {
        for (bytes in listOf(standIn(), anotherUpload())) {
            val archive = placeArchive(bytes)
            try {
                AlignerModels.download(root, model, {}, { true }, offline)
                fail("went on after the cancel")
            } catch (_: InterruptedException) {
            }
            assertArrayEquals(bytes, archive.readBytes())
            assertTrue(AlignerModels.hasKeptArchive(root, model))
            assertFalse(staging.exists())
        }
    }

    @Test
    fun anUnpackedModelIsNotComparedWithAnything() {
        // Of an earlier upload, with a stray archive of another beside it.
        placeArchive()
        AlignerModels.download(root, model, {}, transport = offline)
        val stray = placeArchive(anotherUpload())
        val lexicon = File(File(root, model.dirName), "lexicon.txt").apply { appendText("AN EARLIER ONE\n") }
        val before = lexicon.readBytes()
        val unread = { throw AssertionError("looked for a cancel, so it read or fetched something") }
        AlignerModels.download(root, model, {}, unread, offline)
        assertTrue(AlignerModels.isDownloaded(root, model))
        assertArrayEquals(before, lexicon.readBytes())
        assertTrue(stray.isFile)
    }

    @Test
    fun aKeptDownloadIsSweptAWeekAfterItWasDownloaded() {
        val archive = placeArchive()
        val at = 1_700_000_000_000L
        assertTrue(archive.setLastModified(at))
        AlignerModels.cleanPartials(root, at + 24L * 60 * 60 * 1000)
        assertTrue("a day-old download waits for the next try", archive.isFile)
        AlignerModels.cleanPartials(root, at + ResumeLogic.STALE_PART_MS + 60_000L)
        assertFalse("a week-old one goes, like a resumable part", archive.exists())
        assertEquals(0L, AlignerModels.bytesOnDisk(root))
    }

    @Test
    fun theSweepLeavesAnUnpackedModelAndTakesAnArchiveBesideIt() {
        placeArchive()
        AlignerModels.download(root, model, {}, transport = offline)
        assertTrue(AlignerModels.isDownloaded(root, model))
        val stray = File(root, model.fileName).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        File(staging, "lexicon.txt").apply { parentFile!!.mkdirs() }.writeText("left by a dead process")
        assertFalse(AlignerModels.hasKeptArchive(root, model))
        AlignerModels.cleanPartials(root, stray.lastModified())
        assertFalse(stray.exists())
        assertFalse(staging.exists())
        assertTrue(AlignerModels.isDownloaded(root, model))
    }

    @Test
    fun withNothingOnThePhoneTheSpaceCheckAsksForBoth() {
        assertFalse(AlignerModels.hasKeptArchive(root, model))
        assertEquals(AlignerModels.spaceNeededMb(model), AlignerModels.spaceNeededMb(root, model))
        // An empty file is no download (download() fetches it again).
        File(root, model.fileName).createNewFile()
        assertFalse(AlignerModels.hasKeptArchive(root, model))
        assertEquals(AlignerModels.spaceNeededMb(model), AlignerModels.spaceNeededMb(root, model))
    }
}
