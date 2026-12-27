package com.meetily.mobile

import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingFiles
import com.meetily.mobile.data.MeetingTrash
import com.meetily.mobile.data.Trash
import com.meetily.mobile.reminders.ReminderReceiver
import com.meetily.mobile.reminders.Reminders
import com.meetily.mobile.reminders.Reminders.Cap
import com.meetily.mobile.reminders.Reminders.Cap.Due
import com.meetily.mobile.reminders.Reminders.ReArm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * Only the nearest reminders hold an alarm, and no alarm call can throw
 * out of the scheduler.
 *
 * The original bug: one alarm per reminder, and only SecurityException
 * caught. Android refuses an app's 501st alarm with an exception, so a
 * restored backup (or a large library) with that many reminders ended the
 * process at every start, at boot and on Settings Save.
 *
 * Then: a reminder set from a screen while every place was taken waited for
 * a pass on a sleeping thread, which ended with the process; and the alarm
 * carried the task's text, kept by Android for as long as it was armed.
 */
class ReminderCapTest {

    private val minute = 60_000L
    private val now = 1_800_000_000_000L

    private fun due(i: Int, meeting: String = "m1") = Due(meeting, "task $i", now + i * minute)

    // --- Which reminders are armed ---------------------------------------

    @Test
    fun theNearestAreTakenNearestFirst() {
        val items = listOf(due(40), due(3), due(17), due(1), due(9))
        assertEquals(
            listOf(due(1), due(3), due(9)),
            Cap.nearest(items, now, 3)
        )
        // Fewer than the cap: all of them.
        assertEquals(5, Cap.nearest(items, now, Reminders.MAX_ARMED).size)
        assertTrue(Cap.nearest(items, now, 0).isEmpty())
        assertTrue(Cap.nearest(items, now, -2).isEmpty())
    }

    @Test
    fun doneAndPastRemindersNeverTakeAPlace() {
        val items = listOf(
            due(5).copy(done = true),
            Due("m1", "an hour ago", now - 60 * minute),
            Due("m1", "this instant", now),
            due(7)
        )
        assertEquals(listOf(due(7)), Cap.nearest(items, now, 10))
        // The same line the late-delivery decision draws.
        for (item in items) {
            assertEquals(
                Reminders.reArmDecision(item.atMs, item.done, false, now) == ReArm.ARM,
                Cap.nearest(listOf(item), now, 1).isNotEmpty()
            )
        }
    }

    @Test
    fun remindersForTheSameTimeAreTakenInTheSameOrderEveryPass() {
        val at = now + 10 * minute
        val items = listOf(
            Due("m2", "b", at), Due("m1", "z", at), Due("m2", "a", at), Due("m1", "c", at)
        )
        val picked = Cap.nearest(items, now, 2)
        assertEquals(listOf(Due("m1", "c", at), Due("m1", "z", at)), picked)
        assertEquals(picked, Cap.nearest(items.reversed(), now, 2))
        assertEquals(picked, Cap.nearest(items.shuffled(java.util.Random(7)), now, 2))
    }

    @Test
    fun twoRemindersUnderOneRequestCodeTakeOnePlaceAndTheLaterWaits() {
        // "Aa" and "BB" hash alike, so these two share one alarm.
        val near = Due("m1", "Aa", now + minute)
        val far = Due("m1", "BB", now + 2 * minute)
        assertEquals(near.code, far.code)
        assertEquals(listOf(near), Cap.nearest(listOf(far, near), now, 10))
        val plan = Cap.plan(listOf(far, near), emptyMap(), emptySet(), now, 10, sweep = false)
        assertEquals(listOf(near), plan.arm)
        // ...so it is armed when the nearer one has fired.
        assertTrue(plan.waiting)
    }

    // --- One pass ---------------------------------------------------------

    @Test
    fun aPassArmsTheNearestAndCancelsWhatIsArmedBeyondThem() {
        val items = (1..8).map { due(it) }
        // Armed from before: two of the nearest three, two further away.
        val armed = listOf(due(1), due(3), due(6), due(8)).associate { it.code to it.atMs }
        val plan = Cap.plan(items, armed, emptySet(), now, 3, sweep = false)
        assertEquals(listOf(due(1), due(2), due(3)), plan.arm)
        assertEquals(setOf(due(6).code, due(8).code), plan.cancel)
        assertTrue(plan.waiting)
        assertFalse(plan.unsettled)
    }

    @Test
    fun aPassCancelsAnAlarmWhoseReminderIsNoLongerInTheLibrary() {
        val gone = Due("deleted", "task", now + minute)
        val plan = Cap.plan(listOf(due(2)), mapOf(gone.code to gone.atMs), emptySet(), now, 3, sweep = false)
        assertEquals(setOf(gone.code), plan.cancel)
        assertEquals(listOf(due(2)), plan.arm)
        assertFalse(plan.waiting)
    }

    @Test
    fun nothingWaitsWhenEveryReminderFits() {
        val items = (1..5).map { due(it) } + due(9).copy(done = true)
        val plan = Cap.plan(items, emptyMap(), emptySet(), now, Reminders.MAX_ARMED, sweep = false)
        assertEquals(5, plan.arm.size)
        assertFalse(plan.waiting)
        assertTrue(plan.cancel.isEmpty())
    }

    @Test
    fun aSweepAlsoCancelsAlarmsNobodyRecorded() {
        // A build before the cap armed one alarm for every reminder still
        // to come and kept no record of them.
        val items = listOf(due(7).copy(done = true), Due("m1", "past", now - minute)) +
            (1..6).map { due(it) }
        val plan = Cap.plan(items, emptyMap(), emptySet(), now, 2, sweep = true)
        assertEquals(listOf(due(1), due(2)), plan.arm)
        assertEquals((3..6).mapTo(HashSet()) { due(it).code }, plan.cancel)
        // Without the sweep only recorded alarms are looked for.
        assertTrue(Cap.plan(items, emptyMap(), emptySet(), now, 2, sweep = false).cancel.isEmpty())
    }

    @Test
    fun aSweepLooksForABoundedNumberOfAlarms() {
        // Done and past reminders never had an alarm to look for, however
        // many come first.
        val spent = (1..2000).map { Due("m0", "old $it", now - it * minute) }
        val items = spent + (1..(Cap.SWEEP_MAX + 500)).map { due(it) }
        val plan = Cap.plan(items, emptyMap(), emptySet(), now, Reminders.MAX_ARMED, sweep = true)
        assertEquals(Cap.SWEEP_MAX, plan.cancel.size)
        // Android holds at most 500 alarms for an app: the first ones the
        // older build reached are all covered.
        assertTrue(plan.cancel.containsAll((51..550).map { due(it).code }))
    }

    // --- Convergence and nothing lost -------------------------------------

    /** Android's alarms for the app, as the scheduler's two calls change them. */
    private class Alarms {
        val set = HashSet<Int>()
        var record: Map<Int, Long> = emptyMap()
        var waiting = false

        fun pass(items: List<Due>, nowMs: Long, sweep: Boolean) {
            val plan = Cap.plan(items, record, emptySet(), nowMs, Reminders.MAX_ARMED, sweep)
            val done = Cap.carryOut(plan, cancel = { set.remove(it) }, arm = { set.add(it.code); true })
            record = done.armed
            waiting = plan.waiting || done.failed
        }

        /** What Reminders.scheduleActionItem does for a reminder a screen sets. */
        fun screenSet(item: Due, nowMs: Long) {
            val out = Cap.displace(record, item.code, item.atMs, nowMs, Reminders.MAX_ARMED)
            if (out != null || Cap.fits(record, item.code, nowMs, Reminders.MAX_ARMED)) {
                set.add(item.code)
                record = record + (item.code to item.atMs)
                if (out != null) {
                    set.remove(out)
                    record = record - out
                }
                waiting = waiting || out != null
            } else {
                waiting = true
            }
        }
    }

    @Test
    fun aLibraryAtAndroidsLimitComesDownToTheCapInOnePass() {
        val items = (1..600).map { due(it) }
        val alarms = Alarms()
        // What the older build left: an alarm for each of the first 500.
        items.take(500).forEach { alarms.set.add(it.code) }
        alarms.pass(items, now, sweep = true)
        assertEquals((1..50).mapTo(HashSet()) { due(it).code }, alarms.set)
        assertEquals(alarms.set, alarms.record.keys)
        assertTrue(alarms.waiting)
        // A second pass changes nothing.
        alarms.pass(items, now, sweep = true)
        assertEquals(Reminders.MAX_ARMED, alarms.set.size)
    }

    @Test
    fun everyReminderIsArmedBeforeItIsDueAsEachFiringTopsUp() {
        val items = (1..600).map { due(it) }
        val alarms = Alarms()
        alarms.pass(items, now, sweep = true)
        var most = alarms.set.size
        for (item in items) {
            // Its time has come: it must be holding an alarm.
            assertTrue("armed before due: ${item.task}", item.code in alarms.set)
            // It fires: the alarm is spent, and the next nearest takes its place.
            alarms.set.remove(item.code)
            alarms.record = alarms.record - item.code
            if (alarms.waiting) alarms.pass(items, item.atMs, sweep = false)
            most = maxOf(most, alarms.set.size)
        }
        assertEquals(Reminders.MAX_ARMED, most)
        assertTrue(alarms.set.isEmpty())
        assertFalse(alarms.waiting)
    }

    @Test
    fun aNearerReminderPushesTheFarthestArmedOneOut() {
        val items = (11..70).map { due(it) }
        val alarms = Alarms()
        alarms.pass(items, now, sweep = false)
        assertTrue(due(60).code in alarms.set)
        // A reminder nearer than all of them appears (restored, say).
        alarms.pass(items + due(1, meeting = "m2"), now, sweep = false)
        assertTrue(due(1, meeting = "m2").code in alarms.set)
        assertFalse(due(60).code in alarms.set)
        assertEquals(Reminders.MAX_ARMED, alarms.set.size)
    }

    // --- What a screen just armed -----------------------------------------

    @Test
    fun whatAScreenArmedMomentsAgoIsLeftAsItIs() {
        // The screen armed "new" directly; the meeting's file, written on a
        // worker afterwards, still shows the older state.
        val fresh = Due("m1", "new", now + 5 * minute)
        val armed = mapOf(fresh.code to fresh.atMs, due(2).code to due(2).atMs)
        val plan = Cap.plan(listOf(due(2), due(3)), armed, setOf(fresh.code), now, 5, sweep = true)
        assertFalse(fresh.code in plan.cancel)
        assertEquals(mapOf(fresh.code to fresh.atMs), plan.keep)
        assertEquals(listOf(due(2), due(3)), plan.arm)
        assertEquals(fresh.atMs, Cap.carryOut(plan, {}, { true }).armed[fresh.code])
        // Everything fits, so there is nothing to look at again.
        assertFalse(plan.unsettled)
    }

    @Test
    fun aTimeAScreenJustChangedIsNotArmedBackFromTheOlderFile() {
        val moved = Due("m1", "task 2", now + 30 * minute)
        val armed = mapOf(moved.code to moved.atMs)
        // The file still holds the time before the change.
        val plan = Cap.plan(listOf(due(2)), armed, setOf(moved.code), now, 5, sweep = false)
        assertTrue(plan.arm.isEmpty())
        assertTrue(plan.cancel.isEmpty())
        assertEquals(moved.atMs, plan.keep[moved.code])
    }

    @Test
    fun whatAScreenArmedCountsTowardsTheCapAndIsLookedAtAgain() {
        val fresh = Due("m1", "new", now + 500 * minute)
        val items = (1..10).map { due(it) }
        val plan = Cap.plan(items, mapOf(fresh.code to fresh.atMs), setOf(fresh.code), now, 3, sweep = false)
        assertEquals(listOf(due(1), due(2)), plan.arm)
        assertTrue(plan.waiting)
        // It may be holding a place a nearer reminder should have.
        assertTrue(plan.unsettled)
    }

    @Test
    fun aReminderAScreenCouldNotArmIsLookedAtAgain() {
        // Set from a screen while every place was taken: not in the record,
        // and perhaps not in the file yet either.
        val refused = Due("m1", "new", now + 500 * minute)
        val plan = Cap.plan(listOf(due(1)), emptyMap(), setOf(refused.code), now, 3, sweep = false)
        assertTrue(plan.unsettled)
    }

    @Test
    fun aScreenArmsDirectlyOnlyWhileAPlaceIsFree() {
        val armed = (1..Reminders.MAX_ARMED).associate { due(it).code to due(it).atMs }
        // Full: a new one waits for a pass.
        assertFalse(Cap.fits(armed, due(99).code, now, Reminders.MAX_ARMED))
        // One that already holds a place keeps it (a new time, an Approach step).
        assertTrue(Cap.fits(armed, due(7).code, now, Reminders.MAX_ARMED))
        assertTrue(Cap.fits(armed - due(7).code, due(99).code, now, Reminders.MAX_ARMED))
        // An alarm whose time has passed holds no place.
        val spent = armed + (due(1).code to now - minute)
        assertTrue(Cap.fits(spent, due(99).code, now, Reminders.MAX_ARMED))
        assertTrue(Cap.fits(emptyMap(), due(1).code, now, Reminders.MAX_ARMED))
    }

    @Test
    fun aNearerReminderSetWhileEveryPlaceIsTakenTakesTheLatestOnesPlace() {
        val armed = (1..Reminders.MAX_ARMED).associate { due(it).code to due(it).atMs }
        val nearer = due(7, meeting = "m2")
        assertEquals(due(50).code, Cap.displace(armed, nearer.code, nearer.atMs, now, Reminders.MAX_ARMED))
        // Later than every armed one, or at the latest one's time: it waits,
        // and an armed one fires first.
        assertNull(Cap.displace(armed, due(99).code, due(99).atMs, now, Reminders.MAX_ARMED))
        val tie = due(50, meeting = "m2")
        assertNull(Cap.displace(armed, tie.code, tie.atMs, now, Reminders.MAX_ARMED))
    }

    @Test
    fun nothingIsPushedOutWhileAPlaceIsFree() {
        val armed = (1..Reminders.MAX_ARMED).associate { due(it).code to due(it).atMs }
        val nearer = due(7, meeting = "m2")
        assertNull(Cap.displace(armed - due(9).code, nearer.code, nearer.atMs, now, Reminders.MAX_ARMED))
        // One that already holds a place (a new time, an Approach step).
        assertNull(Cap.displace(armed, due(30).code, now + minute, now, Reminders.MAX_ARMED))
        // An alarm whose time has passed holds no place.
        val spent = armed - due(9).code + (due(9).code to now - minute)
        assertNull(Cap.displace(spent, nearer.code, nearer.atMs, now, Reminders.MAX_ARMED))
    }

    @Test
    fun aReminderSetWhileEveryPlaceIsTakenIsOnTimeWithNoPassToWaitFor() {
        // More than the cap still to come, the nearest armed.
        val library = (11..70).map { due(it) }
        val alarms = Alarms()
        alarms.pass(library, now, sweep = false)
        // Set from a meeting, nearer than every armed one. The pass it asks
        // for runs half a minute later; the process ends first and takes it.
        val fresh = due(5, meeting = "m2")
        alarms.screenSet(fresh, now)
        assertTrue(fresh.code in alarms.set)
        assertEquals(Reminders.MAX_ARMED, alarms.set.size)
        // Each firing tops up, and nothing else runs a pass.
        val items = (library + fresh).sortedBy { it.atMs }
        for (item in items) {
            assertTrue("armed before due: ${item.meetingId} ${item.task}", item.code in alarms.set)
            alarms.set.remove(item.code)
            alarms.record = alarms.record - item.code
            if (alarms.waiting) alarms.pass(items, item.atMs, sweep = false)
        }
        assertTrue(alarms.set.isEmpty())
    }

    @Test
    fun theCapLeavesRoomUnderAndroidsLimit() {
        assertEquals(50, Reminders.MAX_ARMED)
        // Reminders, nudges, and the refresh, approach and sentinel alarms.
        assertTrue(Reminders.MAX_ARMED + Reminders.NUDGE_SLOTS + 3 < 500)
    }

    // --- A refused alarm ---------------------------------------------------

    private val refusal = IllegalStateException("Maximum limit of concurrent alarms 500 reached")

    @Test
    fun aRefusedAlarmIsNotThrownOn() {
        // Android's answer to an app's 501st alarm.
        assertFalse(Reminders.armGuarded(true, exact = { throw refusal }, inexact = { }))
        assertFalse(Reminders.armGuarded(false, exact = { }, inexact = { throw refusal }))
        assertFalse(
            Reminders.armGuarded(true, exact = { throw RuntimeException("too large") }, inexact = { })
        )
        // A checked exception from the platform is no different.
        assertFalse(Reminders.armGuarded(true, exact = { throw java.io.IOException() }, inexact = { }))
    }

    @Test
    fun anExactAlarmRefusedForPermissionIsArmedInexact() {
        var inexact = 0
        assertTrue(
            Reminders.armGuarded(true, exact = { throw SecurityException() }, inexact = { inexact++ })
        )
        assertEquals(1, inexact)
    }

    @Test
    fun theInexactFallbackBeingRefusedTooIsNotThrownOn() {
        // The fallback used to be the one call outside any try.
        assertFalse(
            Reminders.armGuarded(true, exact = { throw SecurityException() }, inexact = { throw refusal })
        )
        assertFalse(
            Reminders.armGuarded(
                true, exact = { throw SecurityException() }, inexact = { throw SecurityException() }
            )
        )
        assertFalse(Reminders.armGuarded(false, exact = { }, inexact = { throw SecurityException() }))
    }

    @Test
    fun anAlarmThatIsSetSaysSo() {
        var exact = 0
        var inexact = 0
        assertTrue(Reminders.armGuarded(true, exact = { exact++ }, inexact = { inexact++ }))
        assertTrue(Reminders.armGuarded(false, exact = { exact++ }, inexact = { inexact++ }))
        assertEquals(1, exact)
        assertEquals(1, inexact)
    }

    @Test
    fun oneRefusedAlarmDoesNotStopThePassOrCountAsArmed() {
        val items = (1..5).map { due(it) }
        val plan = Cap.plan(
            items, mapOf(due(9).code to due(9).atMs), emptySet(), now, 5, sweep = false
        )
        val armed = ArrayList<Int>()
        val cancelled = ArrayList<Int>()
        val done = Cap.carryOut(
            plan,
            cancel = {
                cancelled.add(it)
                throw refusal
            },
            arm = {
                if (it == due(2)) throw refusal
                if (it == due(4)) false else armed.add(it.code)
            }
        )
        // The others were still armed, and only they are recorded.
        assertEquals(listOf(due(1), due(3), due(5)).map { it.code }, armed)
        assertEquals(armed.toSet(), done.armed.keys)
        assertTrue(done.failed)
        // The stale alarm went first; a failed one's older alarm goes too.
        assertEquals(listOf(due(9).code, due(2).code, due(4).code), cancelled)
    }

    @Test
    fun aPassWithNothingRefusedRecordsEveryAlarm() {
        val plan = Cap.plan((1..3).map { due(it) }, emptyMap(), emptySet(), now, 5, sweep = false)
        val done = Cap.carryOut(plan, cancel = { }, arm = { true })
        assertEquals((1..3).associate { due(it).code to due(it).atMs }, done.armed)
        assertFalse(done.failed)
    }

    // --- A deleted meeting's notifications --------------------------------

    @Test
    fun onlyTheDeletedMeetingsReminderNotificationsAreTakenDown() {
        val codes = setOf(Reminders.itemCode("m1", "Send the deck"))
        val id = codes.first()
        // Marked with its meeting: found whatever its task reads now.
        assertTrue(ReminderReceiver.isReminderOf("reminders", 12345, "m1", "m1", codes))
        assertFalse(ReminderReceiver.isReminderOf("reminders", id, "m2", "m1", codes))
        // Posted before they were marked: found by its action item's id.
        assertTrue(ReminderReceiver.isReminderOf("reminders", id, null, "m1", codes))
        assertFalse(ReminderReceiver.isReminderOf("reminders", id + 1, null, "m1", codes))
        // Never another channel's, whatever its id.
        assertFalse(ReminderReceiver.isReminderOf("nudges", id, null, "m1", codes))
        assertFalse(ReminderReceiver.isReminderOf("recording", id, "m1", "m1", codes))
        assertFalse(ReminderReceiver.isReminderOf(null, id, "m1", "m1", codes))
    }

    @Test
    fun theAlarmAndTheNotificationOfAnItemShareOneStableCode() {
        assertEquals(("m1" + "|" + "Send the deck").hashCode(), Reminders.itemCode("m1", "Send the deck"))
        assertEquals(Reminders.itemCode("m1", "Send the deck"), Due("m1", "Send the deck", now).code)
    }

    @Test
    fun undoArmsRemindersAgainOnlyForAMeetingThatHadOne() {
        // Its file could not be read: not known, so armed again.
        assertTrue(MeetingTrash.hadReminders(null))
        assertFalse(MeetingTrash.hadReminders(emptyList()))
        assertFalse(
            MeetingTrash.hadReminders(
                listOf(ActionItem("Call the bank"), ActionItem("Send the deck", done = true, remindAtMs = now))
            )
        )
        // One that came due while it was deleted is posted on its return.
        assertTrue(
            MeetingTrash.hadReminders(listOf(ActionItem("Call the bank"), ActionItem("Send", remindAtMs = now - minute)))
        )
        // A move that did not look is undone as before.
        assertTrue(MeetingTrash.Moved(Trash.Entry("m1", now), emptyList()).hadReminders)
    }

    // --- What an alarm carries --------------------------------------------

    private val actionItems = listOf(
        ActionItem("Call the bank", remindAtMs = now + minute),
        ActionItem("Send the deck", remindAtMs = now + 2 * minute)
    )

    // --- What a pass holds of the library --------------------------------

    private fun meeting(id: String, items: List<ActionItem>, createdAtMs: Long = now) =
        Meeting(id = id, title = "t", createdAtMs = createdAtMs).apply { actionItems.addAll(items) }

    /** Every reminder of [meetings] in the order they are listed, as a pass once held them all. */
    private fun everyDue(meetings: List<Meeting>): List<Due> =
        meetings.withIndex()
            .sortedWith(MeetingFiles.listingOrder({ it.value.createdAtMs }, { it.index }))
            .flatMap { (_, m) -> m.actionItems.mapNotNull { i -> i.remindAtMs?.let { Due(m.id, i.task, it, i.done) } } }

    @Test
    fun aPassArmsAndCancelsAsIfItHeldEveryReminder() {
        val random = Random(7)
        var thinned = 0
        for (round in 0 until 12) {
            // Far more reminders than a pass holds, and few.
            val most = if (round % 3 == 0) 20 else 2_000
            val meetings = List(24) { n ->
                meeting("m$n", List(random.nextInt(most)) {
                    // Past ones, done ones, one task twice, and times several share.
                    ActionItem(
                        "task ${random.nextInt(most)}", done = random.nextInt(9) == 0,
                        remindAtMs = now + (random.nextInt(4_000) - 200) * minute
                    )
                }, createdAtMs = now - random.nextInt(6) * minute)
            }
            val every = everyDue(meetings)
            val some = every.shuffled(random).take(90)
            val armed = some.take(60).associate { it.code to it.atMs } + (12_345 to now + minute)
            val settling = some.takeLast(40).mapTo(HashSet()) { it.code }
            // Files are read in no particular order.
            val upcoming = Cap.Upcoming(now, 1_300_000L)
            for ((index, m) in meetings.withIndex().shuffled(random)) upcoming.add(m, index)
            if (upcoming.more) thinned++
            for (sweep in listOf(true, false)) {
                val whole = Cap.plan(every, armed, settling, now, Reminders.MAX_ARMED, sweep)
                val held = Cap.plan(upcoming.items(), armed, settling, now, Reminders.MAX_ARMED, sweep, upcoming.more)
                assertEquals(whole.arm, held.arm)
                assertEquals(whole.cancel, held.cancel)
                assertEquals(whole.keep, held.keep)
                assertEquals(whole.waiting, held.waiting)
                assertEquals(whole.unsettled, held.unsettled)
            }
        }
        assertEquals(8, thinned)
    }

    @Test
    fun aPassHoldsNoMoreThanItsLimit_howeverManyRemindersThereAre() {
        val upcoming = Cap.Upcoming(now)
        for (n in 0 until 30) {
            upcoming.add(meeting("m$n", List(4_000) { ActionItem("ł task $it", remindAtMs = now + (it + 1) * minute) }), n)
            val holds = upcoming.items().sumOf { 200L + 2 * it.task.length }
            assertTrue("$holds", holds <= Cap.HOLD_BYTES)
        }
        assertTrue(upcoming.more)
        // Those left out are waiting, though none of them is among the items.
        val nearest = Cap.nearest(upcoming.items(), now, Reminders.MAX_ARMED)
        val armed = nearest.associate { it.code to it.atMs }
        assertFalse(Cap.plan(nearest, armed, emptySet(), now, Reminders.MAX_ARMED, sweep = false).waiting)
        assertTrue(Cap.plan(nearest, armed, emptySet(), now, Reminders.MAX_ARMED, sweep = false, more = true).waiting)
    }

    @Test
    fun aTaskTooLongToHoldDoesNotKeepTheOthersFromBeingArmed() {
        val long = "x".repeat(3_000_000)
        val own = List(30) { ActionItem("task $it", remindAtMs = now + (9 + it) * minute) }
        val upcoming = Cap.Upcoming(now)
        // Nearer than any other, read before and after them, and the last ones listed first.
        upcoming.add(meeting("a", List(2) { ActionItem("$long $it", remindAtMs = now + minute) }), 0)
        upcoming.add(meeting("m1", own), 1)
        upcoming.add(meeting("b", List(2) { ActionItem("$long $it", remindAtMs = now + minute) }, now + minute), 2)
        assertEquals(own.map { Due("m1", it.task, it.remindAtMs!!) }, upcoming.items())
        assertTrue(upcoming.more)
    }

    @Test
    fun oneReminderWrittenManyTimesDoesNotKeepTheOthersFromBeingArmed() {
        val own = List(30) { ActionItem("task $it", remindAtMs = now + (9 + it) * minute) }
        val upcoming = Cap.Upcoming(now)
        // One alarm, nearer than any other and listed first, more often than there is room for.
        upcoming.add(meeting("a", List(40_000) { ActionItem("again", remindAtMs = now + minute) }, now + minute), 0)
        upcoming.add(meeting("m1", own), 1)
        upcoming.add(meeting("b", List(40_000) { ActionItem("again", remindAtMs = now + minute) }, now + minute), 2)
        val nearest = Cap.nearest(upcoming.items(), now, Reminders.MAX_ARMED)
        assertEquals(listOf("a", "b") + own.map { it.task }, nearest.map { if (it.meetingId == "m1") it.task else it.meetingId })
    }

    @Test
    fun anOrdinaryLibraryIsHeldWhole() {
        val meetings = List(1_000) { n ->
            meeting("0b6e4c1a-1f2d-4c3b-9a8e-%012d".format(n), List(6) {
                ActionItem(
                    "Send the figures of part $it to the whole team", done = it == 0,
                    remindAtMs = if (it == 1) null else now + (it * 700L - n) * minute
                )
            }, createdAtMs = now - (n % 90) * minute)
        }
        val upcoming = Cap.Upcoming(now)
        for ((index, m) in meetings.withIndex()) upcoming.add(m, index)
        assertEquals(everyDue(meetings).filter { !it.done && it.atMs > now }, upcoming.items())
        assertFalse(upcoming.more)
    }

    // --- Which item an alarm is for ----------------------------------------

    @Test
    fun anAlarmFindsItsItemByTheTasksDigest() {
        val digest = Reminders.taskDigest("Send the deck")
        assertFalse(digest.contains("deck"))
        assertEquals(actionItems[1], ReminderReceiver.itemFor(actionItems, digest, null, now + 2 * minute))
        // Its time no longer matters for finding it (changed since: the
        // caller sees that).
        assertEquals(actionItems[1], ReminderReceiver.itemFor(actionItems, digest, null, now + 9 * minute))
        // Reworded or removed since: nothing.
        assertNull(ReminderReceiver.itemFor(actionItems, Reminders.taskDigest("Send the slides"), null, now))
        assertNull(ReminderReceiver.itemFor(emptyList(), digest, null, now))
    }

    @Test
    fun anAlarmAnOlderBuildArmedWithTheTextStillFindsItsItem() {
        assertEquals(actionItems[0], ReminderReceiver.itemFor(actionItems, null, "Call the bank", now + minute))
        assertNull(ReminderReceiver.itemFor(actionItems, null, "Call the ban", now + minute))
        // A digest, when the alarm has one, decides.
        assertNull(ReminderReceiver.itemFor(actionItems, Reminders.taskDigest("x"), "Call the bank", now + minute))
    }

    @Test
    fun ofTwoItemsWithOneTaskTheAlarmFindsTheOneItWasArmedFor() {
        // They share one alarm, armed for the nearer (Cap.nearest).
        val later = ActionItem("Follow up", remindAtMs = now + 600 * minute)
        val sooner = ActionItem("Follow up", remindAtMs = now + 10 * minute)
        val both = listOf(later, sooner)
        val digest = Reminders.taskDigest("Follow up")
        assertEquals(sooner, ReminderReceiver.itemFor(both, digest, null, now + 10 * minute))
        assertEquals(later, ReminderReceiver.itemFor(both, digest, null, now + 600 * minute))
        // An alarm with no time to go by: the first, as before.
        assertEquals(later, ReminderReceiver.itemFor(both, digest, null, 0L))
    }
}
