package com.meetily.mobile

import com.meetily.mobile.llm.GgufSanity
import com.meetily.mobile.whisper.OnnxSanity
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The check that stands between a downloaded GGUF file and llama.cpp, which
 * picks its loader from the file's own architecture entry: the header and
 * metadata table are walked with every length bounded, and only a file that
 * names the expected architecture, once and as a string, gets through.
 */
class GgufSanityTest {

    private companion object {
        const val UINT8 = 0
        const val INT8 = 1
        const val UINT16 = 2
        const val INT16 = 3
        const val UINT32 = 4
        const val INT32 = 5
        const val FLOAT32 = 6
        const val BOOL = 7
        const val STRING = 8
        const val ARRAY = 9
        const val UINT64 = 10
        const val INT64 = 11
        const val FLOAT64 = 12

        /** Bytes of one value of each fixed-size type. */
        val SCALARS = mapOf(
            UINT8 to 1, INT8 to 1, BOOL to 1, UINT16 to 2, INT16 to 2,
            UINT32 to 4, INT32 to 4, FLOAT32 to 4, UINT64 to 8, INT64 to 8, FLOAT64 to 8
        )

        const val ARCH = "general.architecture"
    }

    /** Writes GGUF pieces, little-endian, as the format lays them out. */
    private class Gguf {
        val out = ByteArrayOutputStream()

        fun u32(value: Long) = apply { for (i in 0 until 4) out.write((value ushr (8 * i)).toInt() and 0xFF) }

        fun u64(value: Long) = apply { for (i in 0 until 8) out.write((value ushr (8 * i)).toInt() and 0xFF) }

        fun raw(bytes: ByteArray) = apply { out.write(bytes) }

        fun str(bytes: ByteArray) = u64(bytes.size.toLong()).raw(bytes)

        fun str(text: String) = str(text.toByteArray(Charsets.UTF_8))

        fun header(entries: Long, version: Long = 3, tensors: Long = 2, magic: String = "GGUF") =
            raw(magic.toByteArray(Charsets.ISO_8859_1)).u32(version).u64(tensors).u64(entries)

        fun string(key: String, value: String) = str(key).u32(STRING.toLong()).str(value)

        fun scalar(key: String, type: Int) = str(key).u32(type.toLong()).raw(ByteArray(SCALARS.getValue(type)) { 0x5A })

        fun scalars(key: String, type: Int, count: Int) =
            str(key).u32(ARRAY.toLong()).u32(type.toLong()).u64(count.toLong())
                .raw(ByteArray(SCALARS.getValue(type) * count) { 0x5A })

        fun strings(key: String, values: List<String>) = apply {
            str(key).u32(ARRAY.toLong()).u32(STRING.toLong()).u64(values.size.toLong())
            values.forEach { str(it) }
        }

        fun bytes(): ByteArray = out.toByteArray()
    }

    private fun inspect(bytes: ByteArray): GgufSanity.Report = GgufSanity.inspect(OnnxSanity.ArraySource(bytes))

    private fun inspect(file: Gguf): GgufSanity.Report = inspect(file.bytes())

    private fun refused(bytes: ByteArray): String {
        val report = inspect(bytes)
        assertNotNull("accepted a file that must be refused", report.problem)
        assertNotNull(GgufSanity.refusal(report, report.architecture ?: "llama"))
        return report.problem!!
    }

    private fun refused(file: Gguf): String = refused(file.bytes())

    /** A small file laid out as the converters write them: architecture first. */
    private fun plain(architecture: String = "qwen2"): Gguf = Gguf()
        .header(entries = 5)
        .string(ARCH, architecture)
        .string("general.name", "A model")
        .scalar("qwen2.context_length", UINT32)
        .strings("tokenizer.ggml.tokens", listOf("<s>", "a", "", "bc"))
        .string("tokenizer.chat_template", "{{ messages }}")

    // --- Sound files -------------------------------------------------------

    @Test
    fun aSoundFileGivesItsArchitecture() {
        val bytes = plain().bytes()
        val report = inspect(bytes)
        assertNull(report.problem)
        assertEquals("qwen2", report.architecture)
        assertEquals(3, report.version)
        assertEquals(5, report.entries)
        assertEquals(bytes.size.toLong(), report.metadataBytes)
        assertNull(GgufSanity.refusal(report, "qwen2"))
    }

    @Test
    fun anotherArchitectureThanTheExpectedOneIsRefused() {
        val report = inspect(plain("hrm_text"))
        assertNull(report.problem)
        val why = GgufSanity.refusal(report, "qwen2")!!
        assertTrue(why, why.contains("hrm_text") && why.contains("qwen2"))
        // Exact, case and all: llama.cpp compares the name exactly too.
        assertNotNull(GgufSanity.refusal(inspect(plain("Qwen2")), "qwen2"))
        assertNotNull(GgufSanity.refusal(inspect(plain("qwen2 ")), "qwen2"))
        assertNotNull(GgufSanity.refusal(inspect(plain("")), "qwen2"))
        assertNull(GgufSanity.refusal(inspect(plain("gemma3")), "gemma3"))
    }

    @Test
    fun versionTwoReadsLikeVersionThree() {
        val report = inspect(Gguf().header(entries = 1, version = 2).string(ARCH, "llama"))
        assertNull(report.problem)
        assertEquals(2, report.version)
        assertEquals("llama", report.architecture)
    }

    @Test
    fun theArchitectureIsFoundAfterALargeArray() {
        // A vocabulary of the size real files carry, then its scores and
        // types, ahead of the architecture entry.
        val tokens = List(200_000) { "tok$it" }
        val file = Gguf()
            .header(entries = 5)
            .string("general.name", "A model")
            .strings("tokenizer.ggml.tokens", tokens)
            .scalars("tokenizer.ggml.scores", FLOAT32, tokens.size)
            .scalars("tokenizer.ggml.token_type", INT32, tokens.size)
            .string(ARCH, "gemma3")
        val bytes = file.bytes()
        assertTrue(bytes.size > 4 * 1024 * 1024)
        val report = inspect(bytes)
        assertNull(report.problem)
        assertEquals("gemma3", report.architecture)
        assertEquals(bytes.size.toLong(), report.metadataBytes)
    }

    @Test
    fun everyValueTypeIsSteppedOverAtItsOwnSize() {
        // One wrong size and the walk would lose its place: the entry count,
        // the end position and the architecture after them would not match.
        val file = Gguf().header(entries = (2 * SCALARS.size + 3).toLong())
        for ((type, _) in SCALARS) file.scalar("scalar.$type", type)
        for ((type, _) in SCALARS) file.scalars("array.$type", type, 3)
        file.scalars("array.empty", UINT64, 0)
        file.strings("array.strings", listOf("one", "", "three"))
        file.string(ARCH, "llama")
        val bytes = file.bytes()
        val report = inspect(bytes)
        assertNull(report.problem)
        assertEquals("llama", report.architecture)
        assertEquals(2 * SCALARS.size + 3, report.entries)
        assertEquals(bytes.size.toLong(), report.metadataBytes)
    }

    @Test
    fun whatFollowsTheMetadataIsNotWalked() {
        // The tensor table and the weights: bytes that would be refused as
        // metadata, and far more of them than the walk may cover.
        val head = plain().bytes()
        val length = 3L * 1024 * 1024 * 1024
        var bytesRead = 0L
        var furthest = 0L
        val source = object : OnnxSanity.Source {
            override val length: Long = length

            override fun read(pos: Long, buf: ByteArray, len: Int): Int {
                if (pos >= length) return -1
                val n = minOf(len.toLong(), length - pos).toInt()
                for (i in 0 until n) {
                    val at = pos + i
                    buf[i] = if (at < head.size) head[at.toInt()] else 0xFF.toByte()
                }
                bytesRead += n
                furthest = maxOf(furthest, pos + n)
                return n
            }
        }
        val report = GgufSanity.inspect(source)
        assertNull(report.problem)
        assertEquals("qwen2", report.architecture)
        assertEquals(head.size.toLong(), report.metadataBytes)
        // One window, not the file.
        assertTrue("read $bytesRead bytes", bytesRead <= 256 * 1024)
        assertTrue("read up to $furthest", furthest <= 256 * 1024)
    }

    // --- Files that are not GGUF, or not whole ------------------------------

    @Test
    fun aFileCutShortAnywhereIsRefused() {
        val bytes = plain().bytes()
        for (cut in 0 until bytes.size) {
            val report = inspect(bytes.copyOf(cut))
            assertNotNull("accepted when cut to $cut of ${bytes.size} bytes", report.problem)
            assertNotNull(GgufSanity.refusal(report, "qwen2"))
        }
        assertNull(inspect(bytes).problem)
    }

    @Test
    fun aWrongMagicIsRefused() {
        for (magic in listOf("GGML", "ggml", "gguf", "FUGG", "\u0000\u0000\u0000\u0000", "GGUf")) {
            refused(Gguf().header(entries = 1, magic = magic).string(ARCH, "qwen2"))
        }
        // An ONNX or a zip file of plausible size.
        refused(ByteArray(4096) { 0x08 })
        refused("PK\u0003\u0004".toByteArray() + ByteArray(4096))
        refused(ByteArray(0))
    }

    @Test
    fun onlyVersionsTwoAndThreeAreRead() {
        // 0x03000000 is version 3 written big-endian.
        for (version in listOf(0L, 1L, 4L, 0x03000000L, 0xFFFFFFFFL, 0x00010003L)) {
            refused(Gguf().header(entries = 1, version = version).string(ARCH, "qwen2"))
        }
    }

    // --- Lengths that lie ---------------------------------------------------

    @Test
    fun hugeCountsInTheHeaderAreRefused() {
        for (entries in listOf(-1L, Long.MAX_VALUE, Long.MIN_VALUE, GgufSanity.MAX_ENTRIES + 1L, 1L shl 32)) {
            refused(Gguf().header(entries = entries).string(ARCH, "qwen2"))
        }
        // More entries stated than the file holds.
        refused(Gguf().header(entries = 2).string(ARCH, "qwen2"))
        refused(Gguf().header(entries = 1, tensors = -1).string(ARCH, "qwen2"))
        assertNull(inspect(Gguf().header(entries = 1, tensors = Long.MAX_VALUE).string(ARCH, "qwen2")).problem)
    }

    @Test
    fun hugeKeyLengthsAreRefused() {
        for (size in listOf(0L, -1L, Long.MAX_VALUE, Long.MIN_VALUE, GgufSanity.MAX_KEY_BYTES + 1L, 1L shl 40)) {
            refused(
                Gguf().header(entries = 2).string(ARCH, "qwen2")
                    .u64(size).raw(ByteArray(64) { 'k'.code.toByte() }).u32(UINT8.toLong()).raw(ByteArray(1))
            )
        }
        // The longest key the format allows is read.
        val longest = "k".repeat(GgufSanity.MAX_KEY_BYTES)
        assertNull(inspect(Gguf().header(entries = 2).scalar(longest, UINT8).string(ARCH, "qwen2")).problem)
    }

    @Test
    fun hugeStringLengthsAreRefused() {
        for (size in listOf(-1L, Long.MAX_VALUE, Long.MIN_VALUE, 1L shl 40, GgufSanity.MAX_STRING_BYTES + 1, 1_000L)) {
            // As another entry's value, as the architecture's, and inside an array.
            refused(
                Gguf().header(entries = 2).string(ARCH, "qwen2")
                    .str("general.name").u32(STRING.toLong()).u64(size).raw(ByteArray(16))
            )
            refused(Gguf().header(entries = 1).str(ARCH).u32(STRING.toLong()).u64(size).raw(ByteArray(16)))
            refused(
                Gguf().header(entries = 2).string(ARCH, "qwen2")
                    .str("tokens").u32(ARRAY.toLong()).u32(STRING.toLong()).u64(2).str("a").u64(size).raw(ByteArray(16))
            )
        }
    }

    @Test
    fun hugeArrayCountsAreRefused() {
        for (count in listOf(-1L, Long.MAX_VALUE, Long.MIN_VALUE, 1L shl 61, GgufSanity.MAX_ARRAY_ELEMENTS + 1, 1_000L)) {
            for (type in listOf(UINT8, FLOAT32, UINT64, STRING)) {
                refused(
                    Gguf().header(entries = 2).string(ARCH, "qwen2")
                        .str("array").u32(ARRAY.toLong()).u32(type.toLong()).u64(count).raw(ByteArray(64))
                )
            }
        }
    }

    @Test
    fun metadataBeyondTheWalkLimitIsRefused() {
        // Two strings of 40 MB in a file of 3 GB: each is within every other
        // bound, and together they pass the limit on the walk as a whole.
        val size = 40L * 1024 * 1024
        val first = Gguf().header(entries = 3).string(ARCH, "qwen2").str("a").u32(STRING.toLong()).u64(size).bytes()
        val second = Gguf().str("b").u32(STRING.toLong()).u64(size).bytes()
        val secondAt = first.size + size
        val length = 3L * 1024 * 1024 * 1024
        var bytesRead = 0L
        val source = object : OnnxSanity.Source {
            override val length: Long = length

            override fun read(pos: Long, buf: ByteArray, len: Int): Int {
                if (pos >= length) return -1
                val n = minOf(len.toLong(), length - pos).toInt()
                for (i in 0 until n) {
                    val at = pos + i
                    buf[i] = when {
                        at < first.size -> first[at.toInt()]
                        at >= secondAt && at < secondAt + second.size -> second[(at - secondAt).toInt()]
                        else -> 0
                    }
                }
                bytesRead += n
                return n
            }
        }
        val report = GgufSanity.inspect(source)
        assertNotNull(report.problem)
        assertTrue(report.metadataBytes <= GgufSanity.MAX_METADATA_BYTES)
        assertNotNull(GgufSanity.refusal(report, "qwen2"))
        // The strings were stepped over, not read.
        assertTrue("read $bytesRead bytes", bytesRead <= 1024 * 1024)
    }

    @Test
    fun anArrayOfEmptyStringsIsWalkedOnlyAsFarAsTheLimit() {
        // The cheapest way to make a walk long: elements of eight zero bytes.
        // The count is refused above the array bound, and the bound's worth
        // of them ends at the walk limit however large the file is.
        val head = Gguf().header(entries = 2).string(ARCH, "qwen2")
            .str("tokens").u32(ARRAY.toLong()).u32(STRING.toLong()).u64(GgufSanity.MAX_ARRAY_ELEMENTS).bytes()
        val length = 3L * 1024 * 1024 * 1024
        var bytesRead = 0L
        val source = object : OnnxSanity.Source {
            override val length: Long = length

            override fun read(pos: Long, buf: ByteArray, len: Int): Int {
                if (pos >= length) return -1
                val n = minOf(len.toLong(), length - pos).toInt()
                java.util.Arrays.fill(buf, 0, n, 0)
                if (pos < head.size) {
                    System.arraycopy(head, pos.toInt(), buf, 0, minOf(n.toLong(), head.size - pos).toInt())
                }
                bytesRead += n
                return n
            }
        }
        val report = GgufSanity.inspect(source)
        assertNotNull(report.problem)
        assertTrue(report.metadataBytes <= GgufSanity.MAX_METADATA_BYTES)
        assertTrue("read $bytesRead bytes", bytesRead <= GgufSanity.MAX_METADATA_BYTES + 1024 * 1024)
    }

    // --- Entries llama.cpp would read differently ---------------------------

    @Test
    fun aKeyThatEndsEarlyAsACStringIsRefused() {
        // llama.cpp looks keys up as C strings: this first key IS its
        // architecture entry, while a plain comparison sees only the second.
        val shadow = "$ARCH\u0000x"
        refused(Gguf().header(entries = 2).string(shadow, "hrm_text").string(ARCH, "qwen2"))
        refused(Gguf().header(entries = 2).string(ARCH, "qwen2").string(shadow, "hrm_text"))
        refused(Gguf().header(entries = 2).string(ARCH, "qwen2").scalar("a\u0000b", UINT8))
        refused(Gguf().header(entries = 2).string(ARCH, "qwen2").scalar("\u0000", UINT8))
    }

    @Test
    fun twoArchitectureEntriesAreRefused() {
        refused(Gguf().header(entries = 2).string(ARCH, "qwen2").string(ARCH, "hrm_text"))
        refused(Gguf().header(entries = 2).string(ARCH, "qwen2").string(ARCH, "qwen2"))
        refused(Gguf().header(entries = 3).string(ARCH, "qwen2").scalar("x", UINT8).scalar(ARCH, UINT32))
    }

    @Test
    fun anArchitectureThatIsNotOneStringIsRefused() {
        for ((type, _) in SCALARS) refused(Gguf().header(entries = 1).scalar(ARCH, type))
        refused(Gguf().header(entries = 1).strings(ARCH, listOf("qwen2")))
        refused(Gguf().header(entries = 1).scalars(ARCH, UINT8, 5))
        // No entry at all, or only keys that are nearly it.
        refused(Gguf().header(entries = 0))
        refused(Gguf().header(entries = 1).string("general.name", "qwen2"))
        refused(Gguf().header(entries = 2).string("general.architectur", "qwen2").string("$ARCH.", "qwen2"))
        refused(Gguf().header(entries = 1).string("General.Architecture", "qwen2"))
        refused(Gguf().header(entries = 1).string(ARCH, "a".repeat(GgufSanity.MAX_ARCHITECTURE_BYTES + 1)))
    }

    @Test
    fun anArchitectureWithBytesAfterItsNameIsNotTheName() {
        // llama.cpp would read "qwen2" here; this reads the whole value and
        // refuses, which is the safe way to differ.
        val report = inspect(Gguf().header(entries = 1).string(ARCH, "qwen2\u0000hrm_text"))
        assertNull(report.problem)
        val why = GgufSanity.refusal(report, "qwen2")!!
        // What the file said is not repeated into the log unless it is a plain name.
        assertFalse(why, why.contains("hrm_text"))
        assertFalse(why, why.contains('\u0000'))
        assertEquals("(not a plain name)", GgufSanity.printable("a\nb"))
        assertEquals("(not a plain name)", GgufSanity.printable(""))
        assertEquals("gemma-3_x.1", GgufSanity.printable("gemma-3_x.1"))
    }

    @Test
    fun unknownAndNestedTypesAreRefused() {
        for (type in listOf(13L, 14L, 255L, 0xFFFFFFFFL, 0x100000000L - 8)) {
            refused(
                Gguf().header(entries = 2).string(ARCH, "qwen2").str("x").u32(type).raw(ByteArray(16))
            )
            refused(
                Gguf().header(entries = 2).string(ARCH, "qwen2")
                    .str("x").u32(ARRAY.toLong()).u32(type).u64(1).raw(ByteArray(16))
            )
        }
        // An array of arrays, which llama.cpp's reader refuses as well.
        refused(
            Gguf().header(entries = 2).string(ARCH, "qwen2")
                .str("x").u32(ARRAY.toLong()).u32(ARRAY.toLong()).u64(1).u32(UINT8.toLong()).u64(1).raw(ByteArray(1))
        )
    }

    // --- Files on disk ------------------------------------------------------

    @Test
    fun aFileOnDiskIsCheckedTheSameWay() {
        val dir = Files.createTempDirectory("gguf-sanity").toFile()
        try {
            val good = File(dir, "good.gguf").apply { writeBytes(plain().bytes() + ByteArray(300_000) { 0x7F }) }
            assertNull(GgufSanity.refusal(good, "qwen2"))
            assertNotNull(GgufSanity.refusal(good, "llama"))

            val swapped = File(dir, "swapped.gguf").apply { writeBytes(plain("hrm_text").bytes()) }
            assertNotNull(GgufSanity.refusal(swapped, "qwen2"))

            val cut = File(dir, "cut.gguf").apply { writeBytes(plain().bytes().copyOf(40)) }
            assertNotNull(GgufSanity.refusal(cut, "qwen2"))

            val empty = File(dir, "empty.gguf").apply { writeBytes(ByteArray(0)) }
            assertNotNull(GgufSanity.refusal(empty, "qwen2"))

            assertEquals("missing", GgufSanity.refusal(File(dir, "absent.gguf"), "qwen2"))
            assertEquals("missing", GgufSanity.refusal(dir, "qwen2"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
