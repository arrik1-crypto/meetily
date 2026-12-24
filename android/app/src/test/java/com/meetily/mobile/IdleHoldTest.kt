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

    private val shortMs = 200L

    /** Far longer than any test waits: "still held" and "freed" cannot be confused. */
    private val longMs = 60_000L

    private val freed = AtomicInteger()
    private val timer = IdleReleaseTimer(shortMs) { freed.incrementAndGet() }
    private val hold = IdleHold(timer, shortMs, longMs)
    private val meeting = IdleHold.meeting("m1")

    /** True when the model was freed after the short wait; false when it is still held well after it. */
    private fun freedAfterTheShortWait(): Boolean {
        Thread.sleep(shortMs * 3)
        return freed.get() > 0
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
        assertTrue(freedAfterTheShortWait())
    }

    @Test
    fun itWaitsLongerWhileTheScreenThatAskedIsShown() {
        hold.shown(meeting)
        hold.finished(meeting, roomy = true)
        assertFalse(freedAfterTheShortWait())
        assertTrue(timer.isScheduled)
        // ...and the short wait starts when that screen goes.
        hold.gone(meeting)
        assertEquals(0, freed.get())
        assertTrue(freedAfterTheShortWait())
    }

    @Test
    fun aScreenThatLeftBeforeTheAnswerDoesNotKeepIt() {
        hold.shown(meeting)
        hold.gone(meeting)
        hold.finished(meeting, roomy = true)
        assertTrue(freedAfterTheShortWait())
    }

    @Test
    fun anotherScreenDoesNotKeepIt() {
        hold.shown(IdleHold.LIBRARY)
        hold.shown(IdleHold.meeting("m2"))
        hold.finished(meeting, roomy = true)
        hold.gone(IdleHold.LIBRARY)
        hold.shown(IdleHold.LIBRARY)
        assertTrue(freedAfterTheShortWait())
    }

    @Test
    fun aTightPhoneNeverWaitsLonger() {
        hold.shown(meeting)
        hold.finished(meeting, roomy = false)
        hold.gone(meeting)
        hold.shown(meeting)
        assertTrue(freedAfterTheShortWait())
    }

    @Test
    fun aRecreatedScreenIsTheSameReader() {
        // Rotation: the old screen stops, the new one starts, same meeting.
        hold.shown(meeting)
        hold.finished(meeting, roomy = true)
        hold.gone(meeting)
        hold.shown(meeting)
        assertFalse(freedAfterTheShortWait())
        // And two at once count as two: the first to go changes nothing.
        hold.shown(meeting)
        hold.gone(meeting)
        assertFalse(freedAfterTheShortWait())
        hold.gone(meeting)
        assertTrue(freedAfterTheShortWait())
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
        assertTrue(freedAfterTheShortWait())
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
        val chat = body(source("llm/LocalLlm.kt"), "fun chat(").substringAfter("} finally {")
        assertTrue(chat.contains("reader, roomy = !tight && com.meetily.mobile.JobGate.canStartBatch()"))
        // Recording, an import and memory pressure free the model at once.
        assertTrue(source("RecordingService.kt").contains("LocalLlm.release()"))
        assertTrue(source("ImportService.kt").contains("LocalLlm.release()"))
        assertTrue(body(source("RecapApp.kt"), "override fun onTrimMemory(").contains("LocalLlm.release()"))
    }
}
