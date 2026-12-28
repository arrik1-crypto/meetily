package com.meetily.mobile

import android.content.Context
import android.content.ContextWrapper
import com.meetily.mobile.data.AtomicJson
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingMerge
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.TranscriptSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * One tap's change to a stored meeting (AtomicJson.change, MeetingStore.mutate
 * and mutateIf) when the phone has too little memory for it: the change is
 * not made, and Recap goes on. A meeting of very many hours can be read for
 * a list and still be too large to rewrite, and so can one from a crafted
 * backup.
 */
class StoreChangeTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, "m1.json") }

    private fun write(text: String): Boolean = AtomicJson.write(folder.root, file.name, text)

    private fun source(name: String): String =
        listOf("src/main/java/com/meetily/mobile/$name", "app/src/main/java/com/meetily/mobile/$name")
            .map(::File).firstOrNull { it.exists() }?.readText()
            ?: throw IllegalStateException("$name not found from ${File(".").absolutePath}")

    @Test
    fun aChangeThatRunsOutOfMemoryBeforeItsWriteLeavesTheFileAsItWas() {
        write("old")
        assertFalse(AtomicJson.change(file) { throw OutOfMemoryError("made up") })
        assertEquals("old", file.readText())
        // The next one goes through, and says what its write said.
        assertTrue(AtomicJson.change(file) { write("new") })
        assertEquals("new", file.readText())
        assertFalse(AtomicJson.change(file) { false })
    }

    /** False would let a caller delete a photo or a recording that the meeting on disk now names. */
    @Test
    fun aChangeThatRunsOutOfMemoryOnceItsWriteHasBegunIsNotToldAsNotMade() {
        write("old")
        val error = OutOfMemoryError("made up")
        try {
            AtomicJson.change(file) {
                write("new")
                throw error
            }
            fail("told as not made")
        } catch (e: OutOfMemoryError) {
            assertSame(error, e)
        }
        assertEquals("new", file.readText())
        assertTrue(AtomicJson.change(file) { write("newer") })
    }

    @Test
    fun anyOtherErrorIsNotSwallowed() {
        for (error in listOf(StackOverflowError("made up"), IllegalStateException("made up"))) {
            try {
                AtomicJson.change(file) { throw error }
                fail("swallowed ${error.javaClass.simpleName}")
            } catch (e: Throwable) {
                assertSame(error, e)
            }
        }
    }

    /** Read, change and write with no other writer in between, as under AtomicJson.exclusive. */
    @Test
    fun changesFromManyThreadsAreAllKept() {
        write("0")
        val threads = List(8) {
            Thread {
                repeat(25) { AtomicJson.change(file) { write("${file.readText().toInt() + 1}") } }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals("200", file.readText())
    }

    private val context by lazy {
        val settings = FakeContext()
        object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = folder.root
            override fun getCacheDir(): File? = null
            override fun getSharedPreferences(name: String, mode: Int) = settings.getSharedPreferences(name, mode)
        }
    }

    private val store by lazy { MeetingStore(context) }

    /** As on a full phone: the new file cannot be written beside the old one. */
    @Test
    fun aChangeThatCannotBeWrittenIsNotToldAsMade() {
        assertTrue(store.save(Meeting(id = "a", title = "Sync", createdAtMs = 1L)))
        val stored = File(folder.root, "meetings/a.json")
        val before = stored.readText()
        assertTrue(File(folder.root, "meetings/a.json.tmp/full").mkdirs())
        assertFalse(store.mutate("a") { it.starred = true })
        assertFalse(
            store.mutateIf("a") {
                it.starred = true
                true
            }
        )
        assertEquals(before, stored.readText())
    }

    /** The page is told that its edit is not stored, also when the stored file cannot be read. */
    @Test
    fun aPagesEditThatCannotBeStoredAnywhereIsNotToldAsStored() {
        val base = Meeting(id = "a", title = "Sync", createdAtMs = 1L)
        val ours = Meeting(id = "a", title = "Mine", createdAtMs = 1L)
        assertTrue(store.save(base))
        val stored = File(folder.root, "meetings/a.json")
        stored.writeText("{ not a meeting")
        // With room, the page's copy is what is left of the meeting.
        assertEquals("Mine", store.syncScreenCopy(base, ours, 0L)?.title)
        assertEquals("Mine", store.load("a")?.title)
        stored.writeText("{ not a meeting")
        assertTrue(File(folder.root, "meetings/a.json.tmp/full").mkdirs())
        assertNull(store.syncScreenCopy(base, ours, 0L))
        assertEquals("{ not a meeting", stored.readText())
    }

    /**
     * A line corrected and notes typed on a full phone, then room again and
     * an accuracy check accepted. Accepting it ends the page out of sight,
     * and the page's last save put its old lines back over the accepted
     * ones, whose draft was already gone.
     */
    @Test
    fun aPageThatEndsOutOfSightLeavesAnAcceptedCheckAlone() {
        fun line(text: String, at: Long) = TranscriptSegment(text = text, timestampMs = at)
        for (checked in listOf(true, false)) {
            val meeting = Meeting(
                id = "a", title = "Sync", createdAtMs = 1L,
                segments = mutableListOf(line("We talked about the budged.", 5L), line("Bye.", 6L))
            )
            assertTrue(store.save(meeting))
            // What the page holds is what its last good save gave back.
            val first = store.load("a")!!
            val base = store.syncScreenCopy(first, MeetingMerge.snapshot(first).apply { starred = !starred }, 6L)!!
            val page = MeetingMerge.snapshot(base)
            page.segments[0] = page.segments[0].copy(text = "We talked about the budget.")
            page.notes = "Typed."
            val full = File(folder.root, "meetings/a.json.tmp/full")
            assertTrue(full.mkdirs())
            assertNull(store.syncScreenCopy(base, MeetingMerge.snapshot(page), 6L))
            assertTrue(full.parentFile!!.deleteRecursively())
            if (checked) {
                assertTrue(
                    store.mutate("a") {
                        it.segments.clear()
                        it.segments.add(line("All of it, heard again.", 5L))
                        it.transcriptModel = "large"
                    }
                )
            }
            assertNotNull(store.syncScreenCopy(base, MeetingMerge.snapshot(page), 6L, late = true))
            val stored = store.load("a")!!
            assertEquals(
                if (checked) listOf("All of it, heard again.") else listOf("We talked about the budget.", "Bye."),
                stored.segments.map { it.text }
            )
            assertEquals(if (checked) "large" else null, stored.transcriptModel)
            assertEquals("Typed.", stored.notes)
            assertTrue(stored.starred)
        }
    }

    /** The recording goes on, and its next snapshot carries what this one did. */
    @Test
    fun aRecordingsSnapshotTooLargeForTheMemoryIsLeftOut() {
        val line = TranscriptSegment(text = "Hello.", timestampMs = 0L)
        assertTrue(
            store.saveRecordingSnapshot(
                Meeting(id = "r", title = "Rec", createdAtMs = 1L, segments = mutableListOf(line)),
                withTitle = true, withNotes = true, withAttendees = true
            )
        )
        val stored = File(folder.root, "meetings/r.json")
        val before = stored.readText()
        val tooLarge = object : AbstractMutableList<TranscriptSegment>() {
            override val size: Int get() = throw OutOfMemoryError("made up")
            override fun get(index: Int) = line
            override fun add(index: Int, element: TranscriptSegment) = Unit
            override fun removeAt(index: Int) = line
            override fun set(index: Int, element: TranscriptSegment) = line
        }
        assertFalse(
            store.saveRecordingSnapshot(
                Meeting(id = "r", title = "Rec 2", createdAtMs = 1L, segments = tooLarge),
                withTitle = true, withNotes = false, withAttendees = false
            )
        )
        assertEquals(before, stored.readText())
        assertTrue(
            store.saveRecordingSnapshot(
                Meeting(id = "r", title = "Rec 2", createdAtMs = 1L, segments = mutableListOf(line, line)),
                withTitle = true, withNotes = false, withAttendees = false
            )
        )
        val next = store.load("r")!!
        assertEquals("Rec 2", next.title)
        assertEquals(2, next.segments.size)
        // Nor is one told as saved that a full phone had no room for.
        val full = stored.readText()
        assertTrue(File(folder.root, "meetings/r.json.tmp/full").mkdirs())
        assertFalse(
            store.saveRecordingSnapshot(
                Meeting(id = "r", title = "Rec 3", createdAtMs = 1L, segments = mutableListOf(line)),
                withTitle = true, withNotes = false, withAttendees = false
            )
        )
        assertEquals(full, stored.readText())
        assertFalse(
            store.saveRecordingSnapshot(
                Meeting(id = "../r", title = "", createdAtMs = 1L),
                withTitle = false, withNotes = false, withAttendees = false
            )
        )
    }

    @Test
    fun aMeetingTooLargeToRewriteKeepsWhatItHad() {
        assertTrue(store.save(Meeting(id = "a", title = "Sync", createdAtMs = 1L)))
        val stored = File(folder.root, "meetings/a.json")
        val before = stored.readText()
        assertFalse(
            store.mutate("a") {
                it.starred = true
                throw OutOfMemoryError("made up")
            }
        )
        assertFalse(
            store.mutateIf("a") {
                it.starred = true
                throw OutOfMemoryError("made up")
            }
        )
        assertEquals(before, stored.readText())
        // Changed, nothing to change, and no such meeting.
        assertTrue(store.mutate("a") { it.starred = true })
        assertTrue(store.load("a")!!.starred)
        val starred = stored.readText()
        assertTrue(
            store.mutateIf("a") {
                it.starred = false
                false
            }
        )
        assertEquals(starred, stored.readText())
        assertFalse(store.mutate("gone") { fail("called without a meeting") })
        assertFalse(store.mutateIf("../a") { true })
    }

    /** Making the bytes takes as much memory again as the text, so it comes before the write counts as begun. */
    @Test
    fun aWriteBeginsOnlyOnceItsBytesAreMade() {
        val write = source("data/AtomicJson.kt").substringAfter("    fun write(").substringBefore("\n    }\n")
        val made = write.indexOf("json.toByteArray(")
        assertTrue(made in 0 until write.indexOf("generations[file.path] = "))
    }

    /** What could not be stored is not told as done, nor as somebody else's doing. */
    @Test
    fun aChangeThatIsNotStoredIsToldAsAFailure() {
        val align = source("AlignService.kt")
        assertTrue(
            align.contains(
                "        if (!written && store.exists(meetingId)) throw java.io.IOException(\"not saved\")\n" +
                    "        return if (written) count else 0\n"
            )
        )
        assertTrue(align.contains("                if (written) saved = held\n"))
        assertTrue(
            source("ClearVoiceService.kt").contains(
                "            return if (!saved && store.exists(meetingId)) Result.FAILED else Result.GONE\n"
            )
        )
        val topics = source("MeetingDetailActivity.kt").substringAfter("    private fun detectTopics(")
            .substringBefore("\n    }\n")
        val told = topics.substringAfterLast("                when {\n").trimStart().lines()
            .first { !it.trimStart().startsWith("//") }.trim()
        assertEquals("!saved -> Toast.makeText(", told)
        assertTrue(topics.contains("                    saved = store.mutate(meetingId) { target ->\n"))
    }

    /** A recording that stays because its meeting could not be saved is not told as gone already. */
    @Test
    fun audioThatStaysIsNotToldAsGone() {
        val removal = source("AudioRemoval.kt").substringAfter("    fun remove(").substringBefore("\n    }\n")
        assertTrue(
            removal.contains(
                "            cleared == Cleared.REMOVED -> bytes\n" +
                    "            cleared == Cleared.FAILED && store.exists(meetingId) -> NOT_SAVED\n" +
                    "            else -> -1L\n"
            )
        )
        assertTrue(AudioRemoval.NOT_SAVED < -1L)
        val said = source("StorageActivity.kt").substringAfter("                val message = when {\n")
            .substringBefore("\n                }\n").lines().map { it.trim() }
        assertEquals(
            listOf(
                "freed >= 0L ->",
                "if (untranscribed) R.string.storage_audio_removed_only else R.string.storage_audio_removed",
                "AudioRemoval.isBlocked(app, meeting.id) -> R.string.storage_audio_busy",
                "freed == AudioRemoval.NOT_SAVED -> R.string.storage_audio_not_saved",
                "else -> R.string.storage_audio_already_gone"
            ),
            said
        )
        // The meeting's own page says it once the save has answered.
        val page = source("MeetingDetailActivity.kt").substringAfter("    private fun confirmRemoveAudio(")
            .substringBefore("\n    }\n").substringAfter("                val released = store.mutateIf(id) { stored ->\n")
        assertTrue(
            page.contains(
                "                val gone = released || !store.exists(id)\n" +
                    "                if (gone) {\n" +
                    "                    AudioRemoval.deleteFiles(app, name, copy)\n" +
                    "                    AudioRemoval.didRemove(app, name)\n                } else {\n"
            )
        )
        assertTrue(
            page.contains(
                "                    !gone -> R.string.storage_audio_not_saved\n" +
                    "                    untranscribed -> R.string.storage_audio_removed_only\n" +
                    "                    else -> R.string.storage_audio_removed\n"
            )
        )
        assertEquals(2, page.split("Toast.makeText(").size)
        assertEquals(3, source("MeetingDetailActivity.kt").split("R.string.storage_audio_removed").size)
        // Whatever came of it, and a recording that stays goes back into the page's own copy.
        assertTrue(
            page.contains(
                "                mainHandler.post {\n" +
                    "                    removingAudio = false\n" +
                    "                    if (!gone) audioStays(id, name, copy, resumeMs)\n" +
                    "                    // For an edit no save could store meanwhile: kept quiet until now.\n" +
                    "                    saveAgain()\n" +
                    "                    Toast.makeText(app, said,"
            )
        )
        val removing = source("MeetingDetailActivity.kt").substringAfter("    private fun confirmRemoveAudio(")
        // Nothing newer may still be on its way when what would be given back is noted.
        assertTrue(removing.contains("            flushSync()\n            val current = meeting ?: return@confirm\n"))
        for ((kept, dropped) in listOf(
            "val copy = current.clearVoiceFile\n" to "current.clearVoiceFile = null\n",
            "val resumeMs = current.transcriptResumeMs\n" to "current.transcriptResumeMs = null\n"
        )) {
            assertTrue(kept, removing.indexOf(kept) in 0 until removing.indexOf(dropped))
        }
        val back = source("MeetingDetailActivity.kt").substringAfter("    private fun audioStays(")
            .substringBefore("\n    }\n")
        assertTrue(
            back.contains(
                "        val m = meeting?.takeIf { it.id == id } ?: return\n" +
                    "        val back = AudioRemoval.giveBack(m, name, copy, resumeMs)\n" +
                    "        // Every copy taken from now on names it again by itself.\n" +
                    "        SYNC_EXECUTOR.execute { audioStaying = null }\n" +
                    "        if (!back) return\n" +
                    "        persist(m)\n"
            )
        )
        assertTrue(back.contains("showPlayerBar(audioFileOrNull() != null)\n"))
        assertTrue(back.contains("        applyTabState()\n"))
        assertTrue(back.contains("        renderMeta(m)\n        renderTranscript(m)\n"))
        assertTrue(back.contains("        invalidateOptionsMenu()"))
    }

    /** The recording goes only once the meeting is stored without it. */
    @Test
    fun aRemovalThatCannotBeStoredDeletesNothing() {
        val recording = File(File(folder.root, "audio").apply { mkdirs() }, "a.aac").apply { writeText("sound") }
        assertTrue(store.save(Meeting(id = "a", title = "Sync", createdAtMs = 1L, audioFile = "a.aac")))
        assertTrue(File(folder.root, "meetings/a.json.tmp/full").mkdirs())
        assertEquals(
            AudioRemoval.Cleared.FAILED to 0L,
            AudioRemoval.clearAndDelete(context, store, "a", clearResume = true) { true }
        )
        assertTrue(recording.exists())
        assertEquals("a.aac", store.load("a")!!.audioFile)
    }

    /**
     * What Remove audio on the meeting's page rests on: one save thread for
     * all of them, and on it first the note, then the page's own save, then
     * the removal, which deletes the file only once the stored meeting has
     * let go of it.
     */
    @Test
    fun theStepsOfARemovalOnThePageKeepTheirOrder() {
        val screen = source("MeetingDetailActivity.kt")
        assertTrue(
            // Eight spaces: the companion's, not one for each screen.
            screen.substringAfter("\n        private val SYNC_EXECUTOR", "").substringBefore("}")
                .contains("java.util.concurrent.Executors.newSingleThreadExecutor {")
        )
        val removing = screen.substringAfter("    private fun confirmRemoveAudio(").substringBefore("\n    }\n")
        val steps = listOf(
            "            if (current.audioFile != name || AudioRemoval.isBlocked(this, current.id)) {\n",
            "            SYNC_EXECUTOR.execute { AudioRemoval.willRemove(app, name) }\n",
            "            current.audioFile = null\n",
            "            persist(current)\n",
            "            SYNC_EXECUTOR.execute {\n",
            "                val released = store.mutateIf(id) { stored ->\n" +
                "                    if (stored.audioFile == name) {\n" +
                "                        stored.audioFile = null\n",
            "                if (gone) {\n                    AudioRemoval.deleteFiles(app, name, copy)\n"
        ).map(removing::indexOf)
        assertTrue("$steps", steps.first() >= 0 && steps == steps.sorted())
        assertEquals(2, removing.split("AudioRemoval.deleteFiles(").size)
    }

    /**
     * A save of the page works on a copy, on the one save thread, what
     * could not be stored is not the base of the next one, one asked for
     * meanwhile follows, and neither a rotation nor a close leaves typed
     * text or a waiting save behind.
     */
    @Test
    fun aPagesSaveLosesNothingThatIsEditedMeanwhile() {
        val screen = source("MeetingDetailActivity.kt")
        fun body(start: String) = screen.substringAfter(start, "").substringBefore("\n    }\n")
        for ((start, line) in listOf(
            "    private fun startSync() {" to
                "        val ours = com.meetily.mobile.data.MeetingMerge.snapshot(m)\n",
            "    private fun startSync() {" to
                "        SYNC_EXECUTOR.execute {\n            pending.task.run()\n",
            "    private fun completeSync(" to
                "        val summaryChanged = merged != null && adoptSynced(pending.ours, merged)\n",
            "    private fun completeSync(" to
                "        if (syncWanted || summaryDoneWanted || offerReviewsWanted) startSync()",
            "    private fun flushSync() {" to
                "        while (true) {\n            val pending = pendingSync ?: return\n" +
                "            completeSync(pending)\n        }",
            "    private fun adoptSynced(" to
                "        if (m.audioFile == ours.audioFile && m.audioFile != merged.audioFile) {\n",
            "    override fun onPause() {" to
                "        if (isFinishing) loadModel?.close()\n        saveEdits()\n",
            "    override fun onPause() {" to
                "        if (isFinishing) {\n            flushSync()\n" +
                "        } else if (isChangingConfigurations && syncWanted) {\n" +
                "            pendingSync?.let { completeSync(it) }\n"
        )) {
            assertTrue(line, body(start).contains(line))
        }
    }

    /**
     * The recording removed on another screen, as after an accuracy check:
     * a page of the meeting that is still open further back would show a
     * player that does nothing.
     */
    @Test
    fun aPageWhoseRecordingWasRemovedElsewhereShowsNoPlayer() {
        val adopts = source("MeetingDetailActivity.kt")
            .substringAfter("    private fun adoptSynced(", "").substringBefore("\n    }\n")
        val audio = adopts.substringAfter("m.audioFile != merged.audioFile) {\n", "").substringBefore("\n        }\n")
        val steps = listOf(
            "            m.audioFile = merged.audioFile\n",
            "            if (live) applyTabState()\n",
            "            if (live && ::playerBar.isInitialized && audioFileOrNull() == null) showPlayerBar(false)\n"
        ).map(audio::indexOf)
        assertTrue("$steps", steps.first() >= 0 && steps == steps.sorted())
    }

    /**
     * The meeting's page drops the recording from its own copy before the
     * removal is stored. When it cannot be stored, no later save of the page
     * may drop it after all, whether one went through before the page took
     * the recording back or not.
     */
    @Test
    fun aPageWhoseRemovalCouldNotBeStoredKeepsTheRecording() {
        for (savedMeanwhile in listOf(false, true)) {
            assertTrue(
                store.save(
                    Meeting(
                        id = "a", title = "Sync", createdAtMs = 1L, audioFile = "a.aac",
                        clearVoiceFile = "a-clear.m4a", transcriptResumeMs = 7L,
                        segments = mutableListOf(TranscriptSegment(text = "Hello.", timestampMs = 5L))
                    )
                )
            )
            var base = store.load("a")!!
            val page = MeetingMerge.snapshot(base)
            page.audioFile = null
            page.clearVoiceFile = null
            page.transcriptResumeMs = null
            val full = File(folder.root, "meetings/a.json.tmp/full")
            assertTrue(full.mkdirs())
            assertNull(store.syncScreenCopy(base, MeetingMerge.snapshot(page), 5L))
            assertFalse(
                store.mutateIf("a") {
                    it.audioFile = null
                    true
                }
            )
            assertTrue(full.parentFile!!.deleteRecursively())
            if (savedMeanwhile) {
                base = store.syncScreenCopy(base, MeetingMerge.snapshot(page), 5L)!!
                assertNull(store.load("a")!!.audioFile)
            }
            assertTrue(AudioRemoval.giveBack(page, "a.aac", "a-clear.m4a", 7L))
            page.notes = "Typed later."
            assertNotNull(store.syncScreenCopy(base, MeetingMerge.snapshot(page), 5L))
            val stored = store.load("a")!!
            assertEquals("a.aac", stored.audioFile)
            assertEquals("a-clear.m4a", stored.clearVoiceFile)
            assertEquals(7L, stored.transcriptResumeMs)
            assertEquals("Typed later.", stored.notes)
            // A copy that names a recording by itself is left alone.
            assertFalse(AudioRemoval.giveBack(page, "b.aac", null, null))
            assertEquals("a.aac", page.audioFile)
            assertEquals("a-clear.m4a", page.clearVoiceFile)
        }
    }

    /**
     * An edit made while the removal is being stored waits in a copy that
     * no longer names the recording. When the removal fails and that save
     * then goes through, it gets the recording back before it is written:
     * stored without it, and with no later save to put it right, the next
     * start would delete a recording the user was told stays.
     */
    @Test
    fun anEditMadeWhileTheRemovalFailsDoesNotLoseTheRecording() {
        assertTrue(
            store.save(
                Meeting(
                    id = "a", title = "Sync", createdAtMs = 1L, audioFile = "a.aac",
                    clearVoiceFile = "a-clear.m4a", transcriptResumeMs = 7L
                )
            )
        )
        val base = store.load("a")!!
        val page = MeetingMerge.snapshot(base)
        page.audioFile = null
        page.clearVoiceFile = null
        page.transcriptResumeMs = null
        page.starred = true
        val waiting = MeetingMerge.snapshot(page)
        assertTrue(AudioRemoval.giveBack(waiting, "a.aac", "a-clear.m4a", 7L))
        assertNotNull(store.syncScreenCopy(base, waiting, 0L))
        val stored = store.load("a")!!
        assertTrue(stored.starred)
        assertEquals("a.aac", stored.audioFile)
        assertEquals("a-clear.m4a", stored.clearVoiceFile)
        assertEquals(7L, stored.transcriptResumeMs)

        // The page does so on its save thread, where the outcome is known
        // before the waiting save runs, and stops once its own copy names
        // the recording again.
        val screen = source("MeetingDetailActivity.kt")
        val save = screen.substringAfter("    private fun startSync() {\n").substringBefore("\n    }\n")
        assertTrue(
            save.contains(
                "                    audioStaying?.invoke(ours)\n" +
                    "                    store.syncScreenCopy(base, ours, mark, late)\n"
            )
        )
        val removing = screen.substringAfter("    private fun confirmRemoveAudio(").substringBefore("\n    }\n")
        val failed = removing.substringAfter("AudioRemoval.didRemove(app, name)\n                } else {\n")
            .substringBefore("\n                }\n")
        assertTrue(
            failed.endsWith("audioStaying = { AudioRemoval.giveBack(it, name, copy, resumeMs) }")
        )
        val set = Regex("""\baudioStaying = """).findAll(screen).count()
        assertEquals(2, set)
    }

    /** Improved notes that could not be stored are said to be just that, in the notification of the run. */
    @Test
    fun notesThatCouldNotBeStoredAreToldSo() {
        val notes = source("SummaryService.kt").substringAfter("    private fun runNotesEnhance(")
            .substringBefore("\n    }\n")
        assertTrue(notes.contains("                unsaved = !store.mutate(meetingId) { target ->\n"))
        assertTrue(notes.contains("                if (unsaved) throw RuntimeException(\"not saved\")\n"))
        assertTrue(notes.contains("            } catch (e: Exception) {\n                failed = true"))
        assertTrue(notes.contains("                    ?: if (unsaved) getString(R.string.notes_save_failed) else null\n"))
    }

    /** One meeting too large for the memory does not end the clean-up, today's and every later one. */
    @Test
    fun theCleanUpReadsNoMeetingWhole() {
        val runner = source("RetentionRunner.kt")
        assertTrue(runner.contains("                    val meeting = store.loadLight(candidate.id) ?: continue\n"))
        assertFalse(runner.contains("store.load("))
        // Started from the screen, its threads end as the daily run does.
        val screen = source("RetentionUi.kt")
        for (step in listOf("plan(app, rule)", "apply(app, plan)")) {
            assertTrue(step, screen.contains("                RetentionRunner.$step\n            } catch (_: Throwable) {\n"))
        }
    }

    /** An error in a summary, notes or speakers run ends the run, not Recap and a recording that goes on beside it. */
    @Test
    fun everyRunOfTheSummaryServiceEndsAsFailedAtAnError() {
        val service = source("SummaryService.kt")
        val threads = service.split("        Thread {\n").size - 1
        assertEquals(3, threads)
        assertEquals(
            threads, service.split("            failOnError(this, meetingId)\n            start()\n").size - 1
        )
        val handler = service.substringAfter("    private fun failOnError(").substringBefore("\n    }\n")
        assertTrue(
            handler.contains(
                "        thread.setUncaughtExceptionHandler { _, error ->\n" +
                    "            if (error is OutOfMemoryError) lastFailure = getString(R.string.platform_error_memory)\n" +
                    "            main.post { finishRun(meetingId, failed = true) }\n"
            )
        )
    }
}
