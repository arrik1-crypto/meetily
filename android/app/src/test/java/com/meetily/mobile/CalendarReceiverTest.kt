package com.meetily.mobile

import android.content.pm.PackageManager
import com.meetily.mobile.reminders.Reminders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * A calendar change starts the app only while meeting nudges are on: the
 * receiver is off in the manifest and switched in one place.
 */
class CalendarReceiverTest {

    private val default = PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
    private val enabled = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    private val others = listOf(
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
    )

    private fun moduleFile(path: String): File =
        listOf(path, "app/$path", "android/app/$path").map(::File).firstOrNull { it.exists() }
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }

    @Test
    fun nudgesOnSwitchItOnAndOffPutsItBackToTheManifest() {
        // Just updated from a version without the switch, nudges on; or just switched on.
        assertEquals(enabled, Reminders.calendarReceiverState(true, default))
        assertEquals(default, Reminders.calendarReceiverState(false, enabled))
        for (state in others) {
            assertEquals(enabled, Reminders.calendarReceiverState(true, state))
            assertEquals(default, Reminders.calendarReceiverState(false, state))
        }
    }

    @Test
    fun aStateItAlreadyHasIsNotSetAgain() {
        assertNull(Reminders.calendarReceiverState(true, enabled))
        assertNull(Reminders.calendarReceiverState(false, default))
    }

    @Test
    fun theManifestHasItOff() {
        val receivers = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(moduleFile("src/main/AndroidManifest.xml")).getElementsByTagName("receiver")
        val calendar = (0 until receivers.length).map { receivers.item(it) as Element }
            .single { it.getAttribute("android:name") == ".reminders.CalendarChangedReceiver" }
        assertEquals("false", calendar.getAttribute("android:enabled"))
        // Android's calendar provider is another app: it must still be able to reach it once on.
        assertEquals("true", calendar.getAttribute("android:exported"))
    }

    /** The switch needs a Context, which no unit test has; where it is called is read from the source. */
    @Test
    fun everyStartAndEverySaveSwitchesIt() {
        val reminders = moduleFile("src/main/java/com/meetily/mobile/reminders/Reminders.kt").readText()
        fun body(header: String): String {
            assertTrue(header, header in reminders)
            return reminders.substringAfter(header).substringBefore("\n    }\n")
        }
        // Before anything there can end early, as it does with nudges off.
        val schedule = body("fun scheduleNextCalendarNudge(context: Context) {\n")
        assertTrue(schedule, schedule.startsWith("        quietly { switchCalendarReceiver(context) }\n"))
        val switch = body("private fun switchCalendarReceiver(context: Context) {\n")
        assertTrue(switch, "AppSettings(context).meetingNudges, packages.getComponentEnabledSetting(receiver)" in switch)
        assertTrue(switch, "setComponentEnabledSetting(receiver, state, PackageManager.DONT_KILL_APP)" in switch)
        for (header in listOf("fun rescheduleAll(context: Context) {\n", "fun rescheduleAllIfCleared(context: Context) {\n")) {
            assertTrue(header, "quietly { scheduleNextCalendarNudge(context) }" in body(header))
        }
        assertTrue(
            "Reminders.rescheduleAllIfCleared(this)" in moduleFile("src/main/java/com/meetily/mobile/RecapApp.kt").readText()
        )
        val settings = moduleFile("src/main/java/com/meetily/mobile/SettingsActivity.kt").readText()
        val save = settings.substringAfter("private fun commitSave(plan: SavePlan) {\n").substringBefore("\n    }\n")
        assertTrue(save, save.indexOf("persistAll(plan)") in 0 until save.indexOf("Reminders.rescheduleAll(applicationContext)"))
        // One place only.
        val main = moduleFile("src/main/java")
        val switching = main.walkTopDown()
            .filter { it.extension == "kt" && "setComponentEnabledSetting" in it.readText() }.map { it.name }.toList()
        assertEquals(listOf("Reminders.kt"), switching)
    }
}
