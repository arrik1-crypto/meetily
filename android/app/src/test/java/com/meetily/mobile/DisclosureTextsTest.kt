package com.meetily.mobile

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.QaEntry
import com.meetily.mobile.data.Retention
import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.diag.AiReportFormat
import com.meetily.mobile.diag.CrashLog
import com.meetily.mobile.diag.ExitInfoLogic
import com.meetily.mobile.diag.NativeJob
import com.meetily.mobile.llm.EngineRun
import com.meetily.mobile.summarize.LlmClient
import com.meetily.mobile.summarize.SummaryTemplates
import com.meetily.mobile.summarize.WeeklyDigest
import com.meetily.mobile.whisper.VoiceProfileStore
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * The texts that say what Recap sends, keeps and hands on, held against the
 * code that does it: a kind of content the code sends or keeps has a word in
 * the text the user decides by.
 */
class DisclosureTextsTest {

    /** The string [name] as the screen shows it. Unit tests run from the module directory. */
    private fun string(name: String, file: String = "strings.xml"): String {
        val path = "src/main/res/values/$file"
        val source = listOf(path, "app/$path", "android/app/$path").map(::File).first { it.isFile }
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(source).getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .single { it.getAttribute("name") == name }
            .textContent.replace("\\n", "\n").replace("\\'", "'").replace("\\\"", "\"")
    }

    /** The lines of the app's code with [call] in them, each after the name of its file. */
    private fun linesWith(call: String): List<String> =
        listOf("src/main/java", "app/src/main/java", "android/app/src/main/java")
            .map(::File).first { it.isDirectory }.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { file -> file.readLines().filter { call in it }.map { "${file.name}: ${it.trim()}" } }
            .toList()

    private fun assertSays(said: String, words: String) =
        assertTrue("\"$words\" is not in: $said", said.contains(words, ignoreCase = true))

    /** Each content is in [sent], and the words for it are in [said]. */
    private fun assertNamed(said: String, sent: String, words: Map<String, String>) {
        for ((content, word) in words) {
            assertTrue("$content is not sent: $sent", content in sent)
            assertSays(said, word)
        }
    }

    @Test
    fun theAiSwitchNamesWhatAQuestionSends() {
        val sent = LlmClient.askMessages(
            onDevice = false, body = "SPOKEN", notes = "NOTED", summary = "SUMMED",
            attendees = listOf("ATTENDEE"), history = listOf(QaEntry("ASKED", "ANSWERED")),
            question = "ASKING", languageClause = ""
        ).toString()
        assertNamed(
            string("setting_use_llm_desc"), sent,
            mapOf(
                "SPOKEN" to "transcript",
                "NOTED" to "notes",
                "SUMMED" to "summaries",
                "ATTENDEE" to "attendee names",
                "ASKING" to "your questions",
                "ASKED" to "your questions",
                "ANSWERED" to "earlier answers"
            )
        )
    }

    @Test
    fun theAiSwitchNamesWhatADigestSends() {
        val meeting = Meeting(id = "m", title = "TITLED", createdAtMs = 0L).apply {
            attendees.add("ATTENDEE")
            tags.add("TAGGED")
            summary = "SUMMED"
            actionItems.add(ActionItem(task = "TO DO", owner = "OWNER"))
            segments.add(
                TranscriptSegment(timestampMs = 0L, text = "STARRED", audioMs = 0L, highlighted = true)
            )
        }
        assertNamed(
            string("setting_use_llm_desc"),
            WeeklyDigest.contextBlocks(listOf(meeting), { "DATED" }).toString(),
            mapOf(
                "TITLED" to "titles and dates",
                "DATED" to "titles and dates",
                "ATTENDEE" to "attendee names",
                "TAGGED" to "tags",
                "SUMMED" to "summaries",
                "TO DO" to "open action items",
                "OWNER" to "with their owners",
                "STARRED" to "highlights"
            )
        )
    }

    @Test
    fun theAiSwitchNamesPhotosAndSeveralMeetingsAndKeepsItsExamples() {
        val said = string("setting_use_llm_desc")
        // Text read from a meeting's photos goes out with its notes (SummaryService).
        assertSays(said, "text read from photos")
        assertTrue("MYSELF" in noteToSelf.llmInstructions)
        assertSays(said, "your own name")
        assertSays(said, "from several meetings")
        for (kept in listOf("http://YOUR_PC_IP:11434/v1", "Groq", "OpenRouter", "When off, a fully offline")) {
            assertSays(said, kept)
        }
    }

    /** Note to Self is written for the user by name (SummaryTemplates.personalised). */
    private val noteToSelf = SummaryTemplates.personalised(
        SummaryTemplates.ALL.single { it.key == "note_to_self" }, "MYSELF"
    )

    /** The one request [ask] sends to an endpoint saved, confirmed and in use. */
    private fun sent(ask: (String, EngineRun) -> Unit): String = FakeEndpoint().use { endpoint ->
        ask(endpoint.address, EngineRun.begin(endpoint.inUse()))
        endpoint.requests.single()
    }

    @Test(timeout = 60_000)
    fun theAutomaticSendQuestionsNameWhatEachOfThemSends() {
        val summaries = string("auto_summary_endpoint_body")
        assertNamed(
            summaries,
            sent { address, run ->
                LlmClient.summarize(
                    address, "key", "m", true, run, "SPEAKER: SPOKEN", "NOTED",
                    attendees = listOf("ATTENDEE"), highlights = listOf("STARRED"), template = noteToSelf
                )
            },
            mapOf(
                "SPOKEN" to "the transcript of every meeting",
                "SPEAKER" to "the speakers' names",
                "NOTED" to "your notes",
                "STARRED" to "highlights",
                "ATTENDEE" to "attendee names",
                "MYSELF" to "for the Note to Self style, your own name"
            )
        )
        assertEquals("Note to Self", string("template_note_to_self"))
        // Text read from a meeting's photos goes out with its notes (SummaryService).
        assertSays(summaries, "text read from photos")
        val titles = string("auto_title_endpoint_body")
        assertNamed(
            titles,
            sent { address, run -> LlmClient.title(address, "key", "m", true, run, "SPEAKER: SPOKEN", "NOTED") },
            mapOf(
                "SPOKEN" to "the transcript of each meeting",
                "SPEAKER" to "the speakers' names",
                "NOTED" to "your notes"
            )
        )
        // There is one answer for both, so the question about titles names
        // what a summary sends besides.
        FakeEndpoint().use { endpoint ->
            val settings = AppSettings(endpoint.inUse())
            settings.autoSummarize = true
            settings.autoTitleFromTranscript = true
            assertFalse(settings.autoSummaryAllowed || settings.autoTitleAllowed)
            settings.grantAutoSend(settings.llmOriginKey)
            assertTrue(settings.autoSummaryAllowed && settings.autoTitleAllowed)
        }
        assertSays(titles, "It also holds for automatic summaries")
        for (more in listOf("text read from photos", "highlights", "attendee names", "your own name")) {
            assertSays(titles, more)
        }
    }

    @Test
    fun localOnlyAiSaysThatACloudProviderReceivesMoreThanTranscripts() {
        assertSays(
            string("setting_local_only_desc"),
            "cloud providers: they then receive the transcripts and whatever else the AI features send"
        )
    }

    @Test
    fun keepMeetingAudioNamesTheRecordingsThatStayWhenItIsOff() {
        val line = TranscriptSegment(timestampMs = 0L, text = "hello", audioMs = 0L)
        fun outcome(change: Meeting.() -> Unit) = UnkeptAudio.decide(
            keepAudioNow = false,
            meeting = Meeting(id = "m", title = "Meeting", createdAtMs = 0L, audioFile = "rec.aac")
                .apply(change)
        )
        val said = string("setting_save_audio_desc")
        assertEquals(UnkeptAudio.Outcome.REMOVE, outcome { segments.add(line) })
        assertSays(said, "are still kept until you delete them")
        assertEquals(UnkeptAudio.Outcome.LEAVE, outcome { })
        assertSays(said, "no words were recognised (unless a later transcription finds some)")
        assertEquals(
            UnkeptAudio.Outcome.LEAVE,
            outcome {
                segments.add(line)
                transcriptResumeMs = 60_000L
            }
        )
        assertSays(
            said,
            "whose transcript is incomplete (unless you continue the transcription to its end; " +
                "if you accept an accuracy check that completes it, Recap asks whether to delete the recording)"
        )
        assertEquals(
            listOf("TranscriptCheckActivity.kt"),
            linesWith("UnkeptAudio.asksAbout(").map { it.substringBefore(':') }.distinct()
        )
        // The only recordings ever marked to go: not one that was imported,
        // and not one made while the switch was on.
        assertEquals(
            listOf("RecordingService.kt: if (!settings.saveAudio) UnkeptAudio.mark(this, meetingId)"),
            linesWith("UnkeptAudio.mark(")
        )
        assertSays(said, "Imported recordings, and recordings made while this was on, are kept too")
        // Clean-up deletes whole meetings of any kind, those with a
        // recording that was to stay among them, and the audio of the rest.
        val day = 24 * 60 * 60 * 1000L
        val spoken = Retention.Candidate(
            id = "m", createdAtMs = day, modifiedMs = day, starred = false,
            audioBytes = 1L, hasFutureReminder = false, hasTranscript = true
        )
        fun reached(mode: Retention.Mode) = Retention.select(
            Retention.Rule(mode, 30),
            listOf(spoken, spoken.copy(id = "silent", hasTranscript = false), spoken.copy(id = "part", unfinished = true)),
            emptySet(), 100 * day
        ).map { it.id }.toSet()
        assertEquals(setOf("m", "silent", "part"), reached(Retention.Mode.MEETINGS))
        assertEquals(setOf("m"), reached(Retention.Mode.AUDIO))
        assertSays(said, "Automatic clean-up, if you turn it on, can remove them too")
    }

    /** The question goes on with Remove audio's own words, and with what a clear-voice copy adds to them. */
    @Test
    fun theQuestionAboutALeftOverRecordingSaysWhyItStayedAndWhatGoes() {
        val asked = string("check_delete_audio_body")
        assertSays(asked, "“${string("setting_save_audio")}” is off, so the recording of “%1\$s”")
        assertSays(asked, "was to stay only until the meeting had a complete transcript")
        assertSays(asked, "has now gone through the whole recording")
        // Not every line of it: the user chose what to take from the check.
        assertSays(asked, "the transcript has what you accepted from it")
        val goes = string("storage_remove_audio_message", "strings_storage.xml")
        assertSays(goes, "Frees %1\$s. The transcript, summary, notes, photos and attachments stay.")
        assertSays(goes, "What stops working")
        assertSays(goes, "This can't be undone.")
        assertSays(string("check_delete_audio_kept"), "“${string("setting_save_audio")}” is on again")
        // Each is a pop-up message, which shows two lines at most, about 75
        // characters at the usual text size on Android 12 and later.
        val storage = listOf("storage_audio_removed", "storage_audio_already_gone")
        val own = listOf("wait", "later", "not_yet", "kept").map { "check_delete_audio_$it" }
        for (name in own + storage) {
            val said = string(name, if (name in storage) "strings_storage.xml" else "strings.xml")
            assertTrue("$name: ${said.length}", said.length <= 75)
        }
    }

    @Test
    fun savingAVoiceSaysThatSpeechIsKeptWithIt() {
        // 16 kHz, two bytes a sample: a minute of one person's speech at most.
        assertEquals(60L, VoiceProfileStore.MAX_AUDIO_BYTES / (16_000L * 2))
        for (name in listOf("voice_save_prompt", "setting_voices_desc")) {
            val said = string(name)
            assertSays(said, "up to a minute of")
            assertSays(said, "speech")
            assertSays(said, "backups")
        }
        assertSays(string("enroll_read_hint"), "The recording is kept with the voiceprint")
        assertSays(string("voice_save_prompt"), "Ask them first")
        assertSays(string("setting_voices_desc"), "Ask people before saving their voice")
        assertSays(string("voice_delete_confirm"), "any speech kept with it")
        assertSays(string("voice_delete_failed"), "couldn't delete everything it keeps of")
        assertSays(string("voice_delete_failed"), "is still on this phone")
    }

    @Test
    fun everyCrashReportQuestionSaysWhatTheReportCanHold() {
        // An error's own words go into the report as they are.
        assertTrue("PIECE OF WORK" in CrashLog.render("App: Recap", "Thread: main", "Error: PIECE OF WORK"))
        // What a report begins with, whatever made it: each has a word below.
        val begins = linesWith("append(\"").filter { it.startsWith("CrashLog.kt: ") }
            .mapNotNull { Regex("""append\("(\w+): """).find(it)?.groupValues?.get(1) }
        assertEquals(listOf("App", "Android", "Device", "ABI", "Time"), begins)
        val holds = "It holds the time, the app and Android versions, the phone model and processor type, " +
            "and the technical error, and can include fragments of what the app was working on."
        assertSays(string("bug_report_attach_message"), holds)
        assertSays(string("crash_prompt_body"), holds)
        assertSays(string("exitinfo_prompt_body", "strings_exitinfo.xml"), holds)
    }

    /** What Android recorded about a close stands in the report too, and Recap adds what was running. */
    @Test
    fun theReportOfARecordedCloseIsDescribedWithWhatItAdds() {
        val exit = ExitInfoLogic.Exit(
            id = 0, timestampMs = 0L, reason = 3, status = 0, importance = 125,
            pssKb = 300L * 1024, rssKb = 400L * 1024, description = "DESCRIBED",
            stateSummary = ExitInfoLogic.encodeSummary(listOf(NativeJob.values().first() to "MODEL"), ramGb = 8)
        )
        val lines = ExitInfoLogic.renderExit(exit, updatedSince = true, trace = null).lines()
            .filter { ": " in it }.associate { it.substringBefore(": ") to it.substringAfter(": ") }
        // A line added to the report may need a word in the two questions.
        assertEquals(
            setOf(
                "Reason", "When", "Note", "Status", "Importance", "Memory at last sample", "Description",
                "Native work"
            ),
            lines.keys
        )
        assertEquals("PSS 300 MB, RSS 400 MB", lines["Memory at last sample"])
        assertEquals("ram=8;${NativeJob.values().first().label}:MODEL", lines["Native work"])
        val adds = "notes which on-device work and model were running, how much memory Recap was using " +
            "and how much the phone has."
        assertSays(string("exitinfo_prompt_body", "strings_exitinfo.xml"), "It also $adds")
        assertSays(string("bug_report_attach_message"), "If Android recorded the close, it also $adds")
    }

    @Test
    fun theReportOfAnAiTextNamesAllThatTheEmailCarries() {
        val body = AiReportFormat.body(
            AiReportFormat.Report(
                surface = "SHOWN", reason = AiReportFormat.Reason.OTHER, comment = "SAID",
                appVersion = "APP", androidVersion = "ANDROID", modelKey = "MODEL",
                modelRecorded = true, templateKey = "STYLE", generatedText = null
            )
        )
        val words = mapOf(
            "Reason" to "your reason",
            "Where" to "where the text was shown",
            "Comment" to "comment",
            "App" to "the app and Android versions",
            "Android" to "the app and Android versions",
            "Model" to "the AI model",
            "Template" to "the summary style"
        )
        // What is added to the email needs a word here too.
        val lines = body.lines().filter { ": " in it }.map { it.substringBefore(": ") }
        assertEquals(words.keys + "Generated text", lines.toSet())
        val note = string("aisafety_report_include_note", "strings_aisafety.xml")
        for (word in words.values) assertSays(note, word)
    }
}
