package com.meetily.mobile

import com.meetily.mobile.data.AudioStore
import com.meetily.mobile.data.CopyAside
import com.meetily.mobile.data.JobQueue
import com.meetily.mobile.data.JobQueue.Job
import com.meetily.mobile.data.MeetingAssets
import com.meetily.mobile.data.Trash
import java.io.File
import java.nio.file.Files
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Files an import, a copy into a meeting or a delete could leave that
 * nothing names: each is now closed where it is made.
 */
class LeftoverSourcesTest {

    @Test
    fun anImportCopyIsNamedAfterItsMeetingAndTheSourceExtension() {
        assertEquals("m1.m4a", AudioStore.importName("m1", "Standup.M4A"))
        assertEquals("m1.bin", AudioStore.importName("m1", "no extension"))
        assertEquals("m1.bin", AudioStore.importName("m1", "odd.!!"))
        assertEquals("m1.abcde", AudioStore.importName("m1", "long.abcdefgh"))
        assertEquals("m1.mp3", AudioStore.importName("m1", "a.b/c d.mp3"))
        // A queued import's work file passes its extension on to the queued name.
        assertEquals("queued-u.m4a", AudioStore.importName("queued-u", "extract-tok-u2.m4a"))
    }

    @Test
    fun aDirectImportsCopySurvivesTheQueueAndIsWrittenOnlyWhenSet() {
        val marker = Job(
            JobQueue.KIND_CHECK, "m1", "whisper-base", 5L, interrupted = true,
            firstTranscript = true, audioCopy = "m1.m4a"
        )
        val plain = Job(JobQueue.KIND_SUMMARY, "m2", "general", 6L)
        val raw = JobQueue.encode(listOf(marker, plain))
        assertEquals(listOf(marker, plain), JobQueue.decode(raw))
        val rows = JSONArray(raw)
        assertEquals("m1.m4a", rows.getJSONObject(0).getString("audioCopy"))
        assertFalse(rows.getJSONObject(1).has("audioCopy"))
        // A row written before the field reads as blank.
        val old = """[{"kind":"check","meetingId":"m1","interrupted":true}]"""
        assertEquals("", JobQueue.decode(old).single().audioCopy)
    }

    @Test
    fun aStrictReadOfTheQueueRefusesWhatTheOrdinaryReadDrops() {
        val good = JobQueue.encode(listOf(Job(JobQueue.KIND_SUMMARY, "m2", "general", 6L)))
        assertEquals(JobQueue.decode(good), JobQueue.decodeStrict(good))
        assertEquals(emptyList<Job>(), JobQueue.decodeStrict("[]"))
        assertNull(JobQueue.decodeStrict("not a queue"))
        assertNull(JobQueue.decodeStrict("{}"))
        // A row with a blank kind: decode drops it, a strict read refuses all.
        val blankKind = """[{"kind":"summary","meetingId":"m2"},{"kind":"","meetingId":"m3"}]"""
        assertEquals(1, JobQueue.decode(blankKind).size)
        assertNull(JobQueue.decodeStrict(blankKind))
        assertNull(JobQueue.decodeStrict("""[{"kind":"check","meetingId":""}]"""))
        assertNull(JobQueue.decodeStrict("""["text"]"""))
        assertNull(JobQueue.decodeStrict("""[{"kind":"check","meetingId":"m1"}"""))
    }

    @Test
    fun removingAMeetingTakesAllItsEntriesAndNoImport() {
        val check = Job(JobQueue.KIND_CHECK, "m1", "w", 1L)
        val marker = Job(JobQueue.KIND_CHECK, "m1", "w", 2L, interrupted = true)
        val summary = Job(JobQueue.KIND_SUMMARY, "m1", "general", 3L)
        val other = Job(JobQueue.KIND_SUMMARY, "m2", "general", 4L)
        val import = Job(JobQueue.KIND_IMPORT, "", "w", 5L, stagedFile = "queued-a.m4a")
        val all = listOf(check, marker, summary, other, import)
        assertEquals(listOf(other, import), JobQueue.removeMeeting(all, "m1"))
        assertEquals(all, JobQueue.removeMeeting(all, ""))
        assertEquals(all, JobQueue.removeMeeting(all, "m9"))
    }

    private fun deadMarker(id: String, copy: String) = Job(
        JobQueue.KIND_CHECK, id, "whisper-base", 1L, interrupted = true,
        firstTranscript = true, audioCopy = copy
    )

    @Test
    fun aDeadDirectImportTakesItsOwnCopyWithIt() {
        assertEquals("m1.m4a", InterruptedOffer.copyToDelete(deadMarker("m1", "m1.m4a"), false, false))
    }

    @Test
    fun aDeadMarkerDeletesNothingElse() {
        val marker = deadMarker("m1", "m1.m4a")
        // The meeting is in Recently deleted, or in the library: its audio.
        assertNull(InterruptedOffer.copyToDelete(marker, false, true))
        assertNull(InterruptedOffer.copyToDelete(marker, true, false))
        // A marker from before the field, or of a plain recheck.
        assertNull(InterruptedOffer.copyToDelete(deadMarker("m1", ""), false, false))
        assertNull(
            InterruptedOffer.copyToDelete(Job(JobQueue.KIND_CHECK, "m1", "w", interrupted = true), false, false)
        )
        // Named after another meeting, or not a plain name.
        assertNull(InterruptedOffer.copyToDelete(deadMarker("m1", "m2.m4a"), false, false))
        assertNull(InterruptedOffer.copyToDelete(deadMarker("m1", "m1x.m4a"), false, false))
        assertNull(InterruptedOffer.copyToDelete(deadMarker("m1", "m1./x"), false, false))
        assertNull(InterruptedOffer.copyToDelete(deadMarker("", ".m4a"), false, false))
        // A deferred job, or another kind.
        assertNull(InterruptedOffer.copyToDelete(deadMarker("m1", "m1.m4a").copy(interrupted = false), false, false))
        assertNull(
            InterruptedOffer.copyToDelete(deadMarker("m1", "m1.m4a").copy(kind = JobQueue.KIND_SUMMARY), false, false)
        )
    }

    @Test
    fun aCopyIntoAMeetingIsWrittenAsideUnderThisProcessesName() {
        val root = Files.createTempDirectory("aside").toFile()
        try {
            val target = File(File(root, "photos").apply { mkdirs() }, "m1_1.jpg")
            val work = CopyAside.workFileFor(target)
            assertEquals(File(target.parentFile, CopyAside.DIR), work.parentFile)
            assertTrue(work.parentFile!!.isDirectory)
            assertTrue(work.name.endsWith("-m1_1.jpg"))
            val token = work.name.removeSuffix("-m1_1.jpg")
            assertFalse(CopyAside.isStale(work.name, token))
            assertTrue(CopyAside.isStale("0123456789ab-m1_1.jpg", token))
            // What the backup and the sweep list: the folder's own files.
            assertEquals(0, target.parentFile!!.listFiles { f -> f.isFile }!!.size)
            work.writeText("x")
            val left = File(work.parentFile, "0123456789ab-m1_2.jpg").apply { writeText("y") }
            CopyAside.sweepStale(root)
            assertTrue(work.isFile)
            assertFalse(left.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun deletingAMeetingReadsTheFilesItNamesAndItsReminders() {
        assertTrue(MeetingAssets.FIELDS.containsAll(Trash.ENTRY_FIELDS))
        assertTrue("actionItems" in MeetingAssets.FIELDS)
    }
}
