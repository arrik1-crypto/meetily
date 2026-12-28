package com.meetily.mobile

import com.meetily.mobile.data.PartMeta
import com.meetily.mobile.data.RangeDecision
import com.meetily.mobile.data.RangeResponse
import com.meetily.mobile.data.RangeTransport
import com.meetily.mobile.data.ResumableDownload
import com.meetily.mobile.data.ResumeLogic
import com.meetily.mobile.llm.LocalLlmModels
import com.meetily.mobile.security.ModelIntegrity
import com.meetily.mobile.whisper.AlignerModels
import com.meetily.mobile.whisper.DiarizationModels
import com.meetily.mobile.whisper.NemoModels
import com.meetily.mobile.whisper.WhisperModels
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ResumableDownloadTest {

    private val url = "https://huggingface.co/org/repo/resolve/main/model.bin"

    // --- Pure decision logic ----------------------------------------------

    @Test
    fun planStartsFreshWithoutAUsableSidecar() {
        val meta = PartMeta(url, "\"abc\"", null, 1000)
        assertEquals(0L, ResumeLogic.plan(0, meta, url).offset)
        assertEquals(0L, ResumeLogic.plan(500, null, url).offset)
        assertEquals(0L, ResumeLogic.plan(500, meta.copy(url = "$url?x"), url).offset)
        assertEquals(0L, ResumeLogic.plan(500, meta.copy(total = -1), url).offset)
        assertEquals(0L, ResumeLogic.plan(1000, meta, url).offset)
        // No validator: a tail could come from a different file.
        assertEquals(0L, ResumeLogic.plan(500, meta.copy(etag = null), url).offset)
        assertEquals(0L, ResumeLogic.plan(500, meta.copy(etag = "W/\"weak\""), url).offset)
        val fresh = ResumeLogic.plan(0, meta, url)
        assertNull(fresh.headers["Range"])
        assertEquals("identity", fresh.headers["Accept-Encoding"])
    }

    @Test
    fun planAsksForTheTailWithIfRange() {
        val plan = ResumeLogic.plan(500, PartMeta(url, "\"abc\"", "Mon, 01 Jan 2024 00:00:00 GMT", 1000), url)
        assertEquals(500L, plan.offset)
        assertEquals("bytes=500-", plan.headers["Range"])
        assertEquals("\"abc\"", plan.headers["If-Range"])
        // Weak ETag falls back to Last-Modified.
        val lm = ResumeLogic.plan(500, PartMeta(url, "W/\"abc\"", "Mon, 01 Jan 2024 00:00:00 GMT", 1000), url)
        assertEquals("Mon, 01 Jan 2024 00:00:00 GMT", lm.headers["If-Range"])
    }

    @Test
    fun contentRangeParsing() {
        val cr = ResumeLogic.parseContentRange("bytes 500-999/1000")!!
        assertEquals(500L, cr.start)
        assertEquals(999L, cr.end)
        assertEquals(1000L, cr.total)
        assertEquals(-1L, ResumeLogic.parseContentRange("bytes 0-9/*")!!.total)
        assertNull(ResumeLogic.parseContentRange(null))
        assertNull(ResumeLogic.parseContentRange("bytes 5-4/10"))
        assertNull(ResumeLogic.parseContentRange("bytes 0-10/10"))
        assertNull(ResumeLogic.parseContentRange("items 0-1/2"))
    }

    @Test
    fun decideReadsEachStatus() {
        assertEquals(RangeDecision.Append(500, 1000), ResumeLogic.decide(206, 500, "bytes 500-999/1000", 500))
        assertEquals(RangeDecision.Append(500, 1000), ResumeLogic.decide(206, 500, "bytes 500-999/*", 500))
        assertEquals(RangeDecision.Fresh(1000), ResumeLogic.decide(200, 500, null, 1000))
        assertEquals(RangeDecision.Fresh(1000), ResumeLogic.decide(200, 0, null, 1000))
        assertEquals(RangeDecision.Retry, ResumeLogic.decide(416, 1000, "bytes */1000", 0))
        // Wrong start, closed sub-range, length disagreeing, unasked 206.
        assertEquals(RangeDecision.Retry, ResumeLogic.decide(206, 500, "bytes 400-999/1000", 600))
        assertEquals(RangeDecision.Retry, ResumeLogic.decide(206, 500, "bytes 500-599/1000", 100))
        assertEquals(RangeDecision.Retry, ResumeLogic.decide(206, 500, "bytes 500-999/1000", 400))
        assertEquals(RangeDecision.Retry, ResumeLogic.decide(206, 0, "bytes 0-999/1000", 1000))
        assertEquals(RangeDecision.Retry, ResumeLogic.decide(206, 500, null, 500))
        assertEquals(RangeDecision.Fail(404), ResumeLogic.decide(404, 500, null, 0))
        assertEquals(RangeDecision.Fail(503), ResumeLogic.decide(503, 0, null, 0))
        assertTrue(ResumeLogic.isPermanentFailure(404))
        assertFalse(ResumeLogic.isPermanentFailure(429))
        assertFalse(ResumeLogic.isPermanentFailure(503))
    }

    @Test
    fun aTailOfAFileOfAnotherLengthIsNotAppended() {
        // Well-formed and from the right offset, but of a file shorter or
        // longer than the one the part was started from.
        assertEquals(RangeDecision.Retry, ResumeLogic.decide(206, 500, "bytes 500-899/900", 400, storedTotal = 1000))
        assertEquals(RangeDecision.Retry, ResumeLogic.decide(206, 500, "bytes 500-1199/1200", 700, storedTotal = 1000))
        // The total worked out from the tail's own length counts the same.
        assertEquals(RangeDecision.Retry, ResumeLogic.decide(206, 500, "bytes 500-899/*", 400, storedTotal = 1000))
        // No total to be had at all: it cannot be shown to be the same file.
        assertEquals(RangeDecision.Retry, ResumeLogic.decide(206, 500, "bytes 500-999/*", -1, storedTotal = 1000))
        // The same total is the same file, as far as a length can say.
        assertEquals(
            RangeDecision.Append(500, 1000),
            ResumeLogic.decide(206, 500, "bytes 500-999/1000", 500, storedTotal = 1000)
        )
        assertEquals(
            RangeDecision.Append(500, 1000),
            ResumeLogic.decide(206, 500, "bytes 500-999/*", 500, storedTotal = 1000)
        )
        // A full response is never compared: it replaces the part anyway.
        assertEquals(RangeDecision.Fresh(900), ResumeLogic.decide(200, 500, null, 900, storedTotal = 1000))
    }

    @Test
    fun aTailWithOtherValidatorsIsNotAppended() {
        // Of the right length and from the right offset each time.
        fun decide(storedEtag: String?, etag: String?, storedModified: String? = null, modified: String? = null) =
            ResumeLogic.decide(
                206, 500, "bytes 500-999/1000", 500, 1000, storedEtag, etag, storedModified, modified
            )
        val append = RangeDecision.Append(500, 1000)
        val friday = "Fri, 04 Dec 2026 03:47:31 GMT"
        val monday = "Mon, 07 Dec 2026 14:23:38 GMT"

        assertEquals(append, decide("\"a\"", "\"a\""))
        assertEquals(RangeDecision.Retry, decide("\"a\"", "\"b\""))
        assertEquals(append, decide(null, null, friday, friday))
        assertEquals(RangeDecision.Retry, decide(null, null, friday, monday))
        // Either one is enough.
        assertEquals(append, decide("\"a\"", "\"a\"", friday, friday))
        assertEquals(RangeDecision.Retry, decide("\"a\"", "\"b\"", friday, friday))
        assertEquals(RangeDecision.Retry, decide("\"a\"", "\"a\"", friday, monday))
        // An ETag is compared to the letter, a leading W/ aside.
        assertEquals(RangeDecision.Retry, decide("\"a\"", "\"A\""))
        assertEquals(RangeDecision.Retry, decide("\"a\"", "a"))
        assertEquals(append, decide("\"a\"", "W/\"a\""))
        assertEquals(append, decide("W/\"a\"", "\"a\"", friday, friday))
        assertEquals(RangeDecision.Retry, decide("W/\"a\"", "W/\"b\"", friday, friday))
        // What only one side has cannot differ: the length decides, as before.
        assertEquals(append, decide("\"a\"", null))
        assertEquals(append, decide("\"a\"", null, null, monday))
        assertEquals(append, decide(null, "\"b\"", friday, null))
        // A whole answer replaces the part, whatever it is of.
        assertEquals(
            RangeDecision.Fresh(1000),
            ResumeLogic.decide(200, 500, null, 1000, 1000, "\"a\"", "\"b\"", friday, monday)
        )
    }

    @Test
    fun theCeilingIsTheCatalogueSizeAndAMargin() {
        val mb = 1024L * 1024
        // No size stated, no ceiling.
        assertEquals(-1L, ResumeLogic.maxBytes(0))
        assertEquals(-1L, ResumeLogic.maxBytes(-5))
        // 16 MB of room up to 160 MB...
        assertEquals(17 * mb, ResumeLogic.maxBytes(1))
        assertEquals(63 * mb, ResumeLogic.maxBytes(47))
        assertEquals(176 * mb, ResumeLogic.maxBytes(160))
        // ...and 10% from there on.
        assertEquals((1120 + 112) * mb, ResumeLogic.maxBytes(1120))
        assertEquals((5680 + 568) * mb, ResumeLogic.maxBytes(5680))

        assertFalse(ResumeLogic.exceeds(100, 100))
        assertTrue(ResumeLogic.exceeds(101, 100))
        // A length the server did not state, and a download with no ceiling.
        assertFalse(ResumeLogic.exceeds(-1, 100))
        assertFalse(ResumeLogic.exceeds(Long.MAX_VALUE, -1))
        assertFalse(ResumeLogic.exceeds(Long.MAX_VALUE, 0))
    }

    @Test
    fun everyCatalogueEntryStatesASizeAndSoHasACeiling() {
        val sizes = LocalLlmModels.ALL.map { it.key to it.sizeMb } +
            WhisperModels.ALL.map { it.key to it.sizeMb } +
            NemoModels.ALL.flatMap { m -> m.files.map { "${m.key}/${it.name}" to it.sizeMb } } +
            DiarizationModels.ALL.map { it.key to it.approxSizeMb } +
            AlignerModels.ALL.map { it.key to it.approxSizeMb }
        for ((key, sizeMb) in sizes) {
            assertTrue(key, sizeMb > 0)
            assertTrue(key, ResumeLogic.maxBytes(sizeMb) >= sizeMb * 1024L * 1024L + ResumeLogic.SIZE_MARGIN_BYTES)
        }
    }

    @Test
    fun filesOfKnownSizeFitUnderTheirCeilings() {
        // Byte counts the catalogues record for the published files
        // (AlignerModels, NemoModels): a ceiling must never stop the real one.
        val aligner = AlignerModels.ALL.first { it.key == "english-mfa-v3.0.0" }
        assertFalse(ResumeLogic.exceeds(48_540_205L, ResumeLogic.maxBytes(aligner.approxSizeMb)))
        // What the pinned speech files weigh, read on 2026-12-27.
        val pinned = mapOf(
            "parakeet-tdt-v2/encoder.int8.onnx" to 652_282_309L,
            "parakeet-tdt-v2/decoder.int8.onnx" to 7_257_753L,
            "parakeet-tdt-v2/joiner.int8.onnx" to 1_739_080L,
            "parakeet-tdt-v2/tokens.txt" to 9_384L,
            "parakeet-tdt-v3/encoder.int8.onnx" to 653_312_901L,
            "parakeet-tdt-v3/decoder.int8.onnx" to 11_845_274L,
            "parakeet-tdt-v3/joiner.int8.onnx" to 6_355_277L,
            "parakeet-tdt-v3/tokens.txt" to 93_939L,
            "parakeet-ultra/encoder.int8.onnx" to 653_312_951L,
            "parakeet-ultra/decoder.int8.onnx" to 11_845_274L,
            "parakeet-ultra/joiner.int8.onnx" to 6_355_277L,
            "parakeet-ultra/tokens.txt" to 93_939L,
            "nemotron-3.5/encoder.int8.onnx" to 657_601_521L,
            "nemotron-3.5/decoder.int8.onnx" to 14_978_075L,
            "nemotron-3.5/joiner.int8.onnx" to 9_504_438L,
            "nemotron-3.5/tokens.txt" to 131_440L,
            "nemotron-en/encoder.int8.onnx" to 652_916_830L,
            "nemotron-en/decoder.int8.onnx" to 7_257_753L,
            "nemotron-en/joiner.int8.onnx" to 1_735_862L,
            "nemotron-en/tokens.txt" to 8_952L,
            "ggml-tiny.en.bin" to 77_704_715L,
            "ggml-tiny.bin" to 77_691_713L,
            "ggml-base.en.bin" to 147_964_211L,
            "ggml-base.bin" to 147_951_465L,
            "ggml-small.en-q5_1.bin" to 190_098_681L,
            "ggml-small-q5_1.bin" to 190_085_487L,
            "ggml-small.en.bin" to 487_614_201L,
            "ggml-small.bin" to 487_601_967L,
            "ggml-large-v3-turbo-q5_0.bin" to 574_041_195L,
            "english-mfa-v3.0.0.tar.bz2" to 48_529_641L
        )
        val stated = NemoModels.ALL.flatMap { m -> m.files.map { "${m.key}/${it.name}" to it.sizeMb } }.toMap() +
            WhisperModels.ALL.associate { it.fileName to it.sizeMb } +
            AlignerModels.ALL.associate { it.fileName to it.approxSizeMb }
        assertEquals("a file whose real size is not listed here", stated.keys, pinned.keys)
        for ((name, bytes) in pinned) {
            assertFalse(name, ResumeLogic.exceeds(bytes, ResumeLogic.maxBytes(stated.getValue(name))))
        }
        // What the release assets weighed when the ceilings were introduced
        // (their Content-Length, 2026-12-04).
        assertFalse(ResumeLogic.exceeds(48_529_641L, ResumeLogic.maxBytes(aligner.approxSizeMb)))
        // The speaker models as served on 2026-12-27, after their publisher
        // had replaced the three ResNets.
        val served = mapOf(
            "resnet34-en-v2" to 26_530_589L,
            "resnet34-en" to 26_530_589L,
            "resnet293-en-v2" to 114_336_566L,
            "resnet293-en" to 114_336_566L,
            "resnet152-en-v2" to 79_158_509L,
            "resnet152-en" to 79_158_509L,
            "titanet-large-en" to 101_405_493L,
            "titanet-en" to 40_257_283L,
            "campplus-zh-en-v2" to 28_281_165L,
            "campplus-zh-en" to 28_281_165L
        )
        assertEquals(DiarizationModels.ALL.map { it.key }.toSet(), served.keys)
        for ((key, bytes) in served) {
            val model = DiarizationModels.ALL.first { it.key == key }
            assertFalse(key, ResumeLogic.exceeds(bytes, ResumeLogic.maxBytes(model.approxSizeMb)))
        }
    }

    @Test
    fun redirectsResolveRelativeAndRefuseDowngrade() {
        assertEquals(
            "https://huggingface.co/api/resolve-cache/x",
            ResumeLogic.resolveRedirect(url, "/api/resolve-cache/x")
        )
        assertEquals(
            "https://cdn-lfs.hf.co/a?b=c",
            ResumeLogic.resolveRedirect(url, "https://cdn-lfs.hf.co/a?b=c")
        )
        assertNull(ResumeLogic.resolveRedirect(url, "http://cdn.example/a"))
        assertNull(ResumeLogic.resolveRedirect(url, "ftp://cdn.example/a"))
        assertNull(ResumeLogic.resolveRedirect(url, null))
    }

    @Test
    fun downloadsAreHttpsOnlyOnEveryHop() {
        // The base network security config permits cleartext for LAN AI
        // endpoints, so this rule is what keeps model files off plain http.
        assertTrue(ResumeLogic.isHttps(url))
        assertTrue(ResumeLogic.isHttps("HTTPS://huggingface.co/a"))
        assertFalse(ResumeLogic.isHttps("http://huggingface.co/a"))
        assertFalse(ResumeLogic.isHttps("ftp://huggingface.co/a"))
        assertFalse(ResumeLogic.isHttps("not a url"))
        assertFalse(ResumeLogic.isHttps(""))
        // An http page may not redirect to more http either.
        assertNull(ResumeLogic.resolveRedirect("http://cdn.example/a", "/b"))
        assertNull(ResumeLogic.resolveRedirect("http://cdn.example/a", "http://cdn.example/b"))
        assertEquals(
            "https://cdn.example/b",
            ResumeLogic.resolveRedirect("http://cdn.example/a", "https://cdn.example/b")
        )
    }

    @Test
    fun cataloguesOnlyListHttpsDownloads() {
        for (m in LocalLlmModels.ALL) assertTrue(m.key, ResumeLogic.isHttps(m.downloadUrl))
        for (m in WhisperModels.ALL) assertTrue(m.key, ResumeLogic.isHttps(m.url))
        for (m in NemoModels.ALL) {
            for (f in m.files) assertTrue(m.key, ResumeLogic.isHttps(m.urlFor(f)))
        }
        for (m in DiarizationModels.ALL) assertTrue(m.key, ResumeLogic.isHttps(m.url))
    }

    @Test
    fun metaRoundTripsAndRejectsGarbage() {
        val meta = PartMeta.of(url, "\"e\r\ntag\"", "Mon, 01 Jan 2024 00:00:00 GMT", 42)
        assertEquals("\"etag\"", meta.etag)
        assertEquals(meta, PartMeta.parse(meta.format()))
        assertEquals(PartMeta(url, null, null, -1), PartMeta.parse(PartMeta(url, null, null, -1).format()))
        assertNull(PartMeta.parse(""))
        assertNull(PartMeta.parse("url=$url\ntotal=1\n"))
        assertNull(PartMeta.parse("v=1\nurl=$url\ntotal=x\n"))
    }

    @Test
    fun sweepKeepsFreshResumablePartsOnly() {
        val now = 10L * ResumeLogic.STALE_PART_MS
        assertTrue(ResumeLogic.shouldSweep("m.bin.part-123", now, now))
        assertFalse(ResumeLogic.shouldSweep("m.bin.part", now - 1000, now))
        assertFalse(ResumeLogic.shouldSweep("m.bin.part.meta", now - 1000, now))
        assertTrue(ResumeLogic.shouldSweep("m.bin.part", now - ResumeLogic.STALE_PART_MS - 1, now))
        assertTrue(ResumeLogic.shouldSweep("m.bin.part.meta", now - ResumeLogic.STALE_PART_MS - 1, now))
        assertFalse(ResumeLogic.shouldSweep("m.bin", 0, now))
        assertFalse(ResumeLogic.shouldSweep("encoder.int8.onnx.ok", 0, now))
    }

    @Test
    fun percentReporterDedupesAndIgnoresUnknownTotals() {
        val out = mutableListOf<Int>()
        val report = ResumableDownload.percentReporter { out.add(it) }
        report(10, -1)
        report(500, 1000)
        report(501, 1000)
        report(1000, 1000)
        assertEquals(listOf(50, 100), out)
    }

    @Test
    fun revisionPinning() {
        assertEquals(url, ModelIntegrity.pinRevision(url, null))
        assertEquals(url, ModelIntegrity.pinRevision(url, " "))
        val sha = "0123456789abcdef0123456789abcdef01234567"
        assertEquals(
            "https://huggingface.co/org/repo/resolve/$sha/model.bin",
            ModelIntegrity.pinRevision(url, sha)
        )
        assertFalse(ModelIntegrity.isValidRevision("a/b"))
        assertFalse(ModelIntegrity.isValidRevision(".."))
        assertFalse(ModelIntegrity.isValidRevision(""))
        try {
            ModelIntegrity.pinRevision(url, "../x")
            fail("bad revision accepted")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun cataloguesKeepMainWhenUnpinnedAndPinWhenSet() {
        // What each entry is pinned to is ModelPinsTest's; here, what a pin does.
        for (m in LocalLlmModels.ALL) {
            assertEquals(m.url, m.copy(revision = null).downloadUrl)
            assertEquals(m.url.replace("/main/", "/abc123/"), m.copy(revision = "abc123").downloadUrl)
        }
        val whisper = WhisperModels.ALL.first()
        assertTrue(whisper.copy(revision = null).url.endsWith("/resolve/main/${whisper.fileName}"))
        assertTrue(whisper.copy(revision = "abc123").url.endsWith("/resolve/abc123/${whisper.fileName}"))
        val nemo = NemoModels.ALL.first()
        val file = nemo.files.first()
        assertTrue(nemo.copy(revision = null).urlFor(file).endsWith("/resolve/main/${file.name}"))
        assertTrue(nemo.copy(revision = "abc123").urlFor(file).endsWith("/resolve/abc123/${file.name}"))
    }

    // --- Download core against a fake server ------------------------------

    private lateinit var dir: File
    private lateinit var target: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("resume").toFile()
        target = File(dir, "model.bin")
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private val data = ByteArray(10_000) { (it * 31 + 7).toByte() }
    private val dataSha = shaOf(data)

    private fun shaOf(bytes: ByteArray) = ModelIntegrity.toHex(ModelIntegrity.newDigest().digest(bytes))

    private class Resp(
        override val status: Int,
        private val headers: Map<String, String>,
        private val bytes: ByteArray,
        private val failAfter: Int = -1
    ) : RangeResponse {
        override val contentLength: Long get() = headers["Content-Length"]?.toLong() ?: -1L
        override fun header(name: String): String? = headers[name]
        override fun body(): InputStream {
            if (failAfter < 0) return ByteArrayInputStream(bytes)
            val inner = ByteArrayInputStream(bytes)
            return object : InputStream() {
                var sent = 0
                override fun read(): Int {
                    if (sent >= failAfter) throw IOException("connection reset")
                    sent++
                    return inner.read()
                }
            }
        }
        override fun close() {}
    }

    /** Honours Range + If-Range like a CDN; [etag] and [lastModified] may change between runs. */
    private inner class FakeServer(
        var etag: String? = "\"v1\"",
        var content: ByteArray = data,
        var honourRange: Boolean = true,
        var failAfter: Int = -1,
        /** Answers a range with 206 whatever If-Range says, as a careless CDN might. */
        var ignoreIfRange: Boolean = false,
        var lastModified: String? = null
    ) : RangeTransport {
        val requests = mutableListOf<Map<String, String>>()
        private fun validators(): Map<String, String> =
            listOfNotNull(etag?.let { "ETag" to it }, lastModified?.let { "Last-Modified" to it }).toMap()

        override fun open(url: String, headers: Map<String, String>): RangeResponse {
            requests.add(headers)
            val range = headers["Range"]
            val ifRange = headers["If-Range"]
            val fail = failAfter.also { failAfter = -1 }
            val current = etag ?: lastModified
            if (range != null && honourRange && (ifRange == null || ifRange == current || ignoreIfRange)) {
                val start = range.removePrefix("bytes=").removeSuffix("-").toInt()
                if (start >= content.size) {
                    return Resp(416, mapOf("Content-Range" to "bytes */${content.size}"), ByteArray(0))
                }
                val tail = content.copyOfRange(start, content.size)
                return Resp(
                    206,
                    validators() + mapOf(
                        "Content-Length" to tail.size.toString(),
                        "Content-Range" to "bytes $start-${content.size - 1}/${content.size}"
                    ),
                    tail,
                    fail
                )
            }
            return Resp(
                200,
                validators() + mapOf("Content-Length" to content.size.toString()),
                content,
                fail
            )
        }
    }

    private fun run(
        server: FakeServer,
        sha: String = dataSha,
        progress: MutableList<Long>? = null,
        maxBytes: Long = -1L
    ) =
        ResumableDownload.download(
            url = url,
            target = target,
            label = "model.bin",
            expectedSha256 = sha,
            cancelled = { false },
            onBytes = { received, _ -> progress?.add(received) },
            transport = server,
            maxBytes = maxBytes
        )

    private fun assertNothingKept() {
        assertFalse(target.exists())
        assertFalse(ResumableDownload.partFile(target).exists())
        assertFalse(ResumableDownload.metaFile(target).exists())
    }

    private fun interruptedRun(server: FakeServer, after: Int) {
        server.failAfter = after
        try {
            run(server)
            fail("expected the fake connection to drop")
        } catch (_: IOException) {
        }
    }

    @Test
    fun interruptedDownloadResumesAndHashesTheWholeFile() {
        val server = FakeServer()
        interruptedRun(server, 4_000)
        assertFalse(target.exists())
        assertEquals(4_000L, ResumableDownload.partFile(target).length())
        assertTrue(ResumableDownload.metaFile(target).exists())

        val progress = mutableListOf<Long>()
        run(server, progress = progress)
        assertEquals("bytes=4000-", server.requests.last()["Range"])
        assertEquals("\"v1\"", server.requests.last()["If-Range"])
        assertArrayEquals(data, target.readBytes())
        assertEquals(4_000L, progress.first())
        assertEquals(10_000L, progress.last())
        assertFalse(ResumableDownload.partFile(target).exists())
        assertFalse(ResumableDownload.metaFile(target).exists())
    }

    @Test
    fun changedUpstreamFileRestartsFromZero() {
        val server = FakeServer()
        interruptedRun(server, 4_000)
        val v2 = ByteArray(8_000) { (it * 17).toByte() }
        server.etag = "\"v2\""
        server.content = v2
        run(server, sha = shaOf(v2))
        assertArrayEquals(v2, target.readBytes())
    }

    @Test
    fun serverIgnoringRangeRestarts() {
        val server = FakeServer()
        interruptedRun(server, 4_000)
        server.honourRange = false
        run(server)
        assertArrayEquals(data, target.readBytes())
    }

    @Test
    fun aServerThatIgnoresIfRangeCannotJoinTwoFiles() {
        val server = FakeServer()
        interruptedRun(server, 4_000)
        // Upstream replaced the file, and this server answers the range all
        // the same: joined, it would be refused once all of it had arrived.
        val v2 = ByteArray(8_000) { (it * 17).toByte() }
        server.etag = "\"v2\""
        server.content = v2
        server.ignoreIfRange = true
        run(server, sha = shaOf(v2))
        assertArrayEquals(v2, target.readBytes())
        // interrupted run, then the tail that was not taken, then a whole request
        assertEquals(3, server.requests.size)
        assertEquals("bytes=4000-", server.requests[1]["Range"])
        assertNull(server.requests[2]["Range"])
    }

    @Test
    fun aFileReplacedByOneOfTheSameLengthIsNotJoinedEither() {
        // Only its validators tell it from the one the part was started from.
        val friday = "Fri, 04 Dec 2026 03:47:31 GMT"
        val monday = "Mon, 07 Dec 2026 14:23:38 GMT"
        val v2 = ByteArray(data.size) { (it * 17).toByte() }
        for ((before, after) in listOf(("\"v1\"" to null) to ("\"v2\"" to null), (null to friday) to (null to monday))) {
            target.delete()
            val server = FakeServer(etag = before.first, lastModified = before.second, ignoreIfRange = true)
            interruptedRun(server, 4_000)
            server.etag = after.first
            server.lastModified = after.second
            server.content = v2
            val progress = mutableListOf<Long>()
            run(server, sha = shaOf(v2), progress = progress)
            assertArrayEquals(v2, target.readBytes())
            // interrupted run, then the tail that was not taken, then a whole request
            assertEquals(3, server.requests.size)
            assertEquals("bytes=4000-", server.requests[1]["Range"])
            assertNull(server.requests[2]["Range"])
            assertEquals(0L, progress.first())
        }
    }

    @Test
    fun aTailOfAnotherFileLeavesNothingBehindWhenTheNewStartFailsToo() {
        val server = FakeServer(ignoreIfRange = true)
        interruptedRun(server, 4_000)
        server.etag = "\"v2\""
        server.content = ByteArray(data.size) { (it * 17).toByte() }
        // The tail is refused, and then there is no connection any more.
        val gone = RangeTransport { url, headers ->
            if (headers["Range"] == null) throw IOException("no connection")
            server.open(url, headers)
        }
        try {
            ResumableDownload.download(url, target, "model.bin", dataSha, { false }, { _, _ -> }, gone)
            fail("finished without a connection")
        } catch (_: IOException) {
        }
        assertNothingKept()
        run(server, sha = shaOf(server.content))
        assertArrayEquals(server.content, target.readBytes())
    }

    @Test
    fun aResumeOfTheSameFileStillAppendsUnderACarelessServer() {
        val friday = "Fri, 04 Dec 2026 03:47:31 GMT"
        for ((etag, modified) in listOf("\"v1\"" to null, null to friday, "\"v1\"" to friday, "W/\"v1\"" to friday)) {
            target.delete()
            val server = FakeServer(etag = etag, lastModified = modified, ignoreIfRange = true)
            interruptedRun(server, 4_000)
            run(server)
            assertEquals(2, server.requests.size)
            assertArrayEquals(data, target.readBytes())
        }
    }

    @Test
    fun aTailWithoutValidatorsIsTakenByItsLength() {
        val server = FakeServer()
        interruptedRun(server, 4_000)
        val bare = RangeTransport { url, headers ->
            val answer = server.open(url, headers)
            object : RangeResponse by answer {
                override fun header(name: String): String? =
                    if (name == "ETag" || name == "Last-Modified") null else answer.header(name)
            }
        }
        ResumableDownload.download(url, target, "model.bin", dataSha, { false }, { _, _ -> }, bare)
        assertEquals(2, server.requests.size)
        assertArrayEquals(data, target.readBytes())
    }

    @Test
    fun aDownloadDeclaredPastItsCeilingIsRefused() {
        val server = FakeServer()
        try {
            run(server, maxBytes = data.size - 1L)
            fail("a file larger than its ceiling was accepted")
        } catch (_: ResumableDownload.TooLargeException) {
        }
        assertNothingKept()
        // At the ceiling, and with none, it is taken.
        run(server, maxBytes = data.size.toLong())
        assertArrayEquals(data, target.readBytes())
    }

    @Test
    fun aBodyThatGrowsPastItsCeilingIsStoppedAndDiscarded() {
        // No declared length, as a chunked response has none: only counting
        // what arrives can stop it. Sixteen times the ceiling is on offer.
        val ceiling = 1_000_000L
        var sent = 0L
        val oversized = RangeTransport { _, _ ->
            object : RangeResponse {
                override val status = 200
                override val contentLength = -1L
                override fun header(name: String): String? = if (name == "ETag") "\"v1\"" else null
                override fun body(): InputStream = object : InputStream() {
                    override fun read(): Int = if (sent >= 16 * ceiling) -1 else 0x41.also { sent++ }
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (sent >= 16 * ceiling) return -1
                        java.util.Arrays.fill(b, off, off + len, 0x41)
                        sent += len
                        return len
                    }
                }
                override fun close() {}
            }
        }
        try {
            ResumableDownload.download(
                url, target, "model.bin", dataSha, { false }, { _, _ -> }, oversized, maxBytes = ceiling
            )
            fail("a download that outgrew its ceiling was not stopped")
        } catch (_: ResumableDownload.TooLargeException) {
        }
        assertNothingKept()
        // Stopped within one read of the ceiling, and nothing past it written.
        assertTrue("took $sent bytes", sent <= ceiling + 256 * 1024)
    }

    @Test
    fun aResumedDownloadIsHeldToTheSameCeiling() {
        val server = FakeServer()
        interruptedRun(server, 4_000)
        assertEquals(4_000L, ResumableDownload.partFile(target).length())
        try {
            run(server, maxBytes = 9_000)
            fail("a resumed file larger than its ceiling was accepted")
        } catch (_: ResumableDownload.TooLargeException) {
        }
        assertNothingKept()
    }

    @Test
    fun unsatisfiableRangeDiscardsAndRetriesWhole() {
        val server = FakeServer()
        interruptedRun(server, 4_000)
        // Server now has a shorter file under the same validator: 416.
        server.content = data.copyOfRange(0, 3_000)
        run(server, sha = shaOf(server.content))
        // interrupted run, then the 416 resume attempt, then a whole request
        assertEquals(3, server.requests.size)
        assertEquals("bytes=4000-", server.requests[1]["Range"])
        assertNull(server.requests[2]["Range"])
        assertArrayEquals(data.copyOfRange(0, 3_000), target.readBytes())
    }

    @Test
    fun hashMismatchDiscardsThePart() {
        val server = FakeServer()
        try {
            run(server, sha = "0".repeat(64))
            fail("mismatch accepted")
        } catch (_: ModelIntegrity.MismatchException) {
        }
        assertNothingKept()
    }

    @Test
    fun aFileThatIsNotTheExpectedOneLeavesTheOneInPlaceAlone() {
        // A model that is on the phone already, of an earlier upload.
        val earlier = ByteArray(300) { 7 }
        target.writeBytes(earlier)
        val server = FakeServer()
        try {
            run(server, sha = "0".repeat(64))
            fail("mismatch accepted")
        } catch (_: ModelIntegrity.MismatchException) {
        }
        assertArrayEquals(earlier, target.readBytes())
        assertFalse(ResumableDownload.partFile(target).exists())
        assertFalse(ResumableDownload.metaFile(target).exists())
        // The one that matches takes its place.
        run(server)
        assertArrayEquals(data, target.readBytes())
        assertFalse(ResumableDownload.partFile(target).exists())
        assertFalse(ResumableDownload.metaFile(target).exists())
    }

    @Test
    fun anEmptyOrIncompleteDownloadIsNotTakenForAnotherFile() {
        // They keep their own exception and text: a newer Recap, which a
        // file that is not the expected one asks for, would not help.
        fun refusal(server: RangeTransport): Exception = try {
            ResumableDownload.download(url, target, "model.bin", dataSha, { false }, { _, _ -> }, server)
            throw AssertionError("accepted")
        } catch (e: ModelIntegrity.IntegrityException) {
            assertFalse(e is ModelIntegrity.MismatchException)
            assertNothingKept()
            e
        }
        assertEquals("Download of model.bin was empty", refusal(FakeServer(content = ByteArray(0))).message)
        // More than the server declared: its length is not the file's.
        val overlong = RangeTransport { _, _ -> Resp(200, mapOf("Content-Length" to "9000"), data) }
        assertEquals(
            "Download of model.bin was incomplete: got 10000 of 9000 bytes", refusal(overlong).message
        )
    }

    @Test
    fun aPartFromTheMovingAddressStartsAgainAtThePinnedOne() {
        // Left by a version that fetched /resolve/main/: what was uploaded
        // there then need not be what is pinned.
        val server = FakeServer()
        interruptedRun(server, 4_000)
        assertTrue("/resolve/main/" in ResumableDownload.metaFile(target).readText())
        val pinned = ModelIntegrity.pinRevision(url, "0123456789abcdef0123456789abcdef01234567")
        val progress = mutableListOf<Long>()
        ResumableDownload.download(
            pinned, target, "model.bin", dataSha, { false }, { received, _ -> progress.add(received) }, server
        )
        assertEquals(2, server.requests.size)
        assertNull(server.requests.last()["Range"])
        assertEquals(0L, progress.first())
        assertArrayEquals(data, target.readBytes())
    }

    @Test
    fun corruptedPrefixIsCaughtByTheWholeFileHash() {
        val server = FakeServer()
        interruptedRun(server, 4_000)
        val part = ResumableDownload.partFile(target)
        val bytes = part.readBytes()
        bytes[10] = (bytes[10] + 1).toByte()
        part.writeBytes(bytes)
        try {
            run(server)
            fail("corrupted prefix accepted")
        } catch (_: ModelIntegrity.MismatchException) {
        }
        assertFalse(part.exists())
    }

    @Test
    fun plainHttpDownloadIsRefusedBeforeAnyRequest() {
        val server = FakeServer()
        try {
            ResumableDownload.download(
                "http://huggingface.co/org/repo/resolve/main/model.bin",
                target, "model.bin", dataSha, { false }, { _, _ -> }, server
            )
            fail("plain http download accepted")
        } catch (_: IOException) {
        }
        assertTrue(server.requests.isEmpty())
        assertFalse(target.exists())
        assertFalse(ResumableDownload.partFile(target).exists())
    }

    @Test
    fun cancellationKeepsThePartForLater() {
        val server = FakeServer()
        try {
            ResumableDownload.download(
                url, target, "model.bin", dataSha, { true }, { _, _ -> }, server
            )
            fail("cancel ignored")
        } catch (_: InterruptedException) {
        }
        assertTrue(ResumableDownload.metaFile(target).exists())
        run(server)
        assertArrayEquals(data, target.readBytes())
    }

    @Test
    fun aCancelThatEndsTheBodyEarlyNeverFinishesTheFile() {
        // No Content-Length: a body the cancel cut short ends like a whole one,
        // and would be deleted as another file. Cancelled is seen only once the
        // body has ended.
        var ended = false
        val half = data.copyOf(data.size / 2)
        val cutShort = RangeTransport { _, _ ->
            object : RangeResponse {
                override val status = 200
                override val contentLength = -1L
                override fun header(name: String): String? = if (name == "ETag") "\"v1\"" else null
                override fun body(): InputStream = object : InputStream() {
                    val inner = ByteArrayInputStream(half)
                    override fun read(): Int = inner.read().also { if (it < 0) ended = true }
                    override fun read(b: ByteArray, off: Int, len: Int): Int =
                        inner.read(b, off, len).also { if (it < 0) ended = true }
                }
                override fun close() {}
            }
        }
        try {
            ResumableDownload.download(
                url, target, "model.bin", dataSha, { ended }, { _, _ -> }, cutShort
            )
            fail("a cancelled download was finished")
        } catch (_: InterruptedException) {
        }
        assertFalse(target.exists())
        assertEquals(half.size.toLong(), ResumableDownload.partFile(target).length())
    }
}
