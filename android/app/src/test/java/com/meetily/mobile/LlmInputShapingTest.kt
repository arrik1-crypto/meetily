package com.meetily.mobile

import com.meetily.mobile.llm.PromptShaping
import com.meetily.mobile.security.ModelIntegrity
import com.meetily.mobile.summarize.MeetingStats
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * What the model is handed (a long transcript cut by its middle, never its
 * end), what a model download must prove before it is loaded, and the
 * allocation-free word count the stats card relies on.
 */
class LlmInputShapingTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun excerptKeepsTheEndingOfALongTranscript() {
        val transcript = buildString {
            append("OPENING ")
            repeat(5_000) { append("line $it of the meeting\n") }
            append("WE DECIDED TO SHIP FRIDAY")
        }
        val cut = PromptShaping.excerpt(transcript, 48_000)
        assertTrue(cut.length <= 48_000)
        assertTrue("head kept", cut.startsWith("OPENING"))
        assertTrue("the wrap-up survives", cut.endsWith("WE DECIDED TO SHIP FRIDAY"))
        assertTrue("the model is told", cut.contains(PromptShaping.OMISSION_MARKER))
    }

    @Test
    fun excerptLeavesShortTextAlone() {
        val text = "short meeting"
        assertSame(text, PromptShaping.excerpt(text, 48_000))
    }

    @Test
    fun omissionMarkerIsRuntimeNeutral() {
        // Network prompts are cut with it too.
        assertFalse(PromptShaping.OMISSION_MARKER.contains("on-device"))
    }

    /** SHA-256("abc"), the FIPS 180-2 test vector. */
    private val abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    private fun digestOf(text: String) = ModelIntegrity.newDigest().apply { update(text.toByteArray()) }

    @Test
    fun integrityAcceptsTheWholeFile() {
        ModelIntegrity.verify("m.gguf", 3, 3, abc, digestOf("abc"))
        ModelIntegrity.verify("m.gguf", 3, 3, " ${abc.uppercase()} ", digestOf("abc"))
        // No declared length (chunked) cannot be checked, and is not refused.
        ModelIntegrity.verify("m.gguf", 3, -1, abc, digestOf("abc"))
    }

    @Test
    fun integrityRefusesATruncatedDownload() {
        // Also where the pin would have let it through.
        expectRefused { ModelIntegrity.verify("m.gguf", 3, 5, abc, digestOf("abc")) }
        val none = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
        expectRefused { ModelIntegrity.verify("m.gguf", 0, -1, none, digestOf("")) }
    }

    @Test
    fun integrityRefusesAnotherFile() {
        expectRefused { ModelIntegrity.verify("m.gguf", 3, 3, abc, digestOf("abd")) }
        // A blank pin is none, and lets nothing through.
        for (blank in listOf("", " ")) {
            expectRefused { ModelIntegrity.verify("m.gguf", 3, 3, blank, digestOf("abc")) }
        }
    }

    @Test
    fun aFileOnThePhoneIsComparedWithItsPin() {
        // SHA-256 of a million "a", from the same test vectors.
        val million = "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0"
        val file = folder.newFile("model.bin").apply { writeText("abc") }
        val long = folder.newFile("long.bin").apply { writeText("a".repeat(1_000_000)) }
        assertTrue(ModelIntegrity.matches(file, abc) { false })
        assertTrue(ModelIntegrity.matches(file, " ${abc.uppercase()} ") { false })
        assertTrue(ModelIntegrity.matches(long, million) { false })
        assertFalse(ModelIntegrity.matches(file, million) { false })
        assertFalse(ModelIntegrity.matches(long, abc) { false })
        // Nothing to compare with.
        assertFalse(ModelIntegrity.matches(file, "") { false })
        // It cannot be read: gone, or not a file.
        assertFalse(ModelIntegrity.matches(File(folder.root, "gone.bin"), abc) { false })
        assertFalse(ModelIntegrity.matches(folder.root, abc) { false })
    }

    @Test
    fun aCancelEndsTheComparisonBetweenTwoReads() {
        val file = folder.newFile("model.bin").apply { writeText("a".repeat(1_000_000)) }
        var asked = 0
        try {
            ModelIntegrity.matches(file, "0".repeat(64)) { ++asked == 2 }
            fail("read to the end")
        } catch (_: InterruptedException) {
        }
        assertEquals(2, asked)
    }

    @Test
    fun countWordsMatchesSplittingOnWhitespace() {
        for (text in listOf("", "   ", "one", " two  words ", "tabs\tand\nnewlines  too", "a b c")) {
            val expected = text.split(Regex("\\s+")).count { it.isNotBlank() }
            assertEquals(text, expected, MeetingStats.countWords(text))
        }
    }

    private fun expectRefused(block: () -> Unit) {
        try {
            block()
            fail("expected the download to be refused")
        } catch (_: ModelIntegrity.IntegrityException) {
        }
    }
}
