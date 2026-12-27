package com.meetily.mobile

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.LibraryCards
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.diag.AiReportFormat
import com.meetily.mobile.export.MeetingShareFile
import com.meetily.mobile.export.TaskExport
import com.meetily.mobile.summarize.WeeklyDigest
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** However much a restored meeting holds, the weekly digest and Follow-ups stay short enough to show. */
class DigestLimitsTest {

    private val now = 1_800_000_000_000L

    /** Longer than a list shows a title. */
    private val longTitle = "Weekly sync ".repeat(2_000)

    private fun meeting(id: String, title: String, vararg items: ActionItem): Meeting =
        Meeting(id = id, title = title, createdAtMs = now, actionItems = items.toMutableList())

    /** The digest as the screen makes it: from reduced meetings. */
    private fun digest(vararg meetings: Meeting): String =
        WeeklyDigest.buildLocal(
            meetings.map { WeeklyDigest.reduce(it).meeting }, "Unassigned", { "today" }, { "and $it more" }
        )

    @Test
    fun aMeetingWithVeryManyOpenItemsLeavesTheDigestShort() {
        val m = meeting("a", longTitle, *Array(1_000) { ActionItem("task $it", if (it % 2 == 0) "Ana" else null) })
        val text = digest(m)
        val shown = LibraryCards.shortTitle(longTitle)
        assertEquals(LibraryCards.MAX_TITLE_CHARS, shown.length)
        val lines = text.lines()
        assertEquals("• $shown — today", lines[1])
        val listed = lines.filter { it.startsWith("  – ") }
        assertEquals(WeeklyDigest.MAX_LISTED, listed.size)
        assertEquals(List(300) { "  – task ${it * 2} ($shown)" }, listed)
        // The rest is not lost without a word: 200 of hers and all without an owner.
        assertEquals(listOf("  – task 598 ($shown)", "and 700 more", ""), lines.takeLast(3))
        assertFalse("no heading for items that are not listed", "Unassigned:" in lines)
        assertTrue("${text.length}", text.length < 100_000)
        // What a model is given names the meeting as briefly.
        val (label, _) = WeeklyDigest.contextBlocks(listOf(WeeklyDigest.reduce(m).meeting), { "today" }).single()
        assertEquals("$shown — today", label)
        // The meeting itself keeps its title.
        assertEquals(longTitle, m.title)
    }

    @Test
    fun aDigestThatFitsSaysNothingOfMore() {
        val items = Array(WeeklyDigest.MAX_LISTED) { ActionItem("task $it", "Owner $it") }
        val lines = digest(meeting("a", "Sync", *items)).lines()
        assertEquals(300, lines.count { it.startsWith("  – ") })
        assertEquals(300, lines.count { it.startsWith("Owner ") })
        assertFalse(lines.any { "more" in it })
        // One more item, of one more owner.
        val over = digest(meeting("a", "Sync", *items), meeting("b", "Sync", ActionItem("last", "Zoe"))).lines()
        assertEquals(300, over.count { it.startsWith("  – ") })
        assertFalse("Zoe:" in over)
        assertEquals("and 1 more", over.dropLast(1).last())
        // As many meetings as are listed, and one more.
        val meetings = Array(WeeklyDigest.MAX_LISTED) { meeting("m$it", "Meeting $it") }
        val week = digest(*meetings).lines()
        assertEquals(300, week.count { it.startsWith("• ") })
        assertFalse(week.any { "more" in it })
        assertTrue("and 1 more" in digest(*meetings, meeting("last", "Last")).lines())
    }

    @Test
    fun aLongOwnerAndVeryManyMeetingsLeaveItShortToo() {
        val owned = digest(meeting("a", "Sync", ActionItem("send deck", "Ana ".repeat(50_000))))
        assertTrue("${owned.length}", owned.length < 1_000)
        assertTrue(owned, owned.contains("\n" + "Ana ".repeat(40) + ":\n  – send deck (Sync)\n"))
        val many = digest(*Array(1_000) { meeting("m$it", "Meeting $it") }).lines()
        assertEquals("MEETINGS (1000, ~0 words)", many[0])
        assertEquals("• Meeting 299 — today", many[300])
        assertEquals(listOf("and 700 more", ""), many.drop(301))
    }

    @Test
    fun followUpsRepeatNoLongerTitleThanAListShows() {
        val scan: ((Meeting, Int) -> Unit) -> Unit = { visit ->
            visit(meeting("a", longTitle, *Array(1_000) { ActionItem("task $it") }), 0)
            visit(meeting("b", "Sync", ActionItem("call Ben")), 1)
        }
        val open = FollowUpsActivity.withOpenItems(scan)
        val shown = LibraryCards.shortTitle(longTitle)
        val rows = FollowUpRows.of(open, { "today" }, { "" })
        // Every open item has its row, whatever its meeting is called.
        assertEquals(1_001, rows.size)
        assertEquals(setOf("$shown · today", "Sync · today"), rows.map { it.meta }.toSet())
        // And its line in what is shared, which the calendar file is made from too.
        val items = FollowUpsActivity.openItemsOf(open, emptySet())
        assertEquals(setOf(shown, "Sync"), items.map { it.meetingTitle }.toSet())
        val text = TaskExport.text(items)
        assertEquals(1_001, text.lines().size)
        assertTrue("${text.length}", text.length < 400_000)
    }

    /** The text of all open items is not made for a report that holds the first of it. */
    @Test
    fun aReportOnFollowUpsGetsWhatItCanHold() {
        val shortest = List(5_000) { TaskExport.Item("x", null, null, null) }
        assertEquals(
            AiReportFormat.capped(TaskExport.text(shortest)),
            AiReportFormat.capped(TaskExport.text(shortest.take(FollowUpsActivity.REPORTED_ITEMS)))
        )
        assertTrue(source("FollowUpsActivity.kt").contains("text = TaskExport.text(openItems().take(REPORTED_ITEMS)),"))
    }

    /** A meeting's own page makes the same text and calendar file of its items. */
    @Test
    fun aMeetingsOwnItemsAreSharedWithTheShortTitleToo() {
        val made = source("MeetingDetailActivity.kt").substringAfter("private fun openActionItems(", "")
            .substringBefore("\n        }\n")
        assertTrue(made, "it.task, it.owner, it.remindAtMs, com.meetily.mobile.data.LibraryCards.shortTitle(m.title)\n" in made)
    }

    private fun source(name: String): String {
        val path = "src/main/java/com/meetily/mobile/$name"
        return listOf(path, "app/$path", "android/app/$path").map(::File).firstOrNull { it.exists() }?.readText()
            ?: run { fail("$path not found"); "" }
    }

    /** The screens need Android; what they do when memory is short is read from the source. */
    @Test
    fun aWeekThatDoesNotFitInMemoryCostsTheDigestAndSaysSo() {
        val digest = source("DigestActivity.kt")
        val thread = digest.substringAfter("        Thread {\n", "").substringBefore("\n        }.start()\n")
        assertTrue(thread, thread.startsWith("            try {\n                read.run()\n            } catch (_: OutOfMemoryError) {\n"))
        // With the listing up already, only the written digest is missing.
        val said = thread.substringAfter("if (shareText.isEmpty()) {\n", "")
        assertTrue(said, said.substringBefore("} else {").contains("digestView.text = getString(R.string.digest_no_memory)"))
        assertTrue(said, said.substringAfter("} else {").contains("R.string.digest_llm_failed"))
        // Everything that reads or builds is inside, and there is no other thread.
        assertEquals(1, Regex("\\bThread \\{").findAll(digest).count())
        val read = digest.substringAfter("        val read = Runnable {\n", "").substringBefore("\n        }\n        Thread {\n")
        for (step in listOf("WeeklyDigest.loadWeek(", "WeeklyDigest.buildLocal(", "WeeklyDigest.contextBlocks(")) {
            assertTrue(step, step in read)
        }
        assertTrue(read, "more = { resources.getQuantityString(R.plurals.storage_retention_more, it, it) }," in read)
    }

    /**
     * A text that startActivity takes may still be too long for the list of
     * apps it opens: Android then opens nothing, and no error comes back.
     */
    @Test
    fun aTextAndroidWouldDropWithoutAWordIsNotHandedOver() {
        val max = MeetingShareFile.MAX_TEXT_CHARS
        // On its way there the text is in the message twice, in two bytes a
        // character and in up to three; Android takes half of 1 MB at most.
        assertTrue("$max", max * (2 + 3) < (1024 * 1024 - 2 * 4096) / 2)

        val limit = "com.meetily.mobile.export.MeetingShareFile.MAX_TEXT_CHARS"
        val digest = source("DigestActivity.kt").substringAfter("== R.id.action_share_digest) {\n", "")
        val handed = digest.substringAfter("                try {\n", "").substringBefore("} catch (_: RuntimeException) {\n")
        assertTrue(digest, handed.trimStart().startsWith("require(shareText.length <= $limit)\n"))
        assertTrue(digest, "putExtra(Intent.EXTRA_TEXT, shareText)" in handed)

        fun body(file: String, name: String) =
            source(file).substringAfter("    private fun $name(", "").substringBefore("\n    }\n")
        val followUps = body("FollowUpsActivity.kt", "shareText")
        assertTrue(followUps, "require(text.length <= $limit)\n" in followUps)
        val items = body("MeetingDetailActivity.kt", "shareActionItemsText")
        assertTrue(items, "if (text.length > $limit) {\n" in items)
        assertTrue(
            items,
            items.substringAfter("if (text.length > $limit) {\n").trimStart().startsWith(
                "Toast.makeText(this, R.string.followups_too_many_to_share, Toast.LENGTH_LONG).show()\n            return\n"
            )
        )
        for (text in listOf(followUps, items)) {
            assertTrue(text, text.indexOf("text.length ") in 1 until text.indexOf("Intent(Intent.ACTION_SEND)"))
            assertTrue(text, "putExtra(Intent.EXTRA_TEXT, text)" in text)
        }
        // A long meeting goes as a file.
        val meeting = body("MeetingDetailActivity.kt", "shareMeeting")
        assertTrue(meeting, "if (text.length <= $limit) {\n" in meeting)
    }

    /** Very many items may be more than Android hands to another app, or than there is memory for. */
    @Test
    fun whatIsTooLongToShareOrExportIsSaidAndEndsNothing() {
        val digest = source("DigestActivity.kt").substringAfter("== R.id.action_share_digest) {\n", "")
        val shared = digest.substringAfter("                try {\n", "").substringBefore("            return true\n")
        val refused = shared.indexOf("} catch (_: RuntimeException) {\n")
        assertTrue(digest, shared.indexOf("startActivity(") in 0 until refused)
        assertTrue(digest, shared.indexOf("R.string.digest_too_long_to_share") > refused)

        val screen = source("FollowUpsActivity.kt")
        val asked = screen.substringAfter("if (which == 0) {\n", "").substringBefore("} else {")
        assertTrue(asked, asked.trimStart().startsWith("try {\n                        shareText()\n"))
        val failed = asked.substringAfter("} catch (_: Throwable) {\n", "")
        assertTrue(asked, "R.string.followups_too_many_to_share" in failed)
        assertEquals("declared, and called there", 2, screen.split("shareText()").size - 1)
        val ics = screen.substringAfter("private fun writeIcs(", "").substringBefore("\n    }\n")
        val tried = ics.substringAfter("val error = try {\n", "")
        val made = tried.indexOf("TaskExport.ics(")
        val caught = tried.indexOf("} catch (_: OutOfMemoryError) {")
        assertTrue(tried, made in 0 until caught)
        assertTrue(tried, tried.indexOf("getString(R.string.platform_error_memory)") > caught)
    }

    /** The text of a very long meeting can take more memory than there is left. */
    @Test
    fun aShareThereIsNoMemoryForIsSaidAndEndsNothing() {
        val page = source("MeetingDetailActivity.kt")
        fun body(name: String) = page.substringAfter("    private fun $name(", "").substringBefore("\n    }\n")
        val meeting = body("shareMeeting")
        val items = body("shareActionItemsText")
        // Not the advice to export instead: that takes as much memory, or more.
        for ((share, made) in listOf(
            meeting to "MeetingExporter.shareText(",
            items to "TaskExport.text(items)"
        )) {
            assertEquals(share, 2, share.split(made).size)
            val tried = share.substringAfter("        val text = try {\n", "")
            val caught = tried.indexOf("        } catch (_: OutOfMemoryError) {\n")
            assertTrue(share, tried.indexOf(made) in 0 until caught)
            val said = tried.substring(caught).substringBefore("            return\n        }\n")
            assertTrue(share, "makeText(this, R.string.share_no_memory, Toast.LENGTH_LONG).show()\n" in said)
        }
        val written = meeting.substringAfter("            val file = try {\n", "")
        val failed = written.indexOf("            } catch (e: Throwable) {\n")
        assertTrue(meeting, written.indexOf("MeetingShareFile.write(this, m.id, m.title, text)") in 0 until failed)
        val said = written.substring(failed).substringBefore("                return\n            }\n")
        assertTrue(meeting, "if (e is OutOfMemoryError) R.string.share_no_memory else R.string.share_too_long\n" in said)
        assertTrue(meeting, "makeText(this, reason, Toast.LENGTH_LONG).show()\n" in said)
    }

    @Test
    fun followUpsThatCouldNotBeReadSaySo() {
        val load = source("FollowUpsActivity.kt").substringAfter("override fun onResume()", "").substringBefore("\n    }\n")
        val failed = load.substringAfter("} catch (_: Throwable) {\n", "").substringBefore("return@execute\n")
        // Not over rows that are there from an earlier read.
        assertTrue(failed, "|| rows.rows.isNotEmpty()) return@runOnUiThread\n" in failed)
        assertTrue(failed, "getString(R.string.followups_failed), announce = true)\n" in failed)
        assertTrue(failed, "emptyView.visibility = View.VISIBLE\n" in failed)
        // Nor does it stay when a later read finds nothing open.
        val shown = load.substringAfter("if (rows.load(next, tickedBefore)) adapter.notifyDataSetChanged()\n", "")
        assertTrue(shown, shown.trimStart().startsWith("emptyView.setText(R.string.followups_empty)\n"))
    }
}
