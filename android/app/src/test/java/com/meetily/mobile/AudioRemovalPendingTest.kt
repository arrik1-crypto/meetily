package com.meetily.mobile

import com.meetily.mobile.data.ClearVoice
import com.meetily.mobile.data.Trash
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A removal of a recording that a process did not live to finish: the next
 * one finishes it only when nothing names what it would delete.
 */
class AudioRemovalPendingTest {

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
}
