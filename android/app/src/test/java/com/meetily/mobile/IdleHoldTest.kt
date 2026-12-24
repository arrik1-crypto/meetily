package com.meetily.mobile

import com.meetily.mobile.llm.IdleHold
import com.meetily.mobile.llm.IdleReleaseTimer
import com.meetily.mobile.llm.LocalLlm
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** How long the on-device model waits for the next question; see [IdleHold]. */
class IdleHoldTest {

    private val shortMs = 300L

    /** Far longer than any test waits: "still held" and "freed" cannot be confused. */
    private val longMs = 60_000L

    private val freed = AtomicInteger()
    private val timer = IdleReleaseTimer(shortMs) { freed.incrementAndGet() }
    private val hold = IdleHold(timer, shortMs, longMs)
    private val meeting = IdleHold.meeting("m1")

    /** The model goes after the short wait; a busy machine may take a while longer. */
    private fun assertFreedAfterTheShortWait() {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (freed.get() == 0 && System.nanoTime() < deadline) Thread.sleep(10)
        assertEquals(1, freed.get())
    }

    /** The model is still there well after the short wait, on the long clock. */
    private fun assertStillHeld() {
        Thread.sleep(shortMs * 3)
        assertEquals(0, freed.get())
        assertTrue(timer.isScheduled)
    }

    @Test
    fun theLimitsAreOneMinuteAndFive() {
        assertEquals(60_000L, LocalLlm.IDLE_RELEASE_MS)
        assertEquals(300_000L, LocalLlm.READER_RELEASE_MS)
    }

    @Test
    fun withoutAReaderItIsFreedAfterTheShortWait() {
        // A title, the digest, the brief: nobody is reading.
        hold.shown(meeting)
        hold.finished(null, roomy = true)
        assertFreedAfterTheShortWait()
    }

    @Test
    fun itWaitsLongerWhileTheScreenThatAskedIsShown() {
        hold.shown(meeting)
        hold.finished(meeting, roomy = true)
        assertStillHeld()
        // ...and the short wait starts when that screen goes.
        hold.gone(meeting)
        assertFreedAfterTheShortWait()
    }

    @Test
    fun aScreenThatLeftBeforeTheAnswerDoesNotKeepIt() {
        hold.shown(meeting)
        hold.gone(meeting)
        hold.finished(meeting, roomy = true)
        assertFreedAfterTheShortWait()
    }

    @Test
    fun anotherScreenDoesNotKeepIt() {
        hold.shown(IdleHold.LIBRARY)
        hold.shown(IdleHold.meeting("m2"))
        hold.finished(meeting, roomy = true)
        hold.gone(IdleHold.LIBRARY)
        hold.shown(IdleHold.LIBRARY)
        assertFreedAfterTheShortWait()
    }

    @Test
    fun aTightPhoneNeverWaitsLonger() {
        hold.shown(meeting)
        hold.finished(meeting, roomy = false)
        hold.gone(meeting)
        hold.shown(meeting)
        assertFreedAfterTheShortWait()
    }

    @Test
    fun aRecreatedScreenIsTheSameReader() {
        // Rotation: the old screen stops, the new one starts, same meeting.
        hold.shown(meeting)
        hold.finished(meeting, roomy = true)
        hold.gone(meeting)
        hold.shown(meeting)
        assertStillHeld()
        // And two at once count as two: the first to go changes nothing.
        hold.shown(meeting)
        hold.gone(meeting)
        assertStillHeld()
        hold.gone(meeting)
        assertFreedAfterTheShortWait()
    }

    @Test
    fun theNextUseDecidesAnew() {
        hold.shown(meeting)
        hold.finished(meeting, roomy = true)
        hold.busy()
        assertFalse(timer.isScheduled)
        // Coming and going while the model is at work starts no clock.
        hold.gone(meeting)
        hold.shown(meeting)
        assertFalse(timer.isScheduled)
        // The summary that ran meanwhile was for nobody's screen.
        hold.finished(null, roomy = true)
        assertFreedAfterTheShortWait()
        // Once freed, a screen coming back schedules nothing.
        hold.gone(meeting)
        hold.shown(meeting)
        assertFalse(timer.isScheduled)
        assertEquals(1, freed.get())
    }

    // --- Wiring ---------------------------------------------------------------------

    private fun source(path: String): String =
        listOf("src/main/java/com/meetily/mobile/$path", "app/src/main/java/com/meetily/mobile/$path")
            .map(::File).firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }

    /** The body of the first function whose declaration holds [name]. */
    private fun body(text: String, name: String): String {
        val start = text.indexOf(name)
        assertTrue("$name exists", start >= 0)
        return text.substring(start, text.indexOf("\n    }\n", start))
    }

    @Test
    fun bothAskScreensSayWhenTheyComeAndGoAndWhoAsks() {
        val screens = mapOf(
            "MeetingDetailActivity.kt" to "IdleHold.meeting(",
            "AskLibraryActivity.kt" to "IdleHold.LIBRARY"
        )
        for ((file, key) in screens) {
            val text = source(file)
            assertTrue(file, body(text, "override fun onStart()").contains("LocalLlm.readerShown("))
            assertTrue(file, body(text, "override fun onStop()").contains("LocalLlm.readerGone("))
            assertTrue(file, text.contains(key))
        }
        assertTrue(
            source("MeetingDetailActivity.kt").contains("reader = IdleHold.meeting(m.id)")
        )
        assertTrue(source("AskLibraryActivity.kt").contains("reader = IdleHold.LIBRARY"))
        // The key travels with the question down to the engine.
        val client = source("summarize/LlmClient.kt")
        assertTrue(body(client, "fun ask(").contains("reader = reader)"))
        assertTrue(body(client, "fun askLibrary(").contains("reader = reader)"))
        assertTrue(
            body(client, "private fun chat(")
                .contains("LocalLlm.chat(messages, allowMapReduce, payload, reader)")
        )
        val chat = body(source("llm/LocalLlm.kt"), "fun chat(").substringAfter("} finally {")
        assertTrue(chat.contains("reader, roomy = !tight && com.meetily.mobile.JobGate.canStartBatch()"))
        // Tight until a model is loaded, then as the plan it was loaded with.
        assertTrue(chat.contains("val tight = loadedTight"))
        val engine = source("llm/LocalLlm.kt")
        assertEquals(
            listOf("true", "plan.ramTight"),
            Regex("""loadedTight = (.+)""").findAll(engine).map { it.groupValues[1] }.toList()
        )
        val load = body(engine, "private fun ensureLoaded(")
        assertTrue(load.indexOf("loadedTight = plan.ramTight") > load.indexOf("LlamaBridge.initModel("))
        // Recording, an import and memory pressure free the model at once.
        assertTrue(source("RecordingService.kt").contains("LocalLlm.release()"))
        assertTrue(source("ImportService.kt").contains("LocalLlm.release()"))
        assertTrue(body(source("RecapApp.kt"), "override fun onTrimMemory(").contains("LocalLlm.release()"))
    }
}
