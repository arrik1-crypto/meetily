package com.meetily.mobile.llm

import com.meetily.mobile.whisper.OnnxSanity
import java.io.File
import java.io.RandomAccessFile

/**
 * Reads which architecture a GGUF model file declares, before llama.cpp
 * sees the file.
 *
 * llama.cpp chooses the loader for a model from the file's own
 * "general.architecture" entry, and the engine carries loaders for dozens
 * of architectures the catalogue never downloads. A download has to match
 * its pinned SHA-256 (ModelIntegrity), but a file an earlier version fetched
 * was never compared with one: if it is not the one its catalogue entry
 * names, it would otherwise pick which of those loaders parses it, in the
 * process that holds every meeting. So that entry is read here first, and
 * a file is refused unless it names the architecture recorded for its
 * catalogue entry (LocalLlmModel.architecture).
 *
 * Only the architecture is checked. llama.cpp picks the tokeniser from
 * another entry, "tokenizer.ggml.model", so a file that names the right
 * architecture can still choose any tokeniser loader the engine carries.
 *
 * Only the fixed header and the metadata key/value table are walked. Every
 * length in them is bounded before it is used: the number of entries, a
 * key's length, a string's, an array's element count, and the bytes walked
 * in all. Nothing is allocated from a length the file states (one small
 * window is reused; values other than the architecture are stepped over),
 * and the walk ends with the metadata: the tensor table and the weights
 * after it are not part of it.
 *
 * It is no more lenient than the reader llama.cpp itself uses (ggml's
 * gguf.cpp at v1.1.1), so the two cannot disagree about a file this
 * accepts. That reader keeps keys at their full length and refuses a
 * repeated one, but looks a key up as a C string, which ends at the first
 * NUL byte: a key with "general.architecture", a NUL and anything after it
 * would be the entry llama.cpp reads, and a different key to a plain
 * comparison (since v1.1.1 that reader refuses such a key itself; v1.0.0's
 * did not). So a key with a NUL byte refuses the file, as does a second
 * architecture entry, one that is not a string, an array of arrays, an
 * unknown value type and a version other than 2 or 3.
 *
 * Pure JVM; the byte source is abstract so tests can use arrays.
 */
object GgufSanity {

    /**
     * What [inspect] found. [problem] is null when the metadata is sound and
     * holds exactly one architecture entry, which is then [architecture].
     * With a problem, [architecture] is what had been read before it (for
     * the log) and says nothing about the file.
     */
    data class Report(
        val problem: String?,
        val architecture: String? = null,
        val version: Int = 0,
        val entries: Int = 0,
        val metadataBytes: Long = 0
    )

    /** "GGUF", read as a little-endian 32-bit number. */
    private const val MAGIC = 0x46554747L

    /** Magic, version, tensor count and entry count. */
    private const val HEADER_BYTES = 24

    private const val ARCHITECTURE_KEY = "general.architecture"

    /** Value types (ggml's gguf_type). The rest are fixed-size numbers: [scalarBytes]. */
    private const val TYPE_STRING = 8L
    private const val TYPE_ARRAY = 9L

    /** No catalogue file has more than a few dozen entries. */
    const val MAX_ENTRIES = 4096

    /** The format's own limit for a key; real ones are short dotted names. */
    const val MAX_KEY_BYTES = 65_535

    /** The one value that is held. Architecture names are a word. */
    const val MAX_ARCHITECTURE_BYTES = 64

    /**
     * The most elements an array may state. The largest real ones are a
     * vocabulary and its merges, a few hundred thousand strings each.
     */
    const val MAX_ARRAY_ELEMENTS = 8L * 1024 * 1024

    /**
     * How far into the file the metadata may reach, and so the most this
     * ever walks. The largest among the catalogue's kinds is about 16 MB (a
     * 262,144-token vocabulary with its scores and types); a file whose
     * metadata is not over by four times that is not one of them.
     */
    const val MAX_METADATA_BYTES = 64L * 1024 * 1024

    /**
     * A string other than the architecture is stepped over, never held, so
     * it may be as long as the walk itself is allowed to go.
     */
    const val MAX_STRING_BYTES = MAX_METADATA_BYTES

    /** At least [MAX_KEY_BYTES], so a whole key is in view at once. */
    private const val WINDOW_BYTES = 128 * 1024

    /**
     * Why [file] must not be given to llama.cpp as a model of architecture
     * [expected], or null when it may be: its metadata is sound and names
     * exactly that architecture. A file that cannot be read is refused.
     */
    fun refusal(file: File, expected: String): String? {
        if (!file.isFile) return "missing"
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val source = object : OnnxSanity.Source {
                    override val length: Long = raf.length()

                    override fun read(pos: Long, buf: ByteArray, len: Int): Int {
                        raf.seek(pos)
                        // As much of [len] as the file has: a read may stop short.
                        var done = 0
                        while (done < len) {
                            val n = raf.read(buf, done, len - done)
                            if (n <= 0) break
                            done += n
                        }
                        return if (done > 0) done else -1
                    }
                }
                refusal(inspect(source), expected)
            }
        } catch (e: Exception) {
            // IO or a permission refusal: either way the file is not loadable.
            // The message names the file by its path, which is not logged.
            "unreadable: ${e.message?.replace(file.path, file.name)}"
        }
    }

    /** [refusal] for what [inspect] reported. */
    fun refusal(report: Report, expected: String): String? {
        report.problem?.let { return it }
        val found = report.architecture ?: return "no architecture entry"
        if (found == expected) return null
        return "declares architecture \"${printable(found)}\", expected \"$expected\""
    }

    /** [text] if it is a plain name, else a placeholder: it comes from the file and goes to the log. */
    internal fun printable(text: String): String =
        if (text.isNotEmpty() && text.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._-" }) {
            text
        } else {
            "(not a plain name)"
        }

    fun inspect(source: OnnxSanity.Source): Report {
        val length = source.length
        if (length < HEADER_BYTES) return Report("too short to be a GGUF file")
        val cursor = Cursor(source, length)
        var architecture: String? = null
        var version = 0
        var entries = 0
        try {
            if (cursor.u32() != MAGIC) throw Refused("not a GGUF file")
            val statedVersion = cursor.u32()
            if (statedVersion != 2L && statedVersion != 3L) throw Refused("unsupported GGUF version")
            version = statedVersion.toInt()
            if (cursor.u64() < 0L) throw Refused("bad tensor count")
            val count = cursor.u64()
            if (count < 0L || count > MAX_ENTRIES) throw Refused("too many metadata entries")
            while (entries < count) {
                val isArchitecture = cursor.key()
                val type = cursor.u32()
                when {
                    type == TYPE_STRING -> {
                        val size = cursor.size(MAX_STRING_BYTES, "string")
                        if (isArchitecture) {
                            if (architecture != null) throw Refused("two architecture entries")
                            if (size > MAX_ARCHITECTURE_BYTES) throw Refused("architecture name too long")
                            architecture = cursor.text(size.toInt())
                        } else {
                            cursor.skip(size)
                        }
                    }
                    isArchitecture -> throw Refused("architecture entry is not a string")
                    type == TYPE_ARRAY -> {
                        val elementType = cursor.u32()
                        val elements = cursor.size(MAX_ARRAY_ELEMENTS, "array")
                        val fixed = scalarBytes(elementType)
                        when {
                            elementType == TYPE_STRING -> {
                                var i = 0L
                                while (i < elements) {
                                    cursor.skip(cursor.size(MAX_STRING_BYTES, "string"))
                                    i++
                                }
                            }
                            // At most 8 M elements of 8 bytes: no overflow.
                            fixed > 0 -> cursor.skip(elements * fixed)
                            else -> throw Refused("unsupported array element type")
                        }
                    }
                    scalarBytes(type) > 0 -> cursor.skip(scalarBytes(type).toLong())
                    else -> throw Refused("unknown value type")
                }
                entries++
            }
            if (architecture == null) throw Refused("no architecture entry")
        } catch (e: Refused) {
            return Report(e.why, architecture, version, entries, cursor.pos)
        }
        return Report(null, architecture, version, entries, cursor.pos)
    }

    /** Bytes of a fixed-size value of [type], or 0 when it is not one. */
    private fun scalarBytes(type: Long): Int = when (type) {
        0L, 1L, 7L -> 1 // uint8, int8, bool
        2L, 3L -> 2 // uint16, int16
        4L, 5L, 6L -> 4 // uint32, int32, float32
        10L, 11L, 12L -> 8 // uint64, int64, float64
        else -> 0
    }

    /** Ends the walk; [why] becomes the report's problem. */
    private class Refused(val why: String) : Exception(why)

    /**
     * Little-endian reads through one reused window. [pos] never passes the
     * end of the file or [MAX_METADATA_BYTES], whichever is nearer: a read
     * or a step that would is a [Refused].
     */
    private class Cursor(private val source: OnnxSanity.Source, private val length: Long) {
        var pos = 0L
            private set
        private val limit = minOf(length, MAX_METADATA_BYTES)
        private val window = ByteArray(WINDOW_BYTES)
        private var windowStart = 0L
        private var windowSize = 0

        /** Index in [window] of the [count] bytes at [pos], which it then holds. */
        private fun view(count: Int): Int {
            if (count > limit - pos) throw Refused(pastTheLimit())
            val at = pos - windowStart
            if (at >= 0 && at + count <= windowSize) return at.toInt()
            val want = minOf(window.size.toLong(), limit - pos).toInt()
            windowStart = pos
            windowSize = maxOf(0, source.read(pos, window, want))
            if (windowSize < count) throw Refused("cut short")
            return 0
        }

        private fun pastTheLimit(): String =
            if (limit < length) "metadata larger than expected" else "cut short"

        fun u32(): Long {
            val i = view(4)
            pos += 4
            return (window[i].toLong() and 0xFF) or
                ((window[i + 1].toLong() and 0xFF) shl 8) or
                ((window[i + 2].toLong() and 0xFF) shl 16) or
                ((window[i + 3].toLong() and 0xFF) shl 24)
        }

        /** As a signed number: negative for 2^63 and above. */
        fun u64(): Long {
            val i = view(8)
            pos += 8
            var value = 0L
            for (b in 7 downTo 0) value = (value shl 8) or (window[i + b].toLong() and 0xFF)
            return value
        }

        /** A 64-bit length or count, refused above [max]. */
        fun size(max: Long, what: String): Long {
            val value = u64()
            if (value < 0L || value > max) throw Refused("$what larger than expected")
            return value
        }

        /** Steps over [count] bytes without reading them. */
        fun skip(count: Long) {
            if (count > limit - pos) throw Refused(pastTheLimit())
            pos += count
        }

        /** Reads a key; true when it is the architecture key. */
        fun key(): Boolean {
            val size = u64()
            if (size <= 0L || size > MAX_KEY_BYTES) throw Refused("bad metadata key")
            val i = view(size.toInt())
            pos += size
            var same = size.toInt() == ARCHITECTURE_KEY.length
            for (k in 0 until size.toInt()) {
                val b = window[i + k]
                // llama.cpp looks keys up as C strings, which end here.
                if (b == 0.toByte()) throw Refused("metadata key with a NUL byte")
                if (same && b != ARCHITECTURE_KEY[k].code.toByte()) same = false
            }
            return same
        }

        /** [count] bytes as text, one character per byte, so equal text means equal bytes. */
        fun text(count: Int): String {
            val i = view(count)
            pos += count
            return String(window, i, count, Charsets.ISO_8859_1)
        }
    }
}
