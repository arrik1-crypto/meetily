package com.meetily.mobile

import android.media.AudioRecord
import com.meetily.mobile.EnrollmentCapture.Outcome
import java.io.File
import java.util.concurrent.CountDownLatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The voiceprint capture in Settings belongs to its screen: when it may be
 * saved, what ends it, and what the user is told.
 */
class EnrollmentCaptureTest {

    private val window = 15_000L
    private val capacity = 240_000

    private fun started() = EnrollmentCapture().also { assertTrue(it.start()) }

    @Test
    fun aCaptureLeftAloneIsSavedAndReported() {
        val capture = started()
        assertTrue(capture.mayStillSave)
        assertTrue(capture.claimSave())
        assertEquals(Outcome.SAVED, capture.outcome(written = true))
        assertEquals(R.string.voice_saved, Outcome.SAVED.messageRes)
    }

    @Test
    fun theScreenGoingAwayEndsTheCaptureAndSavesNothing() {
        // Rotation or Home used to leave the microphone open for the rest of
        // the window, and the profile was written all the same.
        val capture = started()
        capture.orphan()
        assertTrue(capture.stopped)
        assertFalse(capture.keepsReading(0, capacity, 0, window))
        assertFalse(capture.mayStillSave)
        assertFalse(capture.claimSave())
        assertEquals(Outcome.ORPHANED, capture.outcome(written = false))
        assertEquals(R.string.enroll_interrupted, Outcome.ORPHANED.messageRes)
    }

    @Test
    fun cancelEndsTheCaptureAndSavesNothing() {
        val capture = started()
        capture.discard()
        assertTrue(capture.stopped)
        assertFalse(capture.mayStillSave)
        assertFalse(capture.claimSave())
        assertEquals(Outcome.DISCARDED, capture.outcome(written = false))
        // The user cancelled; there is nothing to tell them.
        assertNull(Outcome.DISCARDED.messageRes)
    }

    @Test
    fun cancelWhileTheVoiceprintIsComputedStillStopsTheSave() {
        // The audio is in and the embedding is running: the worker has to
        // ask once more before it writes.
        val capture = started()
        capture.finish()
        assertTrue(capture.mayStillSave)
        capture.discard()
        assertFalse(capture.claimSave())
        assertEquals(Outcome.DISCARDED, capture.outcome(written = false))
    }

    @Test
    fun theScreenGoingAwayWhileTheVoiceprintIsComputedStillStopsTheSave() {
        val capture = started()
        capture.finish()
        capture.orphan()
        assertFalse(capture.claimSave())
        assertEquals(Outcome.ORPHANED, capture.outcome(written = false))
    }

    @Test
    fun aSaveThatWasClaimedIsReportedWhateverComesAfter() {
        // The profile is on disk; a Cancel or a rotation a moment later must
        // not turn that into silence.
        val left = started()
        assertTrue(left.claimSave())
        left.orphan()
        assertEquals(Outcome.SAVED, left.outcome(written = true))

        val cancelled = started()
        assertTrue(cancelled.claimSave())
        cancelled.discard()
        assertEquals(Outcome.SAVED, cancelled.outcome(written = true))
        assertTrue(cancelled.stopped)
    }

    @Test
    fun theFirstOfCancelAndLeavingStands() {
        val cancelledFirst = started()
        cancelledFirst.discard()
        cancelledFirst.orphan()
        assertEquals(Outcome.DISCARDED, cancelledFirst.outcome(written = false))

        val leftFirst = started()
        leftFirst.orphan()
        leftFirst.discard()
        assertEquals(Outcome.ORPHANED, leftFirst.outcome(written = false))
    }

    @Test
    fun aSaveCanBeClaimedOnlyOnce() {
        val capture = started()
        assertTrue(capture.claimSave())
        assertFalse(capture.claimSave())
        assertFalse(capture.mayStillSave)
    }

    @Test
    fun aDialogStillShowingTheScriptIsLeftUsable() {
        // The microphone is not open yet, so there is nothing to end; after
        // Home and back, Start has to work.
        val capture = EnrollmentCapture()
        capture.orphan()
        assertFalse(capture.stopped)
        assertFalse(capture.isStarted)
        assertTrue(capture.start())
        assertTrue(capture.keepsReading(0, capacity, 0, window))
        assertTrue(capture.claimSave())
    }

    @Test
    fun theSecondTapIsDoneNotASecondStart() {
        val capture = EnrollmentCapture()
        assertTrue(capture.start())
        assertTrue(capture.isStarted)
        assertFalse(capture.start())
        capture.finish()
        assertTrue(capture.stopped)
        // Done keeps what was captured.
        assertTrue(capture.mayStillSave)
        assertTrue(capture.claimSave())
    }

    @Test
    fun aCaptureThatNeverReachedTheSaveFailed() {
        // Too short, a dead microphone, no speaker model.
        assertEquals(Outcome.FAILED, started().outcome(written = false))
        // The store refused the sample.
        val refused = started()
        assertTrue(refused.claimSave())
        assertEquals(Outcome.FAILED, refused.outcome(written = false))
        assertEquals(R.string.enroll_failed, Outcome.FAILED.messageRes)
    }

    @Test
    fun theLoopEndsOnAFullBufferOrWhenTimeRunsOut() {
        val capture = started()
        assertTrue(capture.keepsReading(0, capacity, 0, window))
        assertTrue(capture.keepsReading(capacity - 1, capacity, window - 1, window))
        assertFalse(capture.keepsReading(capacity, capacity, window - 1, window))
        // A source that delivers too little never fills the buffer.
        val limit = window + EnrollmentCapture.OVERRUN_MS
        assertTrue(capture.keepsReading(100, capacity, limit - 1, window))
        assertFalse(capture.keepsReading(100, capacity, limit, window))
        assertFalse(capture.keepsReading(100, capacity, Long.MAX_VALUE / 2, window))
    }

    @Test
    fun anOrdinaryCaptureIsNotCutShortByTheClock() {
        // The buffer fills at the window's end plus the microphone's
        // start-up delay; the time limit has to sit beyond that.
        val capture = started()
        assertTrue(capture.keepsReading(capacity - 1600, capacity, window + 500, window))
        assertTrue(EnrollmentCapture.OVERRUN_MS >= 1_000L)
    }

    @Test
    fun aNegativeReadEndsTheCapture() {
        // Taken for "nothing yet", these kept the loop spinning for good.
        assertTrue(EnrollmentCapture.readFailed(AudioRecord.ERROR))
        assertTrue(EnrollmentCapture.readFailed(AudioRecord.ERROR_BAD_VALUE))
        assertTrue(EnrollmentCapture.readFailed(AudioRecord.ERROR_INVALID_OPERATION))
        assertTrue(EnrollmentCapture.readFailed(AudioRecord.ERROR_DEAD_OBJECT))
        assertFalse(EnrollmentCapture.readFailed(0))
        assertFalse(EnrollmentCapture.readFailed(1600))
    }

    @Test
    fun threeSecondsIsTheLeastWorthSaving() {
        assertFalse(EnrollmentCapture.enoughAudio(0, 16_000))
        assertFalse(EnrollmentCapture.enoughAudio(47_999, 16_000))
        assertTrue(EnrollmentCapture.enoughAudio(48_000, 16_000))
    }

    @Test
    fun onlyCancelIsSilent() {
        for (outcome in Outcome.values()) {
            assertEquals(outcome.name, outcome == Outcome.DISCARDED, outcome.messageRes == null)
        }
    }

    @Test
    fun theSaveAndTheScreenLeavingCannotBothWin() {
        // The worker claims the save while the main thread reports the
        // screen gone: every run has exactly one of the two.
        repeat(2_000) {
            val capture = started()
            val go = CountDownLatch(1)
            var claimed = false
            val worker = Thread {
                go.await()
                claimed = capture.claimSave()
            }
            val screen = Thread {
                go.await()
                capture.orphan()
            }
            worker.start()
            screen.start()
            go.countDown()
            worker.join()
            screen.join()
            val outcome = capture.outcome(written = claimed)
            assertEquals(if (claimed) Outcome.SAVED else Outcome.ORPHANED, outcome)
            assertTrue(capture.stopped)
        }
    }

    // --- The screen's use of it ---------------------------------------------

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun settingsSource(): String {
        val path = "src/main/java/com/meetily/mobile/SettingsActivity.kt"
        val candidates = listOf(path, "app/$path", "android/app/$path")
        return candidates.map(::File).firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    /** The body of `override fun name()`, up to the next member. */
    private fun lifecycleBody(source: String, name: String): String =
        source.substringAfter("override fun $name()", "").substringBefore("\n    override fun ")

    @Test
    fun theScreenEndsItsCaptureWhenItStopsAndWhenItIsDestroyed() {
        val source = settingsSource()
        assertTrue("enrollment?.orphan()" in lifecycleBody(source, "onStop"))
        assertTrue("enrollment?.orphan()" in lifecycleBody(source, "onDestroy"))
    }

    @Test
    fun theProfileIsWrittenOnlyBehindTheClaimAndTheMicrophoneIsAlwaysReleased() {
        val worker = settingsSource().substringAfter("private fun startEnrollmentCapture(")
            .substringBefore("// --- Whisper capture tuning")
        val claim = worker.indexOf("if (capture.claimSave())")
        val write = worker.indexOf("VoiceProfileStore.addSample(")
        assertTrue(claim >= 0 && write > claim)
        assertEquals(write, worker.lastIndexOf("VoiceProfileStore.addSample("))
        // stop() and release() sit in the finally, after the read loop.
        val cleanup = worker.indexOf("} finally {")
        assertTrue(cleanup > worker.indexOf("record.read("))
        assertTrue(worker.indexOf("record.release()") > cleanup)
        assertEquals(worker.indexOf("record.release()"), worker.lastIndexOf("record.release()"))
        // The old loop went round again on a negative read.
        assertFalse("if (n <= 0) continue" in worker)
        assertTrue("if (EnrollmentCapture.readFailed(n)) break" in worker)
    }

    @Test
    fun theScreenStaysOnOnceTheCaptureStarts() {
        // The user reads for fifteen seconds without touching the phone; a
        // screen timeout that short stopped Settings, and onStop ended
        // every such capture unsaved.
        val dialog = settingsSource().substringAfter("private fun recordEnrollment(")
            .substringBefore("private fun startEnrollmentCapture(")
        val started = dialog.indexOf("if (!capture.start()) {")
        val keepOn = dialog.indexOf("content.keepScreenOn = true")
        assertTrue(started >= 0)
        assertTrue(keepOn > started)
        // Only for a capture that started, not for the "Done" tap.
        assertTrue(keepOn > dialog.indexOf("return@setOnClickListener", started))
        assertTrue(keepOn < dialog.indexOf("startEnrollmentCapture(name"))
    }
}
