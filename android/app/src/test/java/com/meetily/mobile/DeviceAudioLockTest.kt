package com.meetily.mobile

import com.meetily.mobile.DeviceAudioLock.NotificationLine
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Device-audio capture and the lock screen: when the warning is shown, what
 * the ongoing notification says once Android has ended the capture, and what
 * it says on a lock screen that hides notification contents.
 */
class DeviceAudioLockTest {

    private fun line(
        paused: Boolean = false,
        micWarned: Boolean = false,
        deviceAudio: Boolean = false,
        ended: Boolean = false,
        sdk: Int = 35
    ) = DeviceAudioLock.notificationLine(paused, micWarned, deviceAudio, ended, sdk)

    @Test
    fun theWarningStartsAtAndroid15() {
        // QPR1 cannot be detected, so all of API 35 counts; below it a locked
        // screen leaves the projection running and there is nothing to say.
        assertFalse(DeviceAudioLock.shouldWarnBeforeConsent(29, dismissed = false))
        assertFalse(DeviceAudioLock.shouldWarnBeforeConsent(34, dismissed = false))
        assertTrue(DeviceAudioLock.shouldWarnBeforeConsent(35, dismissed = false))
        assertTrue(DeviceAudioLock.shouldWarnBeforeConsent(36, dismissed = false))
    }

    @Test
    fun dontShowAgainSilencesItForGood() {
        assertFalse(DeviceAudioLock.shouldWarnBeforeConsent(35, dismissed = true))
        assertFalse(DeviceAudioLock.shouldWarnBeforeConsent(36, dismissed = true))
    }

    @Test
    fun anEndedCaptureIsNeverReportedAsPausedOrRecording() {
        // Paused would come with a Resume button that can resume nothing.
        assertEquals(
            NotificationLine.DEVICE_AUDIO_ENDED,
            line(paused = true, deviceAudio = true, ended = true)
        )
        assertEquals(
            NotificationLine.DEVICE_AUDIO_ENDED,
            line(paused = false, deviceAudio = true, ended = true)
        )
    }

    @Test
    fun aLiveDeviceAudioSessionSaysToKeepTheScreenUnlocked() {
        assertEquals(NotificationLine.DEVICE_AUDIO_LIVE, line(deviceAudio = true, sdk = 35))
        assertEquals(NotificationLine.DEVICE_AUDIO_LIVE, line(deviceAudio = true, sdk = 36))
    }

    @Test
    fun belowAndroid15TheDeviceAudioLineIsTheOrdinaryOne() {
        assertEquals(NotificationLine.RECORDING, line(deviceAudio = true, sdk = 34))
    }

    @Test
    fun aMicrophoneSessionKeepsItsExistingLines() {
        assertEquals(NotificationLine.RECORDING, line())
        assertEquals(NotificationLine.PAUSED, line(paused = true))
        assertEquals(NotificationLine.MIC_NO_SIGNAL, line(micWarned = true))
        // A user pause still reads as a pause, warning or not.
        assertEquals(NotificationLine.PAUSED, line(paused = true, micWarned = true))
    }

    @Test
    fun theLockIsBlamedOnlyWhereLockingEndsTheCapture() {
        // Below Android 15 the projection survives a locked screen, so
        // naming it as the cause would point the user at the wrong thing.
        assertEquals(R.string.devaudio_status_ended_pre35, DeviceAudioLock.endedStatusRes(29))
        assertEquals(R.string.devaudio_status_ended_pre35, DeviceAudioLock.endedStatusRes(34))
        assertEquals(R.string.status_device_audio_ended, DeviceAudioLock.endedStatusRes(35))
        assertEquals(
            R.string.devaudio_notif_ended_detail_pre35, DeviceAudioLock.endedDetailRes(34)
        )
        assertEquals(R.string.devaudio_notif_ended_detail, DeviceAudioLock.endedDetailRes(35))
    }

    @Test
    fun aUserPauseOnDeviceAudioIsStillAPause() {
        // Until Android ends it, a paused device-audio session can resume.
        assertEquals(NotificationLine.PAUSED, line(paused = true, deviceAudio = true))
    }

    @Test
    fun aMicrophoneCaptureThatStoppedIsNeverReportedAsRecording() {
        // The capture ending holds the session paused; the line says it
        // ended, not "Paused" with a Resume that would record nothing, and
        // never "Recording in progress" over a dead microphone.
        fun ended(paused: Boolean = true, micWarned: Boolean = false) =
            DeviceAudioLock.notificationLine(
                paused, micWarned, deviceAudio = false, deviceAudioEnded = false, sdkInt = 35,
                captureEnded = true
            )
        assertEquals(NotificationLine.CAPTURE_ENDED, ended())
        assertEquals(NotificationLine.CAPTURE_ENDED, ended(paused = false, micWarned = true))
        assertTrue(NotificationLine.CAPTURE_ENDED.ended)
        assertTrue(NotificationLine.DEVICE_AUDIO_ENDED.ended)
        for (line in NotificationLine.entries) {
            if (line != NotificationLine.CAPTURE_ENDED && line != NotificationLine.DEVICE_AUDIO_ENDED) {
                assertFalse("$line", line.ended)
            }
        }
        // Device audio ending says why in its own words.
        assertEquals(
            NotificationLine.DEVICE_AUDIO_ENDED,
            DeviceAudioLock.notificationLine(
                paused = true, micWarned = false, deviceAudio = true, deviceAudioEnded = true,
                sdkInt = 35, captureEnded = true
            )
        )
    }

    // --- A lock screen that hides notification contents ---------------------------

    @Test
    fun aPausedRecordingSaysSoWhereContentsAreHidden() {
        // The microphone is off during a pause: "Recording in progress" would
        // contradict Android's own indicator.
        assertEquals(
            R.string.notif_recording_paused,
            DeviceAudioLock.publicTitleRes(NotificationLine.PAUSED, finishing = false)
        )
    }

    @Test
    fun onlyAPauseIsCalledOneThere() {
        fun title(line: NotificationLine) = DeviceAudioLock.publicTitleRes(line, finishing = false)
        assertEquals(R.string.notif_recording, title(NotificationLine.RECORDING))
        assertEquals(R.string.notif_recording, title(NotificationLine.DEVICE_AUDIO_LIVE))
        // Still recording: a quiet room can look like a dead microphone.
        assertEquals(R.string.notif_recording, title(NotificationLine.MIC_NO_SIGNAL))
        // Nothing can be resumed after these.
        assertEquals(
            R.string.devaudio_notif_ended_public, title(NotificationLine.DEVICE_AUDIO_ENDED)
        )
        assertEquals(
            R.string.services_notif_capture_ended_public, title(NotificationLine.CAPTURE_ENDED)
        )
    }

    @Test
    fun savingIsSaidThereWhateverTheLineWas() {
        // Finish can be tapped during a pause.
        for (line in NotificationLine.entries) {
            assertEquals(
                "$line", R.string.status_finishing,
                DeviceAudioLock.publicTitleRes(line, finishing = true)
            )
        }
    }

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

    /** What builds the version for such a lock screen that is called [name]. */
    private fun version(name: String): String {
        val service = source("RecordingService.kt")
        val header = "private fun $name("
        assertTrue(header, header in service)
        return service.substringAfter(header).substringBefore("\n    private fun ")
    }

    @Test
    fun everyLockScreenVersionTakesItsWordsFromThere() {
        // The whole line, so that nothing is added to them.
        val title = ".setContentTitle(getString(publicTitleRes(line)))\n"
        val words = mapOf(
            "classicPublicVersion" to title,
            "livePublicVersion" to title,
            "publicContentView" to "else getString(publicTitleRes(line))\n"
        )
        for ((name, line) in words) {
            val version = version(name)
            assertTrue(version, line in version)
            // No words of its own, nor the pause a second time under the title.
            assertFalse(version, "R.string.notif_recording" in version)
            assertFalse(version, "R.string.status_paused" in version)
            // Nor the meeting's name, which the full notification shows.
            assertFalse(version, Regex("\\btitle\\b").containsMatchIn(version))
        }
        val service = source("RecordingService.kt")
        assertTrue("DeviceAudioLock.publicTitleRes(line, finishing)" in service)
        assertTrue(".setContentTitle(title.ifBlank {" in service)
    }

    @Test
    fun aMarkIsAnsweredThereToo() {
        val answered = "if (markOffered && confirmation != null) "
        val live = version("livePublicVersion")
        assertTrue(live, "${answered}builder.setContentText(confirmation)\n" in live)
        // The classic one, whose content view this is.
        val content = version("publicContentView")
        assertTrue(content, "${answered}confirmation\n" in content)
    }

    @Test
    fun theClockRunsThereOnlyWhileSomethingIsRecorded() {
        val live = version("livePublicVersion")
        val recording = live.indexOf("if (!ended && !paused && !finishing) {\n")
        assertTrue(live, recording >= 0)
        assertTrue(live, live.indexOf("builder.setUsesChronometer(true)\n") > recording)
        assertEquals(live, 1, live.split("setUsesChronometer(").size - 1)
    }
}
