package com.meetily.mobile

import com.meetily.mobile.llm.PromptShaping
import com.meetily.mobile.security.EndpointFailures
import com.meetily.mobile.security.EndpointGuard
import com.meetily.mobile.security.EndpointUnreachableException
import com.meetily.mobile.security.LlmEndpointException
import com.meetily.mobile.security.LocalNetworkAccess
import com.meetily.mobile.summarize.ActionItems
import com.meetily.mobile.summarize.JsonNesting
import com.meetily.mobile.summarize.LlmClient
import com.meetily.mobile.summarize.ReplyReader
import com.meetily.mobile.summarize.RequestDeadline
import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * What an AI endpoint's reply can do to the app: how much of it is read,
 * how long a request may take, how deeply its JSON may nest, and what of a
 * failure may be saved into a meeting. All pure; nothing here opens a socket.
 */
class EndpointReplyTest {

    private class Recording(bytes: ByteArray) : InputStream() {
        private val inner = ByteArrayInputStream(bytes)
        var closed = false
        override fun read(): Int = inner.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len)
        override fun close() {
            closed = true
        }
    }

    /** An endless body: "a" for ever. */
    private class Endless : InputStream() {
        var served = 0L
        var closed = false
        override fun read(): Int {
            served++
            return 'a'.code
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            for (i in 0 until len) b[off + i] = 'a'.code.toByte()
            served += len
            return len
        }
        override fun close() {
            closed = true
        }
    }

    // --- ReplyReader ------------------------------------------------------

    @Test
    fun aReplyUnderOrAtTheLimitIsReadWhole() {
        val under = Recording("hello".toByteArray())
        assertEquals("hello", ReplyReader.read(under, 10, truncate = false))
        assertTrue(under.closed)
        val exact = Recording("0123456789".toByteArray())
        assertEquals("0123456789", ReplyReader.read(exact, 10, truncate = false))
        assertTrue(exact.closed)
    }

    @Test
    fun oneCharacterOverTheLimitIsRefusedAndTheStreamClosed() {
        val over = Recording("0123456789X".toByteArray())
        try {
            ReplyReader.read(over, 10, truncate = false)
            fail("over the limit must throw")
        } catch (_: ReplyReader.TooLarge) {
        }
        assertTrue(over.closed)
    }

    @Test
    fun anErrorBodyIsCutAtTheLimitNotRefused() {
        val body = Recording(("x".repeat(50_000)).toByteArray())
        val read = ReplyReader.read(body, 16 * 1024, truncate = true)
        assertEquals(16 * 1024, read.length)
        assertTrue(body.closed)
    }

    @Test
    fun charactersAreCountedAfterDecodingNotBytes() {
        // Six characters, eighteen bytes in UTF-8.
        val text = "éé中中€€"
        assertEquals(text, ReplyReader.read(Recording(text.toByteArray()), 6, truncate = false))
        try {
            ReplyReader.read(Recording(text.toByteArray()), 5, truncate = false)
            fail("six characters do not fit in five")
        } catch (_: ReplyReader.TooLarge) {
        }
    }

    @Test
    fun aNullStreamReadsAsEmpty() {
        assertEquals("", ReplyReader.read(null, 10, truncate = false))
    }

    @Test(timeout = 10_000)
    fun anEndlessReplyStopsAtTheLimit() {
        val endless = Endless()
        try {
            ReplyReader.read(endless, 1024 * 1024, truncate = false)
            fail("an endless body must be refused")
        } catch (_: ReplyReader.TooLarge) {
        }
        assertTrue(endless.closed)
        assertTrue(endless.served < 4L * 1024 * 1024)
    }

    @Test
    fun anExpiredDeadlineEndsTheRead() {
        val body = Recording("hello".toByteArray())
        try {
            ReplyReader.read(body, 10, truncate = false) { true }
            fail("an expired request must not go on reading")
        } catch (e: IOException) {
            assertFalse(e is ReplyReader.TooLarge)
        }
        assertTrue(body.closed)
    }

    // --- RequestDeadline --------------------------------------------------

    @Test
    fun theDeadlineFiresOnceAfterItsDelay() {
        val fired = AtomicInteger()
        val latch = CountDownLatch(1)
        val deadline = RequestDeadline(50) {
            fired.incrementAndGet()
            latch.countDown()
        }
        assertFalse(deadline.expired)
        deadline.start()
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertTrue(deadline.expired)
        Thread.sleep(100)
        assertEquals(1, fired.get())
        // After expiry, and twice: no throw.
        deadline.cancel()
        deadline.cancel()
    }

    @Test
    fun aCancelledDeadlineNeverFires() {
        val fired = AtomicInteger()
        val deadline = RequestDeadline(200) { fired.incrementAndGet() }
        deadline.cancel() // before start: no throw
        deadline.start()
        deadline.cancel()
        Thread.sleep(400)
        assertEquals(0, fired.get())
        assertFalse(deadline.expired)
    }

    // --- JsonNesting ------------------------------------------------------

    @Test
    fun nestingIsCountedOutsideStringsAndComments() {
        assertEquals(0, JsonNesting.depth("plain words"))
        assertEquals(1, JsonNesting.depth("[1, 2, 3]"))
        assertEquals(3, JsonNesting.depth("""{"a":[{"b":1}]}"""))
        // Brackets inside strings, either quote, escapes included.
        assertEquals(1, JsonNesting.depth("""["[[[[", '{{{{', "a\"[[[["]"""))
        // Comments the platform parser skips.
        assertEquals(1, JsonNesting.depth("[1 # [[[[\n]"))
        assertEquals(1, JsonNesting.depth("[1 // [[[[\n]"))
        assertEquals(1, JsonNesting.depth("[1 /* [[[[ */]"))
        // Closers beyond what was opened do not hide later nesting.
        assertEquals(3, JsonNesting.depth("]]]]]] [[[ ]]]"))
    }

    @Test
    fun aQuoteInsideABareWordDoesNotHideNesting() {
        // Android's parser reads ab"c as one unquoted word and goes on
        // parsing; reading the quote as a string here would miss the rest.
        assertEquals(4, JsonNesting.depth("""[ab"c, [[[ ]]] ]"""))
    }

    @Test
    fun aStringOrCommentDoesNotHideNestingAfterIt() {
        // Interleaved closing brackets in strings change nothing.
        val sneaky = buildString {
            repeat(100) { append("[\"]\", ") }
        }
        assertEquals(100, JsonNesting.depth(sneaky))
        assertFalse(JsonNesting.within(sneaky))
    }

    @Test(timeout = 5_000)
    fun deepNestingIsRefusedQuickly() {
        val deep = "{\"choices\":" + "[".repeat(200_000)
        assertFalse(JsonNesting.within(deep))
        assertTrue(JsonNesting.within("[".repeat(64) + "]".repeat(64)))
        assertFalse(JsonNesting.within("[".repeat(65) + "]".repeat(65)))
    }

    @Test
    fun deeplyNestedModelOutputParsesToNothing() {
        // Ten levels past the limit and well inside what any JSON parser
        // takes, so only the guard can be what refuses these.
        val deepArray = "[".repeat(JsonNesting.MAX_DEPTH + 10) + "]".repeat(JsonNesting.MAX_DEPTH + 10)
        assertNull(LlmClient.parseJsonArray("Here: $deepArray"))
        val (summary, items) =
            ActionItems.splitLlmOutput("Summary text.\n\n${ActionItems.MARKER} $deepArray")
        assertEquals("Summary text.", summary)
        assertNull(items)
        // An ordinary reply still parses.
        assertNotNull(LlmClient.parseJsonArray("""[{"line": 0, "speaker": "Ann"}]"""))
    }

    // --- Quadratic patterns -------------------------------------------------

    @Test
    fun stripThinkingKeepsWhatTheOldPatternKept() {
        assertEquals("plain answer", PromptShaping.stripThinking("plain answer"))
        assertEquals("a  b", PromptShaping.stripThinking("a <think>x</think> b"))
        assertEquals("a  b  c", PromptShaping.stripThinking("a <think>1</think> b <think>2</think> c"))
        // Nested opening tags: the first closing tag ends the block.
        assertEquals("a  rest</think> b", PromptShaping.stripThinking("a <think><think>x</think> rest</think> b"))
        // An unclosed block mid-text stays, as before.
        assertEquals("a <think>never closed", PromptShaping.stripThinking("a <think>never closed"))
        assertEquals("a </think> b", PromptShaping.stripThinking("a </think> b"))
        // A reply that starts with the block is unchanged in behaviour.
        assertEquals("answer", PromptShaping.stripThinking("<think>deliberation</think>answer"))
        assertEquals("", PromptShaping.stripThinking("<think>only deliberation"))
    }

    @Test(timeout = 5_000)
    fun stripThinkingIsLinearOnUnclosedTags() {
        val reply = "x" + "<think>".repeat(300_000)
        assertEquals(reply, PromptShaping.stripThinking(reply))
    }

    @Test(timeout = 5_000)
    fun anUnclosedFenceDoesNotStallTheSummarySplit() {
        val reply = "x```" + "a".repeat(200_000)
        val (summary, items) = ActionItems.splitLlmOutput(reply)
        assertEquals(reply, summary)
        assertNull(items)
    }

    // --- What a failure may save ---------------------------------------------

    @Test
    fun savedTextIsFoundThroughWrappers() {
        val blocked = EndpointGuard.BlockedEndpointException("refused for host")
        assertEquals("refused for host", blocked.savedText)
        val withSaved = EndpointGuard.BlockedEndpointException("long detail", "short")
        assertEquals("short", withSaved.savedText)
        val failed = LlmEndpointException("detail", "saved")
        val wrapped = RuntimeException("outer", IllegalStateException("inner", failed))
        assertEquals("saved", EndpointFailures.savedText(wrapped))
        assertEquals("refused for host", EndpointFailures.savedText(RuntimeException(blocked)))
        assertNull(EndpointFailures.savedText(RuntimeException("plain")))
    }

    @Test
    fun onlyTransportAndParseErrorsShowTheirOwnTextAndOnlyBriefly() {
        assertEquals("timeout", EndpointFailures.detail(IOException("timeout")))
        assertNull(
            EndpointFailures.detail(
                IllegalArgumentException("Unexpected char 0x0a at 7 in header value: Bearer sk-secret")
            )
        )
        val long = EndpointFailures.detail(JSONException("x".repeat(100_000)))
        assertEquals(EndpointFailures.MAX_DETAIL_CHARS, long!!.length)
    }

    @Test
    fun aRefusalPassesThroughUnchanged() {
        val blocked = EndpointGuard.BlockedEndpointException("refused")
        assertSame(blocked, LlmClient.typedFailure(blocked, "nas", expired = false, minutes = 20))
        val unreachable = EndpointUnreachableException(
            "nas", LocalNetworkAccess.Kind.LOCAL_NETWORK, ConnectException("refused")
        )
        assertSame(
            unreachable, LlmClient.typedFailure(unreachable, "nas", expired = false, minutes = 20)
        )
    }

    @Test
    fun aHeaderRefusalNeverCarriesTheKey() {
        val platform = IllegalArgumentException(
            "Unexpected char 0x0a at 7 in header value: Bearer sk-secret\nrest"
        )
        val typed = LlmClient.typedFailure(platform, "nas", expired = false, minutes = 10)
        assertTrue(typed is LlmEndpointException)
        assertFalse(typed.message.orEmpty().contains("sk-secret"))
        assertFalse((typed as LlmEndpointException).savedText.contains("sk-secret"))
    }

    @Test
    fun theDeadlineAndTheSizeLimitSayWhy() {
        val expired = LlmClient.typedFailure(IOException("socket closed"), "nas", true, 20)
        assertTrue(expired is LlmEndpointException)
        assertFalse((expired as LlmEndpointException).savedText.contains("socket closed"))
        val large = LlmClient.typedFailure(ReplyReader.TooLarge(), "nas", false, 20)
        assertTrue(large is LlmEndpointException)
        // A typed refusal that lost the race with the deadline is still the deadline's.
        val late = LlmClient.typedFailure(
            EndpointGuard.BlockedEndpointException("refused"), "nas", true, 20
        )
        assertTrue(late is LlmEndpointException)
    }

    @Test
    fun aServersTextNeverBecomesTheSavedText() {
        val server = "sk-from-server " + "z".repeat(5_000)
        try {
            LlmClient.answerFrom("""{"error":"$server"}""", "nas")
            fail("no choices must fail")
        } catch (e: LlmEndpointException) {
            assertFalse(e.savedText.contains("sk-from-server"))
            assertTrue(e.message!!.length < 400)
        }
        try {
            LlmClient.answerFrom("not json " + server, "nas")
            fail("unparseable must fail")
        } catch (e: LlmEndpointException) {
            assertFalse(e.savedText.contains("sk-from-server"))
            assertTrue(e.message!!.length <= EndpointFailures.MAX_DETAIL_CHARS)
        }
        try {
            LlmClient.answerFrom("{\"choices\":" + "[".repeat(5_000), "nas")
            fail("nesting past the limit must fail")
        } catch (e: LlmEndpointException) {
            assertTrue(e.message!!.contains("nested"))
        }
    }

    @Test
    fun anAnswerIsKeptUpToTheLimitAndRefusedPastIt() {
        fun reply(content: String) =
            """{"choices":[{"message":{"content":"$content"}}]}"""
        val atLimit = "a".repeat(LlmClient.MAX_ANSWER_CHARS)
        assertEquals(atLimit, LlmClient.answerFrom(reply(atLimit), "nas"))
        try {
            LlmClient.answerFrom(reply(atLimit + "a"), "nas")
            fail("an answer past the limit must be refused")
        } catch (_: LlmEndpointException) {
        }
        assertEquals("Summary", LlmClient.answerFrom(reply("<think>x</think>Summary"), "nas"))
        try {
            LlmClient.answerFrom(reply("<think>never done"), "nas")
            fail("a reply that only reasoned must fail")
        } catch (_: LlmEndpointException) {
        }
    }

    @Test
    fun theLimitsAreWhatWasDecided() {
        assertEquals(1024 * 1024, LlmClient.MAX_REPLY_CHARS)
        assertEquals(16 * 1024, LlmClient.MAX_ERROR_CHARS)
        assertEquals(100_000, LlmClient.MAX_ANSWER_CHARS)
        // One overall limit for every endpoint, cloud ones included.
        assertEquals(20, LlmClient.DEADLINE_MIN)
    }

    @Test
    fun everyRequestHasAConnectionOfItsOwnAndAnUncompressedReply() {
        val headers = LlmClient.REQUEST_HEADERS.toMap()
        // Not kept for a later request, so the platform never sends this
        // one again on a new connection after a kept one failed.
        assertEquals("close", headers["Connection"])
        // No gzip for the platform to inflate on its own.
        assertEquals("identity", headers["Accept-Encoding"])
        assertEquals("application/json", headers["Content-Type"])
        // The key is added on its own, only when it may be sent.
        assertFalse(headers.keys.any { it.equals("Authorization", ignoreCase = true) })
    }

    // --- A certificate approved in Settings (EndpointCertificate) -------------

    @Test
    fun aFailedHandshakeWithAnApprovableHostSaysNothingWasSent() {
        val handshake = javax.net.ssl.SSLHandshakeException("PKIX path building failed")
        for (approved in listOf(true, false)) {
            val failure = LlmClient.certificateFailure(
                RuntimeException(handshake), "192.168.1.50", approvable = true, approved = approved
            )
            assertTrue(failure is LlmEndpointException)
            failure as LlmEndpointException
            assertEquals(failure.savedText, failure.message)
            assertFalse(failure.savedText.contains("PKIX"))
        }
    }

    @Test
    fun anyOtherHostOrFailureKeepsTheGeneralSentence() {
        val handshake = javax.net.ssl.SSLHandshakeException("PKIX path building failed")
        // A cloud address, or a name: Android's own check, the general sentence.
        assertNull(
            LlmClient.certificateFailure(handshake, "api.example.com", approvable = false, approved = false)
        )
        assertNull(
            LlmClient.certificateFailure(
                ConnectException("refused"), "192.168.1.50", approvable = true, approved = true
            )
        )
        assertNull(
            LlmClient.certificateFailure(
                EndpointGuard.BlockedEndpointException("pin"), "192.168.1.50",
                approvable = true, approved = false
            )
        )
    }
}
