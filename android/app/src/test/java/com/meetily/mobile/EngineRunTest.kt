package com.meetily.mobile

import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.llm.EngineRun
import com.meetily.mobile.security.EndpointGuard
import com.meetily.mobile.security.LlmEndpointException
import com.meetily.mobile.summarize.LlmClient
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * One AI run uses one engine: what Settings says is asked once, when the run
 * begins. A run on the phone never opens a connection afterwards, and a run
 * on the endpoint stops at its next request once something else is chosen.
 */
class EngineRunTest {

    private val lan = "http://192.168.1.20:11434/v1"
    private val cloud = "https://api.example.com/v1"

    // --- The decision ------------------------------------------------------------

    @Test
    fun aRunOnTheDeviceMayNeverSend() {
        val run = EngineRun(onDevice = true) { cloud }
        assertTrue(run.onDevice)
        assertFalse(run.maySend(cloud))
        assertFalse(EngineRun(onDevice = true) { "" }.maySend(""))
    }

    @Test
    fun aRunOnTheEndpointMaySendOnlyWhileItsAddressIsTheOneInUse() {
        var now: String? = lan
        val run = EngineRun(onDevice = false) { now }
        assertTrue(run.maySend(lan))
        now = null
        assertFalse(run.maySend(lan))
        now = cloud
        assertFalse(run.maySend(lan))
        now = lan
        assertTrue(run.maySend(lan))
    }

    @Test
    fun onlyAnEndpointInUseGivesAnAddress() {
        assertEquals(lan, EngineRun.endpointFor(true, "endpoint", lan, restricted = false))
        assertNull(EngineRun.endpointFor(false, "endpoint", lan, restricted = false))
        assertNull(EngineRun.endpointFor(true, "local", lan, restricted = false))
        assertNull(EngineRun.endpointFor(true, "endpoint", lan, restricted = true))
        // As EngineRouting: what is not recognised is not taken for the device.
        assertEquals(lan, EngineRun.endpointFor(true, "something-new", lan, restricted = false))
    }

    @Test
    fun theStoredChoiceIsReadOnceAndLaterChangesOnlyStopARun() {
        val context = FakeContext()
        val settings = AppSettings(context)
        settings.useLlm = true
        settings.llmBaseUrl = cloud
        settings.localOnlyLlm = false
        settings.llmEngine = "local"
        val local = EngineRun.begin(context)
        settings.llmEngine = "endpoint"
        val endpoint = EngineRun.begin(context)
        assertTrue(local.onDevice)
        assertFalse(local.maySend(cloud))
        assertFalse(endpoint.onDevice)
        assertTrue(endpoint.maySend(cloud))

        settings.llmEngine = "local"
        assertFalse(endpoint.maySend(cloud))
        assertFalse(endpoint.onDevice)
        settings.llmEngine = "endpoint"
        assertTrue(endpoint.maySend(cloud))

        settings.useLlm = false
        assertFalse(endpoint.maySend(cloud))
        settings.useLlm = true
        settings.llmBaseUrl = lan
        assertFalse(endpoint.maySend(cloud))
        settings.llmBaseUrl = cloud
        assertTrue(endpoint.maySend(cloud))

        // Local-only AI turned on since: the guard was asked without it.
        settings.localOnlyLlm = true
        assertFalse(endpoint.maySend(cloud))
        assertTrue(EngineRun.begin(context).maySend(cloud))
    }

    // --- Requests ----------------------------------------------------------------

    private val lines = List(400) { "line $it " + "word ".repeat(15) }

    /** Every way to ask an engine anything, by name. */
    private fun everyRequest(address: String, engine: EngineRun): Map<String, () -> Unit> {
        val tagged = lines.map { it to null as String? }
        val blocks = listOf("Weekly sync" to lines.joinToString("\n"))
        val text = lines.joinToString("\n")
        return mapOf(
            "summarize" to { LlmClient.summarize(address, "key", "m", true, engine, text, "") },
            "title" to { LlmClient.title(address, "key", "m", true, engine, text, "") },
            "suggestSpeakersWindowed" to
                { LlmClient.suggestSpeakersWindowed(address, "key", "m", true, engine, tagged, emptyList()) },
            "suggestSpeakers" to
                { LlmClient.suggestSpeakers(address, "key", "m", true, engine, tagged, emptyList()) },
            "chaptersWindowed" to { LlmClient.chaptersWindowed(address, "key", "m", true, engine, lines) },
            "chapters" to { LlmClient.chapters(address, "key", "m", true, engine, lines) },
            "ask" to {
                LlmClient.ask(address, "key", "m", true, engine, text, "", "", emptyList(), emptyList(), "Who?")
            },
            "askLibrary" to { LlmClient.askLibrary(address, "key", "m", true, engine, blocks, "Who?") },
            "enhanceNotes" to { LlmClient.enhanceNotes(address, "key", "m", true, engine, "notes", text) },
            "catchUp" to { LlmClient.catchUp(address, "key", "m", true, engine, text) },
            "preBrief" to { LlmClient.preBrief(address, "key", "m", true, engine, "Weekly sync", blocks) },
            "digest" to { LlmClient.digest(address, "key", "m", true, engine, blocks) }
        ).mapValues { (_, ask) -> { ask(); Unit } }
    }

    @Test(timeout = 60_000)
    fun nothingARunOnTheDeviceAsksReachesTheEndpoint() {
        FakeEndpoint().use { endpoint ->
            // The endpoint is chosen by now, saved and confirmed.
            endpoint.inUse()
            val run = EngineRun(onDevice = true) { endpoint.address }
            for ((name, ask) in everyRequest(endpoint.address, run)) {
                try {
                    ask()
                    fail("$name: there is no on-device engine in a unit test")
                } catch (e: IllegalStateException) {
                    // The on-device engine was asked, and says it is not there.
                    assertEquals(name, "On-device AI is not initialized", e.message)
                }
            }
            assertEquals(0, endpoint.connections.get())
        }
    }

    @Test(timeout = 60_000)
    fun aRunWhoseEndpointIsNoLongerChosenSendsNothing() {
        FakeEndpoint().use { endpoint ->
            val context = endpoint.inUse()
            val run = EngineRun.begin(context)
            AppSettings(context).llmEngine = "local"
            for ((name, ask) in everyRequest(endpoint.address, run)) {
                try {
                    ask()
                    fail("$name: sent to an endpoint no longer chosen")
                } catch (e: LlmEndpointException) {
                    // The sentence may be saved, whichever of the two is used.
                    assertEquals(name, e.savedText, e.message)
                }
            }
            assertEquals(0, endpoint.connections.get())
        }
    }

    @Test(timeout = 60_000)
    fun everyRequestOfARunWhoseEndpointStaysChosenIsSent() {
        FakeEndpoint().use { endpoint ->
            val run = EngineRun.begin(endpoint.inUse())
            for ((name, ask) in everyRequest(endpoint.address, run)) {
                val before = endpoint.requests.size
                ask()
                assertTrue(name, endpoint.requests.size > before)
            }
        }
    }

    @Test(timeout = 60_000)
    fun aRunInWindowsStopsBeforeTheNextOneOnceTheDeviceIsChosen() {
        FakeEndpoint().use { endpoint ->
            val context = endpoint.inUse()
            val run = EngineRun.begin(context)
            var windows = 0
            try {
                LlmClient.suggestSpeakersWindowed(
                    endpoint.address, "key", "m", true, run, lines.map { it to null }, emptyList()
                ) { index, total ->
                    windows = total
                    if (index == 2) AppSettings(context).llmEngine = "local"
                }
                fail("the run went on")
            } catch (_: LlmEndpointException) {
            }
            assertTrue(windows > 2)
            assertEquals(1, endpoint.connections.get())
            assertEquals(1, endpoint.requests.size)
        }
    }

    @Test(timeout = 60_000)
    fun aChoiceMadeWhileConnectingStillStopsTheRequest() {
        FakeEndpoint().use { endpoint ->
            endpoint.inUse()
            // Chosen when the request began, and no longer once connected.
            val asked = AtomicInteger()
            val run = EngineRun(onDevice = false) {
                endpoint.address.takeIf { asked.incrementAndGet() == 1 }
            }
            try {
                LlmClient.title(endpoint.address, "key", "m", true, run, "transcript", "")
                fail("sent after the choice")
            } catch (e: LlmEndpointException) {
                assertEquals(e.savedText, e.message)
            }
            assertEquals(2, asked.get())
            assertTrue(endpoint.requests.isEmpty())
        }
    }

    /** Local-only AI is held to in the client too, whoever asks: a public address is refused before any socket. */
    @Test(timeout = 60_000)
    fun withLocalOnlyAiNoRequestGoesToAPublicAddress() {
        // Of a range kept for documentation: nothing answers there.
        val public = "https://203.0.113.7/v1"
        for ((name, ask) in everyRequest(public, EngineRun(onDevice = false) { public })) {
            try {
                ask()
                fail("$name: went to a public address")
            } catch (e: EndpointGuard.BlockedEndpointException) {
                assertTrue("$name: ${e.message}", e.message.orEmpty().startsWith("Local-only AI is on, "))
            }
        }
    }

    // --- Wiring ------------------------------------------------------------------

    private fun source(name: String): String =
        listOf("src/main/java/com/meetily/mobile/$name", "app/src/main/java/com/meetily/mobile/$name")
            .map(::File).firstOrNull { it.exists() }?.readText()
            ?: throw IllegalStateException("$name not found from ${File(".").absolutePath}")

    @Test
    fun theClientNeverAsksWhichEngineIsChosen() {
        val text = source("summarize/LlmClient.kt")
        for (asks in listOf("isSelected", "AppSettings", "EngineRouting", "EngineRun.begin", "llmEngine")) {
            assertFalse(asks, text.contains(asks))
        }
        // Every way in takes the run from its caller, who has to decide:
        // the parameter has no default.
        val entries = Regex("""\n    fun (\w+)\(\n        baseUrl: String,([^)]*)""").findAll(text).toList()
        assertEquals(
            everyRequest(lan, EngineRun(onDevice = true) { null }).keys,
            entries.map { it.groupValues[1] }.toSet()
        )
        for (entry in entries) {
            assertTrue(entry.groupValues[1], entry.groupValues[2].contains("\n        engine: EngineRun,\n"))
        }
        // How much goes into one question (seven places) and who answers it
        // (one) go by the run.
        assertEquals(8, Regex("""\bengine\.onDevice\b""").findAll(text).count())
        // Turned round, an endpoint would get a long meeting whole, and the
        // phone more than its model can take.
        for (place in listOf(
            "if (engine.onDevice) transcript\n        else PromptShaping.excerpt(transcript, networkChars)\n",
            "if (engine.onDevice) TITLE_LOCAL_CHARS else TITLE_NETWORK_CHARS\n",
            "if (engine.onDevice) speakerCharBudget(LocalLlm.charBudget()) else null\n",
            "windowBudget(fixedChars, if (engine.onDevice) LocalLlm.charBudget() else null)\n",
            "            engine.onDevice, body, notes, ",
            "        if (engine.onDevice) LocalLlm.charBudget() else null\n    )\n",
            "if (engine.onDevice) PromptShaping.excerpt(content, perBlock)\n"
        )) {
            assertEquals(place, 1, text.split(place).size - 1)
        }
        // One place answers on the phone and one goes to the endpoint.
        assertEquals(1, Regex("""LocalLlm\.chat\(""").findAll(text).count())
        val chat = text.substringAfter("    private fun chat(").substringBefore("\n    }\n")
        assertTrue(chat.contains("if (engine.onDevice) {\n            return LocalLlm.chat("))
        assertTrue(chat.trimEnd().endsWith("return endpointChat(baseUrl, apiKey, model, messages, localOnly, engine)"))
    }

    @Test
    fun whatIsSaidAboutARunComesFromTheRun() {
        for (
            (name, runs) in listOf(
                "SummaryService.kt" to 1, "MeetingDetailActivity.kt" to 3, "AskLibraryActivity.kt" to 1,
                "PreMeetingBriefActivity.kt" to 1, "RecordingActivity.kt" to 1, "DigestActivity.kt" to 1
            )
        ) {
            val text = source(name)
            assertEquals(name, runs, Regex("""EngineRun\.begin\(""").findAll(text).count())
            assertFalse(name, text.contains("EngineRouting"))
            assertFalse(name, text.contains("currentModelKey"))
            assertFalse(name, text.contains("llmEngine"))
        }
        val service = source("SummaryService.kt")
        val start = service.substringAfter("override fun onStartCommand(").substringBefore("\n    }\n")
        assertTrue(start.contains("val engine = EngineRun.begin(this)"))
        assertTrue(start.contains("chargingOnly && currentMode == MODE_SUMMARY && engine.onDevice"))
        assertTrue(service.contains("useLlm, engine.onDevice, settings.localLlmModel, settings.llmModel"))
        assertTrue(service.contains("val endpointUsed = useLlm && !engine.onDevice"))
        assertTrue(source("AiReport.kt").contains("            onDevice = engine.onDevice,\n"))
        // A title is asked for unprompted: the run and its consent are read together.
        val title = source("MeetingDetailActivity.kt").substringAfter("private fun maybeAutoTitle(")
            .substringBefore("Thread {")
        assertNotNull(title)
        assertTrue(title.indexOf("if (settings.autoTitleAllowed) {") in 0 until title.indexOf("EngineRun.begin(this)"))
    }

    /** Local-only AI goes into every run as it is set, and nothing else decides it. */
    @Test
    fun everyRunIsGivenLocalOnlyAiAsItIsSet() {
        for (
            (name, handed) in listOf(
                "SummaryService.kt" to 3, "MeetingDetailActivity.kt" to 3, "AskLibraryActivity.kt" to 2,
                "PreMeetingBriefActivity.kt" to 2, "RecordingActivity.kt" to 1, "DigestActivity.kt" to 1
            )
        ) {
            val text = source(name)
            // What stands between the model and the engine wherever they are handed on.
            val given = Regex("""[mM]odel,\s+(\S+), engine\b""").findAll(text).map { it.groupValues[1] }.toList()
            assertEquals(name, handed, given.size)
            assertTrue("$name: $given", given.all { it == "localOnly" || it == "settings.localOnlyLlm" })
            for (read in Regex("""val localOnly = (.*)""").findAll(text)) {
                assertEquals(name, "settings.localOnlyLlm", read.groupValues[1])
            }
        }
    }

    /**
     * An automatic summary can wait hours for its turn or for a charger, and
     * the consent to send meetings can be gone by then.
     */
    @Test
    fun anAutomaticSummaryAsksForItsConsentAtEveryStep() {
        // Before it is queued.
        val asked = source("data/AutoSummary.kt").substringAfter("    fun maybeStart(").substringBefore("\n    }\n")
        assertTrue(
            asked.indexOf("if (!settings.autoSummaryAllowed) return\n") in
                0 until asked.indexOf("JobGate.requestSummary(")
        )
        // When its turn comes.
        assertTrue(
            source("JobGate.kt").contains(
                "if (next.kind == JobQueue.KIND_SUMMARY && next.auto &&\n" +
                    "                !AppSettings(app).autoSummaryAllowed\n" +
                    "            ) {\n                continue\n"
            )
        )
        // In its run, before the first request.
        val run = source("SummaryService.kt").substringAfter("    private fun runGeneration(")
            .substringBefore("\n    }\n")
        val again = run.indexOf(
            "if (runAuto && !settings.autoSummaryAllowed) {\n" +
                "                main.post { finishRun(meetingId, quiet = true) }\n" +
                "                return@Thread\n"
        )
        assertTrue(again in 0 until run.indexOf("LlmClient."))
    }

    /** Enhanced notes and speakers run without a screen: their notification is where the user learns why. */
    @Test
    fun aRunThatStoppedSaysWhyInItsNotification() {
        assertTrue(
            source("summarize/LlmClient.kt").contains(
                "if (engine.maySend(baseUrl)) return\n" +
                    "        val text = EndpointTrust.text(R.string.endpoint_failed_changed)\n"
            )
        )
        val service = source("SummaryService.kt")
        for (run in listOf("runNotesEnhance", "runSpeakerSuggest")) {
            val failed = service.substringAfter("    private fun $run(").substringBefore("\n    }\n")
                .substringAfter("} catch (e: Exception) {\n")
            assertTrue(run, failed.contains("lastFailure = LocalNetworkUi.savedFailureText(this, e)\n"))
        }
        assertTrue(service.contains("currentMode != MODE_SUMMARY -> if (failed) lastFailure else null\n"))
    }

    /**
     * What a failed run leaves in the meeting. The words of an error from an
     * endpoint can hold the key, the address or what the server said; those
     * of the phone cannot.
     */
    @Test
    fun aMeetingKeepsNoWordsOfAnEndpoint() {
        val ask = source("MeetingDetailActivity.kt").substringAfter("    private fun sendQuestion() {")
            .substringBefore("\n    }\n")
        assertTrue(
            ask.contains(
                "val why = LocalNetworkUi.savedFailureText(this, e)\n" +
                    "                    ?: if (engine.onDevice) {\n" +
                    "                        e.message\n" +
                    "                    } else {\n" +
                    "                        LocalNetworkUi.endpointFailedText(this, baseUrl)\n"
            )
        )
        assertEquals("nothing else of the error", 1, ask.split("e.message").size - 1)
        val summary = source("SummaryService.kt").substringAfter("    private fun runGeneration(")
            .substringBefore("\n    }\n")
        assertTrue(
            summary.contains(
                "localNetworkText = LocalNetworkUi.savedFailureText(this, e)\n" +
                    "                    ?: if (endpointUsed) {\n" +
                    "                        LocalNetworkUi.endpointFailedText(this, settings.llmBaseUrl)\n"
            )
        )
        assertTrue(summary.contains("?: (if (endpointUsed) null else e.message)\n"))
    }
}
