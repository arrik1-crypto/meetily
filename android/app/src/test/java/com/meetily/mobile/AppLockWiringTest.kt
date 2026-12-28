package com.meetily.mobile

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element

/**
 * The app lock's rules are tested in AppLockRulesTest; this checks the
 * places that have to ask them. Without these, deleting the gate from a
 * return to the front, or a refusal from a playback control outside the
 * app, would fail no test.
 */
class AppLockWiringTest {

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun moduleFile(path: String): File {
        val candidates = listOf(path, "app/$path", "android/app/$path")
        return candidates.map(::File).firstOrNull { it.exists() }
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    private fun source(name: String): String =
        moduleFile("src/main/java/com/meetily/mobile/$name").readText()

    /** The body of the function that starts with [header], indented by [indent]. */
    private fun body(source: String, header: String, indent: String = "    "): String {
        assertTrue(header, header in source)
        return source.substringAfter(header).substringBefore("\n$indent}\n")
    }

    // --- The gate ---------------------------------------------------------------

    @Test
    fun aScreenReturningToTheFrontRunsTheGate() {
        val lock = source("security/AppLock.kt")
        val tracker = "        "
        val resumed = body(lock, "override fun onActivityResumed(", tracker)
        assertTrue(resumed, "gate(activity)" in resumed)
        assertTrue(resumed, "resumeRunsGate(" in resumed)
        val started = body(lock, "override fun onActivityStarted(", tracker)
        assertTrue(started, "gate(activity)" in started)
    }

    // --- Android 10: the PIN page instead of the prompt -----------------------------

    /** [parts] follow each other in [text], in this order. */
    private fun inOrder(text: String, vararg parts: String) {
        var from = 0
        for (part in parts) {
            val at = text.indexOf(part, from)
            assertTrue("$part\nmissing, or out of order, in\n$text", at >= 0)
            from = at + part.length
        }
    }

    @Test
    fun theRuleDecidesWhetherAndroidsOwnPageOpens() {
        val open = body(source("security/AppLock.kt"), "fun openLockPage(")
        inOrder(
            open,
            "asksOnLockPage(Build.VERSION.SDK_INT, promptFailed) {",
            ".canAuthenticate(Authenticators.BIOMETRIC_WEAK) ==",
            "BiometricManager.BIOMETRIC_SUCCESS",
            "if (!onPage) return false",
            // No screen lock left: no page, and the caller's prompt decides.
            ".createConfirmDeviceCredentialIntent(title, text) ?: return false",
            "launcher.launch(page)",
            "true",
            "catch (_: Exception)",
            "false"
        )
    }

    @Test
    fun theLockScreenTriesThePageBeforeThePrompt() {
        inOrder(
            body(source("LockActivity.kt"), "private fun showPrompt()"),
            " {\n        prompting = true\n        if (AppLock.openLockPage(\n",
            "this, lockPage, getString(R.string.lock_title),",
            "getString(R.string.lock_subtitle), promptFailed",
            "pageOpen = true",
            "unlockButton.isEnabled = false\n            return\n        }\n",
            // Everywhere else, and when no page opened.
            "BiometricPrompt(",
            "prompt.authenticate(info)"
        )
    }

    @Test
    fun onlyAnUnlockOnThePageOpensTheLockScreen() {
        val lock = source("LockActivity.kt")
        inOrder(
            body(lock, "private val lockPage =", "        "),
            "pageOpen = false",
            "if (answer.resultCode == RESULT_OK) onUnlocked() else onNotUnlocked()"
        )
        inOrder(body(lock, "private fun onUnlocked()"), "AppLock.noteUnlocked()", "finish()")
        // Cancelled, on the page or in the prompt: locked, with the button
        // to ask again, unless no screen lock is left.
        val not = body(lock, "private fun onNotUnlocked()")
        inOrder(
            not, "prompting = false", "promptFailed = true", "unlockButton.isEnabled = true",
            "if (!AppLock.shouldLock(this)) finish()"
        )
        assertFalse(not, "noteUnlocked" in not)
        val prompt = body(lock, "private fun showPrompt()")
        inOrder(
            prompt,
            "override fun onAuthenticationSucceeded(", "onUnlocked()",
            "override fun onAuthenticationError(", "onNotUnlocked()"
        )
        assertTrue(lock, "unlockButton.setOnClickListener { showPrompt() }" in lock)
        assertTrue(lock, "unlockButton.isEnabled = true" in body(lock, "override fun onStop()"))
    }

    @Test
    fun aLockScreenThatComesBackUnderThePageOpensNoSecondOne() {
        // Android starts the screen before it hands over the page's answer,
        // and may have made the screen anew meanwhile.
        val lock = source("LockActivity.kt")
        inOrder(
            body(lock, "override fun onCreate("),
            "pageOpen = savedInstanceState?.getBoolean(KEY_PAGE_OPEN) ?: false",
            "promptFailed = savedInstanceState?.getBoolean(KEY_PROMPT_FAILED) ?: false",
            "prompting = pageOpen"
        )
        inOrder(
            body(lock, "override fun onSaveInstanceState("),
            "outState.putBoolean(KEY_PAGE_OPEN, pageOpen)",
            "outState.putBoolean(KEY_PROMPT_FAILED, promptFailed)"
        )
        // One started while a PIN was still being typed elsewhere has
        // nothing left to ask once that was right.
        inOrder(
            body(lock, "override fun onStart()"),
            "if (!AppLock.shouldLock(this)) {\n            finish()\n            return\n        }\n",
            "if (!prompting) showPrompt()"
        )
    }

    @Test
    fun thePagesAnswerReachesTheLockScreen() {
        // Android hands no answer to a screen with noHistory, and none
        // across tasks: the right PIN would not open Recap.
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(moduleFile("src/main/AndroidManifest.xml")).documentElement
        val screens = manifest.getElementsByTagName("activity")
        val lock = (0 until screens.length).map { screens.item(it) as Element }
            .single { it.getAttribute("android:name") == ".LockActivity" }
        for (name in listOf("android:noHistory", "android:launchMode", "android:taskAffinity")) {
            assertFalse(name, lock.hasAttribute(name))
        }
    }

    @Test
    fun aPhoneWithoutAFingerprintReaderCanAlwaysUseItsScreenLock() {
        // Asked for by the prompt, and by the question whether the lock can
        // be switched on at all.
        inOrder(
            source("security/AppLock.kt"),
            "private const val AUTHENTICATORS =\n" +
                "        Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL\n",
            ".canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS",
            "fun authenticators(): Int = AUTHENTICATORS\n"
        )
    }

    @Test
    fun switchingAProtectionOffTriesThePageBeforeThePrompt() {
        val settings = source("SettingsActivity.kt")
        inOrder(
            body(settings, "private fun askUnlockToSwitchOff("),
            "if (lockPageOpen) return",
            "if (AppLock.shouldLock(this)) {",
            "getString(R.string.lock_confirm_off_title)",
            "if (AppLock.openLockPage(this, lockPage, title, null, lockPromptFailed)) {\n" +
                "            lockPageOpen = true\n            return\n        }\n",
            "BiometricPrompt(",
            "override fun onAuthenticationError(", "lockPromptFailed = true", "settleWithoutUnlock()",
            "prompt.authenticate(info)"
        )
    }

    @Test
    fun theAnswerOfThePageSettlesTheSwitches() {
        val settings = source("SettingsActivity.kt")
        // Unlocked first: the page may have been open for longer than the
        // app lock waits, and its lock screen would come up over the switch.
        inOrder(
            body(settings, "private val lockPage =", "        "),
            "lockPageOpen = false",
            "if (answer.resultCode == RESULT_OK) {",
            "AppLock.noteUnlocked()",
            "settleProtectionSwitches(unlocked = true)",
            "} else {",
            "settleWithoutUnlock()"
        )
        // Cancelled: back on, unless no screen lock is left to ask for.
        assertTrue(
            settings,
            "private fun settleWithoutUnlock() =\n" +
                "        settleProtectionSwitches(unlocked = !AppLock.canUseLock(this))" in settings
        )
    }

    @Test
    fun aSettingsScreenThatComesBackUnderThePageOpensNoSecondOne() {
        val settings = source("SettingsActivity.kt")
        // Read before the switches get their listeners: a restored switch
        // that is off runs its own again.
        inOrder(
            body(settings, "override fun onCreate("),
            "getBoolean(KEY_LOCK_PAGE_OPEN, false)",
            "getBoolean(KEY_LOCK_PROMPT_FAILED, false)",
            "setUpSecuritySection()"
        )
        inOrder(
            body(settings, "override fun onSaveInstanceState("),
            "outState.putBoolean(KEY_LOCK_PAGE_OPEN, lockPageOpen)",
            "outState.putBoolean(KEY_LOCK_PROMPT_FAILED, lockPromptFailed)"
        )
        // Never stuck: with the focus back no page can be open.
        val focus = body(settings, "override fun onWindowFocusChanged(")
        assertTrue(focus, "if (hasFocus) lockPageOpen = false" in focus)
    }

    @Test
    fun theNewLauncherOfSettingsKeepsThePlacesOfTheOthers() {
        // An answer finds its launcher by the order they are made in, also
        // the answer to a picker that was open while Recap was updated.
        val launchers = Regex("private val (\\w+) =\\s+registerForActivityResult\\(")
            .findAll(source("SettingsActivity.kt")).map { it.groupValues[1] }.toList()
        assertEquals(
            listOf(
                "exportBackup", "exportBackupEncrypted", "importBackup", "exportLibrary",
                "localNetworkPermission", "nudgePermissions", "lockPage"
            ),
            launchers.take(7)
        )
    }

    // --- Playback controls outside the app -----------------------------------------

    @Test
    fun playFromOutsideIsRefusedWhileTheLockHolds() {
        val play = body(source("MeetingPlayback.kt"), "internal fun playFromOutside(")
        val check = play.indexOf("if (lockedOutside()) return")
        assertTrue(play, check >= 0)
        assertTrue(play, play.indexOf("play(context)") > check)
    }

    @Test
    fun seekAndSkipFromOutsideAskWhetherTheMoveIsHeld() {
        val playback = source("MeetingPlayback.kt")
        val seek = body(playback, "internal fun seekFromOutside(")
        val seekCheck = seek.indexOf("if (moveHeldOutside()) return")
        assertTrue(seek, seekCheck >= 0)
        assertTrue(seek, seek.indexOf("seekTo(ms)") > seekCheck)
        val skip = body(playback, "internal fun skipFromOutside(")
        val skipCheck = skip.indexOf("if (moveHeldOutside()) return")
        assertTrue(skip, skipCheck >= 0)
        assertTrue(skip, skip.indexOf("skipBy(deltaMs)") > skipCheck)
        // Held only for audio that is not playing, and then by the lock.
        val held = body(playback, "private fun moveHeldOutside()")
        assertTrue(held, "AppLock.moveHeld(isPlaying()) { lockedOutside() }" in held)
    }

    @Test
    fun pauseAndStopFromOutsideAlwaysWork() {
        val playback = source("MeetingPlayback.kt")
        for (header in listOf("internal fun pauseFromOutside(", "internal fun stopFromOutside(")) {
            val control = body(playback, header)
            assertFalse(control, "lockedOutside()" in control)
            assertFalse(control, "moveHeldOutside()" in control)
        }
    }

    // --- A file opened from a meeting ------------------------------------------------

    @Test
    fun anAttachmentOpensWithTheViewerFlagsAndNoTaskOfItsOwn() {
        val open = body(source("MeetingDetailActivity.kt"), "private fun openAttachment(")
        assertTrue(open, "AppLock.viewerFlags(settings.appLock)" in open)
        assertFalse(open, "FLAG_ACTIVITY_NEW_TASK" in open)
    }

    // --- What the lock screen and Settings say -----------------------------------------

    @Test
    fun theSummaryDoneNoticeHasANeutralVersionForTheLockScreen() {
        val done = body(source("SummaryService.kt"), "private fun postDoneNotification(")
        assertTrue(done, ".setVisibility(NotificationCompat.VISIBILITY_PRIVATE)" in done)
        assertTrue(done, ".setPublicVersion(" in done)
        // The public version carries the fixed title, never the failure text.
        val public = done.substringAfter(".setPublicVersion(")
        assertFalse(public, "setContentText" in public)
        assertFalse(public, "lastFailure" in public)
    }

    @Test
    fun theAppLockDescriptionDoesNotPromiseAQuietLockScreen() {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(moduleFile("src/main/res/values/strings.xml")).documentElement
        val nodes = root.getElementsByTagName("string")
        val text = (0 until nodes.length).map { nodes.item(it) as Element }
            .first { it.getAttribute("name") == "setting_app_lock_desc" }.textContent
        // Reminders show in full on a lock screen set to show contents,
        // which is Android's usual setting.
        assertFalse(text, "while the phone is unlocked" in text)
        assertTrue(text, "lock screen" in text)
    }
}
