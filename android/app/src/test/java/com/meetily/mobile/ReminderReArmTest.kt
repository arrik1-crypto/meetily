package com.meetily.mobile

import com.meetily.mobile.reminders.Reminders
import com.meetily.mobile.reminders.Reminders.ReArm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the start-up / boot sweep does with one action-item reminder.
 *
 * The original bug: every reminder whose time had passed was skipped, so one
 * due while the phone was off (or the app force-stopped) was never delivered
 * at all. One a restored backup brings with it is the exception: it counts
 * as delivered, so a backup cannot post notifications as it lands.
 */
class ReminderReArmTest {

    private val hour = 60 * 60_000L
    private val now = 1_800_000_000_000L

    @Test
    fun futureReminderIsArmed() {
        assertEquals(ReArm.ARM, Reminders.reArmDecision(now + hour, false, false, now))
    }

    @Test
    fun reminderMissedWhileTheAlarmWasGoneIsDeliveredLate() {
        assertEquals(
            ReArm.DELIVER_NOW,
            Reminders.reArmDecision(now - 20 * 60_000L, false, false, now)
        )
    }

    @Test
    fun alreadyDeliveredReminderIsNotRepostedOnEveryStart() {
        assertEquals(ReArm.SKIP, Reminders.reArmDecision(now - hour, false, true, now))
    }

    @Test
    fun doneItemNeverFires() {
        assertEquals(ReArm.SKIP, Reminders.reArmDecision(now + hour, true, false, now))
        assertEquals(ReArm.SKIP, Reminders.reArmDecision(now - hour, true, false, now))
    }

    @Test
    fun staleReminderBeyondTheGraceWindowIsDropped() {
        val tooOld = now - Reminders.OVERDUE_GRACE_MS - 1
        assertEquals(ReArm.SKIP, Reminders.reArmDecision(tooOld, false, false, now))
        val justInside = now - Reminders.OVERDUE_GRACE_MS
        assertEquals(ReArm.DELIVER_NOW, Reminders.reArmDecision(justInside, false, false, now))
    }

    @Test
    fun revokingOrAllowingExactAlarmsReArmsEverything() {
        // Revoking clears the exact reminders and leaves the inexact
        // sentinel: the stored exactness is what notices.
        assertTrue(Reminders.needsFullReArm(sentinelArmed = true, armedExact = true, exactNow = false))
        // Allowing them turns reminders armed inexact into exact ones.
        assertTrue(Reminders.needsFullReArm(sentinelArmed = true, armedExact = false, exactNow = true))
        // Never recorded (an update from before it was): once.
        assertTrue(Reminders.needsFullReArm(sentinelArmed = true, armedExact = null, exactNow = true))
        // Reboot or force-stop.
        assertTrue(Reminders.needsFullReArm(sentinelArmed = false, armedExact = true, exactNow = true))
        // Nothing changed: the pass over every meeting is skipped.
        assertFalse(Reminders.needsFullReArm(sentinelArmed = true, armedExact = true, exactNow = true))
        assertFalse(Reminders.needsFullReArm(sentinelArmed = true, armedExact = false, exactNow = false))
    }

    @Test
    fun theDeliveryRecordNeverHoldsATasksText() {
        val task = "Tell HR about the dismissal"
        val key = Reminders.deliveryKey("m1", task, now)
        assertFalse(key.contains("HR"))
        assertFalse(key.contains(task))
        // Stable, and different for a different task or time.
        assertEquals(key, Reminders.deliveryKey("m1", task, now))
        assertNotEquals(key, Reminders.deliveryKey("m1", "$task.", now))
        assertNotEquals(key, Reminders.deliveryKey("m1", task, now + 1))
        assertEquals(16, Reminders.taskDigest(task).length)
    }

    @Test
    fun anOldRecordIsRewrittenWithoutTheTextAndKeepsMeaning() {
        val task = "Send the deck | v2"
        val legacy = mapOf("m1|${now - hour}|$task" to now - hour)
        val tidy = Reminders.tidyDeliveries(legacy, now)
        // Still recognised as delivered, so it is not re-posted...
        assertEquals(setOf(Reminders.deliveryKey("m1", task, now - hour)), tidy.keys)
        // ...and the text is gone.
        assertTrue(tidy.keys.none { it.contains("deck") })
    }

    @Test
    fun aRestoredMeetingsPastRemindersCountAsDeliveredAndAreNotPosted() {
        // A backup is a file from outside: what it says was due in the last
        // day must not be posted, with its own text, the moment it lands.
        val restoredAt = now - 5 * 60_000L
        val record = mapOf(Reminders.restoredKey("m1") to restoredAt)
        for (at in listOf(restoredAt, restoredAt - hour, restoredAt - 23 * hour)) {
            val delivered = Reminders.deliveredIn(record, "m1", "Call the bank", at)
            assertTrue(delivered)
            assertEquals(ReArm.SKIP, Reminders.reArmDecision(at, false, delivered, now))
        }
        // Without the mark the same reminder was posted at once.
        assertEquals(
            ReArm.DELIVER_NOW,
            Reminders.reArmDecision(restoredAt - hour, false, false, now)
        )
    }

    @Test
    fun aRestoredMeetingsRemindersStillToComeAreArmedAndFire() {
        val restoredAt = now - 5 * 60_000L
        val record = mapOf(Reminders.restoredKey("m1") to restoredAt)
        // Still to come: armed as any other.
        assertFalse(Reminders.deliveredIn(record, "m1", "Call the bank", now + hour))
        assertEquals(ReArm.ARM, Reminders.reArmDecision(now + hour, false, false, now))
        // Due after the restore, while the phone was off: late, not lost.
        val after = restoredAt + 60_000L
        val delivered = Reminders.deliveredIn(record, "m1", "Call the bank", after)
        assertFalse(delivered)
        assertEquals(ReArm.DELIVER_NOW, Reminders.reArmDecision(after, false, delivered, now))
    }

    @Test
    fun theRestoreMarkCoversOnlyTheRestoredMeeting() {
        val record = mapOf(Reminders.restoredKey("m1") to now)
        assertFalse(Reminders.deliveredIn(record, "m2", "Call the bank", now - hour))
        assertFalse(Reminders.deliveredIn(record, "m10", "Call the bank", now - hour))
        assertFalse(Reminders.deliveredIn(emptyMap(), "m1", "Call the bank", now - hour))
        // A reminder that really was delivered still counts, restored or not.
        val own = mapOf(Reminders.deliveryKey("m2", "Call the bank", now - hour) to now - hour)
        assertTrue(Reminders.deliveredIn(own, "m2", "Call the bank", now - hour))
        assertFalse(Reminders.deliveredIn(own, "m2", "Call the bank", now - 2 * hour))
    }

    @Test
    fun theRestoreMarkIsKeptWhileItMattersAndThenDropped() {
        val key = Reminders.restoredKey("m1")
        // Kept as it is, not taken for a record from before the digests.
        assertEquals(mapOf(key to now - hour), Reminders.tidyDeliveries(mapOf(key to now - hour), now))
        val day = Reminders.OVERDUE_GRACE_MS
        assertEquals(setOf(key), Reminders.tidyDeliveries(mapOf(key to now - 2 * day), now).keys)
        // By then every reminder it covers is stale news and is skipped anyway.
        assertTrue(Reminders.tidyDeliveries(mapOf(key to now - 2 * day - 1), now).isEmpty())
        assertEquals(
            ReArm.SKIP,
            Reminders.reArmDecision(now - 2 * day - 1, false, false, now)
        )
    }

    @Test
    fun recordsPastTheGraceWindowAreDropped() {
        val fresh = Reminders.deliveryKey("m1", "a", now - hour)
        val stale = Reminders.deliveryKey("m1", "b", now - 2 * Reminders.OVERDUE_GRACE_MS - 1)
        val tidy = Reminders.tidyDeliveries(
            mapOf(fresh to now - hour, stale to now - 2 * Reminders.OVERDUE_GRACE_MS - 1), now
        )
        assertEquals(setOf(fresh), tidy.keys)
        // Unreadable leftovers go too.
        assertTrue(Reminders.tidyDeliveries(mapOf("junk" to now), now).isEmpty())
    }
}
