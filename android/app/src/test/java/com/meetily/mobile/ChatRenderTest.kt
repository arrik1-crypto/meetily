package com.meetily.mobile

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Pins how chat_render.cpp and llama_jni.c treat an earlier answer of the
 * model when a follow-up question is asked on the device.
 *
 * A chat template may take such an answer apart, and at llama.cpp v1.1.1
 * not every piece keeps its mark as input, the mark that keeps text from
 * becoming a control token. The answer is therefore made safe before the
 * template sees it. The native code is built only by CI and runs only on a
 * phone, so these tests read the source.
 */
class ChatRenderTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun source(name: String): String {
        val candidates = listOf(
            "src/main/cpp/$name",
            "app/src/main/cpp/$name",
            "android/app/src/main/cpp/$name"
        )
        return candidates.map(::File).firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("$name not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    /** A function's text, from [name] to the closing brace at the start of a line, without comments. */
    private fun function(file: String, name: String): String {
        val text = source(file)
        val start = text.indexOf(name)
        assertTrue("$file defines $name", start >= 0)
        val end = text.indexOf("\n}\n", start)
        assertTrue("$name has a closing brace", end > start)
        return text.substring(start, end + 2)
            .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .lines().joinToString("\n") { it.substringBefore("//").trim() }
    }

    private fun flat(code: String): String = code.replace(Regex("""\s+"""), " ")

    @Test
    fun anEarlierAnswerIsMadeSafeBeforeTheTemplateSeesIt() {
        val render = flat(function("chat_render.cpp", "extern \"C\" char *meetily_render_chat("))
        val guard = "if (msg.role == \"assistant\") { " +
            "if (specials.lengths.empty()) { " +
            "specials = answer_specials(vocab, common_chat_templates_source(tmpls.get())); } " +
            "msg.content = break_hits(msg.content, find_special(specials, msg.content), " +
            "[](const hit &) { return true; }, nullptr); } " +
            "in.messages.push_back(std::move(msg));"
        val at = render.indexOf(guard)
        assertTrue("an answer is guarded, then handed on", at >= 0)
        assertTrue(
            "the template runs after that",
            render.indexOf("common_chat_templates_apply(tmpls.get(), in)") > at
        )
        assertEquals(
            "nothing else hands a message to the template",
            render.indexOf("in.messages.push_back("), render.lastIndexOf("in.messages.push_back(")
        )
    }

    @Test
    fun everyControlTokenIsBrokenAndOnlyTheMarkersTheTemplateKnows() {
        // An answer with some HTML in it must reach the model as it is:
        // Gemma 3's vocabulary has tokens for "<td>" and "<code>".
        val specials = flat(function("chat_render.cpp", "special_texts answer_specials("))
        assertTrue("it starts with all of them", specials.contains("special_texts st = collect_special(vocab);"))
        assertTrue(
            "a marker the template does not mention is left alone",
            specials.contains("if (template_source.find(*it) == std::string::npos) { it = st.markers.erase(it); }")
        )
        assertFalse("no control token is left out", specials.contains("control"))
    }

    @Test
    fun aGuardThatFailsLeavesNoPrompt() {
        val render = flat(function("chat_render.cpp", "extern \"C\" char *meetily_render_chat("))
        assertEquals("one try holds the whole render", 1, Regex("""\btry \{""").findAll(render).count())
        assertTrue(render.indexOf("try {") < render.indexOf("answer_specials("))
        val failed = render.substringAfter("} catch (const std::exception &e) {")
        assertTrue(failed.startsWith(" snprintf(err, err_len, \"%s\", e.what()); return nullptr; } catch (...) {"))
        assertTrue(failed.substringAfter("} catch (...) {").contains("return nullptr;"))
    }

    @Test
    fun withoutARenderedPromptEveryMessageIsGuardedOrThereIsNone() {
        val packed = flat(function("llama_jni.c", "static llama_token *tokenize_packed("))
        val fallback = packed.substringAfter("n_guarded = meetily_guard_contents(llm->model, bodies, (int) n_msgs, guarded);", "")
        assertTrue(
            "a guard that fails ends the prompt",
            fallback.trimStart().startsWith("if (n_guarded < 0) { FAIL(")
        )
        val refused = fallback.substringBefore("}")
        assertTrue(refused.contains("return NULL;"))
        assertTrue(
            "the guarded copies are what the matcher gets",
            fallback.indexOf("if (guarded[i] != NULL) msgs[i].content = guarded[i];") in
                0 until fallback.indexOf("llama_chat_apply_template(")
        )
    }
}
