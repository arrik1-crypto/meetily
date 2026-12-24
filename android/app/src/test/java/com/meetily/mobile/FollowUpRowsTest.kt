package com.meetily.mobile

import com.meetily.mobile.FollowUpRows.Item
import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.Meeting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import kotlin.random.Random

/** The Follow-ups list: the rows it shows, what a tick is remembered by, and when it is left alone. */
class FollowUpRowsTest {

    private val date: (Long) -> String = { "day $it" }
    private val dateTime: (Long) -> String = { "time $it" }

    private fun meeting(id: String, vararg items: ActionItem): Meeting =
        Meeting(id = id, title = "Meeting $id", createdAtMs = 5L, actionItems = items.toMutableList())

    private fun rowsOf(vararg meetings: Meeting) = FollowUpRows.of(meetings.toList(), date, dateTime)

    /** What the screen wrote into its rows when it built every one of them: task, line, meeting. */
    private fun asBuiltBefore(meetings: List<Meeting>): List<Triple<String, String, String>> {
        val out = ArrayList<Triple<String, String, String>>()
        for (meeting in meetings) {
            for (item in meeting.actionItems) {
                if (item.done) continue
                val meta = buildString {
                    if (!item.owner.isNullOrBlank()) {
                        append(item.owner)
                        append(" · ")
                    }
                    append(meeting.title)
                    append(" · ")
                    append(date(meeting.createdAtMs))
                    item.remindAtMs?.let {
                        append(" · ⏰ ")
                        append(dateTime(it))
                    }
                }
                out.add(Triple(item.task, meta, meeting.id))
            }
        }
        return out
    }

    @Test
    fun theRowsAreTheOpenItemsInOrderWithTheirPlaces() {
        val rnd = Random(5)
        repeat(50) {
            val meetings = List(rnd.nextInt(6)) { m ->
                Meeting(id = "m$m", title = listOf("", "Sync", "Review").random(rnd), createdAtMs = rnd.nextInt(4).toLong())
                    .apply {
                        repeat(rnd.nextInt(6)) {
                            actionItems.add(
                                ActionItem(
                                    listOf("send it", "call Ben", "book").random(rnd),
                                    listOf(null, " ", "Ana").random(rnd), rnd.nextBoolean(),
                                    if (rnd.nextBoolean()) rnd.nextLong(100) else null
                                )
                            )
                        }
                    }
            }
            val rows = FollowUpRows.of(meetings, date, dateTime)
            assertEquals(asBuiltBefore(meetings), rows.map { Triple(it.item.task, it.meta, it.item.meetingId) })
            // Its place is the item's place in the meeting, done items counted.
            for (row in rows) {
                val items = meetings.single { it.id == row.item.meetingId }.actionItems
                assertEquals(row.item.task, items[row.item.index].task)
                assertFalse(items[row.item.index].done)
            }
            assertEquals(rows.size, rows.map { it.item }.toSet().size)
        }
    }

    @Test
    fun aTickOnOneOfTwoItemsWithTheSameTextLeavesTheOther() {
        val meeting = meeting("a", ActionItem("send it"), ActionItem("send it", "Ana"))
        val other = meeting("b", ActionItem("send it"))
        val rows = FollowUpRows()
        rows.load(rowsOf(meeting, other), emptySet())
        rows.tick(rows.rows[1].item)
        assertEquals(listOf(false, true, false), rows.rows.map { rows.isTicked(it.item) })
        // And only that one is left out of Share, Export and the report.
        val open = FollowUpsActivity.openItemsOf(listOf(meeting, other), rows.ticks())
        assertEquals(listOf(null to "Meeting a", null to "Meeting b"), open.map { it.owner to it.meetingTitle })
    }

    @Test
    fun aReturnThatFindsNothingChangedLeavesTheListAlone() {
        val rows = FollowUpRows()
        fun read() = rowsOf(meeting("a", ActionItem("send it", "Ana"), ActionItem("call Ben", remindAtMs = 9L)))
        assertTrue(rows.load(read(), rows.ticks()))
        assertFalse(rows.load(read(), rows.ticks()))
        // An empty library: nothing to show, and nothing to redraw.
        assertFalse(FollowUpRows().load(emptyList(), emptySet()))
    }

    @Test
    fun anyDifferenceInARowIsAChange() {
        val first = meeting("a", ActionItem("send it", "Ana"), ActionItem("call Ben"))
        val changes = listOf(
            meeting("a", ActionItem("send it", "Ben"), ActionItem("call Ben")),
            meeting("a", ActionItem("send it", "Ana", remindAtMs = 3L), ActionItem("call Ben")),
            meeting("a", ActionItem("send it", "Ana", done = true), ActionItem("call Ben")),
            meeting("a", ActionItem("call Ben"), ActionItem("send it", "Ana")),
            meeting("b", ActionItem("send it", "Ana"), ActionItem("call Ben")),
            first.copy(title = "Renamed"), first.copy(createdAtMs = 6L)
        )
        for ((n, changed) in changes.withIndex()) {
            val rows = FollowUpRows()
            rows.load(rowsOf(first), emptySet())
            assertTrue("change $n", rows.load(rowsOf(changed), emptySet()))
            assertEquals(rowsOf(changed), rows.rows)
        }
        // The same moment written differently (another time zone since) is one too.
        val rows = FollowUpRows()
        rows.load(rowsOf(first), emptySet())
        assertTrue(rows.load(FollowUpRows.of(listOf(first), { "the day before" }, dateTime), emptySet()))
    }

    @Test
    fun aTickWrittenBeforeTheReadIsForgottenAndOneMadeMeanwhileIsKept() {
        val a = ActionItem("send it")
        val b = ActionItem("call Ben")
        val rows = FollowUpRows()
        rows.load(rowsOf(meeting("m", a, b)), emptySet())
        rows.tick(Item("m", 0, "send it"))
        // The screen comes back: this tick is written before the read, the next one is made while it runs.
        val written = rows.ticks()
        rows.tick(Item("m", 1, "call Ben"))
        assertTrue(rows.load(rowsOf(meeting("m", a.copy(done = true), b)), written))
        assertEquals(listOf("call Ben"), rows.rows.map { it.item.task })
        assertTrue(rows.isTicked(Item("m", 1, "call Ben")))
        // Reopened in its meeting before the next return: open here again, although no row differs.
        val same = rowsOf(meeting("m", a.copy(done = true), b))
        assertTrue(rows.load(same, rows.ticks()))
        assertFalse(rows.isTicked(Item("m", 1, "call Ben")))
        assertFalse(rows.load(same, rows.ticks()))
    }

    private fun moduleFile(path: String): String =
        listOf(path, "app/$path", "android/app/$path").map(::File).firstOrNull { it.exists() }?.readText()
            ?: run { fail("$path not found"); "" }

    /** The list itself needs a screen, which no unit test has; its wiring is read from the source. */
    @Test
    fun theScreenRecyclesItsRowsAndRedrawsOnlyForAChange() {
        val layout = moduleFile("src/main/res/layout/activity_followups.xml")
        val list = layout.substringAfter("<androidx.recyclerview.widget.RecyclerView", "").substringBefore("/>")
        assertTrue(list, "android:id=\"@+id/followUpList\"" in list)
        assertFalse("ScrollView" in layout)
        val screen = moduleFile("src/main/java/com/meetily/mobile/FollowUpsActivity.kt")
        // The list, not a view around it, takes the bottom inset.
        assertTrue("            list(R.id.followUpList)\n" in screen)
        assertTrue("if (rows.load(next, tickedBefore)) adapter.notifyDataSetChanged()" in screen)
        assertEquals(1, screen.split("notify").size - 1)
        assertFalse("removeAllViews" in screen)
        // A recycled box must not tick off the item it showed before.
        val bind = screen.substringAfter("fun bind(row: FollowUpRows.Row)", "").substringBefore("\n        }\n")
        val cleared = bind.indexOf("check.setOnCheckedChangeListener(null)")
        assertTrue(bind, cleared >= 0 && cleared < bind.indexOf("check.isChecked = ticked"))
        assertTrue(bind, "showTicked(ticked)" in bind)
        assertTrue(bind, "A11y.labelLongClick(itemView, getString(R.string.a11y_open_meeting))" in bind)
        // Nor keep that item's line through its text, or its greyed-out box.
        val look = screen.substringAfter("private fun showTicked(ticked: Boolean)", "").substringBefore("\n        }\n")
        assertTrue(look, "text.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()" in look)
        assertTrue(look, "check.isEnabled = !ticked" in look)
        // A tick reaches the rows before its write is queued, so the row
        // stays ticked when scrolled back and leaves Share and Export at once.
        val complete = screen.substringAfter("private fun completeItem(", "").substringBefore("\n    }\n")
        val ticks = complete.indexOf("rows.tick(item)")
        assertTrue(complete, ticks >= 0 && ticks < complete.indexOf("loader.execute"))
    }
}
