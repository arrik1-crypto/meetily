package com.meetily.mobile

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.meetily.mobile.data.ClearVoice
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.data.Trash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * A removal of a recording that a process did not live to finish: the next
 * one finishes it only when nothing names what it would delete.
 */
class AudioRemovalPendingTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun held(vararg audio: String) = Trash.Held(audio = audio.toSet())

    @Test
    fun aRemovalTakesTheRecordingAndWhatIsNamedAfterIt() {
        assertEquals(
            listOf("m1.aac", "m1.aac.peaks", "m1.clear.m4a", "m1.clear.m4a.part"),
            AudioRemoval.removedWith("m1.aac")
        )
        assertEquals(listOf("m1.clear.m4a", "m1.clear.m4a.peaks"), AudioRemoval.removedWith("m1.clear.m4a"))
        assertEquals(ClearVoice.copyNameFor("m1.aac"), AudioRemoval.removedWith("m1.aac")[2])
        assertEquals(ClearVoice.partNameFor("m1.aac"), AudioRemoval.removedWith("m1.aac")[3])
    }

    @Test
    fun nothingNamedIsFinished() {
        assertEquals(AudioRemoval.Settle.DELETE, AudioRemoval.settleFor("m1.aac", held()))
        assertEquals(AudioRemoval.Settle.DELETE, AudioRemoval.settleFor("m1.aac", held("m2.aac", "m2.aac.peaks")))
    }

    @Test
    fun aReferenceThatWasNeverClearedIsForgottenAndNothingDeleted() {
        // The process died after the note and before the save.
        assertEquals(AudioRemoval.Settle.FORGET, AudioRemoval.settleFor("m1.aac", held("m1.aac")))
        // Another meeting holds the copy or the waveform named after it.
        assertEquals(AudioRemoval.Settle.FORGET, AudioRemoval.settleFor("m1.aac", held("m1.clear.m4a")))
        assertEquals(AudioRemoval.Settle.FORGET, AudioRemoval.settleFor("m1.aac", held("m1.aac.peaks")))
        assertEquals(AudioRemoval.Settle.FORGET, AudioRemoval.settleFor("m1.aac", held("m1.clear.m4a.part")))
        // Work under way names it (a passage swap, a queued file).
        assertEquals(AudioRemoval.Settle.FORGET, AudioRemoval.settleFor("m1-edit1.aac", held("m1-edit1.aac")))
    }

    /** The notes as Android keeps them: a write that fails still changes its memory, and apply() writes later. */
    private class Notes(private val memory: SharedPreferences) : SharedPreferences by memory {
        var full = true
        var disk = emptySet<String>()

        fun inMemory(): Set<String> = memory.all.values.flatMap { it as Set<*> }.map { "$it" }.toSet()

        override fun edit(): SharedPreferences.Editor {
            val edit = memory.edit()
            return object : SharedPreferences.Editor by edit {
                override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor {
                    edit.putStringSet(key, values)
                    return this
                }

                override fun commit(): Boolean {
                    edit.commit()
                    if (!full) disk = inMemory()
                    return !full
                }
            }
        }
    }

    /** Else the next start would know nothing of a second try that Android cut off. */
    @Test
    fun aNoteThatCouldNotBeWrittenIsWrittenAtTheNextTry() {
        val notes = Notes(FakeContext().getSharedPreferences("notes", 0))
        val phone = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = notes
        }
        AudioRemoval.willRemove(phone, "full.aac")
        assertEquals(emptySet<String>(), notes.disk)
        notes.full = false
        AudioRemoval.willRemove(phone, "full.aac")
        assertEquals(setOf("full.aac"), notes.disk)
        AudioRemoval.willRemove(phone, "next.aac")
        assertEquals(setOf("full.aac", "next.aac"), notes.disk)
        // Each goes when its removal is over.
        AudioRemoval.didRemove(phone, "full.aac")
        assertEquals(setOf("next.aac"), notes.inMemory())
        AudioRemoval.didRemove(phone, "next.aac")
        assertEquals(emptySet<String>(), notes.inMemory())
    }

    /** A phone with its settings in memory and its meetings in [folder]. */
    private val phone by lazy {
        val settings = FakeContext()
        object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = folder.root
            override fun getCacheDir(): File? = null
            override fun getSharedPreferences(name: String, mode: Int) = settings.getSharedPreferences(name, mode)
        }
    }

    private fun noted(): Set<String> =
        phone.getSharedPreferences("audio_removal_pending", 0).getStringSet("names", null).orEmpty()

    /** Else the sweep that runs beside a removal would delete its files, or drop its note, under it. */
    @Test
    fun aRemovalThisProcessIsDoingIsNotOneAnEarlierOneLeft() {
        AudioRemoval.willRemove(phone, "now.aac")
        assertEquals(setOf("now.aac"), noted())
        assertFalse(AudioRemoval.hasPending(phone))
        // Over: a note of the same recording is an earlier process's again.
        AudioRemoval.didRemove(phone, "now.aac")
        assertEquals(emptySet<String>(), noted())
        phone.getSharedPreferences("audio_removal_pending", 0).edit()
            .putStringSet("names", setOf("now.aac")).apply()
        assertTrue(AudioRemoval.hasPending(phone))
    }

    /** Its recording stays, and so does the note, for the sweep to forget: this process is done with it. */
    @Test
    fun aRemovalThatCouldNotBeSavedIsLeftToTheSweep() {
        val store = MeetingStore(phone)
        assertTrue(store.save(Meeting(id = "a", title = "Sync", createdAtMs = 1L, audioFile = "stays.aac")))
        assertTrue(File(folder.root, "meetings/a.json.tmp/full").mkdirs())
        val (cleared, freed) = AudioRemoval.clearAndDelete(phone, store, "a", clearResume = false) { true }
        assertEquals(AudioRemoval.Cleared.FAILED, cleared)
        assertEquals(0L, freed)
        assertEquals("stays.aac", store.load("a")!!.audioFile)
        assertEquals(setOf("stays.aac"), noted())
        assertTrue(AudioRemoval.hasPending(phone))
    }
}
