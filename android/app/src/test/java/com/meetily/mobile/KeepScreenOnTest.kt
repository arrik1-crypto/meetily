package com.meetily.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * When the recording screen holds the display on: a test for each state a
 * session can be in, and that RecordingActivity asks in each of them.
 */
class KeepScreenOnTest {

    private fun wanted(
        active: Boolean = true,
        finishing: Boolean = false,
        captureOver: Boolean = false,
        deviceAudio: Boolean = false,
        liveWords: Boolean = false,
        paused: Boolean = false
    ) = KeepScreenOn.wanted(active, finishing, captureOver, deviceAudio, liveWords, paused)

    @Test
    fun theDefaultMicrophoneRecordingLetsTheScreenGoOff() {
        assertFalse(wanted())
    }

    @Test
    fun deviceAudioHoldsItOnWithOrWithoutLiveWords() {
        assertTrue(wanted(deviceAudio = true))
        assertTrue(wanted(deviceAudio = true, liveWords = true))
    }

    @Test
    fun deviceAudioHoldsItOnInAPauseToo() {
        // The projection stays granted for Resume, and a lock ends it.
        assertTrue(wanted(deviceAudio = true, paused = true))
    }

    @Test
    fun liveWordsHoldItOnOnlyWhileTheyArrive() {
        assertTrue(wanted(liveWords = true))
        assertFalse(wanted(liveWords = true, paused = true))
    }

    @Test
    fun aPausedMicrophoneRecordingLetsItGoOff() {
        assertFalse(wanted(paused = true))
    }

    @Test
    fun aCaptureThatIsOverLetsItGoOffWhateverItWas() {
        assertFalse(wanted(captureOver = true, deviceAudio = true, paused = true))
        assertFalse(wanted(captureOver = true, liveWords = true, paused = true))
    }

    @Test
    fun savingLetsItGoOff() {
        assertFalse(wanted(finishing = true, deviceAudio = true))
        assertFalse(wanted(finishing = true, liveWords = true))
    }

    @Test
    fun withNoSessionItIsNeverHeldOn() {
        // Refused, finished, or not started yet, whatever is left set.
        assertFalse(wanted(active = false, deviceAudio = true, liveWords = true))
    }

    private fun source(name: String): String {
        val path = "src/main/java/com/meetily/mobile/$name"
        return listOf(path, "app/$path", "android/app/$path").map(::File)
            .firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    private fun function(source: String, signature: String): String =
        source.substringAfter(signature, "").substringBefore("\n    }\n")
            .also { assertTrue("no $signature", it.isNotEmpty()) }

    @Test
    fun theScreenAsksWhereverTheStateChanges() {
        val screen = source("RecordingActivity.kt")
        for (signature in listOf(
            "private fun attachExistingSession(", "override fun onCaptureMode(",
            "override fun onStatus(", "override fun onStartRefused(", "override fun onStart()"
        )) {
            assertTrue(signature, "applyKeepScreenOn()" in function(screen, signature))
        }
        val gone = screen.substringAfter("override fun onServiceDisconnected(")
            .substringBefore("\n        }\n")
        assertTrue(gone, gone.indexOf("applyKeepScreenOn()") > gone.indexOf("service = null"))
        // In one place, both ways, and from the service's own state: what
        // the screen was opened with says nothing about the session it shows.
        val apply = function(screen, "private fun applyKeepScreenOn()")
        assertTrue(apply, "KeepScreenOn.wanted(" in apply)
        assertTrue(apply, "svc.capturesDeviceAudio()" in apply && "svc.showsLiveWords()" in apply)
        assertFalse(apply, "deviceAudioRequested" in apply)
        assertEquals(2, Regex("FLAG_KEEP_SCREEN_ON").findAll(screen).count())
        assertTrue(apply, "window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)" in apply)
        assertTrue(apply, "window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)" in apply)
    }

    /** The screen may go off now, so it says that this ends nothing, where that is so. */
    @Test
    fun theNoteSaysTheScreenMayGoOffOnlyForTheMicrophone() {
        val screen = source("RecordingActivity.kt")
        val mode = function(screen, "private fun applyCaptureMode(")
        assertTrue(mode, "service?.capturesDeviceAudio() ?: deviceAudioRequested" in mode)
        assertTrue(
            mode,
            "if (deviceAudio) R.string.device_audio_only_note else R.string.audio_only_note" in mode
        )
        // One opened from the notification knows the session by its service
        // alone, and asks as it attaches.
        assertTrue("applyCaptureMode(svc.capturesAudioOnly())" in
            function(screen, "private fun attachExistingSession("))
        // A capture that has ended keeps the note that says so.
        for (signature in listOf("private fun attachExistingSession(", "override fun onCaptureMode(")) {
            val body = function(screen, signature)
            val note = body.indexOf("applyCaptureMode(")
            assertTrue(body, note in 0 until body.indexOf("applyDeviceAudioEndedUi()"))
        }
        val texts = listOf("", "app/", "android/app/")
            .map { File(it + "src/main/res/values/strings.xml") }.first { it.exists() }.readText()
        val microphone = texts.substringAfter("<string name=\"audio_only_note\">").substringBefore("<")
        val device = texts.substringAfter("<string name=\"device_audio_only_note\">").substringBefore("<")
        assertTrue(microphone, "while the screen is off" in microphone)
        assertFalse(device, "screen" in device)
        assertTrue(device, device.startsWith("Recording device audio."))
        assertEquals(microphone.substringAfter(". "), device.substringAfter(". "))
    }

    @Test
    fun theServiceSaysWhatTheSessionReallyCaptures() {
        val service = source("RecordingService.kt")
        assertTrue("fun capturesDeviceAudio(): Boolean = active && deviceAudioMode" in service)
        val words = service.substringAfter("fun showsLiveWords(): Boolean =", "")
            .substringBefore("\n\n")
        // Not once they have fallen behind and stopped, nor with no recognizer.
        assertTrue(words, "!capturesAudioOnly()" in words)
        assertTrue(words, "whisperRecorder?.liveSuspended != true" in words)
        assertTrue(words, "status != Status.UNAVAILABLE" in words)
    }
}
