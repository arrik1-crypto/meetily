package com.meetily.mobile

import android.speech.SpeechRecognizer
import com.meetily.mobile.RecognizerChoice.Kind
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element

/**
 * Android's speech service: which recognizer a session uses, and that the
 * text under "Prefer on-device transcription" and the confirmations say the
 * same thing the recording does.
 */
class RecognizerChoiceTest {

    private val switchStates = listOf(true, false)
    private val phones = listOf(true, false)

    @Test
    fun theOfflineRecognizerNeedsTheSwitchAndThePhone() {
        assertEquals(Kind.ON_DEVICE, RecognizerChoice.decide(preferOffline = true, onDeviceOnPhone = true))
        assertEquals(
            Kind.DEFAULT_ASKED_OFFLINE,
            RecognizerChoice.decide(preferOffline = true, onDeviceOnPhone = false)
        )
        assertEquals(Kind.DEFAULT, RecognizerChoice.decide(preferOffline = false, onDeviceOnPhone = true))
        assertEquals(Kind.DEFAULT, RecognizerChoice.decide(preferOffline = false, onDeviceOnPhone = false))
    }

    @Test
    fun theDefaultRecognizerIsAskedToWorkOfflineWhileTheSwitchIsOn() {
        // The switch did nothing at all on a phone without an offline
        // recognizer of its own; now the default one is at least asked.
        assertTrue(RecognizerChoice.asksOffline(RecognizerChoice.decide(true, false)))
        // Not without the switch, and not the offline recognizer itself.
        assertFalse(RecognizerChoice.asksOffline(RecognizerChoice.decide(false, false)))
        assertFalse(RecognizerChoice.asksOffline(RecognizerChoice.decide(false, true)))
        assertFalse(RecognizerChoice.asksOffline(RecognizerChoice.decide(true, true)))
    }

    @Test
    fun theTextUnderTheSwitchSaysWhatThisPhoneWillDo() {
        assertEquals(
            R.string.setting_prefer_offline_desc_used,
            RecognizerChoice.descriptionRes(preferOffline = true, onDeviceOnPhone = true)
        )
        assertEquals(
            R.string.setting_prefer_offline_desc_unused,
            RecognizerChoice.descriptionRes(preferOffline = false, onDeviceOnPhone = true)
        )
        // No offline recognizer: said whichever way the switch stands.
        assertEquals(
            R.string.setting_prefer_offline_desc_none,
            RecognizerChoice.descriptionRes(preferOffline = true, onDeviceOnPhone = false)
        )
        assertEquals(
            R.string.setting_prefer_offline_desc_none,
            RecognizerChoice.descriptionRes(preferOffline = false, onDeviceOnPhone = false)
        )
    }

    @Test
    fun theConfirmationLeavesServersOutOnlyForTheOfflineRecognizer() {
        assertEquals(
            R.string.privacy_system_engine_body_offline,
            RecognizerChoice.warningRes(preferOffline = true, onDeviceOnPhone = true)
        )
        assertEquals(
            R.string.privacy_system_engine_body,
            RecognizerChoice.warningRes(preferOffline = false, onDeviceOnPhone = true)
        )
        // The switch is on but the phone cannot honour it: the dialog used
        // to say "unless … your phone supports it" and leave it at that.
        assertEquals(
            R.string.privacy_system_engine_body_no_offline,
            RecognizerChoice.warningRes(preferOffline = true, onDeviceOnPhone = false)
        )
        assertEquals(
            R.string.privacy_system_engine_body_no_offline,
            RecognizerChoice.warningRes(preferOffline = false, onDeviceOnPhone = false)
        )
    }

    @Test
    fun theWordingFollowsTheRecognizerTheSessionUses() {
        // Whatever the switch and the phone, the screen claims the offline
        // recognizer exactly when the service will create it. Asking the
        // default one to work offline does not count: it may not.
        for (preferOffline in switchStates) {
            for (onPhone in phones) {
                val offline = RecognizerChoice.decide(preferOffline, onPhone) == Kind.ON_DEVICE
                val case = "switch=$preferOffline phone=$onPhone"
                assertEquals(
                    case,
                    offline,
                    RecognizerChoice.descriptionRes(preferOffline, onPhone) ==
                        R.string.setting_prefer_offline_desc_used
                )
                assertEquals(
                    case,
                    offline,
                    RecognizerChoice.warningRes(preferOffline, onPhone) ==
                        R.string.privacy_system_engine_body_offline
                )
            }
        }
    }

    @Test
    fun turningTheSwitchOffAsksWhileTheSpeechServiceIsTheEngine() {
        assertTrue(RecognizerChoice.offNeedsWarning(checked = false, speechServiceSelected = true))
        // The on-device engine ignores the switch: nothing to confirm.
        assertFalse(RecognizerChoice.offNeedsWarning(checked = false, speechServiceSelected = false))
        // Turning it on, or putting it back on Cancel, never asks.
        assertFalse(RecognizerChoice.offNeedsWarning(checked = true, speechServiceSelected = true))
        assertFalse(RecognizerChoice.offNeedsWarning(checked = true, speechServiceSelected = false))
    }

    @Test
    fun theSwitchOffWarningAlwaysNamesServers() {
        for (onPhone in phones) {
            assertNotEquals(
                R.string.privacy_system_engine_body_offline,
                RecognizerChoice.warningRes(preferOffline = false, onDeviceOnPhone = onPhone)
            )
        }
    }

    // --- A recognizer with no offline model for the language ------------------

    @Test
    fun aMissingOfflineModelIsNamedWhenTheSwitchAskedForOne() {
        val missing = listOf(
            SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
            SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
        )
        for (error in missing) {
            assertTrue(RecognizerChoice.missingOfflineModel(Kind.ON_DEVICE, error))
            assertTrue(RecognizerChoice.missingOfflineModel(Kind.DEFAULT_ASKED_OFFLINE, error))
            // The switch was off: nothing offline was asked for, so the
            // status says what it always said.
            assertFalse(RecognizerChoice.missingOfflineModel(Kind.DEFAULT, error))
        }
    }

    @Test
    fun otherErrorsAreNotBlamedOnTheModel() {
        val others = listOf(
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_CLIENT,
            SpeechRecognizer.ERROR_AUDIO
        )
        for (kind in Kind.values()) {
            for (error in others) assertFalse(RecognizerChoice.missingOfflineModel(kind, error))
        }
    }

    // --- The strings themselves, and the service's use of the decision -----

    /** Unit tests run from the module directory; the others are fallbacks. */
    private fun moduleFile(path: String): File {
        val candidates = listOf(path, "app/$path", "android/app/$path")
        return candidates.map(::File).firstOrNull { it.exists() }
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    private fun strings(file: String): Map<String, String> {
        val root = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(moduleFile("src/main/res/values/$file")).documentElement
        val nodes = root.getElementsByTagName("string")
        return (0 until nodes.length).associate {
            val e = nodes.item(it) as Element
            e.getAttribute("name") to e.textContent
        }
    }

    @Test
    fun onlyTheOfflineWordingIsSilentAboutServers() {
        val settings = strings("strings.xml")
        val privacy = strings("strings_privacy.xml")
        val offline = listOf(
            settings.getValue("setting_prefer_offline_desc_used"),
            privacy.getValue("privacy_system_engine_body_offline")
        )
        val servers = listOf(
            settings.getValue("setting_prefer_offline_desc_unused"),
            settings.getValue("setting_prefer_offline_desc_none"),
            privacy.getValue("privacy_system_engine_body"),
            privacy.getValue("privacy_system_engine_body_no_offline")
        )
        for (text in offline) assertFalse(text, "servers" in text)
        for (text in servers) assertTrue(text, "servers" in text)
        // A phone without an offline model is told so in both places.
        assertTrue("no offline speech model" in settings.getValue("setting_prefer_offline_desc_none"))
        assertTrue("no offline speech model" in privacy.getValue("privacy_system_engine_body_no_offline"))
        // The sentence that promised on-device audio on every phone is gone.
        assertFalse(settings.containsKey("setting_prefer_offline_desc"))
    }

    @Test
    fun theServiceReadsTheSwitchOnceAsTheSessionStarts() {
        val service = moduleFile("src/main/java/com/meetily/mobile/RecordingService.kt").readText()
        // One read, in startSessionIfNeeded. createRecognizer runs again
        // between utterances and used to read it there, every time.
        assertEquals(1, Regex("""settings\.preferOfflineRecognition""").findAll(service).count())
        val create = service.substringAfter("private fun createRecognizer()")
            .substringBefore("private fun recognizerIntent()")
        assertFalse(create, "settings." in create)
        assertTrue(create, "sessionRecognizer" in create)
        val intent = service.substringAfter("private fun recognizerIntent()")
            .substringBefore("private fun muteSystemSounds()")
        assertTrue(intent, "RecognizerIntent.EXTRA_PREFER_OFFLINE" in intent)
        assertTrue(intent, "RecognizerChoice.asksOffline(sessionRecognizer)" in intent)
    }

    @Test
    fun theStatusLineNamesAMissingOfflineModel() {
        val service = moduleFile("src/main/java/com/meetily/mobile/RecordingService.kt").readText()
        val onError = service.substringAfter("override fun onError(error: Int)")
            .substringBefore("override fun onEvent(")
        assertTrue(onError, "RecognizerChoice.missingOfflineModel(sessionRecognizer, error)" in onError)
        assertTrue(onError, "R.string.status_no_offline_model" in onError)
        // It points to both ways out.
        val text = strings("strings.xml").getValue("status_no_offline_model")
        assertTrue(text, "language pack" in text)
        assertTrue(text, "Prefer on-device transcription" in text)
    }
}
