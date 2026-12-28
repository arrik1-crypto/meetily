package com.meetily.mobile

import android.content.Context
import android.content.ContextWrapper
import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.data.AudioStore
import com.meetily.mobile.data.JobQueue
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.OpenMeetings
import com.meetily.mobile.data.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * "Keep meeting audio" off, in the default audio-only mode: the recording
 * has to be made so it can be transcribed, and was then kept for good. It
 * now goes once its transcript exists, and only then. One left over because
 * that transcript stopped part-way is asked about once the user has
 * accepted an accuracy check of it.
 */
class UnkeptAudioTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** A phone with its settings in memory, and its meetings and recordings in [folder]. */
    private val phone by lazy {
        val settings = FakeContext()
        object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = folder.root
            override fun getCacheDir(): File? = null
            override fun getSharedPreferences(name: String, mode: Int) = settings.getSharedPreferences(name, mode)
        }
    }

    private val store by lazy { MeetingStore(phone) }

    private fun keepMeetingAudio(on: Boolean) {
        AppSettings(phone).saveAudio = on
    }

    /** What is noted of the meetings on the phone: those marked, and those of them that are due. */
    private fun noted(): Pair<Set<String>, Set<String>> {
        val notes = phone.getSharedPreferences("unkept_audio", 0)
        return notes.getStringSet("ids", null).orEmpty() to notes.getStringSet("due", null).orEmpty()
    }

    private val marked = setOf("m") to emptySet<String>()
    private val due = setOf("m") to setOf("m")
    private val ordinary = emptySet<String>() to emptySet<String>()

    /** [meeting] as it is once a check of it was accepted: stored, marked, its recording there. */
    private fun leftOver(meeting: Meeting = transcribed()): Meeting {
        keepMeetingAudio(false)
        UnkeptAudio.mark(phone, "m")
        assertTrue(store.save(meeting))
        meeting.audioFile?.let { AudioStore.fileFor(phone, it).writeText("sound") }
        return meeting
    }

    private fun assertRecordingIsThere() {
        assertEquals("rec.aac", store.load("m")!!.audioFile)
        assertEquals("sound", AudioStore.fileFor(phone, "rec.aac").readText())
    }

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

    // --- After an accepted accuracy check -----------------------------------

    @Test
    fun aLeftOverRecordingIsAskedAboutUntilThatIsAnswered() {
        val meeting = leftOver()
        // Asked again after a rotation or a new start of the process, and
        // Back is no answer: asking notes nothing.
        repeat(3) { assertTrue(UnkeptAudio.asksAbout(phone, meeting)) }
        assertEquals(marked, noted())
    }

    @Test
    fun aRecordingThatWasToStayIsNotAskedAbout() {
        // Imported, or recorded with the switch on: never marked.
        keepMeetingAudio(false)
        assertFalse(UnkeptAudio.asksAbout(phone, transcribed()))
        // Nor because another meeting is.
        UnkeptAudio.mark(phone, "other")
        assertFalse(UnkeptAudio.asksAbout(phone, transcribed()))
    }

    @Test
    fun aRecordingItsMeetingStillNeedsIsNotAskedAbout() {
        // No words, an end that was never transcribed, or no recording left.
        for (meeting in listOf(transcribed(words = false), transcribed(resumeMs = 60_000L), transcribed(audio = null))) {
            leftOver(meeting)
            assertFalse(UnkeptAudio.asksAbout(phone, meeting))
            assertEquals(marked, noted())
        }
    }

    @Test
    fun theSwitchTurnedOnAgainKeepsTheRecordingWithoutAQuestion() {
        val meeting = leftOver()
        keepMeetingAudio(true)
        assertFalse(UnkeptAudio.asksAbout(phone, meeting))
        assertEquals(ordinary, noted())
        // For good: turned off again, the next check does not ask either.
        keepMeetingAudio(false)
        assertFalse(UnkeptAudio.asksAbout(phone, meeting))
        // Only a marked meeting is looked at: due ones are retryDue's.
        leftOver()
        JobQueue.save(phone, listOf(JobQueue.Job(JobQueue.KIND_CHECK, "m", "model")))
        UnkeptAudio.delete(phone, "m")
        keepMeetingAudio(true)
        assertFalse(UnkeptAudio.asksAbout(phone, meeting))
        assertEquals(due, noted())
    }

    @Test
    fun aRecordingTheUserKeepsIsNeverAskedAboutAgain() {
        val meeting = leftOver()
        assertTrue(UnkeptAudio.isMarked(phone, "m"))
        UnkeptAudio.unmark(phone, "m")
        assertEquals(ordinary, noted())
        assertFalse(UnkeptAudio.asksAbout(phone, meeting))
        assertRecordingIsThere()
    }

    @Test
    fun aRecordingInUseGoesLaterAndIsNotAskedAboutAgain() {
        val meeting = leftOver()
        // Another check of the same meeting waits for its turn.
        JobQueue.save(phone, listOf(JobQueue.Job(JobQueue.KIND_CHECK, "m", "model")))
        assertEquals(UnkeptAudio.Removal.NEEDED, UnkeptAudio.delete(phone, "m"))
        assertRecordingIsThere()
        assertEquals(due, noted())
        assertFalse(UnkeptAudio.asksAbout(phone, meeting))
    }

    /** As on a full phone: the new file cannot be written beside the old one. */
    @Test
    fun aMeetingThatCannotBeStoredKeepsItsRecordingWhichStaysDue() {
        val meeting = leftOver()
        assertTrue(File(folder.root, "meetings/m.json.tmp/full").mkdirs())
        assertEquals(UnkeptAudio.Removal.NOT_SAVED, UnkeptAudio.delete(phone, "m"))
        assertRecordingIsThere()
        assertEquals(due, noted())
        assertFalse(UnkeptAudio.asksAbout(phone, meeting))
    }

    @Test
    fun theSwitchTurnedOnWhileTheQuestionWasUpKeepsTheRecording() {
        leftOver()
        keepMeetingAudio(true)
        assertEquals(UnkeptAudio.Removal.KEPT, UnkeptAudio.delete(phone, "m"))
        assertRecordingIsThere()
        assertEquals(ordinary, noted())
    }

    @Test
    fun aMeetingThatNeedsItsRecordingAgainKeepsIt() {
        // The question stood open while its lines were deleted, or while it
        // was transcribed anew and that stopped part-way.
        for (meeting in listOf(transcribed(words = false), transcribed(resumeMs = 60_000L))) {
            leftOver(meeting)
            assertEquals(UnkeptAudio.Removal.NEEDED, UnkeptAudio.delete(phone, "m"))
            assertRecordingIsThere()
            assertEquals(marked, noted())
        }
    }

    @Test
    fun aRecordingOrAMeetingThatIsGoneIsNotToldAsKept() {
        leftOver(transcribed(audio = null))
        assertEquals(UnkeptAudio.Removal.GONE, UnkeptAudio.delete(phone, "m"))
        assertEquals(marked, noted())
        assertTrue(File(folder.root, "meetings/m.json").delete())
        assertEquals(UnkeptAudio.Removal.GONE, UnkeptAudio.delete(phone, "m"))
    }

    /** The next start, or the daily run, finishes what the user asked for, and nothing else. */
    @Test
    fun aRecordingThatStayedDueGoesAtALaterStart() {
        // The question was closed with Back, or never answered.
        leftOver()
        UnkeptAudio.retryDue(phone)
        assertRecordingIsThere()
        assertEquals(marked, noted())
        // "Delete recording", while another check of it waits: not under that.
        JobQueue.save(phone, listOf(JobQueue.Job(JobQueue.KIND_CHECK, "m", "model")))
        UnkeptAudio.delete(phone, "m")
        UnkeptAudio.retryDue(phone)
        assertRecordingIsThere()
        assertEquals(due, noted())
        JobQueue.save(phone, emptyList())
        // Nor from under a screen that shows the meeting.
        OpenMeetings.hold("m")
        try {
            UnkeptAudio.retryDue(phone)
        } finally {
            OpenMeetings.release("m")
        }
        assertRecordingIsThere()
        assertEquals(due, noted())
        try {
            UnkeptAudio.retryDue(phone)
        } catch (_: LinkageError) {
            // Cut off once the meeting is stored, as below.
        }
        assertNull(store.load("m")!!.audioFile)
    }

    @Test
    fun theUsersWordTakesTheRecordingOutOfTheStoredMeeting() {
        leftOver()
        val removal = try {
            UnkeptAudio.delete(phone, "m")
        } catch (_: LinkageError) {
            // The meeting is stored. Next the player is asked to stop, which
            // takes an Android phone (MeetingPlayback): cut off here.
            null
        }
        val stored = store.load("m")!!
        assertNull(stored.audioFile)
        assertEquals(1, stored.segments.size)
        // Cut off, it stays due for the next start.
        assertEquals(if (removal == null) due else ordinary, noted())
        // What follows on a phone, once its files went: no longer marked.
        val path = "src/main/java/com/meetily/mobile/UnkeptAudio.kt"
        val code = listOf(path, "app/$path", "android/app/$path").map(::File).first { it.isFile }.readText()
        assertTrue(
            Regex("""Cleared\.REMOVED -> \{\s+unmark\(context, meetingId\)\s+Removal\.REMOVED\s+\}""")
                .containsMatchIn(code)
        )
    }
}
