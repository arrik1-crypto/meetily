package com.meetily.mobile

import com.meetily.mobile.UnsavedEdits.Tell
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingMerge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * An edit made on the meeting screen while the phone is full: it is asked
 * for again as the screen goes, and the user is told what became of it,
 * once. It used to be lost without a word when the screen was closed or
 * turned, also with room again by then.
 */
class UnsavedEditsTest {

    private fun UnsavedEdits.fail(byUser: Boolean = true, again: Boolean = false, going: Boolean = false) =
        failed(byUser, again, going)

    @Test
    fun aRunOfFailuresIsToldOnceWhileTheScreenStays() {
        val edits = UnsavedEdits()
        assertFalse(edits.saveFailed)
        assertEquals(Tell.STILL_HERE, edits.fail())
        assertTrue(edits.saveFailed)
        assertEquals(Tell.NOTHING, edits.fail())
        assertEquals(Tell.NOTHING, edits.fail())
        // One that is stored ends the run, and the next failure is news again.
        edits.settled()
        assertFalse(edits.saveFailed)
        assertEquals(Tell.STILL_HERE, edits.fail())
    }

    @Test
    fun aScreenThatGoesTellsOfTheLossOnceWhateverWasToldBefore() {
        val told = UnsavedEdits()
        told.fail()
        assertEquals(Tell.LOST, told.fail(going = true))
        assertEquals(Tell.NOTHING, told.fail(going = true))
        // Failing for the first time as the screen goes: one message, not both.
        val first = UnsavedEdits()
        assertEquals(Tell.LOST, first.fail(going = true))
        assertEquals(Tell.NOTHING, first.fail(going = true))
    }

    @Test
    fun nothingIsToldWhileAnotherSaveIsToCome() {
        for (going in listOf(false, true)) {
            val edits = UnsavedEdits()
            assertEquals(Tell.NOTHING, edits.fail(again = true, going = going))
            assertTrue(edits.saveFailed)
            assertEquals(if (going) Tell.LOST else Tell.STILL_HERE, edits.fail(going = going))
        }
        // The later one was stored: there is nothing to tell.
        val edits = UnsavedEdits()
        edits.fail(again = true)
        edits.settled()
        assertFalse(edits.saveFailed)
    }

    @Test
    fun whatRecapWorksOutAgainIsAskedForAgainButNotToldAsAnEdit() {
        val edits = UnsavedEdits()
        assertEquals(Tell.NOTHING, edits.fail(byUser = false))
        assertTrue(edits.saveFailed)
        assertEquals(Tell.NOTHING, edits.fail(byUser = false, going = true))
        // An edit made since is told all the same.
        assertEquals(Tell.STILL_HERE, edits.fail())
    }

    @Test
    fun aTitleRecapGaveAndTheTextOfAPhotoAreNoEditsOfTheUsers() {
        val base = Meeting(
            id = "a", title = "Meeting 1 Jan", createdAtMs = 1L, photos = mutableListOf("p.jpg")
        )
        fun page(edit: Meeting.() -> Unit) = MeetingMerge.snapshot(base).apply(edit)
        val given = "Garden wall"
        assertFalse(UnsavedEdits.byUser(page { title = given }, base, given))
        assertFalse(UnsavedEdits.byUser(page { photoTexts["p.jpg"] = "Agenda" }, base, null))
        assertFalse(
            UnsavedEdits.byUser(
                page {
                    title = given
                    photoTexts["p.jpg"] = "Agenda"
                },
                base, given
            )
        )
        // The user's own, alone or beside what Recap did.
        assertTrue(UnsavedEdits.byUser(page { title = "Mine" }, base, null))
        assertTrue(UnsavedEdits.byUser(page { title = "Mine" }, base, given))
        assertTrue(UnsavedEdits.byUser(page { starred = true }, base, null))
        assertTrue(
            UnsavedEdits.byUser(
                page {
                    title = given
                    notes = "Typed"
                },
                base, given
            )
        )
        assertTrue(UnsavedEdits.byUser(page { photos.clear() }, base, null))
    }

    private fun find(path: String): String =
        listOf(path, "app/$path", "android/app/$path").map(::File)
            .firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }

    private val screen by lazy { find("src/main/java/com/meetily/mobile/MeetingDetailActivity.kt") }

    private fun body(header: String): String =
        screen.substringAfter(header, "").substringBefore("\n    }\n")
            .also { assertTrue("no $header", it.isNotEmpty()) }

    @Test
    fun everySaveOfTheScreenIsJudged() {
        assertTrue(
            body("    private fun completeSync(").contains(
                "        if (merged == null) saveMissed(pending.ours) else unsaved.settled()\n" +
                    "        val summaryChanged = merged != null"
            )
        )
        assertEquals(
            """
        val base = syncBase
        if (base == null || ours == base || !store.exists(ours.id)) {
            unsaved.settled()
            return
        }
        val tell = unsaved.failed(
            byUser = UnsavedEdits.byUser(ours, base, givenTitle),
            // A removal asks for one more when it ends (confirmRemoveAudio).
            again = syncWanted || summaryDoneWanted || offerReviewsWanted || removingAudio,
            going = isFinishing || isDestroyed || isChangingConfigurations
        )
        val said = when (tell) {
            UnsavedEdits.Tell.NOTHING -> return
            UnsavedEdits.Tell.STILL_HERE -> R.string.storage_change_not_saved
            UnsavedEdits.Tell.LOST -> R.string.storage_changes_lost
        }
        // The application's: this screen may be gone by now.
        Toast.makeText(applicationContext, said, Toast.LENGTH_LONG).show()""",
            body("    private fun saveMissed(ours: Meeting) {")
        )
        // Both titles Recap gives by itself.
        val title = body("    private fun maybeAutoTitle(")
        assertTrue(title.contains("            m.title = offline\n            givenTitle = offline\n"))
        assertTrue(title.contains(" m.title = generated\n                            givenTitle = generated\n"))
        assertEquals(2, title.split(" m.title = ").size - 1)
    }

    @Test
    fun aScreenThatPausesAsksOnceMoreBeforeItWaits() {
        assertEquals(
            "\n        if (unsaved.saveFailed && pendingSync == null) requestSync()",
            body("    private fun saveAgain() {")
        )
        val pause = body("    override fun onPause() {")
        val steps = listOf(
            "        saveEdits()\n",
            "        saveAgain()\n",
            "        if (isFinishing) {\n            flushSync()\n",
            "        } else if (isChangingConfigurations && syncWanted) {\n"
        ).map(pause::indexOf)
        assertTrue("$steps", steps.first() >= 0 && steps == steps.sorted())
    }

    /** Turned, or ended by Android or another screen, while it is out of sight: no onPause tells it. */
    @Test
    fun aScreenThatEndsOutOfSightAsksOnceMoreToo() {
        assertTrue("\n        saveAgain()\n" in body("    override fun onDestroy() {"))
    }

    /**
     * An edit that could not be stored waits with the screen. Once that is
     * out of sight, what was stored meanwhile is newer and stays
     * (MeetingMerge.mergeScreenEdits, late); in sight, the edit wins.
     */
    @Test
    fun anEditThatWaitedOutOfSightIsSavedAsALateOne() {
        val save = body("    private fun startSync() {")
        assertTrue("\n        val late = unsaved.saveFailed && !started\n" in save)
        assertTrue("                    store.syncScreenCopy(base, ours, mark, late)\n" in save)
        assertEquals(1, screen.split("store.syncScreenCopy(").size - 1)
        // In sight from the start of onStart to that of onStop, which Android
        // calls before every onDestroy.
        assertTrue(
            screen.contains(
                "    override fun onStart() {\n        super.onStart()\n        started = true\n"
            )
        )
        assertTrue(screen.contains("    override fun onStop() {\n        started = false\n"))
        assertEquals(3, Regex("""\bstarted = """).findAll(screen).count())
        // The outcome of the save before is known by then.
        val landed = body("    private fun completeSync(")
        val steps = listOf(
            "saveMissed(pending.ours) else unsaved.settled()\n", "offerReviewsWanted) startSync()"
        ).map(landed::indexOf)
        assertTrue("$steps", steps.first() >= 0 && steps == steps.sorted())
    }

    /** Both write the field anew from the list, so what was typed goes into the list first. */
    @Test
    fun namesThatWereTypedAreTakenInBeforeTheirFieldIsWrittenAnew() {
        for (start in listOf("    private fun assignSpeaker(", "    private fun offerSpeakerSuggestions() {")) {
            val code = body(start)
            val saved = code.indexOf("\n        saveEdits()\n")
            assertTrue("$start $saved", saved >= 0 && saved < code.indexOf("m.attendees"))
        }
        // Everywhere else it shows a meeting that was just read, or takes
        // over names only where none were typed (adoptSynced).
        assertEquals(4, screen.split("attendeesInput.setText(").size - 1)
    }

    /** Remove audio says itself that it could not be stored: one failure, one message. */
    @Test
    fun aRemovalOfAudioSpeaksForItself() {
        val removing = body("    private fun confirmRemoveAudio(")
        val steps = listOf(
            "            removingAudio = true\n",
            "            persist(current)\n",
            "                mainHandler.post {\n                    removingAudio = false\n",
            "                    if (!gone) audioStays(id, name, copy, resumeMs)\n",
            "                    saveAgain()\n",
            "                    Toast.makeText(app, said, "
        ).map(removing::indexOf)
        assertTrue("$steps", steps.first() >= 0 && steps == steps.sorted())
        assertEquals(1, removing.split("removingAudio = true").size - 1)
        assertEquals(2, Regex("""\bremovingAudio = """).findAll(screen.replace("var removingAudio = false", "")).count())
    }

    /**
     * A pop-up message shows two lines at most, about 75 characters at the
     * usual text size on Android 12 and later.
     */
    @Test
    fun theMessagesFitAPopUpAndEachSaysItsOwn() {
        val strings = find("src/main/res/values/strings_storage.xml")
        for ((name, says) in listOf(
            "storage_change_not_saved" to "Keep this meeting open", "storage_changes_lost" to "were not saved"
        )) {
            val text = strings.substringAfter("<string name=\"$name\">", "").substringBefore("</string>")
                .replace("\\'", "'")
            assertTrue("$name: $text", text.length in 1..75)
            assertTrue("$name: $text", says in text)
        }
    }

    /** Leaving a page that shows a name with a comma is no edit, so there is nothing to tell. */
    @Test
    fun aPageThatIsLeftUntouchedSavesNoNames() {
        assertEquals(
            """
        val m = meeting ?: return
        val newNotes = notesInput.text.toString()
        val people = Meeting.namesEdited(m.attendees, attendeesInput.text.toString())
        val tags = Meeting.namesEdited(m.tags, tagsInput.text.toString())
        if (newNotes != m.notes || people || tags) {
            m.notes = newNotes
            if (people) m.attendees = Meeting.parseAttendees(attendeesInput.text.toString())
            if (tags) m.tags = Meeting.parseAttendees(tagsInput.text.toString())
            persist(m)
        }""",
            body("    private fun saveEdits() {")
        )
        // Nor does it hold back names that were changed elsewhere.
        val adopts = body("    private fun adoptSynced(")
        assertTrue("if (Meeting.namesEdited(m.attendees, attendeesInput.text.toString())) {" in adopts)
        assertTrue("if (Meeting.namesEdited(m.tags, tagsInput.text.toString())) {" in adopts)
    }
}
