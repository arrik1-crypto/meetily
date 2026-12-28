package com.meetily.mobile

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.Attachment
import com.meetily.mobile.data.Chapter
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingMerge
import com.meetily.mobile.data.QaEntry
import com.meetily.mobile.data.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A screen holding a meeting open must not erase a transcript line the
 * recording service appended underneath it — and must not resurrect one the
 * user deleted. "On disk but not in memory" cannot tell those apart, which is
 * why the rule is anchored on a high-water mark instead.
 */
class MeetingMergeTest {

    private fun seg(t: Long, text: String) = TranscriptSegment(timestampMs = t, text = text)

    private fun meeting(vararg segments: TranscriptSegment) = Meeting(
        id = "m1",
        title = "Meeting",
        createdAtMs = 0L,
        segments = segments.toMutableList()
    )

    @Test
    fun highWaterMs_isTheNewestTimestamp() {
        assertEquals(30L, MeetingMerge.highWaterMs(listOf(seg(10, "a"), seg(30, "b"))))
        assertEquals(Long.MIN_VALUE, MeetingMerge.highWaterMs(emptyList()))
    }

    @Test
    fun aSegmentStampedLaterThanAnythingSeenIsLate() {
        val disk = listOf(seg(1, "one"), seg(2, "two"), seg(3, "three"))
        assertEquals(
            listOf("three"),
            MeetingMerge.lateSegments(disk, afterMs = 2L).map { it.text }
        )
    }

    @Test
    fun nothingIsLateWhenDiskHasNotMovedOn() {
        val disk = listOf(seg(1, "one"), seg(2, "two"))
        assertTrue(MeetingMerge.lateSegments(disk, afterMs = 2L).isEmpty())
    }

    @Test
    fun aDeletedLineStaysDeleted() {
        // The screen removed the middle line; disk still has it. It is older
        // than the high-water mark, so it must not come back.
        val screen = meeting(seg(1, "one"), seg(3, "three"))
        val disk = meeting(seg(1, "one"), seg(2, "two"), seg(3, "three"))
        assertEquals(0, MeetingMerge.foldLateSegments(screen, disk, afterMs = 3L))
        assertEquals(listOf("one", "three"), screen.segments.map { it.text })
    }

    @Test
    fun deletingTheLastLineAlsoSticks() {
        val screen = meeting(seg(1, "one"))
        val disk = meeting(seg(1, "one"), seg(2, "two"))
        // The high-water mark is what the screen had when it last read disk,
        // not what it holds now — so the deleted tail is not "new".
        assertEquals(0, MeetingMerge.foldLateSegments(screen, disk, afterMs = 2L))
        assertEquals(listOf("one"), screen.segments.map { it.text })
    }

    @Test
    fun foldKeepsLocalEditsAndAppendsTheLateLine() {
        val screen = meeting(seg(1, "corrected text"))
        val disk = meeting(seg(1, "original text"), seg(2, "arrived late"))
        assertEquals(1, MeetingMerge.foldLateSegments(screen, disk, afterMs = 1L))
        assertEquals(
            listOf("corrected text", "arrived late"),
            screen.segments.map { it.text }
        )
    }

    @Test
    fun foldPutsLateLinesInTimeOrder() {
        // Two lines landed while the screen was away, and the disk copy does
        // not necessarily list them in order.
        val screen = meeting(seg(10, "ten"))
        val disk = meeting(seg(10, "ten"), seg(30, "thirty"), seg(20, "twenty"))
        assertEquals(2, MeetingMerge.foldLateSegments(screen, disk, afterMs = 10L))
        assertEquals(listOf(10L, 20L, 30L), screen.segments.map { it.timestampMs })
    }

    @Test
    fun aSplitLineIsNotDuplicated() {
        // Splitting produces two segments sharing one timestamp; the single
        // disk segment is at the mark, not past it.
        val screen = meeting(seg(1, "first half"), seg(1, "second half"))
        val disk = meeting(seg(1, "first half second half"))
        assertEquals(0, MeetingMerge.foldLateSegments(screen, disk, afterMs = 1L))
        assertEquals(2, screen.segments.size)
    }

    @Test
    fun anEmptyDiskCopyNeverRemovesAnything() {
        val screen = meeting(seg(1, "one"), seg(2, "two"))
        assertEquals(0, MeetingMerge.foldLateSegments(screen, meeting(), afterMs = 2L))
        assertEquals(2, screen.segments.size)
    }

    // --- mergeScreenEdits: a screen writes only what it changed -------------

    @Test
    fun aScreenEditKeepsASummaryThatLandedMeanwhile() {
        val base = meeting(seg(1, "one"))
        val ours = MeetingMerge.snapshot(base).apply { starred = true }
        val disk = MeetingMerge.snapshot(base).apply {
            summary = "S2"
            actionItems.add(ActionItem("send notes"))
        }
        val merged = MeetingMerge.mergeScreenEdits(base, ours, disk, 1L)
        assertTrue(merged.starred)
        assertEquals("S2", merged.summary)
        assertEquals(listOf("send notes"), merged.actionItems.map { it.task })
    }

    @Test
    fun aNewSummaryTakesItsOwnActionItemsOverATickOnTheOldList() {
        val base = meeting().apply {
            summary = "S1"
            actionItems.add(ActionItem("old item"))
        }
        val ours = MeetingMerge.snapshot(base).apply {
            actionItems[0] = actionItems[0].copy(done = true)
        }
        val disk = MeetingMerge.snapshot(base).apply {
            summary = "S2"
            actionItems.clear()
            actionItems.add(ActionItem("new item"))
        }
        val merged = MeetingMerge.mergeScreenEdits(base, ours, disk, Long.MIN_VALUE)
        assertEquals("S2", merged.summary)
        assertEquals(listOf("new item"), merged.actionItems.map { it.task })
    }

    @Test
    fun anUntouchedTranscriptTakesTheStoredOneAsItIs() {
        // An accepted accuracy check rewrote the lines under an open screen.
        val base = meeting(seg(1, "one"), seg(2, "too"))
        val ours = MeetingMerge.snapshot(base).apply { title = "Renamed" }
        val disk = meeting(seg(1, "one"), seg(2, "two"))
        val merged = MeetingMerge.mergeScreenEdits(base, ours, disk, 2L)
        assertEquals("Renamed", merged.title)
        assertEquals(listOf("one", "two"), merged.segments.map { it.text })
    }

    @Test
    fun anEditedTranscriptWinsButKeepsALateLine() {
        val base = meeting(seg(1, "one"), seg(2, "two"))
        val ours = MeetingMerge.snapshot(base).apply { segments.removeAt(0) }
        val disk = meeting(seg(1, "one"), seg(2, "two"), seg(3, "late"))
        val merged = MeetingMerge.mergeScreenEdits(base, ours, disk, 2L)
        assertEquals(listOf("two", "late"), merged.segments.map { it.text })
    }

    @Test
    fun answersAndChaptersFromElsewhereSurviveButAClearHereSticks() {
        val base = meeting(seg(1, "one")).apply { chapters.add(Chapter("Intro", 1L)) }
        val ours = MeetingMerge.snapshot(base).apply { chapters.clear() }
        val disk = MeetingMerge.snapshot(base).apply { qa.add(QaEntry("q", "a")) }
        val merged = MeetingMerge.mergeScreenEdits(base, ours, disk, 1L)
        assertTrue(merged.chapters.isEmpty())
        assertEquals(listOf("q"), merged.qa.map { it.question })
    }

    /** A part of a meeting that a screen edits and others store too: how it is changed, and how it reads. */
    private class Part(val name: String, val read: (Meeting) -> Any?, val change: Meeting.(String) -> Unit)

    private val summary = Part("summary", { it.summary to it.summaryTemplate }) {
        summary = it
        summaryTemplate = it
        summaryStale = false
    }
    private val items = Part("action items", { m -> m.actionItems.map { it.task } }) {
        actionItems = mutableListOf(ActionItem(it))
    }
    private val answers = Part("answers", { m -> m.qa.map { it.question } }) { qa.add(QaEntry(it, "Yes.")) }
    private val parts = listOf(
        Part("title", { it.title }) { title = it },
        Part("transcript", { m -> m.segments.map { it.text } }) { segments[0] = segments[0].copy(text = it) },
        Part("notes", { it.notes to it.notesOriginal }) {
            notes = it
            notesOriginal = "$it, as typed"
        },
        Part("people", { it.attendees }) { attendees = mutableListOf(it) },
        Part("tags", { it.tags }) { tags = mutableListOf(it) },
        answers,
        Part("photos", { it.photos }) { photos = mutableListOf(it) },
        Part("text of photos", { it.photoTexts }) { photoTexts["p.jpg"] = it },
        Part("attachments", { it.attachmentsList }) { attachmentsList.add(Attachment(it, it)) },
        Part("chapters", { it.chapters }) { chapters.add(Chapter(it, 1L)) },
        Part("recording", { it.audioFile }) { audioFile = it },
        Part("clear-voice copy", { it.clearVoiceFile }) { clearVoiceFile = it },
        Part("where the transcript stops", { it.transcriptResumeMs }) { transcriptResumeMs = it.length.toLong() },
        summary,
        items
    )

    private val stored by lazy {
        meeting(seg(1, "one"), seg(2, "two")).apply {
            notes = "Notes"
            summary = "S1"
            summaryStale = true
            actionItems.add(ActionItem("send notes"))
        }
    }

    /**
     * A screen that ends with an edit that could not be stored: what was
     * stored meanwhile stays, an accepted accuracy check say, which itself
     * ends that screen. Its last save put the old lines back over it.
     */
    @Test
    fun anEditThatComesLateGivesWayToWhatWasStoredSince() {
        for (part in parts - answers) {
            val ours = MeetingMerge.snapshot(stored).also { part.change(it, "here") }
            val disk = MeetingMerge.snapshot(stored).also { part.change(it, "stored since") }
            val late = MeetingMerge.mergeScreenEdits(stored, ours, disk, 2L, late = true)
            assertEquals(part.name, disk, late)
        }
        // Everything changed on both sides.
        val ours = MeetingMerge.snapshot(stored).also { m -> parts.forEach { it.change(m, "here") } }
        val disk = MeetingMerge.snapshot(stored).also { m -> parts.forEach { it.change(m, "stored since") } }
        assertEquals(
            MeetingMerge.snapshot(disk).also { answers.change(it, "here") },
            MeetingMerge.mergeScreenEdits(stored, ours, disk, 2L, late = true)
        )
    }

    @Test
    fun theRestOfALateEditIsStillWritten() {
        for (edited in parts) {
            val ours = MeetingMerge.snapshot(stored).also { edited.change(it, "here") }
            // Nothing else was stored since: it is a save like any other.
            assertEquals(edited.name, ours, MeetingMerge.mergeScreenEdits(stored, ours, stored, 2L, late = true))
            for (other in parts) {
                // The items of a new summary come with it (above).
                if (other === edited || edited === items && other === summary) continue
                val disk = MeetingMerge.snapshot(stored).also { other.change(it, "stored since") }
                for (late in listOf(false, true)) {
                    val merged = MeetingMerge.mergeScreenEdits(stored, ours, disk, 2L, late)
                    val says = "${edited.name} here, ${other.name} stored since, late $late"
                    assertEquals(says, edited.read(ours), edited.read(merged))
                    assertEquals(says, other.read(disk), other.read(merged))
                }
            }
        }
    }

    /** In sight, the user looks at the edit they just made: it wins, as before. */
    @Test
    fun anEditMadeInSightStillWins() {
        for (part in parts - summary - answers) {
            val ours = MeetingMerge.snapshot(stored).also { part.change(it, "here") }
            val disk = MeetingMerge.snapshot(stored).also { part.change(it, "stored since") }
            assertEquals(part.name, ours, MeetingMerge.mergeScreenEdits(stored, ours, disk, 2L))
        }
    }

    /**
     * An answer that could not be stored waits in the screen's list. The
     * screen's next save put that list over an answer stored after it, which
     * was gone without a word.
     */
    @Test
    fun anAnswerThatWaitsAndOneStoredSinceAreBothKept() {
        val before = MeetingMerge.snapshot(stored).also { answers.change(it, "before") }
        val ours = MeetingMerge.snapshot(before).also { answers.change(it, "waits here") }
        val disk = MeetingMerge.snapshot(before).also { answers.change(it, "stored since") }
        val both = MeetingMerge.snapshot(disk).also { answers.change(it, "waits here") }
        for (late in listOf(false, true)) {
            assertEquals(both, MeetingMerge.mergeScreenEdits(before, ours, disk, 2L, late))
            // Once: also when the store took it although it said that it could not.
            assertEquals(both, MeetingMerge.mergeScreenEdits(before, ours, both, 2L, late))
            // Added while a save brought the other one in: the base has that, this list does not.
            assertEquals(both, MeetingMerge.mergeScreenEdits(disk, ours, disk, 2L, late))
            // Gone from the store, in an older copy put back over it say: the list here does not bring it back.
            assertEquals(stored, MeetingMerge.mergeScreenEdits(before, before, stored, 2L, late))
            // Several waited: one more try at a question asked before, and one that failed.
            val waiting = listOf(QaEntry("before", "No."), QaEntry("failed", "Why.", failed = true))
            val more = MeetingMerge.snapshot(before).also { it.qa.addAll(waiting) }
            assertEquals(disk.qa + waiting, MeetingMerge.mergeScreenEdits(before, more, disk, 2L, late).qa)
        }
    }

    /** Notes typed elsewhere keep the original they were improved from. */
    @Test
    fun aLateReturnToTheOriginalNotesDoesNotDropThatOfNewerNotes() {
        val base = meeting().apply {
            notes = "Improved"
            notesOriginal = "As typed"
        }
        val ours = MeetingMerge.snapshot(base).apply {
            notes = "As typed"
            notesOriginal = ""
        }
        val disk = MeetingMerge.snapshot(base).apply { notes = "Improved, and more" }
        val merged = MeetingMerge.mergeScreenEdits(base, ours, disk, 0L, late = true)
        assertEquals("Improved, and more", merged.notes)
        assertEquals("As typed", merged.notesOriginal)
    }

    @Test
    fun aSnapshotDoesNotShareCollectionsWithTheLiveCopy() {
        val live = meeting(seg(1, "one"))
        val copy = MeetingMerge.snapshot(live)
        live.segments.add(seg(2, "two"))
        live.photoTexts["p.jpg"] = "text"
        assertEquals(1, copy.segments.size)
        assertTrue(copy.photoTexts.isEmpty())
    }

    @Test
    fun theFingerprintMovesWithWordsNotWithTags() {
        val lines = listOf(seg(1, "one"), seg(2, "two"))
        val tagged = lines.map { it.copy(speaker = "Ana", highlighted = true) }
        val edited = listOf(seg(1, "one"), seg(2, "too"))
        assertEquals(
            MeetingMerge.transcriptFingerprint(lines),
            MeetingMerge.transcriptFingerprint(tagged)
        )
        assertTrue(
            MeetingMerge.transcriptFingerprint(lines) !=
                MeetingMerge.transcriptFingerprint(edited)
        )
    }
}
