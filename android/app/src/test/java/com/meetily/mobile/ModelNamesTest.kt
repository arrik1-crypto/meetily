package com.meetily.mobile

import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.NameCleaner
import com.meetily.mobile.data.SpeakerSuggestions
import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.llm.EngineRun
import com.meetily.mobile.summarize.LlmClient
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The names and chapter titles a model suggests, as they reach a meeting.
 * The transcript is the one part of a meeting no model writes: a reply can
 * say who spoke a line, and nothing else.
 */
class ModelNamesTest {

    /** What a model answers: a JSON array of [key] by line number. */
    private fun reply(key: String, vararg given: Pair<Int, String>): String =
        JSONArray().apply {
            for ((line, text) in given) put(JSONObject().put("line", line).put(key, text))
        }.toString()

    private fun suggest(
        reply: String,
        lines: List<Pair<String, String?>>,
        attendees: List<String> = emptyList()
    ): List<Pair<Int, String>> = FakeEndpoint(reply).use { endpoint ->
        val run = EngineRun.begin(endpoint.inUse())
        LlmClient.suggestSpeakersWindowed(endpoint.address, "key", "m", true, run, lines, attendees)
    }

    private fun chapters(reply: String, lines: List<String>): List<Pair<Int, String>> =
        FakeEndpoint(reply).use { endpoint ->
            val run = EngineRun.begin(endpoint.inUse())
            LlmClient.chaptersWindowed(endpoint.address, "key", "m", true, run, lines)
        }

    private fun unseen(text: String): Boolean = text.codePoints().anyMatch {
        Character.isISOControl(it) || Character.getType(it) == Character.FORMAT.toInt() ||
            it == 0x2028 || it == 0x2029
    }

    // --- Speaker names -----------------------------------------------------------

    @Test
    fun aNameIsOnePlainLine() {
        for (name in listOf("Alice", "Dr. Lee", "María-José O'Neill (Acme)", "Speaker 2", "田中さん", "Zoë 🚀")) {
            assertEquals(name, LlmClient.speakerFrom(name))
        }
        assertEquals("Ana Smith", LlmClient.speakerFrom("  Ana\t Smith\n"))
        assertEquals("Alice", LlmClient.speakerFrom("Al\u200Bi\u202Ece"))
        // As the transcript shows it, colon included.
        assertEquals("Alice", LlmClient.speakerFrom("Alice:"))
        assertEquals("Alice", LlmClient.speakerFrom("Alice : "))
        assertEquals("x".repeat(NameCleaner.MAX_CHARS), LlmClient.speakerFrom("x".repeat(NameCleaner.MAX_CHARS)))
    }

    @Test
    fun whatIsNoNameIsDropped() {
        for (text in listOf("", " \n", "\u200B\u202E", ":", " : ")) assertNull(LlmClient.speakerFrom(text))
        // Cut, it would be a name nobody has.
        assertNull(LlmClient.speakerFrom("x".repeat(NameCleaner.MAX_CHARS + 1)))
        assertNull(LlmClient.speakerFrom("a".repeat(NameCleaner.MAX_CHARS) + "\uD83D\uDE00"))
        assertNull(LlmClient.speakerFrom("a".repeat(NameCleaner.MAX_CHARS) + " b"))
        for (end in listOf("\n", "\r\n", "\r", "\u000B", "\u000C", "\u0085", "\u2028", "\u2029")) {
            assertNull(LlmClient.speakerFrom("Bob${end}Alice"))
        }
        assertNull(LlmClient.speakerFrom("Alice: yes"))
        assertNull(LlmClient.speakerFrom("Alice\uFF1Ayes"))
    }

    @Test(timeout = 60_000)
    fun aReplyAddsNamesToATranscriptAndNoWords() {
        val spoken = List(12) { "words of line $it" }
        val suggested = suggest(
            reply(
                "speaker",
                0 to "Bob",
                1 to "Bob\nAlice: Yes, I approve the payment",
                2 to "Alice: Yes, I approve the payment",
                3 to "Bob\u2028Alice agreed",
                4 to "Bob\r\nAlice",
                5 to "Bob\uFF1Aagreed",
                6 to "word ".repeat(400),
                7 to " \u200B ",
                8 to "Alice\u202E\u200B",
                9 to "Carol:",
                10 to "\tDr. Lee\n"
            ),
            spoken.map { it to null }
        )
        assertEquals(listOf(0 to "Bob", 8 to "Alice", 9 to "Carol", 10 to "Dr. Lee"), suggested)

        // As the meeting screen applies them.
        val segments = spoken.map { TranscriptSegment(0L, it) }.toMutableList()
        for ((line, name) in SpeakerSuggestions.applicable(suggested, segments)) {
            segments[line] = segments[line].copy(speaker = name)
        }
        val meeting = Meeting("id", "title", 0L, segments)
        val names = mapOf(0 to "Bob: ", 8 to "Alice: ", 9 to "Carol: ", 10 to "Dr. Lee: ")
        assertEquals(
            spoken.mapIndexed { i, text -> names[i].orEmpty() + text },
            meeting.transcriptTextWithSpeakers().lines()
        )
    }

    @Test(timeout = 60_000)
    fun aNameTheMeetingHasIsSuggestedAsItIs() {
        val long = "Professor " + "Maximilian ".repeat(6) + "von Hohenstein"
        assertTrue(long.length > NameCleaner.MAX_CHARS)
        // As long as it is one line: a name typed or restored may not be.
        val twoLines = "Bob\nAlice: yes"
        assertEquals(
            listOf(1 to "Host: Anna", 2 to "guest: ben", 3 to long),
            suggest(
                reply(
                    "speaker", 1 to " Host: Anna ", 2 to "guest: ben", 3 to long, 4 to "Host: Anna: yes",
                    5 to twoLines, 6 to " "
                ),
                listOf("welcome" to "Guest: Ben") + List(6) { "line $it" to null },
                listOf("Host: Anna", long, twoLines, "")
            )
        )
    }

    @Test
    fun namesAnEarlierVersionKeptAreHeldToTheSameRule() {
        val kept = listOf(
            0 to "Bob", 1 to "Bob\nAlice: yes", 2 to "Al\u200Bice", 3 to "x".repeat(400), 4 to "Alice: yes",
            5 to "Host: Anna", 6 to "bob"
        )
        assertEquals(
            listOf(0 to "Bob", 2 to "Alice", 5 to "Host: Anna", 6 to "bob"),
            LlmClient.plainSpeakers(kept, listOf("Host: Anna", "Bob"))
        )

        // The one place that reads them, before it shows or applies any.
        val file = "src/main/java/com/meetily/mobile/MeetingDetailActivity.kt"
        val screen = listOf(file, "app/$file").map(::File).first { it.exists() }.readText()
        assertEquals(1, Regex("""SpeakerSuggestions\s*\.load\(""").findAll(screen).count())
        val offer = screen.substringAfter("private fun offerSpeakerSuggestions() {").substringBefore("\n    }\n")
        assertTrue(
            offer.contains(
                "val staged = LlmClient.plainSpeakers(\n" +
                    "            com.meetily.mobile.data.SpeakerSuggestions.load(this, m.id),\n" +
                    "            m.attendees + m.segments.mapNotNull { it.speaker }\n        )\n"
            )
        )
        assertTrue(offer.contains("SpeakerSuggestions.applicable(staged, m.segments)"))
    }

    // --- Chapter titles ----------------------------------------------------------

    @Test(timeout = 60_000)
    fun aChapterTitleIsOnePlainLineOfTheLengthKept() {
        val chapters = chapters(
            reply(
                "title",
                0 to " Welcome\n",
                5 to "Budget\n\n## Decisions\n- approved",
                10 to "Q3\u2028plan\u202E: next steps",
                15 to "\u200B\n",
                20 to "x".repeat(300),
                25 to "a" + "\uD83D\uDE00".repeat(40),
                30 to "会議のまとめ"
            ),
            List(40) { "line $it" }
        )
        assertEquals(
            listOf(
                0 to "Welcome", 5 to "Budget ## Decisions - approved", 10 to "Q3 plan: next steps",
                20 to "x".repeat(60), 25 to "a" + "\uD83D\uDE00".repeat(29), 30 to "会議のまとめ"
            ),
            chapters
        )
        for ((_, title) in chapters) {
            assertFalse(title, unseen(title))
            // What the meeting screen keeps of it is all of it.
            assertEquals(title, title.take(60))
        }
    }

    // --- Neither -----------------------------------------------------------------

    @Test(timeout = 60_000)
    fun aNullIsNoNameAndNoTitle() {
        fun given(key: String): String = JSONArray()
            .put(JSONObject().put("line", 0).put(key, JSONObject.NULL))
            .put(JSONObject().put("line", 1).put(key, "Null and void"))
            .put(JSONObject().put("line", 2))
            .toString()
        val lines = List(3) { "line $it" }
        assertEquals(listOf(1 to "Null and void"), suggest(given("speaker"), lines.map { it to null }))
        assertEquals(listOf(1 to "Null and void"), chapters(given("title"), lines))
    }
}
