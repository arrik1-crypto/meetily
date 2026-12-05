package com.meetily.mobile

import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Keep meeting audio" off, in the default audio-only mode: the recording
 * has to be made so it can be transcribed, and was then kept for good. It
 * now goes once its transcript exists, and only then.
 */
class UnkeptAudioTest {

    private fun transcribed(
        words: Boolean = true,
        resumeMs: Long? = null,
        audio: String? = "rec.aac"
    ) = Meeting(id = "m", title = "Meeting", createdAtMs = 0L).apply {
        if (words) segments.add(TranscriptSegment(timestampMs = 0L, text = "hello", audioMs = 0L))
        transcriptResumeMs = resumeMs
        audioFile = audio
    }

    @Test
    fun aMarkedRecordingGoesOnceItsTranscriptIsComplete() {
        assertEquals(
            UnkeptAudio.Outcome.REMOVE,
            UnkeptAudio.decide(keepAudioNow = false, meeting = transcribed())
        )
    }

    @Test
    fun keepMeetingAudioTurnedBackOnBeforeTheTranscriptKeepsTheRecording() {
        // Marked when it was recorded with the switch off, transcribed hours
        // later (on the charger) after the user turned it back on: the
        // recording is kept for good and no longer marked, even though it
        // would otherwise go now.
        assertEquals(
            UnkeptAudio.Outcome.KEEP,
            UnkeptAudio.decide(keepAudioNow = true, meeting = transcribed())
        )
        // Decided from the switch alone, before the meeting is read.
        assertEquals(
            UnkeptAudio.Outcome.KEEP,
            UnkeptAudio.decide(keepAudioNow = true, meeting = null)
        )
    }

    @Test
    fun aRecordingWithoutWordsStays() {
        // A pass that heard nothing: the recording is all the meeting has.
        assertEquals(
            UnkeptAudio.Outcome.LEAVE,
            UnkeptAudio.decide(keepAudioNow = false, meeting = transcribed(words = false))
        )
    }

    @Test
    fun anUnfinishedTranscriptKeepsItsRecording() {
        // Without the audio the rest could never be transcribed.
        assertEquals(
            UnkeptAudio.Outcome.LEAVE,
            UnkeptAudio.decide(keepAudioNow = false, meeting = transcribed(resumeMs = 60_000L))
        )
    }

    @Test
    fun nothingToRemoveIsNotARemoval() {
        assertEquals(
            UnkeptAudio.Outcome.LEAVE,
            UnkeptAudio.decide(keepAudioNow = false, meeting = transcribed(audio = null))
        )
        // Deleted while its transcript ran.
        assertEquals(
            UnkeptAudio.Outcome.LEAVE,
            UnkeptAudio.decide(keepAudioNow = false, meeting = null)
        )
    }

    @Test
    fun wantsFirstTranscriptNeedsBothAudioAndAModel() {
        // The rule RecordingService.queueFirstTranscript applies at Finish,
        // on swipe-away and for a recording an interrupted session left
        // behind: with no live words, or live words that stop short of the
        // meeting. Only the rule is tested here; the queuing itself is
        // private Service code, covered by DEVICE_TEST_PLAN.md P1-9c and
        // P1-11a.
        assertTrue(RecordingService.wantsFirstTranscript(audioExists = true, modelReady = true))
        // No audio (or an empty file), or no model to run: nothing is queued.
        assertFalse(RecordingService.wantsFirstTranscript(audioExists = false, modelReady = true))
        assertFalse(RecordingService.wantsFirstTranscript(audioExists = true, modelReady = false))
    }

    @Test
    fun aLaterLookRemovesOnlyARecordingThatIsDueAndFree() {
        for (due in listOf(false, true)) for (inLibrary in listOf(false, true))
            for (inTrash in listOf(false, true)) for (blocked in listOf(false, true)) {
                val expected = when {
                    !inLibrary && !inTrash -> UnkeptAudio.Recheck.FORGET
                    !inLibrary -> UnkeptAudio.Recheck.WAIT
                    due && !blocked -> UnkeptAudio.Recheck.REMOVE
                    else -> UnkeptAudio.Recheck.WAIT
                }
                val got = UnkeptAudio.recheck(due, inLibrary, inTrash, blocked)
                assertEquals("due=$due library=$inLibrary trash=$inTrash blocked=$blocked", expected, got)
                if (!due) assertTrue(got != UnkeptAudio.Recheck.REMOVE)
            }
    }

    @Test
    fun aMeetingInRecentlyDeletedOrBusyWaits() {
        assertEquals(UnkeptAudio.Recheck.WAIT, UnkeptAudio.recheck(true, false, true, false))
        assertEquals(UnkeptAudio.Recheck.WAIT, UnkeptAudio.recheck(true, true, false, true))
        assertEquals(UnkeptAudio.Recheck.FORGET, UnkeptAudio.recheck(true, false, false, false))
    }

    @Test
    fun aTranscriptThatEndedWithAWarningKeepsItsRecordingAtTheNextStart() {
        // Words, no resume point and audio: what a first transcript that
        // ended with a warning leaves. Removing at its end would say REMOVE,
        // but it was never made due, so a later look leaves it.
        assertEquals(
            UnkeptAudio.Outcome.REMOVE,
            UnkeptAudio.decide(keepAudioNow = false, meeting = transcribed())
        )
        assertEquals(
            UnkeptAudio.Recheck.WAIT,
            UnkeptAudio.recheck(due = false, inLibrary = true, inTrash = false, blocked = false)
        )
    }
}
