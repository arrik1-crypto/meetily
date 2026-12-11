package com.meetily.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * WhisperRecorder and RecordingService use [com.meetily.mobile.whisper.CapturePause]
 * as designed. They cannot run on the JVM (AudioRecord), so the wiring is
 * pinned on the source, as EnrollmentCaptureTest does for Settings.
 */
class CapturePauseWiringTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun source(name: String): String {
        val path = "src/main/java/com/meetily/mobile/$name"
        val candidates = listOf(path, "app/$path", "android/app/$path")
        return candidates.map(::File).firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    private val recorder by lazy { source("whisper/WhisperRecorder.kt") }

    private fun body(source: String, signature: String): String =
        source.substringAfter(signature, "").substringBefore("\n    fun ")

    @Test
    fun theLoopAsksBeforeItsOnlyRead() {
        assertEquals(1, Regex("""record\.read\(""").findAll(recorder).count())
        val ask = recorder.indexOf("when (capture.next())")
        val read = recorder.indexOf("record.read(")
        assertTrue(ask in 0 until read)
        // The paused flag is gone: the state machine is the only one.
        assertFalse(Regex("""var paused\b""").containsMatchIn(recorder))
        assertTrue("if (capture.pauseRequested)" in recorder)
    }

    /** The text of one step's branch in the read loop, from [from] to [to]. */
    private fun branch(from: String, to: String): String =
        recorder.substringAfter(from, "").substringBefore(to, "")

    /**
     * The branch's last statement is `continue`, as deep as its first one,
     * so no path through it falls through to the read.
     */
    private fun endsWithContinue(branch: String): Boolean {
        val lines = branch.substringAfter("\n", "")
            .trimEnd { it.isWhitespace() || it == '}' }
            .lines().filter { it.isNotBlank() }
        val depth = { line: String -> line.length - line.trimStart().length }
        val last = lines.lastOrNull() ?: return false
        return last.trim() == "continue" && depth(last) == depth(lines.first())
    }

    @Test
    fun everyStepButReadGoesBackToAskBeforeAnyRead() {
        // A read after a stop, a wait or a failed start meets a stopped
        // record: it returns nothing at once, and enough of those end the
        // recording as a dead source.
        val stop = branch("CapturePause.Step.STOP ->", "CapturePause.Step.WAIT ->")
        val wait = branch("CapturePause.Step.WAIT ->", "CapturePause.Step.START ->")
        val start = branch("CapturePause.Step.START ->", "val n = record.read(")
        assertTrue("STOP falls through to a read: $stop", endsWithContinue(stop))
        assertTrue("WAIT falls through to a read: $wait", endsWithContinue(wait))
        assertTrue("START falls through to a read: $start", endsWithContinue(start))
    }

    @Test
    fun aPausedLoopSleepsBetweenLooksAndRetries() {
        val wait = branch("CapturePause.Step.WAIT ->", "CapturePause.Step.START ->")
        assertTrue(wait, "capture.await(CapturePause.WAIT_MS)" in wait)
        val start = branch("CapturePause.Step.START ->", "val n = record.read(")
        assertTrue(start, "capture.await(CapturePause.RETRY_MS)" in start)
    }

    @Test
    fun theRestartLooksThePreferredInputUpAgain() {
        val restart = branch("private fun restart(record: AudioRecord): Boolean {", "\n    }\n")
        assertTrue(restart, "findPreferredDevice?.invoke()" in restart)
        assertTrue(restart, "record.preferredDevice = wanted" in restart)
    }

    @Test
    fun finishAndDestroyWakeAPausedLoop() {
        for (signature in listOf("fun finish(onComplete: () -> Unit) {", "fun destroy() {")) {
            val b = body(recorder, signature)
            val stop = b.indexOf("running = false")
            val wake = b.indexOf("capture.end()")
            assertTrue("$signature: $stop $wake", stop >= 0 && wake > stop)
        }
    }

    @Test
    fun theServiceHearsOfAFailedResumeAndFindsTheInputAgain() {
        val service = source("RecordingService.kt")
        assertTrue("onResumeFailed = { main.post { resumeFailed(session) } }" in service)
        assertTrue("findPreferredDevice = { CaptureTuning.findPreferred(this, micDevice) }" in service)
    }

    @Test
    fun theLoopKeepsTheFlushTheGateGapAndTheFailureReport() {
        val stop = recorder.substringAfter("CapturePause.Step.STOP ->", "")
            .substringBefore("CapturePause.Step.WAIT ->")
        val flush = stop.indexOf("cutChunk()")
        val halt = stop.indexOf("record.stop()")
        assertTrue("STOP flushes before it stops", flush >= 0 && flush < halt)
        assertTrue("STOP reports the stop", stop.indexOf("capture.stopped(System.nanoTime())") > halt)
        val start = recorder.substringAfter("CapturePause.Step.START ->", "")
            .substringBefore("val n = record.read(")
        assertTrue("pausedSamples += capture.started(" in start)
        assertTrue("emptyReads = 0" in start)
        assertTrue("onResumeFailed?.invoke()" in start)
        assertTrue("CapturePause(stopsCapture = recordFactory == null)" in recorder)
        assertTrue("record.recordingState == AudioRecord.RECORDSTATE_RECORDING" in recorder)
    }

    @Test
    fun aFailedResumePausesTheSessionAndTheRecorder() {
        val body = source("RecordingService.kt")
            .substringAfter("private fun resumeFailed(session: String) {", "")
            .substringBefore("\n    }\n")
        assertTrue("paused = true" in body)
        assertTrue("whisperRecorder?.pause()" in body)
        assertTrue("R.string.services_resume_failed_status" in body)
    }

    @Test
    fun theRecorderSaysWhenTheAudioFlowsAgain() {
        // Read once the restart has succeeded (started and recording), and
        // reported only then.
        val start = recorder.substringAfter("CapturePause.Step.START ->", "")
            .substringBefore("val n = record.read(")
        val restarted = start.indexOf("if (restart(record)) {")
        val clock = start.indexOf("val audioAtMs = SystemClock.elapsedRealtime()")
        val report = start.indexOf("onResumed?.invoke(audioAtMs)")
        val failed = start.indexOf("} else if (capture.startFailed()")
        assertTrue("$restarted $clock $report $failed", restarted in 0 until clock)
        assertTrue("$restarted $clock $report $failed", report in clock until failed)
    }

    @Test
    fun theServiceMovesTheClockOnlyForTheSessionStillRunning() {
        val service = source("RecordingService.kt")
        assertTrue(
            "onResumed = { audioAtMs -> main.post { captureResumed(session, audioAtMs) } }" in service
        )
        val body = service
            .substringAfter("private fun captureResumed(session: String, audioAtMs: Long) {", "")
            .substringBefore("\n    }\n")
        assertTrue(body, "if (!active || finishing || meetingId != session || paused) return" in body)
        assertTrue(body, "lastResumeAt = CapturePause.clockStart(lastResumeAt, audioAtMs)" in body)
    }
}
