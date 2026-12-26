package com.meetily.mobile

import com.meetily.mobile.data.Attachment
import com.meetily.mobile.data.AudioStore
import com.meetily.mobile.data.ClearVoice
import com.meetily.mobile.data.JobQueue
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingAssets
import com.meetily.mobile.data.OrphanFiles
import com.meetily.mobile.data.OrphanFiles.Area
import com.meetily.mobile.data.OrphanFiles.Listed
import com.meetily.mobile.data.OrphanFiles.Verdict
import com.meetily.mobile.data.PassageSwap
import com.meetily.mobile.data.Trash
import com.meetily.mobile.whisper.VideoAudio
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The orphan sweep's rules. The one new path that deletes a user's file
 * because nothing refers to it, so most of these are cases where it must
 * keep a file, and every way the rules can fail switches them off.
 */
class OrphanFilesTest {

    private val day = 24L * 60 * 60 * 1000
    private val now = 1_800_000_000_000L
    private val old = now - 30 * day

    private val id1 = "0b6e4c1a-1f2d-4c3b-9a8e-7d6c5b4a3f21"
    private val id2 = "5d1c2b3a-4e5f-4a6b-8c7d-9e0f1a2b3c4d"
    private val idGone = "9f8e7d6c-5b4a-4392-8172-635445362718"

    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("orphans").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    // --- helpers ---------------------------------------------------------

    private fun meeting(
        id: String,
        audio: String? = null,
        copy: String? = null,
        photos: List<String> = emptyList(),
        attachments: List<String> = emptyList()
    ) = Meeting(id = id, title = "Weekly", createdAtMs = 1L).apply {
        audioFile = audio
        clearVoiceFile = copy
        this.photos.addAll(photos)
        attachments.forEach { attachmentsList.add(Attachment(it, "shown $it")) }
    }

    private fun refsOf(vararg meetings: Meeting, extraIds: Set<String> = emptySet()) = OrphanFiles.References(
        meetings.mapTo(HashSet()) { it.id } + extraIds,
        Trash.HeldByAll().apply { meetings.forEach(::add) }.held()
    )

    private val noClaims = OrphanFiles.Claims(emptySet(), emptySet())

    private fun verdict(
        area: Area,
        name: String,
        refs: OrphanFiles.References,
        claims: OrphanFiles.Claims = noClaims,
        modifiedMs: Long = old
    ): Verdict = OrphanFiles.verdict(area, Listed(name, modifiedMs, 10L), refs, claims, now)

    private fun dir(name: String) = File(root, name).apply { mkdirs() }

    private fun write(dir: File, name: String, modifiedMs: Long = old, text: String = name): File =
        File(dir, name).apply {
            writeText(text)
            setLastModified(modifiedMs)
        }

    private fun saveMeeting(dir: File, name: String, meeting: Meeting) =
        File(dir, name).writeText(meeting.toJson().toString())

    // --- one verdict per kind of file ----------------------------------------

    @Test
    fun aRecordingIsKeptWhileItsMeetingNamesItOrHasItsId() {
        val recording = "$id1.aac"
        assertEquals(Verdict.NAMED, verdict(Area.AUDIO, recording, refsOf(meeting(id1, recording))))
        // Its audio removed, or not yet in its first snapshot: the id keeps it.
        assertEquals(Verdict.MEETING_ID, verdict(Area.AUDIO, recording, refsOf(meeting(id1))))
        assertEquals(Verdict.ORPHAN, verdict(Area.AUDIO, recording, refsOf(meeting(id2, "$id2.aac"))))
    }

    @Test
    fun anImportsCopyIsKeptBeforeItsFirstSaveThroughItsJob() {
        val copy = AudioStore.importName(id1, "Board call.M4A")
        val marker = JobQueue.Job(
            JobQueue.KIND_CHECK, id1, "w", 1L, interrupted = true, firstTranscript = true, audioCopy = copy
        )
        val claims = OrphanFiles.claims(listOf(marker), File(root, "none"))!!
        assertEquals(Verdict.MEETING_ID, verdict(Area.AUDIO, copy, refsOf(), claims))
        assertTrue(copy in claims.names)
        assertEquals(Verdict.NAMED, verdict(Area.AUDIO, copy, refsOf(meeting(id1, copy))))
        // Its marker gone and no meeting: nothing can reach it.
        assertEquals(Verdict.ORPHAN, verdict(Area.AUDIO, copy, refsOf()))
    }

    @Test
    fun aRecordingAfterAPassageRemovalIsKeptByEveryRuleThatCovers() {
        val oldName = "$id1.aac"
        val newName = PassageSwap.newAudioName(oldName)
        assertEquals(Verdict.NAMED, verdict(Area.AUDIO, newName, refsOf(meeting(id1, newName))))
        // During the swap, the meeting names the old one.
        assertEquals(Verdict.DERIVED, verdict(Area.AUDIO, newName, refsOf(meeting(id1, oldName))))
        assertEquals(Verdict.DERIVED, verdict(Area.AUDIO, oldName, refsOf(meeting(id1, newName))))
    }

    @Test
    fun filesAnImportIsWorkingWithAreNeverJudged() {
        val staged = AudioStore.importName("queued-" + id2, "talk.m4a")
        val remux = VideoAudio.extractName("0a1b2c3d4e5f", id2) + ".m4a"
        for (time in listOf(old, now, 0L, now + day, 1L)) {
            assertEquals(Verdict.RESERVED, verdict(Area.AUDIO, staged, refsOf(), modifiedMs = time))
            assertEquals(Verdict.RESERVED, verdict(Area.AUDIO, remux, refsOf(), modifiedMs = time))
        }
        // A queued file no job names any more is kept as well.
        assertTrue(OrphanFiles.orphans(mapOf(Area.AUDIO to listOf(Listed(staged, old, 1L))), refsOf(), noClaims, now).isEmpty())
        // In any folder.
        assertEquals(Verdict.RESERVED, verdict(Area.PHOTOS, "queued-x.jpg", refsOf()))
        assertEquals(Verdict.RESERVED, verdict(Area.ATTACHMENTS, "extract-x", refsOf()))
    }

    @Test
    fun whatIsMadeFromARecordingIsKeptWithIt() {
        val recording = "$id1.m4a"
        val refs = refsOf(meeting(id1, recording))
        assertEquals(Verdict.NAMED, verdict(Area.AUDIO, "$recording.peaks", refs))
        assertEquals(Verdict.NAMED, verdict(Area.AUDIO, ClearVoice.copyNameFor(recording), refs))
        assertEquals(Verdict.DERIVED, verdict(Area.AUDIO, ClearVoice.partNameFor(recording), refs))
        assertEquals(Verdict.DERIVED, verdict(Area.AUDIO, "$recording.part", refs))
        // A copy the meeting names that was not made from it.
        val other = refsOf(meeting(id1, recording, copy = "$id2.clear.m4a"))
        assertEquals(Verdict.NAMED, verdict(Area.AUDIO, "$id2.clear.m4a", other))
    }

    @Test
    fun aRestorePartFileIsKeptByItsTargetOrItsMeetingAndOtherwiseGoes() {
        assertEquals(Verdict.DERIVED, verdict(Area.AUDIO, "talk.m4a.part", refsOf(meeting(id1, "talk.m4a"))))
        assertEquals(Verdict.MEETING_ID, verdict(Area.AUDIO, "$id1.aac.part", refsOf(meeting(id1))))
        assertEquals(Verdict.ORPHAN, verdict(Area.AUDIO, "$idGone.aac.part", refsOf(meeting(id1))))
        assertEquals(Verdict.DERIVED, verdict(Area.PHOTOS, "${id1}_5.jpg.part", refsOf(meeting(id2, photos = listOf("${id1}_5.jpg")))))
        assertEquals(Verdict.ORPHAN, verdict(Area.PHOTOS, "${idGone}_5.jpg.part", refsOf(meeting(id1))))
        assertEquals(Verdict.DERIVED, verdict(Area.ATTACHMENTS, "${id1}_5_a.pdf.part", refsOf(meeting(id2, attachments = listOf("${id1}_5_a.pdf")))))
        assertEquals(Verdict.ORPHAN, verdict(Area.ATTACHMENTS, "${idGone}_5_a.pdf.part", refsOf(meeting(id1))))
    }

    @Test
    fun photosAndAttachmentsAreKeptByTheirMeeting() {
        val photo = "${id1}_1732000000000.jpg"
        val attachment = "${id1}_1732000000000_notes.pdf"
        val named = refsOf(meeting(id1, photos = listOf(photo), attachments = listOf(attachment)))
        assertEquals(Verdict.NAMED, verdict(Area.PHOTOS, photo, named))
        assertEquals(Verdict.NAMED, verdict(Area.ATTACHMENTS, attachment, named))
        // Not yet saved on the meeting (a copy, a queued save): its id keeps it.
        val unnamed = refsOf(meeting(id1))
        assertEquals(Verdict.MEETING_ID, verdict(Area.PHOTOS, photo, unnamed))
        assertEquals(Verdict.MEETING_ID, verdict(Area.ATTACHMENTS, attachment, unnamed))
        // Its meeting gone from the library and Recently deleted.
        assertEquals(Verdict.ORPHAN, verdict(Area.PHOTOS, photo, refsOf(meeting(id2))))
        assertEquals(Verdict.ORPHAN, verdict(Area.ATTACHMENTS, attachment, refsOf(meeting(id2))))
    }

    @Test
    fun aNameARestoredMeetingCarriesIsKeptWhateverItIs() {
        val refs = refsOf(meeting(id1, "talk.m4a", photos = listOf("whiteboard.jpg"), attachments = listOf("plan.peaks")))
        assertEquals(Verdict.NAMED, verdict(Area.AUDIO, "talk.m4a", refs))
        assertEquals(Verdict.NAMED, verdict(Area.PHOTOS, "whiteboard.jpg", refs))
        // No rule goes by a name's ending.
        assertEquals(Verdict.NAMED, verdict(Area.ATTACHMENTS, "plan.peaks", refs))
        assertEquals(Verdict.ORPHAN, verdict(Area.ATTACHMENTS, "other.peaks", refs))
    }

    @Test
    fun namesWithoutAnIdAreKeptFromTheNameTheMeetingHolds() {
        val talk = refsOf(meeting(id1, "talk.m4a"))
        // Named with it (Trash.heldBy), or made from it.
        assertEquals(Verdict.NAMED, verdict(Area.AUDIO, "talk.m4a.peaks", talk))
        assertEquals(Verdict.NAMED, verdict(Area.AUDIO, "talk.clear.m4a", talk))
        for (name in listOf("talk.clear.m4a.part", "talk-edit1.aac", "talk.m4a.part")) {
            assertEquals(name, Verdict.DERIVED, verdict(Area.AUDIO, name, talk))
        }
        val edited = refsOf(meeting(id1, "talk-edit2.aac"))
        assertEquals(Verdict.DERIVED, verdict(Area.AUDIO, "talk-edit1.aac", edited))
        assertEquals(Verdict.DERIVED, verdict(Area.AUDIO, "talk.m4a", edited))
        // Only in the audio folder are stems read.
        assertEquals(Verdict.ORPHAN, verdict(Area.PHOTOS, "talk.jpg", refsOf(meeting(id1, photos = listOf("talk.png")))))
        assertEquals(Verdict.ORPHAN, verdict(Area.AUDIO, "walk.m4a", talk))
    }

    @Test
    fun stemsAreTheNameBeforeItsLastDotWithAndWithoutAnEditNumber() {
        assertEquals(listOf("talk"), OrphanFiles.stemsOf("talk.m4a"))
        assertEquals(listOf("talk-edit2", "talk"), OrphanFiles.stemsOf("talk-edit2.aac"))
        assertEquals(listOf("noext"), OrphanFiles.stemsOf("noext"))
        assertEquals(listOf("a.b"), OrphanFiles.stemsOf("a.b.c"))
        assertEquals(emptyList<String>(), OrphanFiles.stemsOf(".hidden"))
        assertEquals(listOf("talk-edit"), OrphanFiles.stemsOf("talk-edit.aac"))
    }

    @Test
    fun aSwapMarkerKeepsBothItsRecordings() {
        val passage = dir("passage")
        File(passage, PassageSwap.markerName(id2)).writeText(PassageSwap.markerText("talk.m4a", "talk-edit1.aac"))
        // Its write-aside copy and the part file are not markers.
        File(passage, PassageSwap.markerName(id2) + ".tmp").writeText("{")
        File(passage, PassageSwap.partName(id2)).writeText("x")
        val claims = OrphanFiles.claims(emptyList(), passage)!!
        assertEquals(setOf(id2), claims.ids)
        assertEquals(setOf("talk.m4a", "talk-edit1.aac"), claims.names)
        assertEquals(Verdict.CLAIMED, verdict(Area.AUDIO, "talk.m4a", refsOf(), claims))
        assertEquals(Verdict.CLAIMED, verdict(Area.AUDIO, "talk-edit1.aac", refsOf(), claims))
        assertEquals(Verdict.CLAIMED, verdict(Area.AUDIO, "talk-edit1.aac.peaks", refsOf(), claims))
        assertEquals(Verdict.MEETING_ID, verdict(Area.AUDIO, "$id2.aac", refsOf(), claims))
    }

    @Test
    fun aMarkerThatCannotBeReadSwitchesTheRulesOff() {
        val passage = dir("passage")
        File(passage, PassageSwap.markerName(id2)).writeText("{\"old\":\"talk.m4a\"")
        assertNull(OrphanFiles.claims(emptyList(), passage))
        File(passage, PassageSwap.markerName(id2)).writeText("""{"old":"a/b","new":"c"}""")
        assertNull(OrphanFiles.claims(emptyList(), passage))
        File(passage, PassageSwap.markerName(id2)).delete()
        File(passage, PassageSwap.markerName(id2)).mkdirs()
        assertNull(OrphanFiles.claims(emptyList(), passage))
        // No folder: no markers.
        assertNotNull(OrphanFiles.claims(emptyList(), File(root, "missing")))
    }

    @Test
    fun queuedWorkKeepsItsFilesAndItsMeetings() {
        val deferred = JobQueue.Job(JobQueue.KIND_IMPORT, "", "w", 1L, stagedFile = "queued-a.m4a")
        val adopted = JobQueue.Job(
            JobQueue.KIND_IMPORT, id1, "w", 2L, interrupted = true, stagedFile = "queued-b.m4a"
        )
        val check = JobQueue.Job(JobQueue.KIND_CHECK, id2, "w", 3L)
        val claims = OrphanFiles.claims(listOf(deferred, adopted, check), File(root, "none"))!!
        // An import not yet a meeting adds no blank id, which would keep everything.
        assertEquals(setOf(id1, id2), claims.ids)
        assertEquals(setOf("queued-a.m4a", "queued-b.m4a"), claims.names)
        assertEquals(Verdict.MEETING_ID, verdict(Area.AUDIO, "$id1.m4a", refsOf(), claims))
        assertEquals(Verdict.MEETING_ID, verdict(Area.PHOTOS, "${id2}_1.jpg", refsOf(), claims))
        // A name a job holds keeps what is made from it.
        val held = OrphanFiles.Claims(emptySet(), setOf("talk.m4a"))
        assertEquals(Verdict.CLAIMED, verdict(Area.AUDIO, "talk.m4a.part", refsOf(), held))
        assertEquals(Verdict.CLAIMED, verdict(Area.AUDIO, "talk-edit1.aac", refsOf(), held))
    }

    @Test
    fun ageIsADayExactlyAndAnUnknownOrFutureTimeIsYoung() {
        val refs = refsOf()
        val name = "$idGone.aac"
        assertEquals(Verdict.ORPHAN, verdict(Area.AUDIO, name, refs, modifiedMs = now - day))
        assertEquals(Verdict.YOUNG, verdict(Area.AUDIO, name, refs, modifiedMs = now - day + 1))
        assertEquals(Verdict.YOUNG, verdict(Area.AUDIO, name, refs, modifiedMs = now))
        assertEquals(Verdict.YOUNG, verdict(Area.AUDIO, name, refs, modifiedMs = 0L))
        assertEquals(Verdict.YOUNG, verdict(Area.AUDIO, name, refs, modifiedMs = -5L))
        assertEquals(Verdict.YOUNG, verdict(Area.AUDIO, name, refs, modifiedMs = now + 1))
        assertTrue(OrphanFiles.isOld(now - day, now))
        assertFalse(OrphanFiles.isOld(now - day + 1, now))
        assertFalse(OrphanFiles.isOld(0L, now))
        assertFalse(OrphanFiles.isOld(now + day, now))
    }

    @Test
    fun aBlankIdKeepsEveryFile() {
        val blank = OrphanFiles.References(setOf(""), Trash.Held())
        for (area in Area.values()) {
            assertEquals(Verdict.MEETING_ID, verdict(area, "anything.bin", blank))
        }
        val blankClaim = OrphanFiles.Claims(setOf(""), emptySet())
        assertEquals(Verdict.MEETING_ID, verdict(Area.AUDIO, "anything.bin", refsOf(), blankClaim))
    }

    @Test
    fun aShortIdKeepsEveryNameStartingWithIt() {
        assertEquals(Verdict.MEETING_ID, verdict(Area.AUDIO, "a-file.m4a", refsOf(meeting("a"))))
    }

    // --- references --------------------------------------------------------

    private fun library(): File = dir("meetings")
    private fun trash(): File = File(root, "trash")

    @Test
    fun everyMeetingInTheLibraryAndInRecentlyDeletedCounts() {
        val lib = library()
        saveMeeting(lib, "$id1.json", meeting(id1, "$id1.aac", photos = listOf("${id1}_1.jpg")))
        val bin = dir("trash")
        val entry = Trash.fileName(id2, 1_760_000_000_000L)!!
        saveMeeting(bin, entry, meeting(id2, "$id2.m4a", attachments = listOf("${id2}_1_a.pdf")))
        // A stale second copy of a deleted meeting, naming another file.
        saveMeeting(bin, Trash.fileName(id2, 1_750_000_000_000L)!!, meeting(id2, "old.m4a"))
        // Not meeting files: a recording marker and a save's write-aside copy.
        File(lib, ".active").writeText(id1)
        File(lib, "$idGone.json.tmp").writeText("{")
        val refs = OrphanFiles.references(lib, bin)!!
        assertEquals(setOf(id1, id2), refs.ids)
        assertTrue("$id1.aac" in refs.held.audio)
        assertTrue("$id2.m4a" in refs.held.audio)
        assertTrue("old.m4a" in refs.held.audio)
        assertTrue("${id1}_1.jpg" in refs.held.photos)
        assertTrue("${id2}_1_a.pdf" in refs.held.attachments)
    }

    @Test
    fun anEmptyLibraryWithNoRecentlyDeletedIsReadable() {
        val refs = OrphanFiles.references(library(), trash())!!
        assertTrue(refs.ids.isEmpty())
        assertTrue(refs.held.audio.isEmpty())
    }

    @Test
    fun aLibraryThatCannotBeListedSwitchesTheRulesOff() {
        assertNull(OrphanFiles.references(File(root, "missing"), trash()))
    }

    @Test
    fun anyMeetingThatCannotBeReadSwitchesTheRulesOff() {
        val cases = listOf(
            "",                                     // zero length
            "{\"id\":\"$id1\",\"audioFile\":\"$id1.aac\"",   // cut short
            "{\"title\":\"no id\"}",                // no id
            "not json",
            "[]"
        )
        for (text in cases) {
            val lib = File(root, "lib-${cases.indexOf(text)}").apply { mkdirs() }
            saveMeeting(lib, "$id2.json", meeting(id2))
            File(lib, "$id1.json").writeText(text)
            assertNull(text, OrphanFiles.references(lib, trash()))
        }
        // A folder where a meeting file should be.
        val lib = File(root, "lib-dir").apply { mkdirs() }
        File(lib, "$id1.json").mkdirs()
        assertNull(OrphanFiles.references(lib, trash()))
    }

    @Test
    fun anythingInRecentlyDeletedThatCannotBeReadSwitchesTheRulesOff() {
        val lib = library()
        val bin = dir("trash")
        // Not an entry's name.
        File(bin, "stray.json").writeText(meeting(id2).toJson().toString())
        assertNull(OrphanFiles.references(lib, bin))
        File(bin, "stray.json").delete()
        // An entry that does not read.
        File(bin, Trash.fileName(id2, 1_760_000_000_000L)!!).writeText("{\"id\":")
        assertNull(OrphanFiles.references(lib, bin))
        File(bin, Trash.fileName(id2, 1_760_000_000_000L)!!).writeText(meeting(id2).toJson().toString())
        assertNotNull(OrphanFiles.references(lib, bin))
        // Other files there are not looked at.
        File(bin, "note.txt").writeText("x")
        assertNotNull(OrphanFiles.references(lib, bin))
    }

    // --- erasing a meeting for good (MeetingTrash.erase) ------------------------

    @Test
    fun erasingAMeetingLeavesWhatAnotherReadableMeetingNames() {
        val lib = library()
        val bin = dir("trash")
        val own = meeting(id1, "$id1.aac", photos = listOf("${id1}_1.jpg"), attachments = listOf("${id1}_2_a.pdf"))
        saveMeeting(lib, "$id1.json", own)
        // Restored by an older build from a crafted backup: it names id1's
        // recording, a clear-voice copy and photo, and a file of its own.
        val planted = meeting(
            id2, "$id1.aac", copy = ClearVoice.copyNameFor("$id1.aac"),
            photos = listOf("${id1}_1.jpg", "${id2}_1.jpg"), attachments = listOf("${id1}_2_a.pdf")
        )
        saveMeeting(bin, Trash.fileName(id2, 1_760_000_000_000L)!!, planted)
        // A stale copy of the same deleted meeting is not another meeting.
        saveMeeting(bin, Trash.fileName(id2, 1_750_000_000_000L)!!, meeting(id2, "$id2.m4a"))
        // A file that cannot be read names nothing, and erasing goes on.
        File(lib, "$idGone.json").writeText("{\"id\":")

        val namers = OrphanFiles.Namers(lib, bin)
        val shared = MeetingAssets.Shared(namers.others(id2))
        // Erasing the planted meeting takes none of id1's files...
        assertTrue(shared.audio("$id1.aac"))
        assertTrue(shared.audio("$id1.aac.peaks"))
        assertTrue(shared.audio(ClearVoice.copyNameFor("$id1.aac")))
        assertTrue(shared.clipsOf("$id1.aac"))
        assertTrue(shared.photo("${id1}_1.jpg"))
        assertTrue(shared.attachment("${id1}_2_a.pdf"))
        // ...and the rest of what it names, its own, as before.
        assertFalse(shared.photo("${id2}_1.jpg"))
        assertFalse(shared.audio("$id2.m4a"))
        assertFalse(shared.clipsOf("$id2.m4a"))
        assertFalse(shared.id(id2))
        assertTrue(shared.id(id1))

        // Both in Recently deleted: whichever is erased first leaves the
        // recording to the other, and the last one takes it.
        saveMeeting(bin, Trash.fileName(id1, 1_770_000_000_000L)!!, meeting(id1, "$id1.aac"))
        File(lib, "$id1.json").delete()
        val both = OrphanFiles.Namers(lib, bin)
        assertTrue(MeetingAssets.Shared(both.others(id1)).audio("$id1.aac"))
        both.forget(id2)
        assertFalse(MeetingAssets.Shared(both.others(id1)).audio("$id1.aac"))
        // A recording discarded while it is made is no other meeting's.
        assertFalse(MeetingAssets.Shared(null).audio("$id1.aac"))
        assertFalse(MeetingAssets.Shared(null).clipsOf("$id1.aac"))
        assertFalse(MeetingAssets.Shared(null).id(id1))
    }

    @Test
    fun aBackupLeavesOutOnlyWhatTheLibraryDoesNotName() {
        val lib = library()
        saveMeeting(lib, "$id1.json", meeting(id1, "$id1.aac", photos = listOf("${id1}_1.jpg")))
        File(lib, "$idGone.json").writeText("not json")
        val named = OrphanFiles.namedIn(lib)
        assertEquals(setOf("$id1.aac", "$id1.aac.peaks", ClearVoice.copyNameFor("$id1.aac")), named.audio)
        assertEquals(setOf("${id1}_1.jpg"), named.photos)
        assertTrue(OrphanFiles.namedIn(File(root, "missing")).audio.isEmpty())
    }

    // --- whole folders ---------------------------------------------------------

    /** A library with every kind of file, all a month old; returns the folders listed. */
    private fun fullLibrary(): Map<Area, List<Listed>> {
        val lib = library()
        val bin = dir("trash")
        val audio = dir("audio")
        val photos = dir("photos")
        val attachments = dir("attachments")
        val rec1 = "$id1.aac"
        val rec2 = AudioStore.importName(id2, "Interview.mp3")
        val m1 = meeting(
            id1, PassageSwap.newAudioName(rec1), copy = ClearVoice.copyNameFor(PassageSwap.newAudioName(rec1)),
            photos = listOf("${id1}_1.jpg", "whiteboard.jpg"), attachments = listOf("${id1}_2_plan.pdf")
        )
        val m2 = meeting(id2, rec2, attachments = listOf("${id2}_3_notes.part"))
        saveMeeting(lib, "$id1.json", m1)
        saveMeeting(bin, Trash.fileName(id2, 1_760_000_000_000L)!!, m2)
        for (name in listOf(
            rec1, PassageSwap.newAudioName(rec1), PassageSwap.newAudioName(rec1) + ".peaks",
            ClearVoice.copyNameFor(PassageSwap.newAudioName(rec1)), rec2, "$rec2.peaks",
            ClearVoice.partNameFor(rec2), "queued-x.m4a", "extract-abc-y.m4a"
        )) write(audio, name)
        for (name in listOf("${id1}_1.jpg", "whiteboard.jpg", "${id1}_9.jpg")) write(photos, name)
        for (name in listOf("${id1}_2_plan.pdf", "${id2}_3_notes.part", "${id2}_4_draft.docx")) write(attachments, name)
        // Folders inside are never entered.
        write(dir("audio/clips"), "recap-clip-$idGone-1.wav")
        write(dir("photos/.copying"), "0123-${idGone}_1.jpg")
        return Area.values().associateWith { OrphanFiles.list(File(root, it.dirName)) }
    }

    @Test
    fun aLibraryWithEveryKindOfFileHasNoOrphans() {
        val listed = fullLibrary()
        val refs = OrphanFiles.references(library(), trash())!!
        val claims = OrphanFiles.claims(emptyList(), File(root, "audio/passage"))!!
        assertEquals(emptyList<OrphanFiles.Planned>(), OrphanFiles.orphans(listed, refs, claims, now))
    }

    @Test
    fun exactlyTheFilesNothingNamesComeBackAndGo() {
        fullLibrary()
        write(File(root, "audio"), "$idGone.m4a")
        write(File(root, "photos"), "${idGone}_1.jpg")
        write(File(root, "attachments"), "${idGone}_1_minutes.pdf")
        // A young one stays for now.
        write(File(root, "audio"), "$idGone.aac", modifiedMs = now - day / 2)
        val listed = Area.values().associateWith { OrphanFiles.list(File(root, it.dirName)) }
        val refs = OrphanFiles.references(library(), trash())!!
        val claims = OrphanFiles.claims(emptyList(), File(root, "audio/passage"))!!
        val plan = OrphanFiles.orphans(listed, refs, claims, now)
        assertEquals(
            setOf(
                OrphanFiles.Planned(Area.AUDIO, Listed("$idGone.m4a", old, "$idGone.m4a".length.toLong())),
                OrphanFiles.Planned(Area.PHOTOS, Listed("${idGone}_1.jpg", old, "${idGone}_1.jpg".length.toLong())),
                OrphanFiles.Planned(
                    Area.ATTACHMENTS, Listed("${idGone}_1_minutes.pdf", old, "${idGone}_1_minutes.pdf".length.toLong())
                )
            ),
            plan.toSet()
        )
        val before = Area.values().associateWith { File(root, it.dirName).list()!!.toSet() }
        for (item in plan) assertTrue(OrphanFiles.deleteIfUnchanged(File(root, item.area.dirName), item.file, now))
        for (area in Area.values()) {
            val gone = before.getValue(area) - File(root, area.dirName).list()!!.toSet()
            assertEquals(plan.filter { it.area == area }.map { it.file.name }.toSet(), gone)
        }
        // Nothing a meeting names, here or in Recently deleted, went.
        assertTrue(File(root, "audio/${AudioStore.importName(id2, "Interview.mp3")}").isFile)
        assertTrue(File(root, "photos/whiteboard.jpg").isFile)
        assertTrue(File(root, "audio/clips/recap-clip-$idGone-1.wav").isFile)
        assertTrue(File(root, "photos/.copying/0123-${idGone}_1.jpg").isFile)
    }

    @Test
    fun aMeetingInRecentlyDeletedKeepsItsFilesAsTheLibraryDoes() {
        val bin = dir("trash")
        val audio = dir("audio")
        saveMeeting(bin, Trash.fileName(id2, 1_760_000_000_000L)!!, meeting(id2, "talk.m4a", photos = listOf("p.jpg")))
        write(audio, "talk.m4a")
        write(audio, "talk.m4a.peaks")
        write(dir("photos"), "p.jpg")
        val listed = Area.values().associateWith { OrphanFiles.list(File(root, it.dirName)) }
        val refs = OrphanFiles.references(library(), bin)!!
        assertTrue(OrphanFiles.orphans(listed, refs, noClaims, now).isEmpty())
        // Erased: they go.
        File(bin, Trash.fileName(id2, 1_760_000_000_000L)!!).delete()
        val after = OrphanFiles.references(library(), bin)!!
        assertEquals(3, OrphanFiles.orphans(listed, after, noClaims, now).size)
    }

    @Test
    fun onePassTakesTheOldestSixteen() {
        val files = (1..40).map { Listed("$idGone-$it.m4a", old - it * 1000L, 1L) }
        val plan = OrphanFiles.orphans(mapOf(Area.AUDIO to files.shuffled()), refsOf(), noClaims, now)
        assertEquals(OrphanFiles.MAX_PER_PASS, plan.size)
        assertEquals((40 downTo 25).map { "$idGone-$it.m4a" }, plan.map { it.file.name })
    }

    // --- the delete itself ------------------------------------------------------

    @Test
    fun aFileIsDeletedOnlyAsItWasListed() {
        val audio = dir("audio")
        val listed = { f: File -> Listed(f.name, f.lastModified(), f.length()) }
        val same = write(audio, "a.m4a")
        assertTrue(OrphanFiles.deleteIfUnchanged(audio, listed(same), now))
        assertFalse(same.exists())

        val touched = write(audio, "b.m4a")
        val asListed = listed(touched)
        touched.setLastModified(old + 1000L)
        assertFalse(OrphanFiles.deleteIfUnchanged(audio, asListed, now))
        assertTrue(touched.exists())

        val grown = write(audio, "c.m4a")
        val grownListed = listed(grown)
        grown.writeText("longer than before")
        grown.setLastModified(old)
        assertFalse(OrphanFiles.deleteIfUnchanged(audio, grownListed, now))
        assertTrue(grown.exists())

        val becameDir = write(audio, "d.m4a")
        val dirListed = listed(becameDir)
        becameDir.delete()
        File(audio, "d.m4a").mkdirs()
        assertFalse(OrphanFiles.deleteIfUnchanged(audio, dirListed, now))
        assertTrue(File(audio, "d.m4a").isDirectory)

        assertFalse(OrphanFiles.deleteIfUnchanged(audio, Listed("gone.m4a", old, 1L), now))

        // Young by the clock at the moment of deleting.
        val young = write(audio, "e.m4a", modifiedMs = now - 1000L)
        assertFalse(OrphanFiles.deleteIfUnchanged(audio, listed(young), now))
        assertTrue(young.exists())

        // Never outside the folder.
        write(root, "outside.m4a")
        assertFalse(OrphanFiles.deleteIfUnchanged(audio, Listed("../outside.m4a", old, 12L), now))
        assertTrue(File(root, "outside.m4a").exists())
    }

    @Test(timeout = 20_000)
    fun theFilesOfManyMeetingsAreGatheredInOneGo() {
        val all = Trash.HeldByAll()
        repeat(60_000) { n -> all.add(meeting("m$n", audio = "m$n.m4a", photos = listOf("p$n.jpg"))) }
        val held = all.held()
        assertEquals(60_000, held.photos.size)
        // Each recording with its waveform and its clear-voice copy.
        assertEquals(180_000, held.audio.size)
        assertEquals(Trash.Held(), Trash.HeldByAll().held())
    }

    @Test
    fun onlyTheFoldersOwnFilesAreListed() {
        val audio = dir("audio")
        write(audio, "a.m4a")
        dir("audio/passage")
        dir("audio/clips")
        assertEquals(listOf("a.m4a"), OrphanFiles.list(audio).map { it.name })
        assertEquals(emptyList<Listed>(), OrphanFiles.list(File(root, "missing")))
    }
}
