package com.meetily.mobile.security

import android.app.Activity
import android.app.Application
import android.app.Dialog
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import androidx.activity.result.ActivityResultLauncher
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators
import androidx.core.view.doOnAttach
import com.meetily.mobile.LockActivity
import com.meetily.mobile.data.AppSettings

/**
 * Process-wide app-lock state, enforced from Application-level lifecycle
 * callbacks so every screen is covered without per-activity code. The app
 * locks on process start and again after sitting in the background beyond a
 * short grace window; LockActivity is then pushed over whatever screen is
 * resuming. The same callbacks apply FLAG_SECURE (screenshot/recents
 * blocking) when that setting is on.
 */
object AppLock {

    /** Background time after which the app re-locks. */
    internal const val GRACE_MS = 30_000L

    private const val AUTHENTICATORS =
        Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL

    @Volatile private var unlocked = false
    private var startedCount = 0
    private var lastAllStoppedAt = 0L

    /** True once the user has authenticated this session (see GRACE_MS). */
    fun isUnlocked(): Boolean = unlocked

    /** True when the device has any credential the lock can ask for. */
    fun canUseLock(context: Context): Boolean =
        BiometricManager.from(context)
            .canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    fun authenticators(): Int = AUTHENTICATORS

    fun noteUnlocked() {
        unlocked = true
    }

    /**
     * Whether the unlock is asked for on Android's own page for the PIN,
     * pattern or password ([openLockPage]) instead of in the prompt. Only on
     * Android 10. Its prompt fails at once on a phone without fingerprint or
     * face hardware, where Recap could then not be opened at all, and on some
     * phones it answers "cancelled" when the user turns to the PIN. So the
     * page asks when no fingerprint or face is ready ([biometricReady], asked
     * last) and once a prompt ended without an unlock ([promptFailed]).
     * Before Android 10 the biometric library opens that page itself, and
     * from Android 11 the prompt asks for the PIN itself.
     */
    fun asksOnLockPage(
        sdk: Int,
        promptFailed: Boolean,
        biometricReady: () -> Boolean
    ): Boolean = sdk == 29 && (promptFailed || !biometricReady())

    /**
     * Opens that page over [context]'s screen when it has to ask
     * ([asksOnLockPage]), headed [title], with [text] under it (null: what
     * Android writes there). Its answer goes to [launcher], RESULT_OK for an
     * unlock and anything else for none. False when the prompt has to ask,
     * also because the page does not open or no screen lock is left: a
     * prompt with nothing to ask for fails at once, and the caller stays
     * locked or stands down as after any failed prompt.
     */
    fun openLockPage(
        context: Context,
        launcher: ActivityResultLauncher<Intent>,
        title: String,
        text: String?,
        promptFailed: Boolean
    ): Boolean {
        val onPage = asksOnLockPage(Build.VERSION.SDK_INT, promptFailed) {
            BiometricManager.from(context).canAuthenticate(Authenticators.BIOMETRIC_WEAK) ==
                BiometricManager.BIOMETRIC_SUCCESS
        }
        if (!onPage) return false
        return try {
            // Deprecated for the prompt, which is what fails on Android 10.
            @Suppress("DEPRECATION")
            val page = context.getSystemService(KeyguardManager::class.java)
                ?.createConfirmDeviceCredentialIntent(title, text) ?: return false
            launcher.launch(page)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(Tracker())
    }

    /**
     * True when a screen must stay behind the lock now. The gate asks it for
     * every starting screen, and LockActivity asks it on each start and after
     * a failed prompt, so a lock screen already up stands down by the same
     * rule as the gate.
     */
    fun shouldLock(context: Context): Boolean =
        mustLock(unlocked, AppSettings(context).appLock) { canUseLock(context) }

    /**
     * The lock rule itself. If the device credential was removed after the
     * setting was turned on, there is nothing to authenticate against —
     * don't dead-bolt the user out of their own data. [credentialUsable] is
     * asked last, and only when the answer still depends on it.
     */
    fun mustLock(
        unlocked: Boolean,
        appLockOn: Boolean,
        credentialUsable: () -> Boolean
    ): Boolean = appLockOn && !unlocked && credentialUsable()

    /**
     * Whether a screen's return to the front runs the gate. Every return
     * does, except the resume that directly follows a start
     * ([followsGatedStart]): the start ran it already.
     */
    internal fun resumeRunsGate(followsGatedStart: Boolean): Boolean = !followsGatedStart

    /**
     * True while the app lock keeps the meetings from whoever holds the
     * phone, asked from outside any screen: the playback controls in the
     * notification, on the lock screen and on a headset reach the audio
     * without one (MeetingPlayback). The setting is on and either the phone
     * is locked, or a screen opened now would get the lock screen. Main
     * thread, like the screen callbacks whose counts it reads.
     */
    fun lockedNow(context: Context): Boolean =
        lockedNow(
            appLockOn = AppSettings(context).appLock,
            unlocked = unlocked,
            screenStarted = startedCount > 0,
            awayMs = if (lastAllStoppedAt == 0L) {
                Long.MAX_VALUE
            } else {
                SystemClock.elapsedRealtime() - lastAllStoppedAt
            },
            deviceLocked = { deviceLocked(context) },
            credentialUsable = { canUseLock(context) }
        )

    /**
     * The rule behind [lockedNow]. The gate clears the unlock only when the
     * next screen starts, so the time since the last screen left ([awayMs],
     * with no [screenStarted]) is weighed here as the gate will weigh it
     * then. As in [mustLock], the app lock stands down when no screen lock
     * is left to ask for; a phone that is locked ([deviceLocked]) counts
     * whatever the app lock's own state.
     */
    fun lockedNow(
        appLockOn: Boolean,
        unlocked: Boolean,
        screenStarted: Boolean,
        awayMs: Long,
        deviceLocked: () -> Boolean,
        credentialUsable: () -> Boolean
    ): Boolean {
        if (!appLockOn) return false
        val wouldLock = !unlocked || (!screenStarted && awayMs > GRACE_MS)
        return (wouldLock && credentialUsable()) || deviceLocked()
    }

    /**
     * Whether a seek or a skip from outside any screen is held back now.
     * While the lock holds ([lockedNow]) it is, unless the audio is already
     * playing ([playing]): moving through audio that plays anyway gives away
     * nothing the playing does not. Starting the audio stays held whenever
     * the lock holds, and pausing and stopping never are (MeetingPlayback).
     * [lockedNow] is asked only for paused audio.
     */
    fun moveHeld(playing: Boolean, lockedNow: () -> Boolean): Boolean =
        !playing && lockedNow()

    /**
     * The flags for handing a meeting's file to another app's viewer
     * (MeetingDetailActivity.openAttachment): read access to that one file
     * and, with the app lock on ([appLockOn]), no place in the history. The
     * viewer is not one of Recap's screens, so the lock never covers it.
     * Kept out of the history, it runs in Recap's task and Android finishes
     * it as soon as the user leaves it (not when the screen merely turns
     * off, with the phone's own lock in front). Its access to the file ends
     * with it, and the way back from Recents starts the meeting screen,
     * which runs the gate. In a task of its own it stayed in Recents, file
     * and access and all, out of the lock's reach. Without the app lock the
     * viewer stays in the history as it always has.
     */
    fun viewerFlags(appLockOn: Boolean): Int =
        Intent.FLAG_GRANT_READ_URI_PERMISSION or
            (if (appLockOn) Intent.FLAG_ACTIVITY_NO_HISTORY else 0)

    /**
     * Whether the phone itself is locked behind its PIN, pattern, password
     * or biometric. Locked when that cannot be asked: what depends on the
     * answer is refused then, never let through.
     */
    fun deviceLocked(context: Context): Boolean =
        try {
            context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked ?: true
        } catch (_: Exception) {
            true
        }

    /**
     * Whether switching a protection off (the app lock, or hiding content
     * from screenshots) has to wait for the unlock the lock screen asks for.
     * Only one that is saved as on ([storedOn]) and asked to go off
     * ([wantedOn] false) without that unlock given yet ([confirmed]): a
     * moment with the app open must not be enough to remove it for good.
     * With no screen lock left there is nothing to ask for, and the lock
     * itself stands open ([mustLock]), so the change goes through.
     */
    fun offNeedsUnlock(
        storedOn: Boolean,
        wantedOn: Boolean,
        confirmed: Boolean,
        credentialUsable: () -> Boolean
    ): Boolean = storedOn && !wantedOn && !confirmed && credentialUsable()

    /**
     * Whether the task [taskId] is one of Recap's own. [ownTaskIds] are the
     * ids of the tasks ActivityManager.getAppTasks lists (those whose root is
     * a Recap activity), or null when they could not be read, which counts as
     * Recap's own: that keeps the lock screen's long-standing back behaviour.
     * A share, an Open with or Android's Manage space can put Recap's screens
     * in another app's task, which is not listed.
     */
    fun isOwnTask(taskId: Int, ownTaskIds: Collection<Int>?): Boolean =
        ownTaskIds == null || taskId in ownTaskIds

    /**
     * Set/clear FLAG_SECURE on a live window. Used by the tracker at creation
     * time and by Settings when the toggle changes on-screen.
     */
    fun applySecureFlag(activity: Activity) {
        if (AppSettings(activity).secureScreen) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    /**
     * Applies the same FLAG_SECURE decision to a dialog or bottom sheet.
     *
     * Window flags are not inherited: a Dialog gets its own window, so with
     * only the activity secured a screenshot or a shared screen blacks out
     * the screen underneath yet shows the sheet on top of it, meeting text
     * and all. Call before show(); see showSecure for AlertDialog builders.
     */
    fun secure(dialog: Dialog) {
        val window = dialog.window ?: return
        if (AppSettings(dialog.context).secureScreen) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    /**
     * Adds the flag to a window that Android opens by itself and hands to
     * nobody, as it does for the list of a Spinner. [view] is in that window
     * or on its way there: the flag is added as it arrives, before the
     * window is drawn for the first time.
     */
    fun secureWindowOf(view: View) {
        if (!AppSettings(view.context).secureScreen) return
        view.doOnAttach {
            val root = it.rootView
            val params = root.layoutParams as? WindowManager.LayoutParams ?: return@doOnAttach
            if (params.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) return@doOnAttach
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_SECURE
            it.context.getSystemService(WindowManager::class.java).updateViewLayout(root, params)
        }
    }

    /**
     * Every activity currently alive, so the flag can be pushed to all of
     * them when the setting changes.
     *
     * Weak, so a leaked reference here can never keep an Activity alive.
     */
    private val liveActivities =
        java.util.Collections.newSetFromMap(java.util.WeakHashMap<Activity, Boolean>())

    /**
     * Re-applies FLAG_SECURE to every live window.
     *
     * Applying it at creation time alone was not enough: turning on "block
     * screenshots" in Settings only ever protected the Settings window, which
     * was then finished. MainActivity and any open meeting were created
     * earlier and kept their unprotected windows — still screenshottable,
     * still in the recents thumbnail — while the UI said the protection was
     * on. It only became true after those screens happened to be recreated,
     * which the user has no way to know.
     *
     * This is called when the setting changes, not on every start, so the
     * recreate-storm hazard the tracker's comment describes is untouched.
     */
    fun applySecureFlagToAll() {
        for (activity in liveActivities.toList()) {
            try {
                if (!activity.isFinishing && !activity.isDestroyed) applySecureFlag(activity)
            } catch (_: Exception) {
            }
        }
    }

    private class Tracker : Application.ActivityLifecycleCallbacks {

        // FLAG_SECURE is decided once per window, before first draw. It is
        // deliberately NOT reapplied in onActivityStarted: mutating window
        // flags during a night-mode recreate storm churns the Surface at the
        // worst possible moment and has been seen to wedge the window.
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            liveActivities.add(activity)
            applySecureFlag(activity)
        }

        /**
         * Screens whose start ran the gate and whose resume has not followed
         * yet. That resume is the same arrival, and a second launch made
         * right behind the first is not folded into it by
         * FLAG_ACTIVITY_SINGLE_TOP (the first lock screen is not running
         * yet), which would leave a spare lock screen under the one shown.
         * Weak, as [liveActivities] is.
         */
        private val gatedAtStart =
            java.util.Collections.newSetFromMap(java.util.WeakHashMap<Activity, Boolean>())

        override fun onActivityStarted(activity: Activity) {
            if (startedCount == 0 && lastAllStoppedAt != 0L &&
                SystemClock.elapsedRealtime() - lastAllStoppedAt > GRACE_MS
            ) {
                unlocked = false
            }
            startedCount++
            gatedAtStart.add(activity)
            gate(activity)
        }

        /**
         * A screen can come back to the front without a start: one that was
         * only paused under the lock screen, not yet stopped, when a launch
         * that clears the screens above it (the tile, the widget or a nudge
         * reaching the recording screen) takes the lock screen away. The
         * gate runs for that return too, or the screen would stay up with
         * no lock over it.
         */
        override fun onActivityResumed(activity: Activity) {
            if (resumeRunsGate(followsGatedStart = gatedAtStart.remove(activity))) gate(activity)
        }

        private fun gate(activity: Activity) {
            // Checked on every start and return, with no "lock screen
            // already up" flag: a cancelled prompt leaves LockActivity alive,
            // and an earlier flag that skipped the check then let anything
            // started in that window — a notification tap, the widget, a
            // share — draw meeting content over the unauthenticated lock
            // screen. Duplicates are left to FLAG_ACTIVITY_SINGLE_TOP below.
            if (activity !is LockActivity && shouldLock(activity)) {
                // Posted so the launch happens after the current lifecycle
                // transaction, never from inside onStart or onResume dispatch
                // (which can interleave with an AppCompat recreate). If the
                // activity is being torn down by the time the post runs,
                // stand down — the next activity start re-runs the gate.
                activity.window.decorView.post {
                    if (!activity.isFinishing && !activity.isDestroyed && !unlocked) {
                        activity.startActivity(
                            Intent(activity, LockActivity::class.java)
                                // No duplicate when it is already on top;
                                // when it is not, a new one goes on top of
                                // whatever just started, which is the point.
                                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                // Covers the screen on its first frame rather
                                // than sliding in over it, so the screen it
                                // guards is not shown during an open animation.
                                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                        )
                    }
                }
            }
        }

        override fun onActivityStopped(activity: Activity) {
            gatedAtStart.remove(activity)
            startedCount--
            if (startedCount <= 0) {
                startedCount = 0
                lastAllStoppedAt = SystemClock.elapsedRealtime()
            }
        }

        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {
            liveActivities.remove(activity)
        }
    }
}
