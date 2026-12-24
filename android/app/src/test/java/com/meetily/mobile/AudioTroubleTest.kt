package com.meetily.mobile

import com.meetily.mobile.data.RecordingSpace
import com.meetily.mobile.whisper.MeetingAudioWriter.Failure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * What a recording says once its audio cannot be saved, or may soon not be
 * (CaptureEnd, AudioNotice), and that RecordingService acts on it: a
 * Service cannot run on the JVM, so its wiring is pinned on the source, as
 * CapturePauseWiringTest does.
 */
class AudioTroubleTest {

    private fun moduleFile(path: String): File =
        listOf(path, "app/$path", "android/app/$path").map(::File).firstOrNull { it.exists() }
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }

    private fun source(name: String) =
        moduleFile("src/main/java/com/meetily/mobile/$name").readText()

    private val service by lazy { source("RecordingService.kt") }

    private fun function(signature: String, from: String = service): String =
        from.substringAfter(signature, "").substringBefore("\n    }\n")
            .also { assertTrue("no $signature", it.isNotEmpty()) }

    private val texts: Map<String, String> by lazy {
        listOf("strings_services.xml", "strings.xml").flatMap { file ->
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(moduleFile("src/main/res/values/$file"))
                .getElementsByTagName("string")
            (0 until nodes.length).map { nodes.item(it) as Element }
        }.associate { it.getAttribute("name") to it.textContent }
    }

    private fun text(id: Int): String {
        val name = R.string::class.java.fields.first { it.getInt(null) == id }.name
        return texts.getValue(name)
    }

    @Test
    fun theReasonIsTheOneTheWriterGave() {
        assertEquals(CaptureEnd.STORAGE_FULL, CaptureEnd.of(Failure.STORAGE_FULL, anyKept = true))
        assertEquals(CaptureEnd.NOT_SAVED, CaptureEnd.of(Failure.NOT_SAVED, anyKept = true))
        // An encoder that never opened leaves nothing: nothing is "kept".
        assertEquals(CaptureEnd.NOTHING_SAVED, CaptureEnd.of(Failure.NOT_SAVED, anyKept = false))
        assertEquals(
            CaptureEnd.STORAGE_FULL_NOTHING_SAVED,
            CaptureEnd.of(Failure.STORAGE_FULL, anyKept = false)
        )
        assertEquals(AudioNotice.AUDIO_LOST_FULL, AudioNotice.of(Failure.STORAGE_FULL))
        assertEquals(AudioNotice.AUDIO_LOST, AudioNotice.of(Failure.NOT_SAVED))
    }

    @Test
    fun whatIsStillInMemoryCountsAsKept() {
        // The first 8 s reach the file only with Finish, and on a full
        // phone so does the block that did not fit.
        val kept = service.substringAfter("private fun anyAudioKept(): Boolean =", "")
            .substringBefore("\n\n")
        assertTrue(kept, "AudioStore.exists(this, audioFileName)" in kept)
        assertTrue(kept, "|| audioWriter?.holdsAudio == true" in kept)
        assertEquals(
            2, Regex.fromLiteral("CaptureEnd.of(failure, anyAudioKept())").findAll(service).count()
        )
        assertEquals(2, Regex.fromLiteral("CaptureEnd.of(").findAll(service).count())
    }

    @Test
    fun aStoppedRecordingSaysSoAndWhatToDo() {
        for (end in CaptureEnd.entries) {
            assertTrue("$end", text(end.status).startsWith("Recording stopped"))
            assertTrue("$end", text(end.line).startsWith("Recording stopped"))
            assertTrue("$end", "tap Finish" in text(end.line))
            for (words in listOf(text(end.status), text(end.detail))) {
                assertTrue("$end", words.contains("tap Finish", ignoreCase = true))
            }
            val nothing = end == CaptureEnd.NOTHING_SAVED ||
                end == CaptureEnd.STORAGE_FULL_NOTHING_SAVED
            assertEquals("$end", !nothing, "is kept" in text(end.detail))
            assertEquals("$end", nothing, "nothing was recorded" in text(end.status))
        }
        for (end in listOf(CaptureEnd.STORAGE_FULL, CaptureEnd.STORAGE_FULL_NOTHING_SAVED)) {
            // The meeting itself needs room to be saved: space comes first.
            for (words in listOf(text(end.status), text(end.detail))) {
                assertTrue(words, "storage is full" in words)
                val asked = words.indexOf("Free up some space")
                assertTrue(words, asked in 0 until words.indexOf("tap Finish"))
            }
            assertTrue("storage full" in text(end.line))
        }
        assertTrue("could not be saved" in text(CaptureEnd.NOT_SAVED.status))
    }

    @Test
    fun onlyLostAudioCountsAsLostAndNothingSaysRecordingOverIt() {
        for (notice in AudioNotice.entries) {
            val lost = notice == AudioNotice.AUDIO_LOST || notice == AudioNotice.AUDIO_LOST_FULL
            assertEquals("$notice", lost, notice.audioLost)
            assertEquals("$notice", !lost, text(notice.status).startsWith("Recording"))
            assertEquals("$notice", !lost, text(notice.line).startsWith("Recording"))
            if (lost) assertTrue("$notice", "live words go on" in text(notice.status))
        }
        assertNull(AudioNotice.of(RecordingSpace.Level.ENOUGH))
        assertEquals(AudioNotice.SPACE_LOW, AudioNotice.of(RecordingSpace.Level.LOW))
        assertEquals(
            AudioNotice.SPACE_ALMOST_FULL, AudioNotice.of(RecordingSpace.Level.ALMOST_FULL)
        )
    }

    @Test
    fun theWritersReportsReachTheSessionTheyBelongTo() {
        val open = function("private fun openAudioWriter(): MeetingAudioWriter? = try {")
        assertTrue(open, "val session = meetingId" in open)
        assertTrue(open, "main.post { audioWriteFailed(session, failure) }" in open)
        assertTrue(open, "main.post { freeSpaceRead(session, bytes) }" in open)
        for (signature in listOf("private fun audioWriteFailed(", "private fun freeSpaceRead(")) {
            val body = function(signature)
            assertTrue(body, "if (!active || finishing || meetingId != session" in body)
        }
    }

    @Test
    fun aRecordingOfAudioAloneStopsWhenItsWriterGivesUp() {
        val failed = function("private fun audioWriteFailed(")
        assertTrue(failed, "captureStopped(session, CaptureEnd.of(failure, anyAudioKept()))" in failed)
        val stopped = function("private fun captureStopped(")
        // The state a dead source leaves: no clock, no Resume, only Finish.
        assertTrue(stopped, "captureEnd = end" in stopped)
        assertTrue(stopped, "paused = true" in stopped)
        assertTrue(stopped, "setStatus(Status.PAUSED, getString(end.status))" in stopped)
        // Here the source is alive, and has to be turned off.
        val source = stopped.indexOf("if (end != CaptureEnd.SOURCE) {")
        assertTrue(stopped, stopped.indexOf("whisperRecorder?.pause()") > source && source > 0)
        assertTrue(stopped, stopped.indexOf("releaseProjection()") > source)
        // Which the recorder then reports as a dead source: too late to say so.
        val first = stopped.indexOf("if (captureEnded || deviceAudioEnded) return")
        assertTrue(stopped, first in 0 until stopped.indexOf("onDeviceAudioEnded()"))
        val ended = function("private fun onDeviceAudioEnded() {")
        assertTrue(ended, "deviceAudioEnded || captureEnded) return" in ended)
        val notification = service.substringAfter("NotificationLine.CAPTURE_ENDED -> {", "")
            .substringBefore("NotificationLine.PAUSED ->")
        assertTrue(notification, "getString(end.line)" in notification)
        assertTrue(notification, "getString(end.detail)" in notification)
    }

    @Test
    fun liveWordsGoOnWithoutTrustingTheFile() {
        val failed = function("private fun audioWriteFailed(")
        val detach = failed.indexOf("if (liveWhisper && whisperRecorder?.detachFrameSink() == true) {")
        val stop = failed.indexOf("captureStopped(")
        val live = failed.substring(detach, stop)
        assertTrue(failed, detach in 0 until stop)
        // Finish, its watchdog and the work after it all go by audioFileName:
        // null, they never replace live words with a file that ends early.
        val kept = live.indexOf("partialAudioName = audioFileName")
        assertTrue(live, kept in 0 until live.indexOf("audioFileName = null"))
        assertTrue(live, "tellAboutAudio(AudioNotice.of(failure))" in live)
        assertTrue(live, "return" in live)
        // The meeting still names what was saved, and Discard still finds it.
        assertTrue("audioFile = audioFileName ?: partialAudioName," in service)
        assertTrue("AudioStore.delete(this, partialAudioName)" in function("fun discard() {"))
        val start = function("private fun startSessionIfNeeded(")
        assertTrue("partialAudioName = null" in start && "audioNotice = null" in start)
        // Left at ALMOST_FULL, the next session would never be warned.
        assertTrue("spaceLevel = RecordingSpace.Level.ENOUGH" in start)
        // The call has to reach the rule that live never stops for the sake
        // of a file that is no longer written (LiveBacklogTest).
        val recorder = source("whisper/WhisperRecorder.kt")
        assertTrue("fun detachFrameSink(): Boolean = backlog.audioLost()" in recorder)
        assertTrue("val liveSuspended: Boolean get() = backlog.suspended" in recorder)
        assertTrue(
            "backlog.admits(queuedSamples.get(), audio.size)" in
                function("private fun submitChunk(", recorder)
        )
    }

    @Test
    fun aDiscardEndsTheWriterBeforeItsFileIsDeleted() {
        val discard = function("fun discard() {")
        val writer = discard.indexOf("audioWriter?.abandon()")
        assertTrue(discard, writer in 0 until discard.indexOf("teardownEngines()"))
        assertTrue(discard, writer < discard.indexOf("AudioStore.delete(this, audioFileName)"))
    }

    @Test
    fun aLiveModelThatFailsAfterTheAudioDidLeavesNothingRecording() {
        val failed = function("private fun liveModelFailed(")
        val back = failed.indexOf("audioFileName = partialAudioName")
        val check = failed.indexOf("if (lost != null || audioWriter == null) {")
        val stop = failed.indexOf("captureStopped(")
        val claims = failed.indexOf("R.string.services_live_model_failed")
        assertTrue(failed, back in 0 until check && check < stop && stop < claims)
        assertTrue(failed, "return" in failed.substring(stop, claims))
    }

    @Test
    fun aLiveModelThatFailsOnAPhoneShortOfSpaceSaysBoth() {
        val failed = function("private fun liveModelFailed(")
        // From nothing said, or a level already said at the start is not
        // said again for the file opened now.
        val opened = failed.substringAfter("openAudioWriter()?.let { writer ->", "")
            .substringBefore("\n            }\n")
        val level = opened.indexOf("spaceLevel = RecordingSpace.Level.ENOUGH")
        assertTrue(opened, opened.indexOf("audioNotice = null") in 0 until level)
        assertTrue(opened, level < opened.indexOf("freeSpaceRead(session, freeAudioSpace())"))
        // The model's sentence first, then the one about space.
        val said = failed.substringAfterLast("setStatus(", "")
        val model = said.indexOf("getString(R.string.services_live_model_failed, modelName)")
        assertTrue(said, "listOfNotNull(" in said && ".joinToString(\" \")" in said)
        assertTrue(said, model in 0 until said.indexOf("audioNotice?.let { getString(it.status) }"))
    }

    @Test
    fun aRecordingThatCouldSaveNothingIsNotStarted() {
        val start = function("private fun finishStartWhisper(")
        val look = start.indexOf("RecordingSpace.mayStart(free, audioOnly = mustKeepAudio)")
        val space = start.indexOf("refuseStart(R.string.services_start_refused_space)")
        val open = start.indexOf("if (openAudioWriter() == null) {")
        val audio = start.indexOf("refuseStart(R.string.services_start_refused_audio)")
        val capture = start.indexOf("whisperRecorder = WhisperRecorder(")
        assertTrue("$look $space $open $audio $capture", look in 0 until space && space < open)
        assertTrue("$look $space $open $audio $capture", open < audio && audio < capture)
        for (at in listOf(space, audio)) {
            assertTrue(start.substring(at).substringAfter("\n").trimStart().startsWith("return"))
        }
        val refuse = function("private fun refuseStart(")
        val gone = refuse.indexOf("discard()")
        assertTrue(refuse, gone in 0 until refuse.indexOf("onStartRefused("))
        // The screen says why and closes: it has no session to show.
        val screen = function("override fun onStartRefused(", source("RecordingActivity.kt"))
        assertTrue(screen, "setMessage(message)" in screen)
        assertTrue(screen, "setOnDismissListener { finish() }" in screen)
    }

    @Test
    fun theHomeScreenDoesNotSayRecordingOverACaptureThatEnded() {
        for (signature in listOf("private fun captureStopped(", "private fun onDeviceAudioEnded() {")) {
            assertTrue(signature, "\n        captureOver = true\n" in function(signature))
        }
        val home = source("MainActivity.kt").substringAfter("orbCaption.setText(\n", "")
            .substringBefore("\n        )\n")
        val stopped = home.indexOf("RecordingService.captureOver -> R.string.orb_stopped_caption")
        val running = home.indexOf("RecordingService.isRunning -> R.string.orb_recording_caption")
        assertTrue(home, stopped in 0 until running)
        assertEquals("Recording stopped — tap to return", text(R.string.orb_stopped_caption))
        assertEquals("Recording — tap to return", text(R.string.orb_recording_caption))
    }

    @Test
    fun aSessionThatStartsOrEndsHasNotStoppedRecording() {
        val over = RecordingService::class.java.getDeclaredField("captureOver")
            .apply { isAccessible = true }
        try {
            RecordingService.isRunning = true
            over.setBoolean(null, true)
            // Asked to start again, as from the tile, over a running session.
            RecordingService.isRunning = true
            assertTrue(RecordingService.captureOver)
            RecordingService.isRunning = false
            assertFalse(RecordingService.captureOver)
            over.setBoolean(null, true)
            RecordingService.isRunning = true
            assertFalse(RecordingService.captureOver)
        } finally {
            RecordingService.isRunning = false
        }
    }

    /** The full phone's message asks for free space before Finish. */
    @Test
    fun unusedModelsCanBeDeletedOnceTheRecordingHasStopped() {
        val over = RecordingService::class.java.getDeclaredField("captureOver")
            .apply { isAccessible = true }
        try {
            assertFalse(StorageScan.modelsBusy())
            RecordingService.isRunning = true
            assertTrue(StorageScan.modelsBusy())
            over.setBoolean(null, true)
            assertFalse(StorageScan.modelsBusy())
        } finally {
            RecordingService.isRunning = false
        }
    }

    @Test
    fun theWarningTakesThePlaceOfRecordingUntilItIsTakenBack() {
        // A chunk's status change and the microphone's recovery both write
        // the line again from here.
        val normal = service.substringAfter("private fun normalListeningText(): String = getString(")
            .substringBefore("\n    )\n")
        assertTrue(normal, normal.trimStart().startsWith("audioNotice?.status ?:"))
        val key = service.substringAfter("private fun notificationKey(): NotificationKey =")
            .substringBefore("\n\n")
        assertTrue(key, "audioNotice" in key)
        val space = function("private fun freeSpaceRead(")
        assertTrue(space, "RecordingSpace.whileRecording(spaceLevel, bytes)" in space)
        assertTrue(space, "if (level == spaceLevel) return" in space)
        val lost = space.indexOf("if (audioNotice?.audioLost == true) return")
        assertTrue(space, lost in 0 until space.indexOf("spaceLevel = level"))
        assertFalse(space, "whisperRecorder" in space)
    }
}
