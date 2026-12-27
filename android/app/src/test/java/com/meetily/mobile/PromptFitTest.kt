package com.meetily.mobile

import com.meetily.mobile.data.QaEntry
import com.meetily.mobile.llm.PromptFit
import com.meetily.mobile.llm.PromptPacking
import com.meetily.mobile.llm.PromptShaping
import com.meetily.mobile.summarize.LlmClient
import java.io.File
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Prompts fitted to the window by counted tokens, with a stand-in for the
 * model's tokenizer at the densities measured with the recommended model:
 * about 4.1 characters a token of English meeting text, 1.6 of Chinese, 1.1
 * of Hindi.
 */
class PromptFitTest {

    private val reply = 700

    private fun textTokens(text: String): Int {
        val ascii = text.count { it.code < 128 }
        val devanagari = text.count { it in '\u0900'..'\u097F' }
        return ceil(ascii / 4.1 + devanagari / 1.1 + (text.length - ascii - devanagari) / 1.6).toInt()
    }

    /** As countTokens: the template costs a little, and so does each message. */
    private fun tokens(messages: List<Pair<String, String>>): Int =
        20 + messages.sumOf { 5 + textTokens(it.second) }

    private fun fit(window: Int) = PromptFit(window, ::tokens)

    private fun limit(window: Int, reply: Int = this.reply) = window - reply - 64

    /** Lines of [chars] characters in all; every line is different. */
    private fun english(chars: Int): String = buildString {
        var i = 0
        while (length < chars) {
            append("Priya: point ").append(i++).append(" is that the vendor call moves to Thursday ")
            append("and Tom sends the revised budget before it starts.\n")
        }
    }.take(chars)

    private fun chinese(chars: Int): String = buildString {
        var i = 0
        while (length < chars) {
            append("李明：第").append(i++).append("点，供应商的合同月底就到期了，我们需要提前两个星期通知他们，周五之前给大家一个初步的结果。\n")
        }
    }.take(chars)

    private fun hindi(chars: Int): String = buildString {
        var i = 0
        while (length < chars) {
            append("प्रिया: बिंदु ").append(i++).append(" यह है कि विक्रेता के साथ बैठक गुरुवार को होगी और बजट का नया मसौदा शुक्रवार तक सबको भेजा जाएगा।\n")
        }
    }.take(chars)

    private val summary = "The pilot starts in March. ".repeat(40)

    /** As much summary as Ask is given room for beside the notes: 600 tokens. */
    private val longSummary = english(2_460)
    private val notes = "Ask Priya about the badge readers.\nBook the room."

    /** The messages of Ask on the phone, by the app's own builder. */
    private fun ask(
        transcript: String,
        question: String,
        history: List<Pair<String, String>> = emptyList(),
        notes: String = this.notes,
        summary: String = this.summary
    ): List<Pair<String, String>> {
        val array = LlmClient.askMessages(
            onDevice = true, body = transcript, notes = notes, summary = summary,
            attendees = listOf("Priya", "Tom"),
            history = history.map { (q, a) -> QaEntry(q, a) }, question = question,
            languageClause = ""
        )
        return (0 until array.length()).map {
            array.getJSONObject(it).getString("role") to array.getJSONObject(it).getString("content")
        }
    }

    /** What one on-device run sent to the model: the section passes, then the final prompt. */
    private class Run(
        val sections: List<String>,
        val final: List<Pair<String, String>>,
        /** What the model made of each section, and how many tokens it was allowed. */
        val replies: List<String>,
        val allowed: Set<Int>
    )

    /** LocalLlm.chat's steps, with a model that uses all the tokens a section's notes may take. */
    private fun run(
        window: Int,
        messages: List<Pair<String, String>>,
        transcript: String,
        fit: PromptFit = fit(window)
    ): Run {
        val sections = mutableListOf<String>()
        val replies = mutableListOf<String>()
        val allowed = mutableSetOf<Int>()
        val prompt = fit.prepare(messages, transcript, reply) { text ->
            fit.condense(text) { section, replyTokens ->
                assertTrue(
                    "a section fits its own pass",
                    tokens(section) <= limit(window, replyTokens)
                )
                assertEquals(
                    "asked for what it may take",
                    PromptShaping.sectionPrompt(section.last().second, replyTokens), section
                )
                sections.add(section.last().second)
                allowed.add(replyTokens)
                val open = "- ${sections.size}: "
                (open + "x".repeat((replyTokens * 4.1).toInt() - open.length)).also {
                    assertEquals(replyTokens, textTokens(it))
                    replies.add(it)
                }
            }
        }
        return Run(sections, fit.shape(prompt.messages, prompt.bulk, reply), replies, allowed)
    }

    /**
     * The longest English transcript (to 100 characters) whose prompt for
     * the first question is still [wanted]: sent "whole", or "trimmed"
     * rather than condensed.
     */
    private fun longest(window: Int, wanted: String): String {
        var last = window * 2
        while (true) {
            // Without this a fault that never condenses would hang the suite.
            assertTrue("still $wanted at $last characters in $window", last < window * 8)
            val transcript = english(last + 100)
            val messages = ask(transcript, questions[0])
            val run = run(window, messages, transcript)
            if (if (wanted == "whole") run.final != messages else run.sections.isNotEmpty()) break
            last += 100
        }
        return english(last)
    }

    private fun common(a: String, b: String): Int {
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        return i
    }

    // --- Sent whole ----------------------------------------------------------------

    @Test
    fun aTranscriptThatFitsReachesTheModelWhole() {
        // 25,000 characters, about half an hour: the estimate allowed 22,116
        // for the whole prompt and cut the middle out before anything was
        // counted.
        val transcript = english(25_000)
        val messages = ask(transcript, "What did we decide about the pilot?")
        assertTrue(messages.sumOf { it.second.length } > PromptShaping.charBudget(8192))
        val run = run(8192, messages, transcript)
        assertTrue("whole", messages == run.final)
        assertTrue(run.sections.isEmpty())
        assertTrue(run.final[0].second.contains(transcript))
        // The same holds for a shorter one in the smaller window.
        val short = english(9_500)
        val at4k = ask(short, "What did we decide about the pilot?")
        assertTrue(at4k.sumOf { it.second.length } > PromptShaping.charBudget(4096))
        assertTrue("whole at 4K", at4k == run(4096, at4k, short).final)
    }

    @Test
    fun aPromptWithoutANamedTextIsSentWholeWhenItFitsAndCutWhenNot() {
        val fits = listOf("system" to english(28_000), "user" to "Write my digest.")
        assertTrue("whole", fits == fit(8192).shape(fits, null, reply))
        for (records in listOf(english(60_000), chinese(18_000))) {
            val over = listOf("system" to records, "user" to "Write my digest.")
            val shaped = fit(8192).shape(over, null, reply)
            assertTrue(tokens(shaped) <= limit(8192))
            assertEquals("Write my digest.", shaped[1].second)
            assertTrue(shaped[0].second.contains(PromptShaping.OMISSION_MARKER))
            assertTrue(shaped[0].second.startsWith(records.take(200)))
            // Not cut further than it takes: at least four fifths of the window is used.
            assertTrue("${tokens(shaped)}", tokens(shaped) > limit(8192) * 4 / 5)
        }
    }

    // --- Condensed ------------------------------------------------------------------

    @Test
    fun longChineseMeetingsLoseNothing() {
        for (window in listOf(8192, 4096)) {
            for (chars in listOf(20_000, 33_000, 60_000)) {
                val transcript = chinese(chars)
                val messages = ask(transcript, "预算是多少？")
                val run = run(window, messages, transcript)
                val name = "$chars characters at $window"
                // Every character was read by exactly one section pass...
                assertTrue("$name: read whole", transcript == run.sections.joinToString(""))
                assertTrue(name, run.sections.size > 1)
                // ...and every section's notes by the last one.
                assertTrue(name, tokens(run.final) <= limit(window))
                val final = run.final[0].second
                assertFalse(name, final.contains(PromptShaping.OMISSION_MARKER))
                assertTrue(name, final.contains("--- Section ${run.sections.size} ---"))
                assertTrue(name, final.contains(notes))
                assertEquals(name, "预算是多少？", run.final.last().second)
            }
        }
    }

    @Test
    fun englishSectionsStayTheSizeTheyWere() {
        for (window in listOf(4096, 8192)) {
            val transcript = english(60_000)
            val expected = PromptShaping.splitIntoChunks(
                transcript, PromptShaping.mapChunkChars(window), PromptShaping.MAP_MAX_CHUNKS
            )
            assertTrue("$window", expected == fit(window).sections(transcript))
            assertTrue("$window", expected == run(window, ask(transcript, "Who?"), transcript).sections)
        }
    }

    @Test
    fun aPartInAnotherScriptAndAVeryLongMeetingStillFitTheirSections() {
        // Half English, half Chinese: sections sized for the average are too
        // long for the Chinese half.
        val mixed = english(60_000) + "\n" + "议".repeat(30_000)
        assertTrue("mixed", mixed == run(8192, ask(mixed, "?"), mixed).sections.joinToString(""))
        // More than twelve sections can hold: split further, not cut.
        val day = chinese(200_000)
        val run = run(8192, ask(day, "?"), day)
        assertTrue("${run.sections.size}", run.sections.size > PromptShaping.MAP_MAX_CHUNKS)
        assertTrue("a day", day == run.sections.joinToString(""))
    }

    @Test
    fun aCountedSectionIsNotTrimmedByTheEstimate() {
        // Above about 110,000 English characters at 4096 a section is longer
        // than the estimate allows, and still fits its pass as counted.
        val transcript = english(150_000)
        val run = run(4096, ask(transcript, "Who?"), transcript)
        assertTrue(run.sections.all { it.length > PromptShaping.charBudget(4096) - 600 })
        assertTrue("read whole", transcript == run.sections.joinToString(""))
    }

    /** [transcript] was read whole, and all that was written about it reached the final prompt. */
    private fun assertNothingLost(name: String, window: Int, transcript: String, run: Run) {
        assertTrue("$name: read whole", transcript == run.sections.joinToString(""))
        assertTrue(name, tokens(run.final) <= limit(window))
        val final = run.final[0].second
        run.replies.forEachIndexed { i, notes ->
            assertTrue("$name: section ${i + 1}", final.contains("--- Section ${i + 1} ---\n$notes\n"))
        }
        assertFalse(name, final.contains(PromptShaping.OMISSION_MARKER))
    }

    @Test
    fun theNotesOfEverySectionReachTheFinalPrompt() {
        // Twelve sections at 220 tokens each did not fit a 4096-token window
        // beside a long summary, and more than twelve hardly ever did: the
        // middle ones were made and then cut.
        for ((name, transcript) in listOf(
            "Chinese" to chinese(60_000),
            "three hours of English" to english(185_000),
            "more" to english(220_000),
            "Hindi" to hindi(60_000),
            "Hindi and English" to hindi(40_000) + "\n" + english(60_000)
        )) {
            for (window in listOf(4096, 8192)) {
                val run = run(window, ask(transcript, "Who?", summary = longSummary), transcript)
                assertNothingLost("$name at $window", window, transcript, run)
            }
        }
    }

    @Test
    fun aVeryLongMeetingGetsTheSectionsItNeedsNotTwiceTwelve() {
        for ((window, lengths) in listOf(4096 to 150_000..320_000, 8192 to 320_000..620_000)) {
            var before = 0
            for (chars in lengths step 10_000) {
                val transcript = english(chars)
                val sections = fit(window).sections(transcript)!!
                val fewest = textTokens(transcript) / limit(window, PromptShaping.MAP_REPLY_TOKENS) + 1
                val name = "$chars characters at $window: ${sections.size}, at least $fewest"
                assertTrue(name, sections.size <= maxOf(PromptShaping.MAP_MAX_CHUNKS, fewest + fewest / 4))
                // Twelve, thirteen, fourteen: never a jump to twenty-four.
                if (before > 0) assertTrue(name, sections.size in before..before + 2)
                before = sections.size
            }
        }
        // A text in two scripts has the denser half cut smaller, no more.
        val mixed = english(60_000) + "\n" + hindi(60_000)
        assertTrue(fit(4096).sections(mixed)!!.size <= 24)
    }

    @Test
    fun aSectionWritesAsMuchAsBeforeWhereThatFits() {
        val before = "You are condensing one section of a longer meeting transcript. Write compact " +
            "notes (up to 8 short bullets) capturing decisions, action items with their owners, key " +
            "facts and numbers, and what was discussed. No preamble, no commentary."
        assertEquals(listOf("system" to before, "user" to "text"), PromptShaping.sectionPrompt("text"))
        for ((window, most) in listOf(8192 to 21, 4096 to 9)) {
            for (sections in 1..most) {
                assertEquals("$sections at $window", 220, fit(window).sectionReply(sections))
            }
            // Above that each gets its share, and is asked for no more than it holds.
            var last = 220
            for (sections in most + 1..200) {
                val share = fit(window).sectionReply(sections)
                assertTrue("$sections at $window: $share", share <= last && share >= 60)
                last = share
            }
            assertTrue(fit(window).sectionReply(most + 1) < 220)
            assertEquals(60, last)
        }
        val run = run(8192, ask(english(180_000), "Who?"), english(180_000))
        assertEquals(12, run.sections.size)
        assertEquals(setOf(220), run.allowed)
        assertEquals(before, PromptShaping.sectionPrompt("text", 220)[0].second)
        assertEquals(
            before.replace("up to 8 short", "up to 4 short"),
            PromptShaping.sectionPrompt("text", 121)[0].second
        )
    }

    @Test
    fun theNotesDependOnTheTranscriptAndNotOnTheQuestion() {
        // They are kept for the next question, under the model, its window
        // and the transcript.
        val transcript = chinese(60_000)
        val prompts = listOf(
            ask(transcript, "Who?"),
            ask(transcript, questions[3], questions.take(3).map { it to english(400) }, summary = longSummary),
            listOf("system" to "Summarise the meeting.", "user" to "Transcript:\n$transcript")
        )
        val runs = prompts.map { run(4096, it, transcript) }
        for (run in runs) {
            assertEquals(runs[0].sections, run.sections)
            assertEquals(runs[0].replies, run.replies)
        }
    }

    @Test
    fun wherePartOfTheNotesMustGoItIsTheMiddleAndMarked() {
        // Ten hours at 4096: notes of under 60 tokens would say nothing.
        val transcript = english(600_000)
        val run = run(4096, ask(transcript, "Who?", summary = longSummary), transcript)
        assertTrue("read whole", transcript == run.sections.joinToString(""))
        assertEquals(setOf(60), run.allowed)
        assertTrue(tokens(run.final) <= limit(4096))
        val final = run.final[0].second
        assertTrue(final.contains(PromptShaping.OMISSION_MARKER))
        assertTrue(final.contains(run.replies.first()))
        assertTrue(final.contains(run.replies.last()))
    }

    @Test
    fun overByLittleIsTrimmedAndByMoreIsCondensed() {
        for (window in listOf(4096, 8192)) {
            var trimmed = 0
            var condensed = 0
            var previous = ""
            // From just inside the window to well over it.
            for (chars in window * 11 / 4..window * 4 step window / 64) {
                val transcript = english(chars)
                val messages = ask(transcript, "Who owns the vendor call?")
                val run = run(window, messages, transcript)
                val name = "$chars characters at $window"
                assertTrue(name, tokens(run.final) <= limit(window))
                val system = run.final[0].second
                assertTrue(name, system.startsWith("You answer questions about one specific meeting"))
                assertTrue(name, system.contains(summary) && system.endsWith(notes))
                assertEquals(name, messages.last(), run.final.last())
                val now = when {
                    run.sections.isNotEmpty() -> "condensed"
                    run.final == messages -> "whole"
                    else -> "trimmed"
                }
                when (now) {
                    "whole" -> assertEquals(name, "whole", previous.ifEmpty { "whole" })
                    "trimmed" -> {
                        trimmed++
                        assertNotEquals(name, "condensed", previous)
                        val lost = messages[0].second.length - system.length +
                            PromptShaping.OMISSION_MARKER.length
                        assertTrue("$name lost $lost", lost <= chars * 12 / 100)
                    }
                    else -> {
                        condensed++
                        assertTrue("$name: read whole", transcript == run.sections.joinToString(""))
                    }
                }
                previous = now
            }
            assertTrue("$window: $trimmed trimmed, $condensed condensed", trimmed > 1 && condensed > 1)
        }
    }

    @Test
    fun aCallerThatWantsOnePassGetsOne() {
        val transcript = english(60_000)
        val messages = ask(transcript, "Who?")
        val prompt = fit(8192).prepare(messages, transcript, reply, null)
        assertEquals(messages, prompt.messages)
        val shaped = fit(8192).shape(prompt.messages, prompt.bulk, reply)
        assertTrue(tokens(shaped) <= limit(8192))
        assertTrue(shaped[0].second.endsWith(notes))
        assertEquals("Who?", shaped.last().second)
        // Condensing that gained nothing leaves the transcript the text to cut.
        val same = fit(8192).prepare(messages, transcript, reply) { null }
        assertEquals(transcript, same.bulk)
        // A text that is not in the prompt is not one that can give way.
        assertNull(fit(8192).prepare(messages, "not in there", reply) { "notes" }.bulk)
    }

    // --- Follow-up questions ----------------------------------------------------------

    private val questions = listOf(
        "What did we decide about the pilot?",
        "Who owns the vendor call, and by when does it have to happen?",
        "What about hiring?",
        "Was there anything about the incident on Tuesday that still needs doing?"
    )

    /** The system message of each question's prompt, [answers] long each. */
    private fun conversation(window: Int, transcript: String, answers: List<Int>): List<String> =
        questions.indices.map { q ->
            val history = (0 until q).map { questions[it] to english(answers[it]) }
            val run = run(window, ask(transcript, questions[q], history), transcript)
            assertTrue(tokens(run.final) <= limit(window))
            assertEquals(questions[q], run.final.last().second)
            assertTrue("no condensing between questions", run.sections.isEmpty())
            PromptPacking.pack(run.final)
        }

    @Test
    fun followUpsReadTheMeetingOnlyOnce() {
        // Over the window from the first question on: the cut is the same
        // for every question, so each prompt repeats the whole system
        // message of the one before.
        for ((window, answers) in listOf(8192 to listOf(230, 410, 180, 300), 4096 to listOf(230, 160, 180, 0))) {
            val transcript = longest(window, "trimmed")
            val prompts = conversation(window, transcript, answers)
            assertTrue(prompts[0].contains(PromptShaping.OMISSION_MARKER))
            val system = prompts[0].indexOf(PromptPacking.RECORD, 1)
            for (i in 1..3) {
                assertTrue(
                    "question ${i + 1} at $window",
                    common(prompts[i - 1], prompts[i]) > system
                )
            }
        }
    }

    @Test
    fun theFirstFollowUpKeepsWhatIsBeforeTheCut() {
        // The first question fitted whole and the second does not: what they
        // share is everything up to the cut, three fifths of what is kept.
        val transcript = longest(8192, "whole")
        val prompts = conversation(8192, transcript, listOf(230, 410, 180, 300))
        assertFalse(prompts[0].contains(PromptShaping.OMISSION_MARKER))
        val cut = prompts[1].indexOf(PromptShaping.OMISSION_MARKER)
        assertTrue(cut > transcript.length / 2)
        assertTrue(common(prompts[0], prompts[1]) >= cut)
    }

    @Test
    fun longAnswersMoveTheCutOnlyInLargeSteps() {
        val transcript = english(24_800)
        val cuts = mutableSetOf<Int>()
        for (answer in 0..2_600 step 100) {
            val history = listOf(questions[0] to english(answer), questions[1] to english(answer))
            val messages = ask(transcript, questions[2], history)
            val shaped = fit(8192).shape(messages, transcript, reply)
            assertTrue("$answer", tokens(shaped) <= limit(8192))
            assertEquals("$answer", messages.drop(1), shaped.drop(1))
            shaped[0].second.indexOf(PromptShaping.OMISSION_MARKER).takeIf { it >= 0 }?.let { cuts.add(it) }
        }
        // Up to 1,300 tokens of history, in steps of 512.
        assertTrue("$cuts", cuts.size in 1..3)
    }

    @Test
    fun howeverLongTheHistoryATenthIsTheMostThatIsCut() {
        for (window in listOf(4096, 8192)) {
            val transcript = longest(window, "trimmed")
            var condensed = false
            for (answer in 0..2_400 step 200) {
                val history = questions.take(3).map { it to english(answer) }
                val messages = ask(transcript, questions[3], history)
                val run = run(window, messages, transcript)
                val name = "answers of $answer characters at $window"
                assertTrue(name, tokens(run.final) <= limit(window))
                assertEquals(name, messages.drop(1), run.final.drop(1))
                if (run.sections.isEmpty()) {
                    // Never back from the condensed notes to the transcript.
                    assertFalse(name, condensed)
                    val kept = run.final[0].second.length - PromptShaping.OMISSION_MARKER.length
                    assertTrue(name, messages[0].second.length - kept <= transcript.length * 12 / 100)
                } else {
                    condensed = true
                    assertTrue("$name: read whole", transcript == run.sections.joinToString(""))
                }
            }
            assertTrue("$window", condensed)
        }
    }

    @Test
    fun aWordChangedInTheNotesDoesNotMoveTheCut() {
        val transcript = longest(8192, "trimmed")
        fun cut(notes: String): Int = fit(8192)
            .shape(ask(transcript, "Who?", notes = notes), transcript, reply)[0].second
            .indexOf(PromptShaping.OMISSION_MARKER)
        assertTrue(cut(notes) > 0)
        assertEquals(cut(notes), cut("$notes Ok."))
    }

    // --- When the rest is the problem, and when nothing can be counted ----------------

    @Test
    fun aPromptThatIsTooLongWithoutTheTranscriptStillFits() {
        val transcript = english(3_000)
        val messages = listOf(
            "system" to "Summarise the meeting.",
            "user" to "Transcript:\n$transcript\n\nMy notes:\n" + chinese(8_000)
        )
        val shaped = fit(4096).shape(messages, transcript, reply)
        assertTrue(tokens(shaped) <= limit(4096))
        assertEquals("Summarise the meeting.", shaped[0].second)
    }

    @Test
    fun theRetryWithALongerReplyFitsToo() {
        // Fits beside a reply of 700 tokens and not beside one of 1,400.
        val transcript = english(27_000)
        val messages = ask(transcript, "Who?") + ("system" to "Answer directly.")
        assertEquals(messages, fit(8192).shape(messages, transcript, reply))
        val shaped = fit(8192).shape(messages, transcript, 1_400)
        assertTrue(tokens(shaped) <= limit(8192, 1_400))
        assertTrue(shaped[0].second.contains(PromptShaping.OMISSION_MARKER))
        assertEquals(messages.drop(1), shaped.drop(1))
        assertTrue(shaped[0].second.endsWith(notes))
    }

    @Test
    fun withoutACountTheEstimateAppliesAsBefore() {
        for (failure in listOf(-1, 0)) {
            for (window in listOf(4096, 8192)) {
                val blind = PromptFit(window) { failure }
                val transcript = english(PromptShaping.charBudget(window) + 1_000)
                val messages = ask(transcript, "Who?")
                var asked = 0
                val prompt = blind.prepare(messages, transcript, reply) { asked++; null }
                assertEquals("trimmed, as under the old threshold", 0, asked)
                assertEquals(
                    PromptShaping.budgetMessages(messages, PromptShaping.charBudget(window)),
                    blind.shape(prompt.messages, prompt.bulk, reply)
                )
                val long = english(PromptShaping.mapReduceThreshold(window))
                blind.prepare(ask(long, "Who?"), long, reply) { asked++; null }
                assertEquals("condensed, as over it", 1, asked)
                assertNull("the old section size", blind.sections(long))
            }
        }
        // A window with no room for a reply cannot be counted against either.
        val tiny = listOf("user" to english(5_000))
        assertEquals(
            PromptShaping.budgetMessages(tiny, PromptShaping.charBudget(512)),
            fit(512).shape(tiny, null, reply)
        )
    }

    /**
     * Texts no meeting makes, which would keep the engine counting for
     * minutes or take the memory (PromptFit.tooLongToCount): never handed to
     * it, and still condensed, in no more sections than the estimate makes.
     */
    @Test
    fun aTextLongerThanAnyMeetingIsNotCounted() {
        val texts = mapOf(
            "lines" to "a\n".repeat(20_001),
            "tabs" to "a\t".repeat(20_001),
            "spaces" to "a  ".repeat(20_001),
            "tags" to "<b>".repeat(20_001),
            "markers" to "[multimodal]".repeat(20_001),
            "a word" to "a".repeat(2_000_001)
        )
        for ((name, text) in texts) {
            for (window in listOf(4096, 8192)) {
                var longest = 0
                val fit = PromptFit(window) { messages ->
                    longest = maxOf(longest, messages.sumOf { it.second.length })
                    tokens(messages)
                }
                val messages = ask(text, "Who?")
                var sections = 0
                val prompt = fit.prepare(messages, text, reply) {
                    fit.condense(it) { section, _ ->
                        sections++
                        assertTrue(name, section.sumOf { part -> part.second.length } <= PromptShaping.charBudget(window))
                        "- a note"
                    }
                }
                val shaped = fit.shape(prompt.messages, prompt.bulk, reply)
                assertTrue("$name: condensed", sections in 2..PromptShaping.MAP_MAX_CHUNKS)
                assertTrue("$name: only what is short is counted", longest in 1..PromptShaping.charBudget(window))
                assertTrue(name, tokens(shaped) <= limit(window))
                // One pass whatever is lost, as a caller may ask for: cut by the estimate.
                assertEquals(
                    name, PromptShaping.budgetMessages(messages, PromptShaping.charBudget(window)),
                    fit.shape(messages, text, reply)
                )
                assertTrue("$name: only what is short is counted", longest <= PromptShaping.charBudget(window))
            }
        }
    }

    @Test
    fun aDayOfSpeechIsCounted() {
        // 24 hours of 520 lines an hour, with nearly 100 characters each.
        val day = "Priya: that is one line of an ordinary meeting, which is about as long as this one here is, or so\n"
            .repeat(24 * 520)
        var longest = 0
        val fit = PromptFit(8192) { messages ->
            longest = maxOf(longest, messages.sumOf { it.second.length })
            tokens(messages)
        }
        val sections = fit.sections(day)!!
        assertTrue("$longest", longest > day.length)
        assertEquals("read whole", day, sections.joinToString(""))
        for (section in sections) assertTrue(textTokens(section) <= limit(8192, PromptShaping.MAP_REPLY_TOKENS))
        // At the limits themselves it still is.
        for (text in listOf("ab\n".repeat(19_000), "word ".repeat(390_000))) {
            longest = 0
            fit.sections(text)
            assertTrue("$longest", longest > text.length)
        }
    }

    @Test
    fun aTextTooShortToGainIsNotCondensed() {
        // Two sections come back as up to 440 tokens of notes.
        assertEquals(1, fit(4096).sections(english(3_000))!!.size)
        assertEquals(2, fit(4096).sections(english(4_000))!!.size)
    }

    @Test
    fun eachSectionIsAnnouncedAndAStopSkipsTheRest() {
        // Left out on the way to PromptShaping.condense, either would only be
        // missed on a phone: no "section 2 of 4", and a run stopped because
        // the charger came out would still step through every section.
        val transcript = english(60_000)
        val fit = fit(4096)
        val total = fit.sections(transcript)!!.size
        assertTrue("$total sections", total > 3)
        val announced = mutableListOf<Pair<Int, Int>>()
        var calls = 0
        fun condense(stopAfter: Int): String? {
            announced.clear()
            calls = 0
            return fit.condense(
                transcript,
                onSection = { index, of -> announced.add(index to of) },
                shouldStop = { calls >= stopAfter }
            ) { _, _ -> calls++; "notes" }
        }
        assertTrue(condense(Int.MAX_VALUE)!!.contains("--- Section $total ---"))
        assertEquals((1..total).map { it to total }, announced)
        assertNull("stopped", condense(2))
        assertEquals("sections read before the stop", 2, calls)
        assertEquals(listOf(1 to total, 2 to total), announced)
    }

    // --- Wiring ---------------------------------------------------------------------

    private val localLlm: String by lazy {
        val path = "src/main/java/com/meetily/mobile/llm/LocalLlm.kt"
        listOf(path, "app/$path").map(::File).firstOrNull { it.exists() }?.readText()
            ?: run {
                fail("$path not found from ${File(".").absolutePath}")
                throw IllegalStateException()
            }
    }

    /** The first function of LocalLlm whose declaration holds [name], on one line without comments. */
    private fun body(name: String): String {
        val start = localLlm.indexOf(name)
        assertTrue("$name exists", start >= 0)
        return localLlm.substring(start, localLlm.indexOf("\n    }\n", start))
            .replace(Regex("//[^\n]*"), "").replace(Regex("\\s+"), " ")
    }

    /** The engine runs only on a phone, so that it is asked as [run] asks its stand-in is read here. */
    @Test
    fun theEngineIsHandedWhatIsFittedHere() {
        val chat = body("fun chat(")
        assertTrue(chat.contains("val fit = PromptFit(loadedCtx, ::countTokens)"))
        assertEquals("counted only through PromptFit", 2, localLlm.split("::countTokens").size)
        assertTrue(body("private fun countTokens(").contains("LlamaBridge.countTokens(ptr, pack(messages))"))
        // The transcript is what gives way, in the answer and in the retry.
        assertTrue(chat.contains("val prompt = fit.prepare(pairs, payload, MAX_REPLY_TOKENS, condense)"))
        assertTrue(
            chat.contains("pack(fit.shape(prompt.messages, prompt.bulk, MAX_REPLY_TOKENS)), MAX_REPLY_TOKENS )")
        )
        assertTrue(
            chat.contains(
                "pack( fit.shape( prompt.messages + Pair(\"system\", NO_DELIBERATION), prompt.bulk, " +
                    "RETRY_REPLY_TOKENS ) ), RETRY_REPLY_TOKENS )"
            )
        )
        assertEquals("no third way to the engine", 2, chat.split("LlamaBridge.generate(").size - 1)
        // Its sections are the counted ones, each with the reply it may take.
        assertTrue(chat.contains("condenseCached(model.key, transcript, fit)"))
        val cached = body("private fun condenseCached(")
        assertTrue(cached.contains("cacheKey(\"\$modelKey@\$loadedCtx\", payload)"))
        assertTrue(cached.contains("condense(payload, fit)"))
        val condense = body("private fun condense(")
        assertTrue(condense.contains("= fit.condense( content,"))
        assertTrue(condense.contains("{ messages, replyTokens ->"))
        assertTrue(condense.contains("LlamaBridge.generate(ptr, pack(messages), replyTokens)"))
        // How far it is reaches the screen, and a stop reaches the loop.
        assertTrue(condense.contains("onSection = { index, total -> stageListener?.invoke(index, total) },"))
        assertTrue(condense.contains("shouldStop = { stopRequested() }"))
        assertFalse(localLlm.contains("PromptShaping.condense("))
    }
}
