package com.meetily.mobile

import com.meetily.mobile.data.AtomicJson
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.SpeakerSuggestions
import com.meetily.mobile.data.TranscriptDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/**
 * What waits beside the library for the user to look at it, a second
 * transcript (TranscriptDraft) and proposed speaker names
 * (SpeakerSuggestions), run here on folders: written whole or not at all,
 * and none of it left once its meeting is deleted.
 */
class StagedResultsTest {

    @get:Rule
    val folder = TemporaryFolder()

    /** What the two stores do alike. */
    private class Staged(
        val name: String,
        val write: (dir: File, id: String, json: String) -> Unit,
        val writeUnless: (dir: File, id: String, json: String, deleted: () -> Boolean) -> Unit,
        val delete: (dir: File, id: String) -> Unit
    )

    private val stores = listOf(
        Staged(
            "transcript",
            { dir, id, json -> TranscriptDraft.write(dir, id, json, ready = true) },
            { dir, id, json, deleted -> TranscriptDraft.write(dir, id, json, ready = true, deleted = deleted) },
            { dir, id -> TranscriptDraft.delete(dir, id) }
        ),
        Staged(
            "names",
            { dir, id, json -> SpeakerSuggestions.write(dir, id, json) },
            { dir, id, json, deleted -> SpeakerSuggestions.write(dir, id, json, deleted) },
            { dir, id -> SpeakerSuggestions.delete(dir, id) }
        )
    )

    private fun names(dir: File): Set<String> = dir.list()!!.toSet()

    private fun waitUntilBlocked(thread: Thread) {
        val deadline = System.currentTimeMillis() + 10_000L
        while (thread.state != Thread.State.BLOCKED && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertEquals("the lock was not held", Thread.State.BLOCKED, thread.state)
    }

    @Test
    fun onlyAFinishedCheckIsMarkedReady() {
        val dir = folder.newFolder()
        TranscriptDraft.write(dir, "m1", """{"complete":true}""", ready = true)
        assertEquals(setOf("m1.json", "m1.ok"), names(dir))
        // The next check of the meeting is under way.
        TranscriptDraft.write(dir, "m1", """{"complete":false}""", ready = false)
        assertEquals(setOf("m1.json"), names(dir))
        assertEquals("""{"complete":false}""", File(dir, "m1.json").readText())
    }

    @Test
    fun aSaveThatFailsLeavesWhatThereWasAndNoTemporaryFile() {
        // Where the save writes first, a full disk: every write fails with ENOSPC.
        val full = File("/dev/full")
        assumeTrue(full.exists())
        for (store in stores) {
            val dir = folder.newFolder(store.name)
            store.write(dir, "m1", "first")
            val before = names(dir)
            Files.createSymbolicLink(File(dir, "m1.json.tmp").toPath(), full.toPath())
            store.write(dir, "m1", "second")
            assertEquals(store.name, before, names(dir))
            assertEquals("first", File(dir, "m1.json").readText())
            // For a meeting with nothing staged yet, nothing.
            Files.createSymbolicLink(File(dir, "m2.json.tmp").toPath(), full.toPath())
            store.write(dir, "m2", "second")
            assertEquals(store.name, before, names(dir))
        }
        assertTrue(full.exists())
    }

    @Test
    fun nothingIsStagedForADeletedMeeting() {
        // What MeetingStore.delete and moveOut remember, which need a Context.
        @Suppress("UNCHECKED_CAST")
        val remembered = MeetingStore::class.java.getDeclaredField("tombstones")
            .apply { isAccessible = true }.get(null) as MutableSet<String>
        val id = "deleted-while-a-check-ran"
        for (store in stores) {
            val dir = folder.newFolder(store.name)
            AtomicJson.exclusive { remembered.add(id) }
            try {
                store.write(dir, id, "{}")
                assertEquals(store.name, emptySet<String>(), names(dir))
            } finally {
                MeetingStore.forgetDeleted(id)
            }
            // Put back from Recently deleted, it has its results again.
            store.write(dir, id, "{}")
            assertTrue(store.name, "$id.json" in names(dir))
        }
    }

    @Test
    fun aDeletionDuringASaveFindsAllOfItToDelete() {
        for (store in stores) {
            val dir = folder.newFolder(store.name)
            var found = emptySet<String>()
            // As a meeting is deleted for good: its id is remembered under
            // the library's lock, then what is staged for it goes.
            val deletion = Thread {
                AtomicJson.exclusive { }
                found = names(dir)
                store.delete(dir, "m1")
            }
            store.writeUnless(dir, "m1", "{}") {
                // Not deleted when the save asks; the deletion comes right after.
                deletion.start()
                waitUntilBlocked(deletion)
                false
            }
            deletion.join(10_000L)
            assertFalse(deletion.isAlive)
            assertTrue(store.name, "m1.json" in found)
            assertEquals(store.name, emptySet<String>(), names(dir))
        }
    }

    @Test
    fun deletingTakesWhatACutOffSaveLeft() {
        for (store in stores) {
            val dir = folder.newFolder(store.name)
            val others = setOf("m11.json", "m11.json.tmp", "m11.ok", "1m1.json", "m1x.json.tmp")
            for (name in others) File(dir, name).writeText("another meeting's")
            store.write(dir, "m1", "{}")
            File(dir, "m1.json.tmp").writeText("""{"segments":[""")
            store.delete(dir, "m1")
            assertEquals(store.name, others, names(dir))
            // The same with nothing else staged.
            File(dir, "m1.json.tmp").writeText("""{"segments":[""")
            store.delete(dir, "m1")
            assertEquals(store.name, others, names(dir))
        }
    }

    @Test
    fun whatCutOffSavesLeftGoesAtTheNextStart() {
        val dir = folder.newFolder()
        val kept = setOf("m1.json", "m1.ok", "m2.tmp", "m3.json.tmp.json", "folder.json.tmp")
        File(dir, "folder.json.tmp").mkdir()
        File(dir, "folder.json.tmp/x").writeText("x")
        for (name in kept - "folder.json.tmp") File(dir, name).writeText("{}")
        for (name in listOf("m1.json.tmp", "m4.json.tmp")) File(dir, name).writeText("""{"segments":[""")
        assertEquals(2, MeetingStore.dropTempLeftovers(dir))
        assertEquals(kept, names(dir))
        assertEquals(0, MeetingStore.dropTempLeftovers(dir))
        assertEquals(0, MeetingStore.dropTempLeftovers(File(dir, "missing")))
    }

    @Test
    fun aRunningSaveKeepsItsTemporaryFile() {
        val dir = folder.newFolder()
        var dropped = -1
        val start = Thread { dropped = MeetingStore.dropTempLeftovers(dir) }
        AtomicJson.exclusive {
            // A save, under the lock every one of them holds, between its two steps.
            val tmp = File(dir, "m1.json.tmp").apply { writeText("{}") }
            start.start()
            waitUntilBlocked(start)
            assertTrue(tmp.renameTo(File(dir, "m1.json")))
        }
        start.join(10_000L)
        assertEquals(0, dropped)
        assertEquals(setOf("m1.json"), names(dir))
    }
}
