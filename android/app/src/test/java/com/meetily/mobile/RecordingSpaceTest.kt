package com.meetily.mobile

import com.meetily.mobile.data.RecordingSpace
import com.meetily.mobile.data.RecordingSpace.Level
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a recording is refused or warned about for lack of free space. */
class RecordingSpaceTest {

    private val mib = 1024L * 1024L

    @Test
    fun theLinesStandForTheTimesTheyAreNamedAfter() {
        // 64 kbps, and a 7-byte header on each of 15.6 frames a second.
        val bytesAnHour = 3_600.0 * (64_000 / 8 + 16_000 / 1_024.0 * 7)
        val minutes = { bytes: Long -> bytes / bytesAnHour * 60 }
        assertEquals(29.0, bytesAnHour / 1e6, 0.5)
        assertEquals(30.0, minutes(RecordingSpace.START_AT_LEAST_BYTES), 5.0)
        assertEquals(60.0, minutes(RecordingSpace.ALMOST_FULL_BELOW_BYTES), 10.0)
        assertEquals(120.0, minutes(RecordingSpace.LOW_BELOW_BYTES), 20.0)
    }

    @Test
    fun onlyARecordingThatIsNothingButAudioIsRefused() {
        assertFalse(RecordingSpace.mayStart(15 * mib - 1, audioOnly = true))
        assertTrue(RecordingSpace.mayStart(15 * mib, audioOnly = true))
        // Space that cannot be read is 0.
        assertFalse(RecordingSpace.mayStart(0L, audioOnly = true))
        // Live words are worth having without the audio.
        assertTrue(RecordingSpace.mayStart(0L, audioOnly = false))
    }

    @Test
    fun aRecordingStartedWithLittleSpaceIsWarnedAbout() {
        assertEquals(Level.ENOUGH, RecordingSpace.atStart(60 * mib))
        assertEquals(Level.LOW, RecordingSpace.atStart(60 * mib - 1))
        assertEquals(Level.LOW, RecordingSpace.atStart(30 * mib))
        assertEquals(Level.ALMOST_FULL, RecordingSpace.atStart(30 * mib - 1))
        assertEquals(Level.ALMOST_FULL, RecordingSpace.atStart(0L))
    }

    @Test
    fun fallingBelowThirtyMegabytesIsSaidOnce() {
        var said = RecordingSpace.atStart(200 * mib)
        val changes = mutableListOf<Level>()
        for (free in listOf(100, 59, 31, 29, 31, 28, 45, 5)) {
            val now = RecordingSpace.whileRecording(said, free * mib)
            if (now != said) changes += now
            said = now
        }
        // Between the two lines nothing is said that was not said before.
        assertEquals(listOf(Level.ALMOST_FULL), changes)
    }

    @Test
    fun whatWasSaidIsTakenBackOnceThereIsRoomAgain() {
        assertEquals(Level.ENOUGH, RecordingSpace.whileRecording(Level.ALMOST_FULL, 60 * mib))
        assertEquals(Level.ENOUGH, RecordingSpace.whileRecording(Level.LOW, 60 * mib))
        assertEquals(Level.LOW, RecordingSpace.whileRecording(Level.LOW, 40 * mib))
        assertEquals(Level.ALMOST_FULL, RecordingSpace.whileRecording(Level.LOW, 30 * mib - 1))
    }

    @Test
    fun aFailedWriteIsPutDownToAFullPhoneOnlyWhenItIsNearlyFull() {
        assertTrue(RecordingSpace.isFull(0L))
        assertTrue(RecordingSpace.isFull(15 * mib - 1))
        assertFalse(RecordingSpace.isFull(15 * mib))
    }
}
