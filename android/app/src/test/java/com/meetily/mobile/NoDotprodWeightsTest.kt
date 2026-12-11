package com.meetily.mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pins llama_jni.c's keep_weights_mapped and its use in initModel.
 *
 * Since llama.cpp v1.1.0, ggml's CPU_REPACK copies Q4_0 and Q8_0 matmul
 * weights out of the model file's mapping into anonymous memory on a CPU
 * without dotprod running the baseline library, where 3.23.0-beta1 left
 * them mapped. initModel turns ggml's extra buffer types off for the model
 * in exactly that case. The native code is built only by CI and runs only
 * on a phone, so these tests read the source: the condition, and that the
 * setting reaches the model load.
 */
class NoDotprodWeightsTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun jni(): String {
        val candidates = listOf(
            "src/main/cpp/llama_jni.c",
            "app/src/main/cpp/llama_jni.c",
            "android/app/src/main/cpp/llama_jni.c"
        )
        return candidates.map(::File).firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("llama_jni.c not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    /** A C function's text, from [name] to the closing brace at the start of a line. */
    private fun cFunction(text: String, name: String): String {
        val start = text.indexOf(name)
        assertTrue("llama_jni.c defines $name", start >= 0)
        val end = text.indexOf("\n}\n", start)
        assertTrue("$name has a closing brace", end > start)
        return text.substring(start, end + 2)
    }

    @Test
    fun onlyTheBaselineLibraryOnACpuWithoutDotprodKeepsTheWeightsMapped() {
        val function = cFunction(jni(), "static bool keep_weights_mapped(void)")
        val arm64 = function.substringAfter("#if defined(__aarch64__)", "")
            .substringBefore("#else", "")
        val other = function.substringAfter("#else", "").substringBefore("#endif", "")
        assertEquals(
            "arm64: the baseline library (ggml compiled without dotprod) on a CPU without it",
            "return !ggml_cpu_has_dotprod() && (getauxval(AT_HWCAP) & HWCAP_ASIMDDP) == 0;",
            arm64.trim()
        )
        assertEquals("every other ABI keeps ggml's default", "return false;", other.trim())
    }

    @Test
    fun theModelLoadsWithoutExtraBufferTypesWhenItApplies() {
        val text = jni()
        val init = cFunction(text, "Java_com_meetily_mobile_llm_LlamaBridge_initModel(")
        val defaults = init.indexOf("struct llama_model_params mparams = llama_model_default_params();")
        val guard = init.indexOf("if (keep_weights_mapped()) {")
        val load = init.indexOf("llama_model_load_from_file(path, mparams)")
        assertTrue("initModel starts from the default model parameters", defaults >= 0)
        assertTrue("then asks keep_weights_mapped", guard > defaults)
        assertTrue("before it loads the model with them", load > guard)
        val block = init.substring(guard, init.indexOf("}", guard))
        assertTrue(
            "the guarded block turns the extra buffer types off",
            block.contains("mparams.use_extra_bufts = false;")
        )
        assertTrue("and says so in the log", block.contains("LOGI(\"no dotprod: "))
        assertEquals(
            "nothing else sets use_extra_bufts",
            1,
            Regex("""\.use_extra_bufts\s*=""").findAll(text).count()
        )
    }

    @Test
    fun theAuxiliaryVectorHeadersAreIncludedOnArm64Only() {
        val text = jni()
        for (header in listOf("#include <sys/auxv.h>", "#include <asm/hwcap.h>")) {
            val at = text.indexOf(header)
            assertTrue("llama_jni.c has $header", at >= 0)
            val opened = text.lastIndexOf("#if defined(__aarch64__)", at)
            val closed = text.lastIndexOf("#endif", at)
            assertTrue("$header is inside #if defined(__aarch64__)", opened >= 0 && opened > closed)
        }
    }
}
