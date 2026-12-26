package com.meetily.mobile

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.TranscriptSegment
import com.meetily.mobile.summarize.ActionItems
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers both the JSON tail the LLM appends and the offline fallback, since
 * the same placeholder text ("None identified") can reach either.
 */
class ActionItemsTest {

    @Test
    fun splitLlmOutput_noMarker_returnsTextAndNull() {
        val (clean, items) = ActionItems.splitLlmOutput("Just a summary, no tail.")
        assertTrue(clean == "Just a summary, no tail.")
        assertNull(items)
    }

    @Test
    fun splitLlmOutput_dropsPlaceholdersFromTheJsonTail() {
        val text = "## Action Items\nNone identified\n\n" +
            ActionItems.MARKER +
            """ [{"task":"None identified","owner":null},""" +
            """{"task":"Send the deck to Bo","owner":"Ada"}]"""
        val (clean, items) = ActionItems.splitLlmOutput(text)
        // The body keeps its "None identified" — that is the reader's signal
        // the heading was considered.
        assertTrue(clean.contains("None identified"))
        assertEquals(1, items?.size)
        assertEquals("Send the deck to Bo", items?.first()?.task)
        assertEquals("Ada", items?.first()?.owner)
    }

    /**
     * The shape that actually shipped a code block into a user's summary: the
     * model turned the marker into one more numbered markdown heading and
     * fenced the array, so an exact-string search for "ACTION_ITEMS_JSON:"
     * found nothing and the whole tail was rendered as prose.
     */
    @Test
    fun splitLlmOutput_marker_written_as_a_markdown_heading() {
        val text = """
            ## 4. Action Items

            - **Bridgeting Team:** Hang the charge and door.
            - **Owner:** (None identified)

            ## 4. Action Items JSON

            ```json
            [
            {"task": "Hang the charge and door", "owner": "Bridgeting Team"},
            {"task": "Establish a training request system", "owner": "None identified"}
            ]
            ```

            **
        """.trimIndent()
        val (clean, items) = ActionItems.splitLlmOutput(text)
        assertFalse("summary still shows JSON", clean.contains("\"task\""))
        assertFalse("summary still shows a fence", clean.contains("```"))
        assertFalse("JSON heading left behind", clean.contains("Action Items JSON"))
        assertFalse("dangling emphasis left behind", clean.trimEnd().endsWith("**"))
        assertTrue("real content was cut", clean.contains("Hang the charge and door."))
        // The literal "None identified" owner is not a task placeholder, so
        // that row survives as a task with no real owner.
        assertEquals(2, items?.size)
        assertEquals("Bridgeting Team", items?.first()?.owner)
    }

    @Test
    fun splitLlmOutput_toleratesSpacingCaseAndDecoration() {
        for (marker in listOf(
            "ACTION_ITEMS_JSON:",
            "Action Items JSON",
            "**ACTION_ITEMS_JSON:**",
            "### action-items-json:",
            "4) Action Items Json:"
        )) {
            val text = "Summary body.\n\n$marker\n[{\"task\":\"Do the thing\",\"owner\":\"Ada\"}]"
            val (clean, items) = ActionItems.splitLlmOutput(text)
            assertEquals("failed for: $marker", "Summary body.", clean)
            assertEquals("failed for: $marker", 1, items?.size)
        }
    }

    /**
     * Belt and braces: even with no marker and unparseable content, a task
     * array must never survive into what the user reads.
     */
    @Test
    fun splitLlmOutput_stripsAFencedTaskArrayWithNoMarkerAtAll() {
        val text = "Recap of the meeting.\n\n```json\n[{\"task\":\"Ship it\",\"owner\":null}]\n```"
        val (clean, items) = ActionItems.splitLlmOutput(text)
        assertEquals("Recap of the meeting.", clean)
        assertEquals(1, items?.size)
        assertEquals("Ship it", items?.first()?.task)
        assertNull(items?.first()?.owner)
    }

    /** A summary that legitimately quotes other JSON keeps it. */
    @Test
    fun splitLlmOutput_leavesUnrelatedCodeBlocksAlone() {
        val text = "We agreed on this payload:\n\n```json\n[{\"id\":1,\"name\":\"probe\"}]\n```"
        val (clean, items) = ActionItems.splitLlmOutput(text)
        assertTrue("unrelated block was stripped", clean.contains("probe"))
        assertTrue("fence was stripped", clean.contains("```"))
        assertNull(items)
    }

    /** The items a reply with [items] as its (task, owner) pairs gives. */
    private fun itemsFrom(vararg items: Pair<Any?, Any?>): List<ActionItem> {
        val array = JSONArray()
        for ((task, owner) in items) array.put(JSONObject().put("task", task).put("owner", owner))
        val (summary, parsed) = ActionItems.splitLlmOutput("Summary.\n${ActionItems.MARKER}\n$array")
        assertEquals("Summary.", summary)
        return parsed!!
    }

    @Test
    fun aReplyGivesAtMostAHundredItems() {
        val many = Array(5_000) { "Task $it" to "Ana" }
        val items = itemsFrom(*many)
        assertEquals(100, items.size)
        assertEquals(List(100) { ActionItem("Task $it", "Ana") }, items)
        // Those that are none do not count.
        val mixed = Array(300) { (if (it % 2 == 0) "None identified" else "Task $it") to null }
        assertEquals(List(100) { "Task ${2 * it + 1}" }, itemsFrom(*mixed).map { it.task })
        assertEquals(100, itemsFrom(*many.copyOf(100).requireNoNulls()).size)
        // The same from an array in a fence of the model's own.
        val fenced = "Recap.\n\n```json\n" +
            JSONArray(List(200) { JSONObject().put("task", "Task $it") }) + "\n```"
        val (summary, parsed) = ActionItems.splitLlmOutput(fenced)
        assertEquals("Recap.", summary)
        assertEquals(100, parsed?.size)
    }

    @Test
    fun aTaskAndItsOwnerAreOneLineEach() {
        assertEquals(
            listOf(
                ActionItem("Send the deck - [x] Pay the invoice", "Ana Bob: agreed"),
                ActionItem("one two three four five six seven", "A B C"),
                ActionItem("exe.txt", "Bob"),
                ActionItem("Book the 👩‍💻 room", null),
                ActionItem("Call Bo", null)
            ),
            itemsFrom(
                "Send the deck\n- [x] Pay the invoice" to "Ana\r\nBob: agreed",
                "one\u2028two\u2029three\u0085four\u000Bfive\u000Csix\tseven" to " A\u0000B\u00A0C ",
                "\u202Eexe.\u2066txt" to "\u200FBob\u202C",
                "Book the 👩‍💻 room" to "\u200B\u202E\n",
                "Call Bo\uFEFF" to "un\u200Bknown"
            )
        )
        // Nothing left of it, or a placeholder behind characters not seen: no item.
        assertEquals(
            emptyList<ActionItem>(),
            itemsFrom(
                "" to "Ana", " \n " to "Ana", "\u202E\u200B\u0007" to "Ana",
                "None\u00A0identified" to null, "\u200BNone\nidentified." to null
            )
        )
    }

    /** On Android a null in the array reads as the word "null", which is neither a task nor a name. */
    @Test
    fun aNullIsNoTaskAndNoOwner() {
        assertEquals(
            listOf(ActionItem("Send the deck", null)),
            itemsFrom(
                JSONObject.NULL to JSONObject.NULL, JSONObject.NULL to "Ana", "null" to null,
                "Send the deck" to JSONObject.NULL
            )
        )
    }

    /** The words of the marker may stand in the summary as well; the items follow the last of them. */
    @Test
    fun theLastMarkerIsTheOneBeforeTheItems() {
        val summary = "Summary.\n- Ana explained the action items JSON export."
        assertEquals(
            summary to listOf(ActionItem("Send the deck", "Ana")),
            ActionItems.splitLlmOutput(
                "$summary\n\n${ActionItems.MARKER} [{\"task\":\"Send the deck\",\"owner\":\"Ana\"}]"
            )
        )
    }

    @Test
    fun aLongTaskEndsWithAnEllipsisAndALongOwnerIsNone() {
        val exact = "t".repeat(500)
        assertEquals(exact, itemsFrom(exact to null).single().task)
        assertEquals("t".repeat(499) + "…", itemsFrom(exact + "t" to null).single().task)
        assertEquals("t".repeat(499) + "…", itemsFrom("t".repeat(90_000) to null).single().task)
        // Never through the middle of a character.
        val emoji = "t".repeat(498) + "😀😀"
        assertEquals("t".repeat(498) + "…", itemsFrom(emoji to null).single().task)
        assertEquals("t".repeat(498) + "😀", itemsFrom("t".repeat(498) + "😀" to null).single().task)
        // Nor with a space before the mark.
        assertEquals("t".repeat(498) + "…", itemsFrom("t".repeat(498) + " word" to null).single().task)

        assertEquals("o".repeat(200), itemsFrom("T" to "o".repeat(200)).single().owner)
        assertNull(itemsFrom("T" to "o".repeat(201)).single().owner)
        assertNull(itemsFrom("T" to "nobody knows ".repeat(4_000)).single().owner)
        // What is around a name does not make it long.
        assertEquals("Ana", itemsFrom("T" to " ".repeat(500) + "Ana\n").single().owner)
        // Several people can share a task, each with a full name.
        val four = "Maria Gonzalez, Priya Raman, Johannes Schneider, Emily Carter"
        assertEquals(four, itemsFrom("T" to four).single().owner)
    }

    /** What an older reply or a restored backup brought is the user's now. */
    @Test
    fun aStoredMeetingKeepsItsItemsAsTheyAre() {
        val items = List(1_000) { ActionItem("Task $it", "Ana", done = it % 3 == 0) } +
            ActionItem("one\ntwo  \u202Ethree" + "x".repeat(5_000), "o".repeat(200) + "\nBob", remindAtMs = 5L)
        val stored = Meeting("m", "T", 1L).apply { actionItems = items.toMutableList() }
        val read = Meeting.fromJson(stored.toJson())
        assertEquals(items, read.actionItems)
        assertEquals(items, Meeting.fromJson(read.toJson()).actionItems)
    }

    @Test
    fun aTaskIsMatchedToTheStoredOneItWasKeptFrom() {
        val stored = listOf(
            "Send the deck", " Send\u00A0the  deck ", "send\nthe deck", "SEND THE DECK", "Send the\u200B deck"
        )
        for (task in stored) assertEquals(task, "send the deck", ActionItems.matchKey(task))
        // One an earlier version kept whole is found by what is kept of it now.
        val long = "Write " + "up the minutes ".repeat(100)
        val kept = itemsFrom(long to null).single().task
        assertEquals(500, kept.length)
        assertEquals(ActionItems.matchKey(kept), ActionItems.matchKey(long))
        assertFalse(ActionItems.matchKey("Send the deck") == ActionItems.matchKey("Send the decks"))
        // The summary run carries ticks and reminders over by it, and by nothing else.
        val service = java.io.File("src/main/java/com/meetily/mobile/SummaryService.kt")
            .takeIf { it.exists() }
            ?: java.io.File("app/src/main/java/com/meetily/mobile/SummaryService.kt")
        val carry = service.readText()
            .substringAfter("val previous = target.actionItems.associateBy")
            .substringBefore("target.actionItems = merged.toMutableList()")
        assertEquals(4, Regex("ActionItems\\.matchKey\\(").findAll(carry).count())
        assertFalse(carry.contains(".lowercase()"))
    }

    /**
     * ActionItems.splitLlmOutput's removal of fenced arrays, block by block
     * from the end, or null for two on one line, which it did not manage.
     */
    private fun withoutArraysAsBefore(text: String): String? {
        val fence = Regex("""```[a-zA-Z]*+[ \t]*+\r?\n?([\s\S]*?)```""")
        var out = text
        var removedFrom = text.length
        for (match in fence.findAll(text).toList().asReversed()) {
            val body = match.groupValues[1].trim()
            val isArray = body.startsWith("[") && runCatching {
                val array = JSONArray(body)
                (0 until array.length()).all { array.optJSONObject(it)?.has("task") == true }
            }.getOrDefault(false)
            if (!isArray) continue
            var start = out.lastIndexOf('\n', match.range.first) + 1
            while (start > 0) {
                val above = out.lastIndexOf('\n', start - 2) + 1
                if (start == 1 || out.substring(above, start - 1).isBlank()) {
                    start = if (start == 1) 0 else above
                } else {
                    break
                }
            }
            if (match.range.last + 1 > removedFrom) return null
            removedFrom = start
            out = out.removeRange(start, match.range.last + 1)
        }
        return out.trimEnd().lines()
            .dropLastWhile { line -> line.trim().all { it == '*' || it == '_' } }
            .joinToString("\n").trim()
    }

    @Test
    fun fencedArraysAreTakenOutAsTheyWereBefore() {
        val lines = listOf(
            "", "", " ", "Recap", "**", "## Action items", "```", "```json", "```[]```", "```json\n[]\n```",
            "```json\n[{\"task\":\"Ship it\"}]\n```", "```\n[{\"id\":1}]\n```", "```kotlin\nval a = 1\n```",
            "  ```[{\"task\":\"Call Bo\",\"owner\":\"Ana\"}]``` and more", "text ```[]```", "[{\"task\":\"bare\"}]"
        )
        val random = java.util.Random(11)
        var removed = 0
        var compared = 0
        repeat(20_000) {
            val text = List(1 + random.nextInt(9)) { lines[random.nextInt(lines.size)] }.joinToString("\n")
            val expected = withoutArraysAsBefore(text) ?: return@repeat
            val (summary, _) = ActionItems.splitLlmOutput(text)
            assertEquals(text, expected, summary)
            compared++
            if (summary.length < text.trim().length - 5) removed++
        }
        assertTrue("$compared compared, $removed with arrays", compared > 19_000 && removed > 5_000)
        // Two on one line leave what follows them alone.
        val (summary, items) = ActionItems.splitLlmOutput(
            "Recap\n```[{\"task\":\"a\"}]``` ```[{\"task\":\"b\"}]```\nThe end"
        )
        assertEquals("Recap\n\nThe end", summary)
        assertEquals(listOf(ActionItem("b")), items)
    }

    @Test(timeout = 20_000)
    fun aLongReplyIsSplitInTime() {
        val n = 100_000
        val fillings = listOf(
            "\n", " ", "#", "*", "|", ">", "-", "`", "[", "]", "[]", "\r\n", "```[]```\n\n", "```[]```", "```a```\n",
            "ACTION ITEMS JSON\n", "ACTION ITEMS ", "ACTION_ITEMS_JSON: [", "```json\n[{\"task\":\"a\"}]\n```\n"
        ).map { it.repeat(n / it.length) }
        val started = System.nanoTime()
        for (filling in fillings) {
            for (text in listOf(filling, "x${filling}y", "```$filling", "Recap\n$filling\n${ActionItems.MARKER} [$filling]")) {
                ActionItems.splitLlmOutput(text)
            }
        }
        // Each array that goes costs its own length, not the reply's: twice
        // the blocks take twice the time, or four times when each copies all.
        fun blocks(count: Int): Long {
            val text = "```[]```\n\n".repeat(count)
            val start = System.nanoTime()
            assertEquals("", ActionItems.splitLlmOutput(text).first)
            return (System.nanoTime() - start) / 1_000_000
        }
        blocks(10_000)
        val ms = blocks(200_000)
        assertTrue("200,000 blocks took $ms ms after ${(System.nanoTime() - started) / 1_000_000}", ms < 8_000)
    }

    @Test
    fun isPlaceholderTask_catchesTheEmptySectionMarkers() {
        // The shared output rules ask for these under an empty heading; they
        // belong in the summary body, never in the task list.
        for (text in listOf(
            "None identified", "none identified.", "None", "N/A", "n/a",
            "- None identified", "  NONE IDENTIFIED  ", "No action items",
            "Nothing identified", "Not applicable", "none required"
        )) {
            assertTrue("expected placeholder: $text", ActionItems.isPlaceholderTask(text))
        }
    }

    @Test
    fun isPlaceholderTask_leavesRealTasksAlone() {
        for (text in listOf(
            "Confirm none of the vendors are on the old contract",
            "None of the team can make Friday — reschedule",
            "No decision yet on the budget; Alice to follow up",
            "Nothing to send until legal replies",
            "Identify the owner for the migration"
        )) {
            assertFalse("wrongly filtered: $text", ActionItems.isPlaceholderTask(text))
        }
    }

    @Test
    fun fromMeetingContent_dropsPlaceholderLines() {
        val items = ActionItems.fromMeetingContent(
            listOf(TranscriptSegment(1L, "Alice will send the report by Friday")),
            "- None identified\n- We need to finalize the budget"
        )
        assertTrue(items.none { ActionItems.isPlaceholderTask(it.task) })
        assertTrue(items.any { it.task.contains("finalize the budget") })
    }

    @Test
    fun fromMeetingContent_usesSpeakerAsOwner() {
        val segments = listOf(
            TranscriptSegment(1L, "Alice will send the report by Friday", speaker = "Alice"),
            TranscriptSegment(2L, "The weather is nice today", speaker = "Bob")
        )
        val items = ActionItems.fromMeetingContent(segments, "")
        assertTrue(items.any { it.task.contains("send the report") && it.owner == "Alice" })
        assertTrue(items.none { it.task.contains("weather") })
    }

    @Test
    fun fromMeetingContent_pullsActionsFromNotes() {
        val items = ActionItems.fromMeetingContent(
            emptyList(),
            "- We need to finalize the budget\nRandom observation line"
        )
        assertTrue(items.any { it.task.contains("finalize the budget") })
    }

    /** Rows are built while the screen waits; the first items get them, each at its stored place. */
    @Test
    fun aVeryLongStoredListShowsItsFirstItemsAndCountsTheRest() {
        assertTrue(ActionItems.MAX_ITEMS < ActionRows.MAX)
        assertTrue(ActionRows.MAX <= 500)
        val meeting = main("java/com/meetily/mobile/MeetingDetailActivity.kt")
        val rows = meeting.substringAfter("private fun renderActionItems(").substringBefore(" private fun ")
        assertTrue(rows.contains("for ((index, item) in m.actionItems.take(ActionRows.MAX).withIndex()) {"))
        assertTrue(
            rows.trimEnd().endsWith("list.addView(row) } ActionRows.addMore(list, m.actionItems.size - ActionRows.MAX) }")
        )
        val brief = main("java/com/meetily/mobile/PreMeetingBriefActivity.kt")
            .substringAfter("private fun renderOpenItems()").substringBefore(" private fun ")
        assertTrue(brief.contains("if (item.done) continue open++ if (open > ActionRows.MAX) continue val row ="))
        assertTrue(brief.contains("list.addView(row) } } ActionRows.addMore(list, open - ActionRows.MAX)"))
        val more = main("java/com/meetily/mobile/ActionRows.kt")
        assertTrue(more.contains("if (more <= 0) return"))
        assertTrue(more.contains("getQuantityString(R.plurals.action_items_more, more, more)"))
    }

    /** An item kept by an earlier version can hold line breaks: still one line of what the model reads. */
    @Test
    fun theBriefIsAskedWithEachOpenItemOnOneLine() {
        val items = main("java/com/meetily/mobile/PreMeetingBriefActivity.kt")
            .substringAfter("append(\"Open action items:\\n\")").substringBefore("append(\"Transcript:\\n\")")
        assertTrue(items.contains("append(\"- \").append(PlainLine.clean(item.task))"))
        assertTrue(items.contains("append(\" (\").append(PlainLine.clean(item.owner)).append(')')"))
        assertEquals(2, Regex("item\\.(task|owner)\\)\\)").findAll(items).count())
    }

    /** Main code with every run of white space as one space. */
    private fun main(path: String): String = listOf("src/main/$path", "app/src/main/$path").map { java.io.File(it) }
        .first { it.isFile }.readText().replace(Regex("\\s+"), " ")
}
