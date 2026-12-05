package com.meetily.mobile

import com.meetily.mobile.llm.GgufSanity
import com.meetily.mobile.llm.LocalLlmModels
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Each on-device AI model in the catalogue is tied to the one architecture
 * its published file declares, and a file on the phone that declares another
 * is refused for that entry before llama.cpp is given it.
 */
class LocalLlmArchitectureTest {

    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("llm-arch").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** A GGUF file of one metadata entry, the architecture, and some weights after it. */
    private fun gguf(name: String, architecture: String): File {
        val out = ByteArrayOutputStream()
        fun u32(v: Long) = repeat(4) { out.write((v ushr (8 * it)).toInt() and 0xFF) }
        fun u64(v: Long) = repeat(8) { out.write((v ushr (8 * it)).toInt() and 0xFF) }
        fun str(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            u64(bytes.size.toLong())
            out.write(bytes)
        }
        out.write("GGUF".toByteArray(Charsets.ISO_8859_1))
        u32(3)
        u64(1)
        u64(1)
        str("general.architecture")
        u32(8)
        str(architecture)
        out.write(ByteArray(4096) { 0x11 })
        return File(dir, name).apply { writeBytes(out.toByteArray()) }
    }

    /**
     * What each published file declares, as read from the files' own
     * metadata upstream (see LocalLlmModels). Listed again here so that a
     * changed or dropped value has to be changed in two places on purpose.
     */
    private val confirmed = mapOf(
        "qwen2.5-1.5b" to "qwen2",
        "qwen2.5-0.5b" to "qwen2",
        "llama3.2-3b" to "llama",
        "gemma3-1b" to "gemma3",
        "gemma3-4b" to "gemma3",
        "gemma4-e2b" to "gemma4",
        "gemma4-e2b-qat" to "gemma4",
        "gemma4-e4b" to "gemma4",
        "gemma4-e4b-qat" to "gemma4",
        "mistral-7b" to "llama",
        "llama3.1-8b" to "llama",
        "qwen35-2b" to "qwen35",
        "qwen35-4b" to "qwen35",
        "qwen3.5-9b" to "qwen35",
        "medgemma-4b" to "gemma3"
    )

    @Test
    fun theUnsafeLoaderIsNoCatalogueEntrysArchitecture() {
        // The loader with the published heap overflow in the bundled engine
        // version, and so the one a swapped file would name.
        for (model in LocalLlmModels.ALL) {
            assertNotNull(model.key, model.architecture)
            assertNotNull(model.key, LocalLlmModels.fileProblem(gguf("${model.key}-hrm.gguf", "hrm_text"), model))
        }
    }

    @Test
    fun everyCatalogueEntryCarriesItsConfirmedArchitecture() {
        for (model in LocalLlmModels.ALL) {
            assertEquals(model.key, confirmed[model.key], model.architecture)
        }
        assertEquals(LocalLlmModels.ALL.map { it.key }.toSet(), confirmed.keys)
    }

    @Test
    fun recordedArchitecturesArePlainNames() {
        for (model in LocalLlmModels.ALL) {
            val architecture = model.architecture ?: continue
            assertEquals(model.key, architecture, GgufSanity.printable(architecture))
            assertTrue(model.key, architecture.length <= GgufSanity.MAX_ARCHITECTURE_BYTES)
            assertEquals(model.key, architecture.lowercase(), architecture)
        }
    }

    @Test
    fun aFileOfTheEntrysOwnArchitectureMayLoad() {
        for (model in LocalLlmModels.ALL) {
            val architecture = model.architecture ?: continue
            assertNull(model.key, LocalLlmModels.fileProblem(gguf("${model.key}.gguf", architecture), model))
        }
    }

    @Test
    fun aFileOfAnyOtherArchitectureIsRefusedForTheEntry() {
        val checked = LocalLlmModels.ALL.filter { it.architecture != null }
        val others = checked.map { it.architecture!! }.toSet() + setOf("hrm_text", "clip", "bert", "unknown", "")
        for (model in checked) {
            for (other in others - model.architecture!!) {
                val file = gguf("${model.key}-as-$other.gguf", other)
                assertNotNull("${model.key} loaded a file declaring \"$other\"", LocalLlmModels.fileProblem(file, model))
            }
        }
    }

    @Test
    fun aFileThatIsNotAModelIsRefused() {
        val model = LocalLlmModels.ALL.first { it.architecture != null }
        val junk = File(dir, "junk.gguf").apply { writeBytes(ByteArray(8192) { 0x47 }) }
        assertNotNull(LocalLlmModels.fileProblem(junk, model))
        val empty = File(dir, "empty.gguf").apply { writeBytes(ByteArray(0)) }
        assertNotNull(LocalLlmModels.fileProblem(empty, model))
        assertNotNull(LocalLlmModels.fileProblem(File(dir, "absent.gguf"), model))
    }

    @Test
    fun anEntryWithNoArchitectureRecordedIsNotChecked() {
        // The documented fallback for a value that could not be confirmed:
        // the file loads unchecked (LocalLlm logs a warning).
        val unconfirmed = LocalLlmModels.ALL.first().copy(architecture = null)
        assertNull(LocalLlmModels.fileProblem(gguf("any.gguf", "hrm_text"), unconfirmed))
        assertNull(LocalLlmModels.fileProblem(File(dir, "absent.gguf"), unconfirmed))
    }
}
