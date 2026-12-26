package com.meetily.mobile

import com.meetily.mobile.data.BackupManager
import com.meetily.mobile.data.LightJson
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingMerge
import com.meetily.mobile.data.QaEntry
import com.meetily.mobile.data.Trash
import com.meetily.mobile.summarize.LlmClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A question in Ask that got no answer: kept and shown with the reason, but
 * never handed to a model as something it said.
 */
class FailedAskTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val reason = "Couldn't get an answer: The server at 192.168.1.20 did not answer in 20 minutes."

    private fun meeting(vararg entries: QaEntry): Meeting =
        Meeting(id = "m1", title = "Weekly sync", createdAtMs = 1_800_000_000_000L).apply { qa.addAll(entries) }

    private fun stored(meeting: Meeting): JSONObject = JSONObject(meeting.toJson().toString())

    // --- What is stored ------------------------------------------------------------

    @Test
    fun theMarkIsStoredOnlyWhenItIsSetAndReadBackByEveryReader() {
        val m = meeting(QaEntry("Who?", "Priya."), QaEntry("When?", reason, failed = true))
        val json = stored(m)
        val entries = json.getJSONArray("qa")
        assertFalse(entries.getJSONObject(0).has("failed"))
        assertTrue(entries.getJSONObject(1).getBoolean("failed"))
        // The full read, and the one that leaves word timings out.
        assertEquals(m.qa, Meeting.fromJson(json).qa)
        assertEquals(m.qa, Meeting.fromJson(LightJson.parse(json.toString(), null, setOf("words"))).qa)
        // A screen's copy, and its merge onto the stored one.
        val screen = MeetingMerge.snapshot(m)
        assertEquals(m.qa, screen.qa)
        val base = MeetingMerge.snapshot(meeting(m.qa[0]))
        val merged = MeetingMerge.mergeScreenEdits(base, MeetingMerge.snapshot(base), m, Long.MIN_VALUE)
        assertEquals(m.qa, merged.qa)
    }

    @Test
    fun aBackupBringsItBackAsItWas() {
        val m = meeting(QaEntry("When?", reason, failed = true), QaEntry("Who?", "Priya."))
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use {
            it.putNextEntry(ZipEntry("meetings/m1.json"))
            it.write(m.toJson().toString().toByteArray(Charsets.UTF_8))
            it.closeEntry()
        }
        val phone = folder.newFolder("phone")
        val restore = BackupManager.Restore(
            phone, emptySet(), Trash.RestoreGuard(emptySet(), Trash.Held()), { Long.MAX_VALUE / 2 },
            mergeVoices = { _, _ -> 0 }
        )
        restore.run(ByteArrayInputStream(zip.toByteArray()))
        assertEquals(1, restore.restored)
        assertEquals(m.qa, Meeting.fromJson(JSONObject(File(phone, "meetings/m1.json").readText())).qa)
    }

    @Test
    fun aFileFromAVersionBeforeTheMarkReadsAsBefore() {
        val json = stored(meeting()).put(
            "qa",
            org.json.JSONArray()
                .put(JSONObject().put("q", "Who?").put("a", "Priya."))
                .put(JSONObject().put("q", "When?").put("a", reason))
        )
        // Those versions kept the sentence alone, and it is recognised.
        val read = Meeting.fromJson(json)
        assertEquals(listOf(QaEntry("Who?", "Priya."), QaEntry("When?", reason, failed = true)), read.qa)
        assertEquals(listOf(true, false), read.qa.map { it.isAnswer })
        assertEquals(read.qa, Meeting.fromJson(LightJson.parse(json.toString(), null, setOf("words"))).qa)
        assertEquals(read.qa, Meeting.fromJson(stored(read)).qa)
        // A mark that is no yes or no says nothing.
        for (mark in listOf(JSONObject.NULL, 1, "", JSONObject())) {
            json.getJSONArray("qa").getJSONObject(0).put("failed", mark)
            json.getJSONArray("qa").getJSONObject(1).put("failed", mark)
            assertEquals("$mark", read.qa, Meeting.fromJson(json).qa)
        }
    }

    @Test
    fun anAnswerThatOpensLikeTheAppsOwnSentenceStaysAnAnswer() {
        val answer = "Couldn't get an answer: that is what Priya said twice."
        val m = meeting(QaEntry("Who?", "Priya."), QaEntry("What?", answer), QaEntry("When?", reason, failed = true))
        assertEquals(listOf(true, true, false), m.qa.map { it.isAnswer })
        val json = stored(m)
        // Said only where the opening would speak against it; other files are as before.
        val marks = (0..2).map { json.getJSONArray("qa").getJSONObject(it).opt("failed") }
        assertEquals(listOf(null, false, true), marks)
        assertEquals(m.qa, Meeting.fromJson(json).qa)
        assertEquals(m.qa, Meeting.fromJson(LightJson.parse(json.toString(), null, setOf("words"))).qa)
        assertEquals(json.toString(), stored(Meeting.fromJson(json)).toString())
        // A follow-up is asked with it.
        for (onDevice in listOf(true, false)) {
            assertEquals(
                listOf("user" to "Who?", "assistant" to "Priya.", "user" to "What?", "assistant" to answer),
                history(m.qa, onDevice)
            )
        }
    }

    // --- What a model is told --------------------------------------------------------

    private fun history(entries: List<QaEntry>, onDevice: Boolean): List<Pair<String, String>> {
        val array = LlmClient.askMessages(
            onDevice = onDevice, body = "Priya: hello", notes = "", summary = "", attendees = emptyList(),
            history = entries, question = "And now?", languageClause = ""
        )
        val all = (0 until array.length()).map {
            array.getJSONObject(it).getString("role") to array.getJSONObject(it).getString("content")
        }
        assertEquals("system", all.first().first)
        assertEquals("user" to "And now?", all.last())
        return all.drop(1).dropLast(1)
    }

    @Test
    fun aFailedQuestionIsNeverSentAsHistory() {
        val entries = listOf(
            QaEntry("One?", "First."),
            QaEntry("Two?", "Second."),
            QaEntry("Three?", "Something else went wrong.", failed = true),
            QaEntry("Four?", reason, failed = true),
            QaEntry("Five?", "Fifth."),
            QaEntry("Six?", reason, failed = true)
        )
        val answered = listOf(
            "user" to "One?", "assistant" to "First.",
            "user" to "Two?", "assistant" to "Second.",
            "user" to "Five?", "assistant" to "Fifth."
        )
        // On the phone and to an endpoint alike, and the last three are the
        // last three answers, not whatever is left of the last three entries.
        for (onDevice in listOf(true, false)) {
            assertEquals(answered, history(entries, onDevice))
            assertEquals(
                answered.drop(2) + listOf("user" to "Seven?", "assistant" to "Seventh."),
                history(entries + QaEntry("Seven?", "Seventh."), onDevice)
            )
            assertEquals(emptyList<Pair<String, String>>(), history(entries.takeLast(1), onDevice))
        }
    }

    @Test
    fun anAnswerThatSpeaksOfFailingIsStillAnAnswer() {
        for (answer in listOf(
            "They couldn't get an answer: the vendor never called back.",
            "Couldn't say; the transcript does not mention it.",
            "I couldn't get an answer from the notes."
        )) {
            assertTrue(answer, QaEntry("Q", answer).isAnswer)
        }
    }

    // --- The sentence and the screen ---------------------------------------------------

    private fun main(path: String): String =
        listOf("src/main/$path", "app/src/main/$path").map(::File).firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }

    @Test
    fun theRecognisedOpeningIsTheOneTheAppWrites() {
        val value = Regex("""<string name="ask_failed">([^<]*)</string>""")
            .find(main("res/values/strings.xml"))!!.groupValues[1].replace("\\'", "'")
        assertEquals(QaEntry.FAILED_OPENING + "%1\$s", value)
        // In one language only: a translation would not be recognised.
        val folders = listOf("src/main/res", "app/src/main/res").map(::File).first { it.exists() }.listFiles()!!
        for (dir in folders.filter { it.name.startsWith("values-") }) {
            for (file in dir.listFiles().orEmpty()) assertFalse(file.path, file.readText().contains("ask_failed"))
        }
    }

    @Test
    fun theMeetingScreenMarksAFailureAndHandsOverTheEntriesThemselves() {
        val text = main("java/com/meetily/mobile/MeetingDetailActivity.kt")
        val send = text.substring(text.indexOf("private fun sendQuestion()")).substringBefore("\n    }\n")
        val failure = send.substringAfter("} catch (e: Exception) {").substringBefore("// SAVE FIRST")
        assertTrue(failure.contains("R.string.ask_failed"))
        assertTrue(failure.contains("failed = true"))
        assertTrue(send.substringBefore("} catch (e: Exception) {").contains("QaEntry(question, answer, failed = false)"))
        assertTrue(send.contains("val history = m.qa.toList()"))
        // Nowhere else is an entry's answer paired up for a prompt.
        assertFalse(text.contains("it.question to it.answer"))
    }

    @Test
    fun aFailureIsNotOfferedForReportingAsAiOutput() {
        // In the list of everything that can be reported, and at the answer
        // itself, where the row may still be waiting or have failed just now.
        val text = main("java/com/meetily/mobile/MeetingDetailActivity.kt")
        val listed = text.substringAfter("for (entry in m.qa) {\n            // A failed").substringBefore("answerSubject(")
        assertTrue(listed.contains("if (entry.isAnswer && entry.answer.isNotBlank()) {"))
        val row = text.substringAfter("private fun addQaView(").substringBefore("\n    }\n")
        assertTrue(row.contains("var shown = entry\n"))
        assertTrue(row.contains("val answered = shown?.takeIf { it.isAnswer }\n            if (answered == null) {"))
        assertTrue(row.contains("R.string.aisafety_nothing_to_report"))
        assertTrue(row.contains("AiReport.show(this, answerSubject(answered.question, answered.answer))"))
        assertTrue(row.contains("shown = done\n"))
        // The entry itself, stored or just made: never one rebuilt from the text on the screen.
        assertEquals(1, Regex("addQaView\\(entry\\.question, entry\\)").findAll(text).count())
        assertTrue(text.contains("val showAnswer = addQaView(question, null)"))
        assertTrue(text.contains("showAnswer(entry)"))
        assertEquals(2, Regex("[^.]QaEntry\\(").findAll(text).count())
    }
}
