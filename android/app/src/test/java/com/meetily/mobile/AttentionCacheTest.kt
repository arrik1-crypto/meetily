package com.meetily.mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pins how llama_jni.c's initModel chooses the attention (KV) cache, and
 * what generateBytes remembers of what it holds.
 *
 * Kotlin asks for the uncompressed cache for a small model with room
 * (DeviceFit.LlmPlan.f16Cache, tested in DeviceFitTest); native code adds
 * that the model has no sliding window, and steps down when the engine
 * rejects a configuration. The native code is built only by CI and runs only
 * on a phone, so these tests read the source, as NoDotprodWeightsTest does.
 */
class AttentionCacheTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun source(path: String): String {
        val candidates = listOf("src/main/$path", "app/src/main/$path", "android/app/src/main/$path")
        return candidates.map(::File).firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    /** The native half of [name], from its name to the closing brace at the start of a line. */
    private fun native(name: String): String {
        val text = source("cpp/llama_jni.c")
        val start = text.indexOf("Java_com_meetily_mobile_llm_LlamaBridge_$name(")
        assertTrue("llama_jni.c defines $name", start >= 0)
        return text.substring(start, text.indexOf("\n}\n", start) + 2)
    }

    private fun initModel(): String = native("initModel")

    private fun sets(block: String, field: String): List<String> =
        Regex("""cparams\.$field\s*=\s*([^;]+);""").findAll(block).map { it.groupValues[1] }.toList()

    @Test
    fun theArgumentsAreInTheSameOrderOnBothSides() {
        // The VM matches a native by name only: arguments out of step
        // between the two sides are read as each other, silently.
        val native = Regex("""\(([^)]*)\)""").find(initModel())!!.groupValues[1]
            .split(',').map { it.trim().substringAfterLast(' ') }.drop(2)
        val kotlin = Regex("""external fun initModel\(([^)]*)\)""")
            .find(source("java/com/meetily/mobile/llm/LlamaBridge.kt"))!!.groupValues[1]
            .split(',').map { it.trim().substringBefore(':') }
        assertEquals(listOf("model_path", "n_ctx", "n_threads", "full_swa_cache", "f16_cache"), native)
        assertEquals(listOf("modelPath", "nCtx", "nThreads", "fullSwaCache", "f16Cache"), kotlin)
        val call = source("java/com/meetily/mobile/llm/LocalLlm.kt")
            .substringAfter("LlamaBridge.initModel(").substringBefore("\n            )")
            .split(',').map { it.trim() }
        assertEquals(
            listOf("file.absolutePath", "plan.contextTokens", "threads", "!plan.ramTight", "plan.f16Cache"),
            call
        )
    }

    @Test
    fun f16IsTriedOnlyWhereAskedForAndWithoutASlidingWindow() {
        val init = initModel()
        assertTrue(init.contains("const bool try_f16 = f16_cache && n_swa <= 0;"))
        val first = init.substringAfter("const bool try_f16").substringBefore("llama_init_from_model(")
        assertEquals(listOf("try_f16 ? GGML_TYPE_F16 : GGML_TYPE_Q8_0"), sets(first, "type_k"))
        assertEquals(listOf("try_f16 ? GGML_TYPE_F16 : GGML_TYPE_Q8_0"), sets(first, "type_v"))
        // The fast path is inside the flash attention op, and q8_0 needs it.
        assertEquals(listOf("LLAMA_FLASH_ATTN_TYPE_ENABLED"), sets(first, "flash_attn_type"))
    }

    @Test
    fun aRejectedCacheStepsDownOneAtATime() {
        // What follows each attempt to make a context, up to the next.
        val attempts = initModel().split("llama_init_from_model(model, cparams);")
        assertEquals("three attempts", 4, attempts.size)

        val second = attempts[1]
        assertTrue(second.contains("if (ctx == NULL && try_f16) {"))
        assertEquals(listOf("GGML_TYPE_Q8_0"), sets(second, "type_k"))
        assertEquals(listOf("GGML_TYPE_Q8_0"), sets(second, "type_v"))
        assertEquals("flash attention stays on", emptyList<String>(), sets(second, "flash_attn_type"))

        val third = attempts[2]
        assertTrue(third.contains("if (ctx == NULL) {"))
        assertEquals(listOf("GGML_TYPE_F16"), sets(third, "type_k"))
        assertEquals(listOf("GGML_TYPE_F16"), sets(third, "type_v"))
        assertEquals(listOf("LLAMA_FLASH_ATTN_TYPE_AUTO"), sets(third, "flash_attn_type"))

        // The load line names the cache the model ended up with.
        assertTrue(attempts[3].contains("%s KV)\""))
        assertEquals(
            listOf("try_f16 ? \"F16\" : \"q8_0\"", "\"q8_0\"", "\"F16 (default attention)\""),
            Regex("""cache_type = ([^;]+);""").findAll(initModel()).map { it.groupValues[1] }.toList()
        )
    }

    @Test
    fun aTokenOfTheReplyIsRememberedOnlyOnceItWasDecoded() {
        // cached[i] must be the token decoded at position i, or the next
        // prompt reuses attention for words it does not hold.
        val generate = native("generateBytes")
        val sampling = generate.substringAfter("for (; g < max_tokens; g++) {")
        val decode = sampling.indexOf("int32_t rc = llama_decode(llm->ctx, batch);")
        val stopped = sampling.indexOf("if (rc == 2 || (rc != 0 && g_abort)) {")
        val failed = sampling.indexOf("if (rc != 0) {")
        val remember = sampling.indexOf("if (with_reply != NULL) llm->cached[llm->n_cached++] = tok;")
        assertTrue(decode in 0 until stopped && stopped < failed && failed < remember)
        val between = sampling.substring(failed, remember)
        assertTrue(between.contains("forget_cache(llm);") && between.contains("break;"))
        assertEquals("once", 1, Regex("""n_cached\+\+""").findAll(generate).count())
        // Room for the prompt and every token the loop can decode.
        assertTrue(
            generate.replace(Regex("""\s+"""), " ").contains(
                "realloc(tokens, sizeof(llama_token) * ((size_t) n_prompt + (size_t) max_tokens))"
            )
        )
    }
}
