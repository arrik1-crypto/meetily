package com.meetily.mobile

import android.content.Intent
import com.meetily.mobile.security.AppLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app lock's pure rules: when a screen stays locked (the gate and a lock
 * screen already up use the same one), where the unlock is asked for, which
 * returns to the front run the gate, when the lock holds for the playback
 * controls outside the app, what a file viewer started from a meeting is
 * given, when switching a protection off waits for the unlock, and which task
 * the lock screen's Back treats as Recap's own.
 */
class AppLockRulesTest {

    /** [AppLock.lockedNow] with a screen lock set and the phone unlocked unless said otherwise. */
    private fun lockedNow(
        appLockOn: Boolean = true,
        unlocked: Boolean = true,
        screenStarted: Boolean = true,
        awayMs: Long = 0L,
        deviceLocked: Boolean = false,
        credentialUsable: Boolean = true
    ): Boolean = AppLock.lockedNow(
        appLockOn, unlocked, screenStarted, awayMs, { deviceLocked }, { credentialUsable }
    )

    @Test
    fun locksOnlyWhileOnLockedAndCheckable() {
        assertTrue(AppLock.mustLock(unlocked = false, appLockOn = true) { true })
        assertFalse(AppLock.mustLock(unlocked = true, appLockOn = true) { true })
        assertFalse(AppLock.mustLock(unlocked = false, appLockOn = false) { true })
    }

    @Test
    fun aRemovedScreenLockReleasesTheLock() {
        // No credential left to check against: a lock screen already up
        // stands down instead of failing every prompt.
        assertFalse(AppLock.mustLock(unlocked = false, appLockOn = true) { false })
    }

    @Test
    fun theCredentialIsAskedOnlyWhenItDecides() {
        var asked = 0
        val probe = { asked++; true }
        AppLock.mustLock(unlocked = false, appLockOn = false, credentialUsable = probe)
        AppLock.mustLock(unlocked = true, appLockOn = true, credentialUsable = probe)
        assertEquals(0, asked)
        AppLock.mustLock(unlocked = false, appLockOn = true, credentialUsable = probe)
        assertEquals(1, asked)
    }

    // --- The prompt, or Android's own page for the PIN ----------------------------

    @Test
    fun withNoFingerprintOrFaceReadyAndroid10AsksOnThePage() {
        // Its prompt fails at once there, and Recap could not be opened.
        assertTrue(AppLock.asksOnLockPage(sdk = 29, promptFailed = false) { false })
        assertTrue(AppLock.asksOnLockPage(sdk = 29, promptFailed = true) { false })
    }

    @Test
    fun aWorkingFingerprintOnAndroid10KeepsThePromptUntilItFails() {
        assertFalse(AppLock.asksOnLockPage(sdk = 29, promptFailed = false) { true })
        // It answers "cancelled" on some phones when the user turns to the PIN.
        assertTrue(AppLock.asksOnLockPage(sdk = 29, promptFailed = true) { true })
    }

    @Test
    fun everyOtherAndroidKeepsThePrompt() {
        for (sdk in (26..36) - 29) {
            for (failed in listOf(false, true)) for (ready in listOf(false, true)) {
                assertFalse("API $sdk", AppLock.asksOnLockPage(sdk, failed) { ready })
            }
        }
    }

    @Test
    fun theFingerprintIsAskedAboutOnlyWhenItDecides() {
        var asked = 0
        val probe = { asked++; true }
        AppLock.asksOnLockPage(sdk = 28, promptFailed = false, biometricReady = probe)
        AppLock.asksOnLockPage(sdk = 30, promptFailed = false, biometricReady = probe)
        AppLock.asksOnLockPage(sdk = 29, promptFailed = true, biometricReady = probe)
        assertEquals(0, asked)
        AppLock.asksOnLockPage(sdk = 29, promptFailed = false, biometricReady = probe)
        assertEquals(1, asked)
    }

    // --- A return to the front without a start -----------------------------------

    @Test
    fun aReturnWithoutAStartRunsTheGate() {
        // A screen only paused under the lock screen, brought back by a
        // launch that cleared the lock screen away: no start, so the resume
        // has to ask.
        assertTrue(AppLock.resumeRunsGate(followsGatedStart = false))
    }

    @Test
    fun theResumeRightAfterAStartLeavesTheGateToThatStart() {
        // One arrival, one lock screen.
        assertFalse(AppLock.resumeRunsGate(followsGatedStart = true))
    }

    // --- The lock, asked from outside a screen (playback controls) ---------------

    @Test
    fun nothingIsLockedWithTheAppLockOff() {
        assertFalse(lockedNow(appLockOn = false, unlocked = false, screenStarted = false))
        assertFalse(lockedNow(appLockOn = false, awayMs = Long.MAX_VALUE, screenStarted = false))
        // A locked phone alone is not the app lock's business: playback from
        // the lock screen is a feature for those who did not turn it on.
        assertFalse(lockedNow(appLockOn = false, deviceLocked = true))
    }

    @Test
    fun unlockedWithAScreenInFrontIsNotLocked() {
        assertFalse(lockedNow(unlocked = true, screenStarted = true, awayMs = 0L))
        // However long ago every screen was last gone: one is back now.
        assertFalse(lockedNow(unlocked = true, screenStarted = true, awayMs = 3_600_000L))
    }

    @Test
    fun aLockedPhoneIsLockedEvenWhileTheAppIsUnlocked() {
        assertTrue(lockedNow(unlocked = true, screenStarted = true, deviceLocked = true))
        assertTrue(lockedNow(unlocked = true, screenStarted = false, awayMs = 1_000L, deviceLocked = true))
    }

    @Test
    fun notUnlockedIsLocked() {
        // The lock screen itself is up, or nothing was opened yet.
        assertTrue(lockedNow(unlocked = false, screenStarted = true))
        assertTrue(lockedNow(unlocked = false, screenStarted = false, awayMs = Long.MAX_VALUE))
    }

    @Test
    fun leftForLongerThanTheGraceIsLockedBeforeAnyScreenSaysSo() {
        // The gate clears the unlock only at the next screen start; from
        // outside a screen the same half minute is counted here.
        assertFalse(lockedNow(unlocked = true, screenStarted = false, awayMs = 0L))
        assertFalse(lockedNow(unlocked = true, screenStarted = false, awayMs = AppLock.GRACE_MS))
        assertTrue(lockedNow(unlocked = true, screenStarted = false, awayMs = AppLock.GRACE_MS + 1))
        assertTrue(lockedNow(unlocked = true, screenStarted = false, awayMs = Long.MAX_VALUE))
    }

    @Test
    fun theGraceIsHalfAMinute() {
        assertEquals(30_000L, AppLock.GRACE_MS)
    }

    @Test
    fun aRemovedScreenLockOpensThePlaybackControlsAsItOpensTheApp() {
        // Nothing to unlock with: the app opens without a prompt, so its
        // controls are not held either.
        assertFalse(lockedNow(unlocked = false, screenStarted = true, credentialUsable = false))
        assertFalse(
            lockedNow(
                unlocked = true, screenStarted = false, awayMs = Long.MAX_VALUE,
                credentialUsable = false
            )
        )
    }

    @Test
    fun lockedNowAsksTheSystemOnlyWhenItDecides() {
        var askedDevice = 0
        var askedCredential = 0
        val device = { askedDevice++; false }
        val credential = { askedCredential++; true }
        AppLock.lockedNow(false, false, false, Long.MAX_VALUE, device, credential)
        assertEquals(0, askedDevice)
        assertEquals(0, askedCredential)
        // Unlocked and in front: only the phone's own lock is left to ask.
        AppLock.lockedNow(true, true, true, 0L, device, credential)
        assertEquals(1, askedDevice)
        assertEquals(0, askedCredential)
        // The app lock would engage and a screen lock exists: decided.
        AppLock.lockedNow(true, false, true, 0L, device, credential)
        assertEquals(1, askedDevice)
        assertEquals(1, askedCredential)
    }

    @Test
    fun underTheLockASeekOrSkipMovesOnlyAudioThatIsPlaying() {
        // Playing anyway: moving through it shows nothing more.
        assertFalse(AppLock.moveHeld(playing = true) { true })
        // Paused under the lock: a skip would be a way to hear more of it.
        assertTrue(AppLock.moveHeld(playing = false) { true })
        // No lock: nothing is held, playing or not.
        assertFalse(AppLock.moveHeld(playing = false) { false })
        assertFalse(AppLock.moveHeld(playing = true) { false })
    }

    @Test
    fun theLockIsNotAskedForAMoveThroughPlayingAudio() {
        var asked = 0
        AppLock.moveHeld(playing = true) { asked++; true }
        assertEquals(0, asked)
        AppLock.moveHeld(playing = false) { asked++; true }
        assertEquals(1, asked)
    }

    // --- Handing a file to another app's viewer --------------------------------------

    @Test
    fun withTheAppLockOnTheViewerKeepsNoPlaceInTheHistory() {
        val flags = AppLock.viewerFlags(appLockOn = true)
        assertEquals(Intent.FLAG_ACTIVITY_NO_HISTORY, flags and Intent.FLAG_ACTIVITY_NO_HISTORY)
        assertEquals(
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
            flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
        )
        // Not a task of its own: that one stayed in Recents, out of the
        // lock's reach, with its access to the file.
        assertEquals(0, flags and Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    @Test
    fun withTheAppLockOffTheViewerOnlyGetsToReadTheFile() {
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, AppLock.viewerFlags(appLockOn = false))
    }

    // --- Switching a protection off ------------------------------------------------

    @Test
    fun switchingASavedProtectionOffWaitsForTheUnlock() {
        assertTrue(AppLock.offNeedsUnlock(storedOn = true, wantedOn = false, confirmed = false) { true })
    }

    @Test
    fun onceUnlockedTheSwitchOffGoesThrough() {
        assertFalse(AppLock.offNeedsUnlock(storedOn = true, wantedOn = false, confirmed = true) { true })
    }

    @Test
    fun switchingOnOrLeavingAsItIsNeverAsks() {
        assertFalse(AppLock.offNeedsUnlock(storedOn = false, wantedOn = true, confirmed = false) { true })
        assertFalse(AppLock.offNeedsUnlock(storedOn = true, wantedOn = true, confirmed = false) { true })
        // Switched on and off again without saving: nothing saved to protect.
        assertFalse(AppLock.offNeedsUnlock(storedOn = false, wantedOn = false, confirmed = false) { true })
    }

    @Test
    fun withNoScreenLockLeftTheSwitchOffIsAllowed() {
        // The lock itself stands open then (mustLock); asking would only
        // fail, and the setting could never be turned off again.
        assertFalse(AppLock.offNeedsUnlock(storedOn = true, wantedOn = false, confirmed = false) { false })
    }

    @Test
    fun theScreenLockIsAskedAboutOnlyForASwitchOffStillWaiting() {
        var asked = 0
        val probe = { asked++; true }
        AppLock.offNeedsUnlock(storedOn = false, wantedOn = false, confirmed = false, credentialUsable = probe)
        AppLock.offNeedsUnlock(storedOn = true, wantedOn = true, confirmed = false, credentialUsable = probe)
        AppLock.offNeedsUnlock(storedOn = true, wantedOn = false, confirmed = true, credentialUsable = probe)
        assertEquals(0, asked)
        AppLock.offNeedsUnlock(storedOn = true, wantedOn = false, confirmed = false, credentialUsable = probe)
        assertEquals(1, asked)
    }

    // --- The lock screen's Back ------------------------------------------------------

    @Test
    fun ownTaskIsOneListedAsRecaps() {
        assertTrue(AppLock.isOwnTask(12, listOf(7, 12)))
        // A share or Manage space put the lock in another app's task.
        assertFalse(AppLock.isOwnTask(12, listOf(7)))
        assertFalse(AppLock.isOwnTask(12, emptyList()))
    }

    @Test
    fun unreadableTasksKeepTheUsualBack() {
        assertTrue(AppLock.isOwnTask(12, null))
    }
}
