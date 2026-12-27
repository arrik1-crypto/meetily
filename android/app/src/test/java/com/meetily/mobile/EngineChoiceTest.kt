package com.meetily.mobile

import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.llm.EngineChoice
import com.meetily.mobile.llm.EngineRun
import com.meetily.mobile.security.EndpointApproval
import com.meetily.mobile.security.EndpointApproval.AutoSendQuestion
import com.meetily.mobile.security.EndpointOrigin
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The AI engine chosen in Settings: the on-device engine is in use at the
 * tap, the private endpoint only once Save has been tapped, with its
 * questions asked.
 */
class EngineChoiceTest {

    private val cloud = "https://api.example.com/v1"
    private val origin = EndpointOrigin.parse(cloud)!!.key

    /** Settings as someone has them who once used [cloud] and now uses the phone. */
    private val settings = AppSettings(FakeContext()).apply {
        useLlm = true
        localOnlyLlm = false
        llmBaseUrl = cloud
        llmEngine = "local"
    }

    private fun choice(pending: Boolean = false) =
        EngineChoice({ settings.llmEngine }, { settings.llmEngine = it }, pending)

    @Test
    fun aLookAtTheEndpointWithoutSaveLeavesTheDeviceEngineInUse() {
        val screen = choice()
        assertTrue(screen.onDevice)
        screen.choose(onDevice = false)
        // The screen shows the endpoint and its fields; nothing is stored.
        assertFalse(screen.onDevice)
        assertTrue(screen.pending)
        assertEquals("local", settings.llmEngine)
    }

    @Test
    fun saveEndsTheWait() {
        val screen = choice()
        screen.choose(onDevice = false)
        screen.save()
        assertEquals("endpoint", settings.llmEngine)
        assertFalse(screen.pending)
        assertFalse(screen.onDevice)
        // Another Save changes nothing.
        screen.save()
        assertEquals("endpoint", settings.llmEngine)
    }

    @Test
    fun aSaveWithoutAChoiceStoresNoEngine() {
        val stored = mutableListOf<String>()
        for (engine in listOf("local", "endpoint")) {
            val screen = EngineChoice({ engine }, { stored.add(it) })
            screen.save()
            assertEquals(engine, screen.shown)
        }
        assertTrue(stored.isEmpty())
    }

    @Test
    fun theDeviceEngineIsInUseAtTheTap() {
        settings.llmEngine = "endpoint"
        settings.grantAutoSend(origin)
        val screen = choice()
        screen.choose(onDevice = true)
        assertEquals("local", settings.llmEngine)
        assertTrue(screen.onDevice)
        assertFalse(settings.autoSendGranted)
        // Back to the endpoint: that waits again, although it was in use before.
        screen.choose(onDevice = false)
        assertEquals("local", settings.llmEngine)
        assertFalse(screen.onDevice)
        // And the last choice is the one that counts.
        screen.choose(onDevice = true)
        assertFalse(screen.pending)
        screen.save()
        assertEquals("local", settings.llmEngine)
    }

    @Test
    fun choosingTheEndpointInUseWaitsForNothing() {
        settings.llmEngine = "endpoint"
        settings.grantAutoSend(origin)
        val screen = choice()
        screen.choose(onDevice = false)
        assertFalse(screen.pending)
        screen.save()
        assertTrue(settings.autoSendConsentFor(origin))
    }

    @Test
    fun theChoiceOutlivesTheScreen() {
        val screen = choice()
        screen.choose(onDevice = false)
        val recreated = choice(pending = screen.pending)
        assertFalse(recreated.onDevice)
        assertEquals("local", settings.llmEngine)
        recreated.save()
        assertEquals("endpoint", settings.llmEngine)
    }

    @Test
    fun anEndpointPutInUseByAnotherScreenWaitsForNothing() {
        val screen = choice()
        screen.choose(onDevice = false)
        assertTrue(screen.pending)
        // A Settings screen opened over this one saved it, and asked its questions.
        settings.llmEngine = "endpoint"
        settings.grantAutoSend(origin)
        assertFalse(screen.pending)
        assertFalse(screen.onDevice)
        screen.save()
        assertTrue(settings.autoSendConsentFor(origin))
    }

    @Test
    fun theDeviceEngineStoredFromElsewhereLeavesTheChoice() {
        val screen = choice()
        screen.choose(onDevice = false)
        // The first-run setup finishes behind this screen (OnDeviceAiSetup).
        settings.llmEngine = "local"
        settings.useLlm = true
        assertFalse(screen.onDevice)
        assertEquals("local", settings.llmEngine)

        // Without a choice of its own, the screen follows.
        settings.llmEngine = "endpoint"
        val idle = choice()
        settings.llmEngine = "local"
        assertTrue(idle.onDevice)
    }

    @Test
    fun aSettledChoiceDoesNotComeBackWhenThePhoneIsChosenElsewhere() {
        // Saved here, or tapped while the endpoint was in use already.
        val saved = choice()
        saved.choose(onDevice = false)
        saved.save()
        val tapped = choice()
        tapped.choose(onDevice = false)
        for (screen in listOf(saved, tapped)) {
            // The set-up of the on-device AI puts the phone's engine in use (OnDeviceAiSetup).
            settings.llmEngine = "local"
            assertTrue(screen.onDevice)
            assertFalse(screen.pending)
            // A Save for something else leaves it so.
            screen.save()
            assertEquals("local", settings.llmEngine)
            settings.llmEngine = "endpoint"
        }
    }

    @Test
    fun aSaveThatChangesTheEngineAsksAboutAutomaticSendingAgain() {
        fun asked(screen: EngineChoice, granted: Boolean, consentOrigin: String, titlesOnly: Boolean = false) =
            screen.autoSendQuestion(
                summariesOn = !titlesOnly, titlesOn = titlesOnly, useLlm = true,
                granted = granted, consentOrigin = consentOrigin, planOrigin = origin
            )

        val screen = choice()
        assertEquals(AutoSendQuestion.NONE, asked(screen, granted = false, consentOrigin = ""))
        screen.choose(onDevice = false)
        // A consent, or a refusal, stored for this very address is
        // withdrawn by the change of engine.
        assertEquals(AutoSendQuestion.SUMMARIES, asked(screen, granted = true, consentOrigin = origin))
        assertEquals(AutoSendQuestion.TITLES, asked(screen, granted = false, consentOrigin = origin, titlesOnly = true))
        screen.save()
        assertEquals(AutoSendQuestion.NONE, asked(screen, granted = true, consentOrigin = origin))
        assertEquals(AutoSendQuestion.NONE, asked(screen, granted = false, consentOrigin = origin, titlesOnly = true))
    }

    @Test
    fun theAnswerGivenInTheSaveIsKept() {
        // In the order Settings saves: the engine, then the address with the answer.
        val screen = choice()
        screen.choose(onDevice = false)
        settings.autoSummarize = true
        screen.save()
        assertFalse(settings.autoSummaryAllowed)
        settings.saveEndpoint(cloud, "", "", true, origin, EndpointApproval.Record(origin = origin))
        assertTrue(settings.autoSummaryAllowed)
    }

    @Test
    fun aRunBegunBeforeSaveStaysOnTheDevice() {
        val context = FakeContext()
        val stored = AppSettings(context).apply {
            useLlm = true
            llmBaseUrl = cloud
            llmEngine = "local"
        }
        val screen = EngineChoice({ stored.llmEngine }, { stored.llmEngine = it })
        screen.choose(onDevice = false)
        assertTrue(EngineRun.begin(context).onDevice)
        screen.save()
        assertFalse(EngineRun.begin(context).onDevice)
    }

    // --- Wiring ------------------------------------------------------------------

    private fun file(path: String): String =
        listOf("src", "app/src").map { File("$it/main/$path") }.first { it.exists() }.readText()

    private val screen: String = file("java/com/meetily/mobile/SettingsActivity.kt")

    /** The body of the function whose declaration begins with [start]. */
    private fun body(start: String): String {
        assertEquals(start, 1, screen.split(start).size - 1)
        return screen.substringAfter(start).substringBefore("\n    }\n")
    }

    @Test
    fun theScreenAsksOnlyItsOwnChoice() {
        // Read and written in one place: where the choice is made.
        val made = "EngineChoice(\n            { settings.llmEngine }, { settings.llmEngine = it },\n" +
            "            pending = savedInstanceState?.getBoolean(KEY_ENDPOINT_PENDING, false) ?: false\n"
        assertTrue(screen.contains(made))
        assertFalse(screen.replace(made, "").contains("llmEngine\\b(?!Toggle)".toRegex()))
        // Before anything on the screen can ask it.
        val create = body("    override fun onCreate(savedInstanceState: Bundle?) {")
        assertTrue(create.indexOf("engineChoice = EngineChoice(") in 0 until create.indexOf("setUpAutoWork()"))

        assertTrue(
            body("    override fun onSaveInstanceState(outState: Bundle) {")
                .contains("outState.putBoolean(KEY_ENDPOINT_PENDING, engineChoice.pending)")
        )
        // Back on this screen: the engine may have been stored on another one.
        assertTrue(body("    override fun onResume() {").lines().contains("        showEngine()"))
        // A restored toggle is not a tap.
        assertTrue(
            body("    private fun setUpLlmEngine() {").contains(
                "if (!isChecked || restoringSwitches) return@addOnButtonCheckedListener"
            )
        )
        val restore = body("    override fun onRestoreInstanceState(savedInstanceState: Bundle) {")
        assertTrue(
            restore.indexOf("restoringSwitches = true") < restore.indexOf("showEngine()") &&
                restore.indexOf("showEngine()") < restore.indexOf("restoringSwitches = false")
        )
    }

    @Test
    fun aTapChoosesAndTheScreenShowsWhatIsChosen() {
        // The engine tapped: with nothing or the other one chosen, the toggle
        // would show the device while the endpoint stays in use.
        assertTrue(
            body("    private fun setUpLlmEngine() {").contains(
                "engineChoice.choose(onDevice = checkedId == R.id.engineLocal)\n            applyEngineVisibility()\n"
            )
        )
        assertTrue(
            body("    private fun showEngine() {")
                .contains("if (engineChoice.onDevice) R.id.engineLocal else R.id.engineEndpoint\n")
        )
        // The first-run setup can store the on-device engine behind this screen.
        assertTrue(body("    private fun showOnDeviceAiEnabled() {").lines().contains("        showEngine()"))
    }

    @Test
    fun theScreenSaysWhileTheEndpointWaitsForSave() {
        assertTrue(
            body("    private fun applyEngineVisibility() {").contains(
                "findViewById<View>(R.id.enginePendingNote).visibility =\n" +
                    "            if (engineChoice.pending) View.VISIBLE else View.GONE"
            )
        )
        // Not after it: a notice can keep the screen up.
        val commit = body("    private fun commitSave(plan: SavePlan) {")
        assertTrue(commit.indexOf("\n        applyEngineVisibility()\n") > commit.indexOf("\n        persistAll(plan)\n"))
        val note = file("res/layout/activity_settings.xml")
            .substringAfter("android:id=\"@+id/enginePendingNote\"").substringBefore("/>")
        assertTrue(note, "android:text=\"@string/engine_endpoint_pending\"" in note)
        assertTrue(note, "android:visibility=\"gone\"" in note)
        // It names the engine and the button as the screen does.
        val strings = file("res/values/strings.xml")
        fun string(name: String) = strings.substringAfter("<string name=\"$name\">").substringBefore("</string>")
        val said = string("engine_endpoint_pending")
        assertTrue(said, said.startsWith(string("engine_endpoint")) && string("save_settings") in said)
    }

    @Test
    fun saveStoresTheEngineBeforeTheAnswerAboutIt() {
        val persist = body("    private fun persistAll(plan: SavePlan) {")
        val engine = persist.indexOf("engineChoice.save()")
        assertTrue(engine >= 0)
        assertTrue(engine < persist.indexOf("settings.saveEndpoint("))
        // Save is the only one that does.
        assertEquals(2, screen.split("engineChoice.save()").size)
        // Its questions go by the engine on the screen, and none is left out for the endpoint.
        for ((step, asks) in listOf(
            "    private fun beginSave() {" to "val keyVisible = useLlmSwitch.isChecked && !engineChoice.onDevice\n",
            "    private fun checkPlainHttp(plan: SavePlan) {" to
                "if (!useLlmSwitch.isChecked || engineChoice.onDevice ||\n",
            "    private fun checkCertificate(plan: SavePlan) {" to
                "val inUse = useLlmSwitch.isChecked && !engineChoice.onDevice\n",
            "    private fun askLocalNetworkAfterSave(): Boolean {" to
                "if (!settings.useLlm || engineChoice.onDevice) return false\n",
            "    private fun applyEngineVisibility() {" to "val local = engineChoice.onDevice\n"
        )) {
            assertTrue(step, body(step).contains(asks))
        }
        // The last one, about the switches as they are and the consent as stored.
        assertTrue(
            body("    private fun askAutoSend(plan: SavePlan) {").contains(
                "engineChoice.autoSendQuestion(\n" +
                    "            summaries.isChecked, titles.isChecked, useLlmSwitch.isChecked,\n" +
                    "            settings.autoSendGranted, settings.autoSendOrigin, origin?.key\n        )\n"
            )
        )
        // With the device, and while the endpoint waits for Save, the switches
        // neither ask nor grant, and the one for summaries stays as it was set.
        for ((switch, answer) in listOf(
            "    private fun confirmEndpointSummaries(): Boolean {" to "return true\n",
            "    private fun confirmEndpointTitles() {" to "return\n"
        )) {
            assertTrue(
                switch,
                body(switch).trimStart().startsWith("if (engineChoice.onDevice || engineChoice.pending) $answer")
            )
        }
    }
}
