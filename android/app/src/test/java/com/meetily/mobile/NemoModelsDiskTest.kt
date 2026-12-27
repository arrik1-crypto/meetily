package com.meetily.mobile

import com.meetily.mobile.data.RangeResponse
import com.meetily.mobile.data.RangeTransport
import com.meetily.mobile.security.ModelIntegrity
import com.meetily.mobile.whisper.NemoModels
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A NeMo model's files on disk, where they need not all be of the upload
 * that is pinned: a finished model is left alone, and an unfinished one is
 * finished with files of that upload only. The files are stand-ins that name
 * their upload; .ok sidecars make them count as complete, as in the app.
 */
class NemoModelsDiskTest {

    @get:Rule
    val folder = TemporaryFolder()

    private lateinit var dir: File

    /** Parakeet Ultra, pinned to the stand-ins of the upload "pinned". */
    private val model = NemoModels.byKeyOrNull("parakeet-ultra")!!.let { m ->
        m.copy(files = m.files.map { it.copy(sha256 = sha256(upload("pinned", it.name))) })
    }
    private val encoder = "encoder.int8.onnx"
    private val decoder = "decoder.int8.onnx"
    private val joiner = "joiner.int8.onnx"
    private val tokens = "tokens.txt"

    @Before
    fun setUp() {
        dir = folder.newFolder("parakeet-ultra")
        assertEquals(listOf(encoder, decoder, joiner, tokens), model.files.map { it.name })
    }

    private fun upload(which: String, name: String): ByteArray = "$name of the $which upload".toByteArray()

    private fun sha256(bytes: ByteArray): String =
        ModelIntegrity.toHex(ModelIntegrity.newDigest().digest(bytes))

    /** Puts [name] of the upload [which] in place, as its finished download left it. */
    private fun place(which: String, name: String, sidecar: Boolean = true) {
        File(dir, name).writeBytes(upload(which, name))
        if (sidecar) File(dir, "$name.ok").writeText(upload(which, name).size.toString())
    }

    /** What the folder holds: names and contents. */
    private fun onDisk(): Map<String, String> = dir.listFiles()!!.associate { it.name to it.readText() }

    /** What it holds once every file is there, of the upload [which]. */
    private fun finished(which: String): Map<String, String> = model.files.flatMap { file ->
        val bytes = upload(which, file.name)
        listOf(file.name to String(bytes), "${file.name}.ok" to bytes.size.toString())
    }.toMap()

    /** Serves the upload [which]; [onOpen] is given the names asked for so far. */
    private inner class Hub(
        private val which: String = "pinned",
        private val answer: Int = 200,
        private val onOpen: (List<String>) -> Unit = {}
    ) : RangeTransport {
        val asked = mutableListOf<String>()
        override fun open(url: String, headers: Map<String, String>): RangeResponse {
            val file = model.files.first { url.endsWith("/" + it.name) }
            assertEquals(model.urlFor(file), url)
            asked += file.name
            onOpen(asked)
            val content = upload(which, file.name)
            return object : RangeResponse {
                override val status = answer
                override val contentLength = content.size.toLong()
                override fun header(name: String): String? = null
                override fun body(): InputStream = ByteArrayInputStream(content)
                override fun close() = Unit
            }
        }
    }

    private val offline = RangeTransport { url, _ -> throw AssertionError("fetched $url") }

    /** A file is only read after looking for a cancel, so this one notices any reading. */
    private val unread: () -> Boolean = { throw AssertionError("read a file, or fetched one") }

    @Test
    fun aFinishedModelIsLeftAloneWhateverItsFilesAre() {
        // Of an earlier upload, or put together from two before anything was
        // compared: either works, or the user would have deleted it.
        for (uploads in listOf(listOf("earlier"), listOf("earlier", "pinned"))) {
            model.files.forEachIndexed { i, file -> place(uploads[i % uploads.size], file.name) }
            val before = onDisk()
            val progress = mutableListOf<Int>()
            NemoModels.download(dir, model, { progress += it }, unread, offline)
            assertEquals(before, onDisk())
            assertEquals(100, progress.last())
        }
    }

    @Test
    fun aFinishedModelWithoutSidecarsIsLeftAloneToo() {
        // From a version that wrote none: the sizes alone make it complete.
        val old = model.copy(files = model.files.map { it.copy(sizeMb = 1) })
        for (file in old.files) place("earlier", file.name, sidecar = false)
        val before = onDisk()
        NemoModels.download(dir, old, {}, unread, offline)
        assertEquals(before, onDisk())
    }

    @Test
    fun anUnfinishedModelKeepsOnlyFilesOfThePinnedUpload() {
        place("pinned", decoder)
        place("earlier", joiner)
        place("pinned", tokens)
        val progress = mutableListOf<Int>()
        val hub = Hub { asked ->
            // The other upload's file goes before anything is fetched.
            if (asked == listOf(encoder)) {
                assertEquals(setOf(decoder, "$decoder.ok", tokens, "$tokens.ok"), onDisk().keys)
            }
        }
        NemoModels.download(dir, model, { progress += it }, transport = hub)
        assertEquals(listOf(encoder, joiner), hub.asked)
        assertEquals(finished("pinned"), onDisk())
        assertEquals(100, progress.last())
        // A second download of it, queued meanwhile, finds nothing to do.
        NemoModels.download(dir, model, {}, unread, offline)
        assertEquals(finished("pinned"), onDisk())
    }

    @Test
    fun aFileWithoutItsSidecarIsComparedToo() {
        // A tiny file counts as complete by being there.
        place("earlier", tokens, sidecar = false)
        val hub = Hub()
        NemoModels.download(dir, model, {}, transport = hub)
        assertEquals(listOf(encoder, decoder, joiner, tokens), hub.asked)
        assertEquals(finished("pinned"), onDisk())

        assertTrue(File(dir, encoder).delete())
        assertTrue(File(dir, "$tokens.ok").delete())
        val again = Hub()
        NemoModels.download(dir, model, {}, transport = again)
        assertEquals("the pinned one stays", listOf(encoder), again.asked)
    }

    @Test
    fun aCancelWhileComparingDeletesNothing() {
        place("earlier", encoder)
        place("pinned", decoder)
        place("earlier", joiner)
        val before = onDisk()
        // Two looks for a cancel a file: before its bytes, before its end.
        for (at in 1..6) {
            var asked = 0
            try {
                NemoModels.download(dir, model, {}, { ++asked == at }, offline)
                fail("went on after the cancel")
            } catch (_: InterruptedException) {
            }
            assertEquals("cancelled at look $at", before, onDisk())
        }
    }

    @Test
    fun aFileOfALaterUploadIsRefusedAndTheRestKept() {
        place("pinned", encoder)
        place("pinned", tokens)
        val before = onDisk()
        val hub = Hub("later")
        try {
            NemoModels.download(dir, model, {}, transport = hub)
            fail("took a file of another upload")
        } catch (_: ModelIntegrity.MismatchException) {
        }
        assertEquals(listOf(decoder), hub.asked)
        assertEquals(before, onDisk())
    }

    @Test
    fun aFileGoneFromItsPinnedCommitIsLookedForNowhereElse() {
        val hub = Hub(answer = 404)
        try {
            NemoModels.download(dir, model, {}, transport = hub)
            fail("finished without the file")
        } catch (e: IOException) {
            assertEquals("HTTP 404 while downloading $encoder", e.message)
        }
        assertEquals(listOf(encoder), hub.asked)
        assertEquals(emptyMap<String, String>(), onDisk())
    }
}
