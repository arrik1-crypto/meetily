package com.meetily.mobile

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.LibraryCards
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.reminders.ReminderReceiver
import com.meetily.mobile.search.MeetingGroups
import com.meetily.mobile.summarize.WeeklyDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeetingGroupsTest {

    private val now = 1_800_000_000_000L

    private fun meeting(id: String, title: String, ageDays: Long = 1): Meeting =
        Meeting(id = id, title = title, createdAtMs = now - ageDays * 86_400_000L)

    @Test
    fun normalizeStripsDatesNumbersAndWeekdays() {
        assertEquals("team standup", MeetingGroups.normalizeTitle("Team Standup 3/14"))
        assertEquals("team standup", MeetingGroups.normalizeTitle("team standup — Mar 21, 10am"))
        assertEquals("team standup", MeetingGroups.normalizeTitle("TEAM STANDUP #12 (Friday)"))
    }

    @Test
    fun aVeryLongTitleIsKeyedByItsBeginning() {
        val long = "Plan the ".repeat(200_000)
        val key = MeetingGroups.normalizeTitle(long)
        assertTrue("${key.length}", key.length <= 1_000)
        assertEquals(MeetingGroups.normalizeTitle(long + "end"), key)
        // A long name of a real meeting counts whole.
        val name = "Review of " + "the budget and ".repeat(40)
        assertEquals(name.trim().lowercase(), MeetingGroups.normalizeTitle(name))
        // The part a screen is given to find the series by has the same key.
        for (title in listOf(long, name, "Team standup 3/14")) {
            val part = MeetingGroups.keyedPart(title)
            assertTrue("${part.length}", part.length <= 1_000)
            assertEquals(MeetingGroups.normalizeTitle(title), MeetingGroups.normalizeTitle(part))
        }
        // The title a list shows would not do.
        assertNotEquals(MeetingGroups.normalizeTitle(name), MeetingGroups.normalizeTitle(LibraryCards.shortTitle(name)))
    }

    @Test
    fun aNudgeKnowsWhichOfItsEventsTheLibraryHasASeriesOf() {
        val untitled = MeetingGroups.Untitled({ "Recording $it" })
        val library = listOf(
            meeting("a", "Team Standup 3/14"), meeting("b", "Budget"), meeting("c", untitled.defaultTitle(now)),
            meeting("d", "Board review"), meeting("e", "2026")
        )
        val events = listOf("Team standup — Mar 21", "Kick-off", untitled.defaultTitle(now), "2027")
        val wanted = events.mapTo(HashSet()) { MeetingGroups.normalizeTitle(it) }
        val keys = ReminderReceiver.seriesKeys(wanted, untitled) { visit ->
            library.forEachIndexed { index, meeting -> visit(meeting, index) }
        }
        // Of the titles it did not ask for nothing is kept, and an untitled recording is no series.
        assertEquals(setOf("team standup", ""), keys)
        assertTrue(ReminderReceiver.seriesKeys(wanted, untitled) { }.isEmpty())
    }

    @Test
    fun seriesGroupsMatchingTitlesAndIgnoresSingles() {
        val meetings = listOf(
            meeting("a", "Team Standup 3/14", ageDays = 8),
            meeting("b", "Team standup — Mar 21", ageDays = 1),
            meeting("c", "Board review", ageDays = 3)
        )
        val series = MeetingGroups.series(meetings)
        assertEquals(1, series.size)
        assertEquals("team standup", series.first().key)
        assertEquals(2, series.first().meetings.size)
        // Newest member first within the series.
        assertEquals("b", series.first().meetings.first().id)
    }

    @Test
    fun seriesDisplayNameIsTheShortestVariant() {
        val meetings = listOf(
            meeting("a", "Design Crit 5/2 (Friday)"),
            meeting("b", "Design crit")
        )
        assertEquals("Design crit", MeetingGroups.series(meetings).first().displayName)
    }

    // --- Weekly digest selection & action-item grouping ---------------------

    @Test
    fun weekMeetingsKeepsOnlyTheWindow() {
        val meetings = listOf(
            meeting("in", "Recent", ageDays = 2),
            meeting("edge", "Old", ageDays = 8),
            meeting("in2", "Today", ageDays = 0)
        )
        val week = WeeklyDigest.weekMeetings(meetings, now)
        assertEquals(listOf("in", "in2"), week.map { it.id })
    }

    @Test
    fun openActionItemsGroupByOwnerAndSkipDone() {
        val m1 = meeting("a", "Sync").apply {
            actionItems.add(ActionItem("send deck", "Priya", done = false))
            actionItems.add(ActionItem("book room", null, done = false))
            actionItems.add(ActionItem("done thing", "Priya", done = true))
        }
        val m2 = meeting("b", "Planning").apply {
            actionItems.add(ActionItem("draft budget", "priya ", done = false))
        }
        val grouped = WeeklyDigest.openActionItems(listOf(m1, m2))
        assertTrue(grouped.keys.contains(null))
        // Owner keys are trimmed but case-preserving; assert on totals.
        val allTasks = grouped.values.flatten().map { it.first }
        assertEquals(3, allTasks.size)
        assertTrue("done thing" !in allTasks)
        assertTrue(allTasks.containsAll(listOf("send deck", "book room", "draft budget")))
    }

    /** An item kept by an earlier version can hold line breaks: still one line of the digest. */
    @Test
    fun digestWritesEachOpenItemOnOneLine() {
        val m = meeting("a", "Sync").apply {
            summary = "Short."
            actionItems.add(ActionItem("send deck\nHIGHLIGHTS\n★ agreed", "Priya\nBob:"))
        }
        val local = WeeklyDigest.buildLocal(listOf(m), "Unassigned", { "today" }, { "$it more" })
        assertTrue(local, local.contains("\nPriya Bob::\n  – send deck HIGHLIGHTS ★ agreed (Sync)\n"))
        val (_, content) = WeeklyDigest.contextBlocks(listOf(m), { "today" }).single()
        assertTrue(content, content.contains("\n- send deck HIGHLIGHTS ★ agreed (Priya Bob:)\n"))
    }
}
