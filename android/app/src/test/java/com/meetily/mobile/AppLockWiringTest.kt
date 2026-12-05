package com.meetily.mobile

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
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
