package com.meetily.mobile

import com.meetily.mobile.security.NotificationUnlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a locked phone holds back: the notification buttons that end or pause
 * work, and the Quick Settings tile that starts a recording.
 */
class NotificationUnlockTest {

    // --- Which buttons ---------------------------------------------------------

    @Test
    fun endingOrPausingARecordingNeedsThePhoneUnlocked() {
        assertTrue(NotificationUnlock.needsUnlock(RecordingService.ACTION_TOGGLE_PAUSE))
        assertTrue(NotificationUnlock.needsUnlock(RecordingService.ACTION_FINISH))
    }

    @Test
    fun cancellingAnImportOrTheWholeBatchNeedsThePhoneUnlocked() {
        assertTrue(NotificationUnlock.needsUnlock(ImportService.ACTION_CANCEL))
        assertTrue(NotificationUnlock.needsUnlock(ImportService.ACTION_CANCEL_BATCH))
    }

    @Test
    fun stoppingTheOtherJobsNeedsThePhoneUnlocked() {
        assertTrue(NotificationUnlock.needsUnlock(ClearVoiceService.ACTION_CANCEL))
        assertTrue(NotificationUnlock.needsUnlock(PassageService.ACTION_CANCEL))
        assertTrue(NotificationUnlock.needsUnlock(AlignService.ACTION_CANCEL))
        assertTrue(NotificationUnlock.needsUnlock(ModelDownloadService.ACTION_CANCEL))
    }

    @Test
    fun markStaysOneTapFromALockedPhone() {
        // It only adds a bookmark, and the redacted lock-screen version
        // offers it for exactly that reason.
        assertFalse(NotificationUnlock.needsUnlock(RecordingService.ACTION_HIGHLIGHT))
    }

    @Test
    fun startsDismissalsAndUnknownActionsAreNotHeld() {
        assertFalse(NotificationUnlock.needsUnlock(RecordingService.ACTION_START))
        assertFalse(NotificationUnlock.needsUnlock(RecordingService.ACTION_LIVE_DISMISSED))
        assertFalse(NotificationUnlock.needsUnlock(ImportService.ACTION_START))
        assertFalse(NotificationUnlock.needsUnlock(ImportService.ACTION_LIVE_DISMISSED))
        assertFalse(NotificationUnlock.needsUnlock(ModelDownloadService.ACTION_START))
        assertFalse(NotificationUnlock.needsUnlock(SummaryService.ACTION_START))
        // Playback pause and stop are never held: they give nothing away.
        assertFalse(NotificationUnlock.needsUnlock("com.meetily.mobile.playback.PAUSE"))
        assertFalse(NotificationUnlock.needsUnlock("com.meetily.mobile.playback.STOP"))
        assertFalse(NotificationUnlock.needsUnlock(""))
        assertFalse(NotificationUnlock.needsUnlock(null))
    }

    // --- Before Android 12: the service holds the tap back ------------------------

    private fun refuses(
        action: String? = RecordingService.ACTION_FINISH,
        fromNotification: Boolean = true,
        sdkInt: Int = 30,
        deviceLocked: Boolean = true
    ): Boolean = NotificationUnlock.refuses(action, fromNotification, sdkInt) { deviceLocked }

    @Test
    fun aButtonTappedOnALockedPhoneIsLeftAloneBeforeAndroid12() {
        assertTrue(refuses(sdkInt = 26))
        assertTrue(refuses(sdkInt = 30))
        assertTrue(refuses(action = RecordingService.ACTION_TOGGLE_PAUSE))
        assertTrue(refuses(action = ImportService.ACTION_CANCEL_BATCH))
    }

    @Test
    fun theSameButtonWorksOnceThePhoneIsUnlocked() {
        assertFalse(refuses(deviceLocked = false))
    }

    @Test
    fun fromAndroid12TheSystemAsksSoTheServiceDoesNotRefuse() {
        // The button is marked as needing the unlock there; by the time the
        // tap arrives the keyguard may not have gone yet, and refusing then
        // would drop a tap the user just unlocked for.
        assertFalse(refuses(sdkInt = 31))
        assertFalse(refuses(sdkInt = 36))
    }

    @Test
    fun theAppsOwnCancelIsNeverHeldBack() {
        // The import screen and Settings send the same actions, unmarked.
        assertFalse(refuses(action = ImportService.ACTION_CANCEL, fromNotification = false))
        assertFalse(refuses(action = ModelDownloadService.ACTION_CANCEL, fromNotification = false))
    }

    @Test
    fun markIsNotHeldEvenIfItWereMarked() {
        assertFalse(refuses(action = RecordingService.ACTION_HIGHLIGHT))
        assertFalse(refuses(action = null))
    }

    @Test
    fun theKeyguardIsAskedOnlyWhenItDecides() {
        var asked = 0
        val probe = { asked++; true }
        NotificationUnlock.refuses(RecordingService.ACTION_FINISH, false, 30, probe)
        NotificationUnlock.refuses(RecordingService.ACTION_HIGHLIGHT, true, 30, probe)
        NotificationUnlock.refuses(RecordingService.ACTION_FINISH, true, 31, probe)
        assertEquals(0, asked)
        NotificationUnlock.refuses(RecordingService.ACTION_FINISH, true, 30, probe)
        assertEquals(1, asked)
    }

    // --- The Quick Settings tile ------------------------------------------------------

    @Test
    fun beforeAndroid14TheTileWaitsForTheUnlockOnALockedPhone() {
        assertTrue(RecordTileService.unlocksFirst(sdkInt = 26, locked = true))
        assertTrue(RecordTileService.unlocksFirst(sdkInt = 33, locked = true))
        assertFalse(RecordTileService.unlocksFirst(sdkInt = 33, locked = false))
    }

    @Test
    fun fromAndroid14TheSystemDoesTheWaiting() {
        assertFalse(RecordTileService.unlocksFirst(sdkInt = 34, locked = true))
        assertFalse(RecordTileService.unlocksFirst(sdkInt = 36, locked = false))
    }
}
