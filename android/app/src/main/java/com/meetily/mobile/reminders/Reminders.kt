package com.meetily.mobile.reminders

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.data.CalendarHelper
import com.meetily.mobile.data.LightJson
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingFiles
import com.meetily.mobile.data.MeetingStore
import org.json.JSONObject

/**
 * Alarm scheduling for the two notification features:
 *
 *  - Action-item reminders: "remind me" on a to-do fires a notification at
 *    the chosen time, deep-linking back to its meeting.
 *  - Calendar nudges: when enabled, an alarm at the next calendar event's
 *    start asks "record this?"; each firing schedules the next one.
 *
 * Alarms don't survive reboots, so [rescheduleAll] re-arms everything from
 * persisted state — called from app start and the boot receiver.
 *
 * Nothing an alarm call throws gets out of here: Android refuses an alarm
 * with an exception, and these functions run on the main thread of the
 * screens and on bare threads at every start. Only the nearest
 * [MAX_ARMED] reminders hold an alarm at a time ([Cap]).
 */
object Reminders {

    const val ACTION_ITEM_REMINDER = "com.meetily.mobile.reminder.ACTION_ITEM"
    const val ACTION_CALENDAR_NUDGE = "com.meetily.mobile.reminder.CALENDAR_NUDGE"
    const val ACTION_REFRESH = "com.meetily.mobile.reminder.REFRESH"

    /** Carried only by the [rescheduleAllIfCleared] sentinel; nothing handles it. */
    private const val ACTION_SENTINEL = "com.meetily.mobile.reminder.SENTINEL"
    const val EXTRA_MEETING_ID = "meeting_id"

    /**
     * An action item's task text, as alarms armed by an older build carry
     * it. Read only: an alarm now carries [EXTRA_TASK_DIGEST] instead, and
     * the first full pass arms the older ones again that way.
     */
    const val EXTRA_TASK = "task"

    /** What an action-item alarm carries instead of the task's text: its [taskDigest]. */
    const val EXTRA_TASK_DIGEST = "task_digest"

    /** An action-item alarm's request code ([itemCode]), for when its item is gone. */
    const val EXTRA_CODE = "code"
    const val EXTRA_EVENT_ID = "event_id"
    const val EXTRA_EVENT_BEGIN = "event_begin"

    /** The reminder's own time, carried by an action-item alarm; see [Approach]. */
    const val EXTRA_REMIND_AT = "remind_at"

    /** How many upcoming events get their own armed alarm. */
    const val NUDGE_SLOTS = 8

    /** How many action-item reminders hold an alarm at a time; see [Cap]. */
    const val MAX_ARMED = 50

    private const val NUDGE_REQUEST_BASE = 9100
    private const val REFRESH_REQUEST = 9099
    private const val SENTINEL_REQUEST = 9098
    private const val APPROACH_REQUEST = 9097

    /**
     * Inexact alarms and how to land them on time anyway.
     *
     * Without exact alarms (denied by default on Android 14+) Recap arms
     * setAndAllowWhileIdle, which Android gives a window of three quarters
     * of how far ahead the alarm was armed, up to an hour, and an idle phone
     * is woken at the end of it. Armed an hour ahead, a nudge could land 45
     * minutes late, long after the receiver had stopped accepting it, and an
     * action-item reminder up to an hour late.
     *
     * So a time further away than [DIRECT_ARM_MS] is never left to one
     * alarm: a step alarm halfway there arms it again from closer. A step's
     * own window ends at seven eighths of the way, so it always fires first,
     * and after a few steps the time itself is armed within [DIRECT_ARM_MS],
     * which lands it within [INEXACT_WINDOW_MS]. With exact alarms allowed
     * the time is armed directly. Pure — unit-tested.
     */
    object Approach {
        /** Armed this close or closer, an inexact alarm is late by [INEXACT_WINDOW_MS] at most. */
        const val DIRECT_ARM_MS = 8 * 60_000L

        /** The latest an inexact alarm armed [DIRECT_ARM_MS] ahead lands after its time. */
        const val INEXACT_WINDOW_MS = DIRECT_ARM_MS * 3 / 4

        /** Android's heuristic window for a one-shot inexact alarm (API 31+). */
        private const val WINDOW_SHARE = 0.75
        private const val MAX_WINDOW_MS = 60 * 60_000L

        /** A firing this much before the time is a step, not the time itself. */
        const val STEP_SLACK_MS = 30_000L

        /** When to arm for [targetMs] at [nowMs]: the time itself, or a step towards it. */
        fun nextArm(targetMs: Long, nowMs: Long, canExact: Boolean): Long {
            val ahead = targetMs - nowMs
            return if (canExact || ahead <= DIRECT_ARM_MS) targetMs else nowMs + ahead / 2
        }

        /**
         * The step that keeps every nudge in [triggers] on time: halfway to
         * the nearest one armed too far ahead to land on time by itself, or
         * null when none is (or exact alarms are allowed).
         */
        fun nextStep(triggers: List<Long>, nowMs: Long, canExact: Boolean): Long? {
            if (canExact) return null
            val far = triggers.filter { it - nowMs > DIRECT_ARM_MS }.minOrNull() ?: return null
            return nextArm(far, nowMs, canExact = false)
        }

        /** True when an alarm for [targetMs] firing at [nowMs] is a step towards it. */
        fun isStep(targetMs: Long, nowMs: Long): Boolean = targetMs - nowMs > STEP_SLACK_MS

        /** The latest an inexact alarm for [triggerMs], armed at [armedAtMs], can fire. */
        fun latestFire(triggerMs: Long, armedAtMs: Long): Long =
            triggerMs + minOf(((triggerMs - armedAtMs) * WINDOW_SHARE).toLong(), MAX_WINDOW_MS)
    }

    /**
     * Nudge timing. Exact alarms are denied by default on Android 14+, so the
     * fallback path fires anywhere inside a window — which is why the alarm is
     * armed slightly BEFORE the meeting starts and why the receiver's
     * acceptance window has to be wider than the alarm window. Previously the
     * alarm could fire up to 10 minutes late while the receiver only accepted
     * events within ±3 minutes of now, so a late alarm silently did nothing.
     * The window is only that short because [Approach] re-arms a nudge from
     * close by; armed once from far ahead it could be most of an hour.
     * Pure — unit-tested.
     */
    object NudgeTiming {
        /** Arm this far before the meeting starts. */
        const val LEAD_MS = 2 * 60_000L

        /** Inexact-alarm window length; latest fire is start + (WINDOW - LEAD). */
        const val INEXACT_WINDOW_MS = Approach.INEXACT_WINDOW_MS

        /** A nudge is still useful this long after the meeting started. */
        const val LATE_TOLERANCE_MS = 12 * 60_000L

        /** …and this far before it starts (early-firing inexact alarms). */
        const val EARLY_TOLERANCE_MS = 6 * 60_000L

        fun triggerFor(beginMs: Long): Long = beginMs - LEAD_MS

        /**
         * True when an event should nudge at [nowMs]: inside the widened
         * band around its start AND not already over (a short meeting can
         * otherwise slip through the widened late tolerance).
         */
        fun accepts(beginMs: Long, endMs: Long, nowMs: Long): Boolean =
            nowMs >= beginMs - EARLY_TOLERANCE_MS &&
                nowMs <= beginMs + LATE_TOLERANCE_MS &&
                endMs > nowMs

        /**
         * Dedupe identity for one occurrence. Keyed on the instance start, so
         * a recurring series nudges once per occurrence and a rescheduled
         * meeting is correctly treated as new.
         */
        fun nudgeKey(eventId: Long, beginMs: Long): String = "$eventId|$beginMs"

        /**
         * A recording already running for [sinceMs] suppresses the nudge only
         * if it started recently — i.e. it is for THIS meeting. Back-to-back
         * meetings (a recording still running from the previous one) must
         * still nudge, which is the common work-calendar pattern.
         */
        fun suppressedByRecording(sinceMs: Long?, nowMs: Long): Boolean =
            sinceMs != null && nowMs - sinceMs <= 5 * 60_000L

        /** Request code for the i-th armed slot (fixed set, so re-arming clears stale ones). */
        fun requestCode(slot: Int): Int = NUDGE_REQUEST_BASE + slot
    }

    /**
     * Which action-item reminders hold an alarm.
     *
     * Android gives an app 500 alarms and answers the next one with an
     * exception. One alarm per reminder therefore ended the process at
     * every start once a library, or a restored backup, held that many. So
     * only the [MAX_ARMED] nearest are armed and the rest wait: when one
     * fires or is cancelled, and on every re-arm pass, the next nearest
     * take the free places ([topUp]). A waiting reminder is never earlier
     * than an armed one, so an armed one always comes due first, and one
     * that does fall due unarmed is posted late by the next pass
     * ([reArmDecision]). Pure — unit-tested.
     */
    object Cap {
        /** The most alarms one pass looks for beyond the ones it arms; see [plan]. */
        const val SWEEP_MAX = 1000

        /**
         * The most memory the reminders a pass holds may take: room for
         * more than ten thousand of an ordinary length; see [Upcoming].
         */
        const val HOLD_BYTES = 4L * 1024 * 1024

        /** How many of either kind [Upcoming] always keeps: more than a [plan] takes of it. */
        private const val ALWAYS_HELD = SWEEP_MAX + 2 * MAX_ARMED

        /** One action item's reminder as its meeting's file holds it. */
        data class Due(
            val meetingId: String,
            val task: String,
            val atMs: Long,
            val done: Boolean = false
        ) {
            /** Its alarm's request code. */
            val code: Int get() = itemCode(meetingId, task)
        }

        /** Nearest first; reminders for the same time in the order of their meeting and task. */
        private val NEAREST_FIRST = compareBy<Due>({ it.atMs }, { it.meetingId }, { it.task })

        /**
         * The reminders still to come at [nowMs], gathered for [plan] from
         * meetings read one at a time ([add]), so that the library's action
         * items are never all in memory. One file can hold hundreds of
         * thousands of reminders. Past [maxBytes] of them only those stay
         * that a plan can choose: the nearest, and the first in the order of
         * the library, which a sweep goes through ([ALWAYS_HELD] of each; a
         * task longer than the room that is left is passed over). The rest
         * would only have waited for a place, which [more] still says.
         * Pure; unit-tested.
         */
        class Upcoming(private val nowMs: Long, private val maxBytes: Long = HOLD_BYTES) {

            private class Found(val due: Due, val createdAtMs: Long, val fileIndex: Int) {
                /** What it takes in memory, at the most. */
                val cost: Long = 250 + LightJson.bytesOf(due.task)
            }

            private val found = ArrayList<Found>()
            private var bytes = 0L

            /** Whether reminders still to come were left out. */
            var more = false
                private set

            /** Adds the reminders of [meeting], whose file has the place [fileIndex] in the listing. */
            fun add(meeting: Meeting, fileIndex: Int) {
                for (item in meeting.actionItems) {
                    val at = item.remindAtMs ?: continue
                    if (item.done || at <= nowMs) continue
                    val next = Found(Due(meeting.id, item.task, at), meeting.createdAtMs, fileIndex)
                    found.add(next)
                    bytes += next.cost
                    if (bytes > maxBytes) leaveOut()
                }
            }

            /** What is held, in the order of the library: as listed, newest meeting first. */
            fun items(): List<Due> = found.sortedWith(AS_LISTED).map { it.due }

            /** Brings what is held to half of [maxBytes] or less. */
            private fun leaveOut() {
                val stay = HashSet<Found>()
                var room = maxBytes / 2
                for (order in listOf(compareBy(NEAREST_FIRST) { it.due }, AS_LISTED)) {
                    val codes = HashSet<Int>()
                    for (next in found.sortedWith(order)) {
                        if (codes.size == ALWAYS_HELD) break
                        if (!codes.add(next.due.code) || next in stay || next.cost > room) continue
                        stay.add(next)
                        room -= next.cost
                    }
                }
                more = more || stay.size < found.size
                found.retainAll(stay)
                bytes = found.sumOf { it.cost }
            }

            private companion object {
                val AS_LISTED: Comparator<Found> = MeetingFiles.listingOrder({ it.createdAtMs }, { it.fileIndex })
            }
        }

        /**
         * What a re-arm pass does: cancels the alarms in [cancel], then arms
         * [arm]. [keep] is left as it is, [waiting] says a reminder still
         * to come is left without an alarm, and [unsettled] that the pass
         * has to be run again shortly.
         */
        class Plan(
            val arm: List<Due>,
            val cancel: Set<Int>,
            val keep: Map<Int, Long>,
            val waiting: Boolean,
            val unsettled: Boolean
        )

        /** What [carryOut] left armed, and whether an alarm of the plan was not set. */
        class Outcome(val armed: Map<Int, Long>, val failed: Boolean)

        /**
         * The [max] nearest reminders of [items] still to come at [nowMs],
         * nearest first. Done items and past times are never among them.
         * Reminders for the same time are taken in the order of their
         * meeting and task, so every pass picks the same ones, and of two
         * that share a request code only the nearer is taken: they share
         * one alarm.
         */
        fun nearest(items: List<Due>, nowMs: Long, max: Int): List<Due> =
            items.asSequence()
                .filter { !it.done && it.atMs > nowMs }
                .sortedWith(NEAREST_FIRST)
                .distinctBy { it.code }
                .take(max.coerceAtLeast(0))
                .toList()

        /**
         * One pass over [items], every reminder in the library: the nearest
         * [max] are armed, and what [armed] (request code to reminder time,
         * the alarms believed set) holds beyond them is cancelled, so the
         * number of alarms comes back to [max] whatever it was. [more] says
         * that [items] are only those [Upcoming] kept.
         *
         * [settling] are the codes a screen armed moments ago. The meeting's
         * file may not hold that change yet, so they are kept as the screen
         * left them and count towards [max]; the pass is [Plan.unsettled]
         * when that could have kept a nearer reminder out.
         *
         * With [sweep], alarms nobody recorded go too: a build before this
         * armed one for every reminder still to come, in the order of
         * [items], and Android holds at most 500 for an app, so the first
         * [SWEEP_MAX] of those cover them without a huge library costing a
         * call per item.
         */
        fun plan(
            items: List<Due>,
            armed: Map<Int, Long>,
            settling: Set<Int>,
            nowMs: Long,
            max: Int,
            sweep: Boolean,
            more: Boolean = false
        ): Plan {
            val keep = armed.filterKeys { it in settling }
            val arm = nearest(items.filter { it.code !in settling }, nowMs, max - keep.size)
            val armCodes = arm.mapTo(HashSet()) { it.code }
            val cancel = HashSet<Int>()
            armed.keys.filterTo(cancel) { it !in armCodes && it !in settling }
            if (sweep) {
                items.asSequence().filter { !it.done && it.atMs > nowMs }
                    .map { it.code }.distinct()
                    .filter { it !in armCodes && it !in settling }
                    .take(SWEEP_MAX)
                    .toCollection(cancel)
            }
            val taken = arm.toSet()
            val waiting = more || items.any {
                !it.done && it.atMs > nowMs && it !in taken && it.code !in keep
            }
            return Plan(
                arm = arm,
                cancel = cancel,
                keep = keep,
                waiting = waiting,
                unsettled = settling.any { it !in armed } || (waiting && keep.isNotEmpty())
            )
        }

        /**
         * Carries [plan] out through [cancel] and [arm]: the cancels first,
         * so a phone already at Android's limit has room for the alarms
         * that follow. Whatever the two throw stays here, since one refused
         * alarm must not stop the rest, and an alarm that was not set is
         * not recorded as armed (any older alarm under its code goes, so
         * none fires for another time).
         */
        fun carryOut(plan: Plan, cancel: (Int) -> Unit, arm: (Due) -> Boolean): Outcome {
            val quietCancel = { code: Int ->
                try {
                    cancel(code)
                } catch (_: Exception) {
                }
            }
            plan.cancel.forEach(quietCancel)
            val armed = HashMap(plan.keep)
            var failed = false
            for (item in plan.arm) {
                val set = try {
                    arm(item)
                } catch (_: Exception) {
                    false
                }
                if (set) {
                    armed[item.code] = item.atMs
                } else {
                    quietCancel(item.code)
                    failed = true
                }
            }
            return Outcome(armed, failed)
        }

        /**
         * Whether a reminder set from a screen is armed there and then:
         * fewer than [max] other reminders still to come hold an alarm.
         * Otherwise it takes the latest one's place if it is nearer
         * ([displace]), or waits until it is among the nearest.
         */
        fun fits(armed: Map<Int, Long>, code: Int, nowMs: Long, max: Int): Boolean =
            armed.count { it.key != code && it.value > nowMs } < max

        /**
         * The armed reminder a screen's new one, at [atMs] under [code],
         * takes the place of when it does not [fit][fits]: the latest of
         * [armed] still to come, when [atMs] is earlier than that. Null when
         * it fits, or when it is no nearer than every armed one and so waits
         * for one of them to fire. The swap keeps the nearest [max] armed at
         * once, with no pass to wait for (a process that ends meanwhile
         * takes a pass with it); the one pushed out is later than every
         * reminder still armed, so one of those fires first and its top-up
         * arms it again.
         */
        fun displace(armed: Map<Int, Long>, code: Int, atMs: Long, nowMs: Long, max: Int): Int? {
            if (fits(armed, code, nowMs, max)) return null
            val latest = armed.entries
                .filter { it.key != code && it.value > nowMs }
                .maxByOrNull { it.value } ?: return null
            return if (atMs < latest.value) latest.key else null
        }
    }

    /**
     * The request code of an action item's alarm, and the id of its
     * notification. Stable per (meeting, task) so re-scheduling replaces,
     * not stacks.
     */
    fun itemCode(meetingId: String, task: String): Int = (meetingId + "|" + task).hashCode()

    /**
     * Arms the reminder, or a step towards it when exact alarms are not
     * allowed (see [Approach]); the step's firing comes back here with the
     * same time until the time itself is armed.
     *
     * True when an alarm now stands for it. False when it waits for a
     * place among the [MAX_ARMED] ([Cap]) or Android refused the alarm:
     * [topUp] arms it later. With every place taken, one nearer than the
     * latest armed reminder takes that one's place ([Cap.displace]).
     */
    fun scheduleActionItem(context: Context, meetingId: String, task: String, atMs: Long): Boolean {
        val now = System.currentTimeMillis()
        if (atMs <= now) return false
        var set = false
        var again = false
        quietly {
            synchronized(RECORD_LOCK) {
                val code = itemCode(meetingId, task)
                val record = record(context)
                val out = Cap.displace(record.armed, code, atMs, now, MAX_ARMED)
                set = (out != null || Cap.fits(record.armed, code, now, MAX_ARMED)) &&
                    armItem(context, meetingId, task, atMs, now)
                // An Approach step arming the same time again changes
                // nothing that is recorded.
                if (set && out == null && record.armed[code] == atMs) return@quietly
                // No alarm for this time: one armed for an earlier choice
                // must not fire in its place.
                if (!set) cancelCode(context, code)
                var armed = if (set) record.armed + (code to atMs) else record.armed - code
                // Only once this one is armed: refused, it leaves the place
                // to the one that held it.
                if (set && out != null) {
                    cancelCode(context, out)
                    armed = armed - out
                }
                settling[code] = now
                // Others waiting, or this one, or the one it pushed out:
                // which are the nearest is for a pass to say.
                again = record.waiting || !set || out != null
                store(context, armed, waiting = again, stale = record.stale || again)
            }
        }
        if (again) topUpSoon(context)
        return set
    }

    fun cancelActionItem(context: Context, meetingId: String, task: String) {
        forgetItems(context, meetingId, listOf(task))
    }

    /**
     * Takes a meeting's reminders off the phone, for one that goes to
     * Recently deleted or is erased: the alarm of every action item in
     * [items], and the reminder notifications already showing for the
     * meeting, which carry a task's text and the meeting's title. Restoring
     * the meeting arms what is still to come again ([rescheduleAll]).
     */
    fun forgetMeeting(context: Context, meetingId: String, items: List<ActionItem>) {
        forgetItems(context, meetingId, items.filter { it.remindAtMs != null }.map { it.task })
        ReminderReceiver.dismissFor(context, meetingId, items.map { it.task })
    }

    /** Cancels the alarms of [tasks] in one go; the place each held is free for [topUp]. */
    private fun forgetItems(context: Context, meetingId: String, tasks: List<String>) {
        if (tasks.isEmpty()) return
        var again = false
        quietly {
            synchronized(RECORD_LOCK) {
                val record = record(context)
                val armed = HashMap(record.armed)
                for (task in tasks) {
                    val code = itemCode(meetingId, task)
                    cancelCode(context, code)
                    settling.remove(code)
                    armed.remove(code)
                }
                again = record.waiting
                if (again || armed.size != record.armed.size) {
                    store(context, armed, record.waiting, stale = record.stale || again)
                }
            }
        }
        if (again) topUpSoon(context)
    }

    /**
     * After the action-item alarm with request [code] fired for good (not
     * an [Approach] step that armed itself again): its place is free, and
     * the nearest waiting reminder takes it. Reads every meeting's action
     * items when one waits, so never on the main thread.
     */
    fun spent(context: Context, code: Int) {
        quietly {
            synchronized(RECORD_LOCK) {
                val record = record(context)
                settling.remove(code)
                if (code in record.armed || record.waiting) {
                    store(
                        context, record.armed - code, record.waiting,
                        stale = record.stale || record.waiting
                    )
                }
            }
        }
        topUp(context)
    }

    /**
     * Arms the nearest waiting reminders when the armed set is out of date:
     * a place came free while others waited, or an alarm could not be set.
     * One preference read when it is not, so it runs at every start and
     * with the hourly sweep. Otherwise a pass over every meeting's action
     * items, so never on the main thread.
     */
    fun topUp(context: Context) {
        try {
            if (record(context).stale) rearmItems(context, sweep = false)
        } catch (_: Throwable) {
            // Out of memory too: the record still says that a pass is due.
        }
    }

    /** Whether [topUp] has a pass to run; one preference read. */
    fun needsTopUp(context: Context): Boolean = try {
        record(context).stale
    } catch (_: Exception) {
        false
    }

    /**
     * [topUp] shortly and off the calling thread: the screens set and
     * cancel reminders on the main thread. It waits out [SETTLE_MS], so the
     * meeting's file holds the change that asked for it, and calls made
     * meanwhile share the one pass. Should the process end first, the next
     * pass runs it: the next start, alarm firing, hourly sweep (while
     * meeting nudges are on) or daily clean-up run. A reminder a screen
     * sets does not depend on it ([Cap.displace]).
     */
    private fun topUpSoon(context: Context) {
        if (!topUpQueued.compareAndSet(false, true)) return
        try {
            val app = context.applicationContext ?: context
            Thread({
                try {
                    Thread.sleep(SETTLE_MS + 2_000L)
                } catch (_: InterruptedException) {
                }
                topUpQueued.set(false)
                topUp(app)
            }, "reminder-top-up").apply { isDaemon = true }.start()
        } catch (_: Throwable) {
            topUpQueued.set(false)
        }
    }

    private val topUpQueued = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * One re-arm pass over the action items of the whole library: posts
     * any reminder that fell due while it had no alarm ([reArmDecision]),
     * then makes the armed alarms the nearest [MAX_ARMED] ([Cap.plan]).
     * With [sweep] it also clears alarms that are not in the record.
     *
     * At most [MAX_ARMED] late ones are posted, and the next pass posts
     * more. Each rewrites the delivery record, and no alarm is set before
     * the last one, so thousands would hold every alarm back; and Android
     * shows only so many notifications of one app at a time.
     */
    private fun rearmItems(context: Context, sweep: Boolean) {
        synchronized(PASS_LOCK) {
            val now = System.currentTimeMillis()
            val upcoming = Cap.Upcoming(now)
            var late = 0
            // Read once for the pass, not once per past reminder. One
            // delivered meanwhile is still posted once only: posting claims
            // it first (claimDelivery).
            val deliveries = deliveredMap(context)
            // Action items only: a full list() parsed every transcript and
            // every word timing in the library just to read a few remindAt
            // stamps. One meeting at a time, and of each only what the plan
            // needs: this runs at a start, beside the home list.
            MeetingStore(context).forEachPartial(MeetingStore.ACTION_FIELDS) { meeting, index ->
                upcoming.add(meeting, index)
                for (item in meeting.actionItems) {
                    val at = item.remindAtMs ?: continue
                    val delivered = at <= now && deliveredIn(deliveries, meeting.id, item.task, at)
                    if (reArmDecision(at, item.done, delivered, now) != ReArm.DELIVER_NOW) continue
                    if (++late > MAX_ARMED) break
                    try {
                        ReminderReceiver.postActionItem(context, meeting, item)
                    } catch (_: Exception) {
                    }
                }
            }
            val unsettled = synchronized(RECORD_LOCK) {
                val record = record(context)
                val plan = Cap.plan(
                    upcoming.items(), record.armed, settlingCodes(now), now, MAX_ARMED, sweep, upcoming.more
                )
                val done = Cap.carryOut(
                    plan,
                    cancel = { cancelCode(context, it) },
                    arm = { armItem(context, it.meetingId, it.task, it.atMs, now) }
                )
                store(
                    context, done.armed,
                    waiting = plan.waiting || done.failed,
                    stale = plan.unsettled || done.failed || late > MAX_ARMED
                )
                plan.unsettled
            }
            // Once what the screens just set is in the files.
            if (unsettled) topUpSoon(context)
        }
    }

    /*
     * What is believed armed for action items: request code to reminder
     * time, whether a reminder still to come is waiting for a place, and
     * whether the armed set is stale, so that topUp has a pass to run. No
     * task text: a code is a hash that includes the meeting's random id.
     * A reboot or force-stop clears the alarms and not this; the full pass
     * that follows them (rescheduleAllIfCleared, BootReceiver) rewrites it.
     */
    private class Record(val armed: Map<Int, Long>, val waiting: Boolean, val stale: Boolean)

    private const val KEY_ARMED_ITEMS = "armed_items"
    private const val KEY_WAITING = "items_waiting"
    private const val KEY_STALE = "items_stale"

    /** One re-arm pass at a time. Taken before [RECORD_LOCK], never inside it. */
    private val PASS_LOCK = Any()

    /**
     * Guards the record, [settling] and the alarm calls that change with
     * them. Held briefly: the screens set and cancel on the main thread.
     */
    private val RECORD_LOCK = Any()

    /**
     * How long a pass leaves alone what a screen armed: the screen writes
     * the meeting's file on a worker afterwards, and a pass that read the
     * older file would cancel the new alarm or arm the old time over it.
     */
    private const val SETTLE_MS = 30_000L

    /** Request code to when a screen armed it; only as long as [SETTLE_MS]. */
    private val settling = HashMap<Int, Long>()

    /** The codes still settling at [nowMs]. Caller holds [RECORD_LOCK]. */
    private fun settlingCodes(nowMs: Long): Set<Int> {
        settling.values.removeAll { it > nowMs || nowMs - it > SETTLE_MS }
        return HashSet(settling.keys)
    }

    private fun record(context: Context): Record {
        val prefs = prefs(context, ALARM_PREFS)
        val armed = HashMap<Int, Long>()
        try {
            val json = JSONObject(prefs.getString(KEY_ARMED_ITEMS, "{}") ?: "{}")
            for (key in json.keys()) {
                armed[key.toIntOrNull() ?: continue] = json.optLong(key)
            }
        } catch (_: Exception) {
            // Unreadable: nothing is known to be armed, and a pass is due.
            return Record(emptyMap(), waiting = true, stale = true)
        }
        return Record(armed, prefs.getBoolean(KEY_WAITING, false), prefs.getBoolean(KEY_STALE, false))
    }

    private fun store(context: Context, armed: Map<Int, Long>, waiting: Boolean, stale: Boolean) {
        val json = JSONObject()
        for ((code, at) in armed) json.put(code.toString(), at)
        prefs(context, ALARM_PREFS).edit()
            .putString(KEY_ARMED_ITEMS, json.toString())
            .putBoolean(KEY_WAITING, waiting)
            .putBoolean(KEY_STALE, stale)
            .apply()
    }

    /** Runs [block]; false when it threw. Nothing an alarm call throws gets out. */
    private inline fun quietly(block: () -> Unit): Boolean =
        try {
            block()
            true
        } catch (_: Exception) {
            false
        }

    /** Arms one action item's alarm, or its [Approach] step; false when it was not set. */
    private fun armItem(
        context: Context,
        meetingId: String,
        task: String,
        atMs: Long,
        nowMs: Long
    ): Boolean =
        try {
            scheduleAt(context, Approach.nextArm(atMs, nowMs, canExact(alarmManager(context)))) {
                actionItemIntent(context, meetingId, task, atMs)
            }
        } catch (_: Exception) {
            false
        }

    /** Cancels the action-item alarm with request code [code], when there is one. */
    private fun cancelCode(context: Context, code: Int) {
        quietly {
            // Extras do not count when Android matches it, so the code is enough.
            val pending: PendingIntent = PendingIntent.getBroadcast(
                context,
                code,
                Intent(context, ReminderReceiver::class.java).setAction(ACTION_ITEM_REMINDER),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            ) ?: return@quietly
            alarmManager(context).cancel(pending)
            pending.cancel()
        }
    }

    /**
     * Arms (or disarms) alarms for the next few calendar events.
     *
     * One alarm per event, in a fixed set of slots that are always cleared
     * first — so simultaneous meetings both nudge, back-to-back meetings do
     * not depend on the previous nudge firing to arm the next, and events
     * that were deleted or moved cannot leave a stale alarm behind.
     */
    fun scheduleNextCalendarNudge(context: Context) {
        quietly { switchCalendarReceiver(context) }
        val manager = alarmManager(context)
        // Always clear every slot first: re-arming is the only thing that
        // keeps the armed set in step with a calendar that changes all day.
        for (slot in 0 until NUDGE_SLOTS) {
            quietly { manager.cancel(nudgeIntent(context, slot, 0L, 0L)) }
        }
        if (!AppSettings(context).meetingNudges) {
            NudgeState.clear(context)
            cancelRefresh(context)
            cancelApproach(context)
            return
        }
        val now = System.currentTimeMillis()
        val upcoming = try {
            CalendarHelper.upcomingEvents(context, limit = NUDGE_SLOTS)
        } catch (_: Exception) {
            emptyList()
        }
        val events = upcoming.filter { event ->
            // upcomingEvents keeps an event until it starts, but its alarm is
            // due two minutes before that. Re-arming one that already fired
            // hands AlarmManager a past time, which it clamps to "in a few
            // seconds" — and that firing re-arms it again, so the device woke
            // every ~5 s for the two minutes before every meeting. A past
            // trigger is armed only for an event not yet handled, such as one
            // added a minute before it starts. Filtered before slots are
            // assigned, so a spent event never takes a later meeting's slot.
            NudgeTiming.triggerFor(event.beginMs) > now ||
                !NudgeState.alreadyPosted(
                    context, NudgeTiming.nudgeKey(event.eventId, event.beginMs)
                )
        }
        events.forEachIndexed { slot, event ->
            scheduleAt(context, NudgeTiming.triggerFor(event.beginMs)) {
                nudgeIntent(context, slot, event.eventId, event.beginMs)
            }
        }
        NudgeState.save(context, events)
        // Without exact alarms, a nudge armed far ahead would land late; the
        // step re-runs this, which arms every nudge again from closer.
        armApproach(
            context,
            Approach.nextStep(
                events.map { NudgeTiming.triggerFor(it.beginMs) }, now, canExact(manager)
            )
        )
        // A work calendar gains and moves meetings all day; without a periodic
        // sweep the armed set only refreshes when the app happens to start.
        scheduleRefresh(context)
    }

    /**
     * Lets Android start the app for a calendar change
     * ([CalendarChangedReceiver]) while meeting nudges are on, and only
     * then: a phone's calendar changes all day, and each change would start
     * the app to do nothing. The receiver is off in the manifest; this is
     * the one place it is switched, reached by every start of the app (so
     * also by the first one after an update) and by Settings' Save. The
     * setting is read under the lock: the start's thread and the save's can
     * be here together, and the one that read the older setting must not
     * have the last word.
     */
    @Synchronized
    private fun switchCalendarReceiver(context: Context) {
        val receiver = ComponentName(context, CalendarChangedReceiver::class.java)
        val packages = context.packageManager
        val state = calendarReceiverState(
            AppSettings(context).meetingNudges, packages.getComponentEnabledSetting(receiver)
        ) ?: return
        packages.setComponentEnabledSetting(receiver, state, PackageManager.DONT_KILL_APP)
    }

    /**
     * What [CalendarChangedReceiver] has to be set to, null when [current]
     * is that already, which is nearly always. Off is the manifest's own
     * state rather than an explicit one: that one would outlast going back
     * to a version whose manifest has the receiver on. Pure; unit-tested.
     */
    internal fun calendarReceiverState(nudgesOn: Boolean, current: Int): Int? {
        val wanted = if (nudgesOn) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        }
        return wanted.takeIf { it != current }
    }

    /** Arms the nudges' [Approach] step at [atMs], or clears it when null. */
    private fun armApproach(context: Context, atMs: Long?) {
        if (atMs == null) {
            cancelApproach(context)
            return
        }
        try {
            alarmManager(context).setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, atMs, approachIntent(context)
            )
        } catch (_: Exception) {
        }
    }

    private fun cancelApproach(context: Context) {
        try {
            alarmManager(context).cancel(approachIntent(context))
        } catch (_: Exception) {
        }
    }

    /** Hourly re-arm so newly synced events get alarms without opening the app. */
    private fun scheduleRefresh(context: Context) {
        try {
            alarmManager(context).setInexactRepeating(
                AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + AlarmManager.INTERVAL_HOUR,
                AlarmManager.INTERVAL_HOUR,
                refreshIntent(context)
            )
        } catch (_: Exception) {
        }
    }

    private fun cancelRefresh(context: Context) {
        try {
            alarmManager(context).cancel(refreshIntent(context))
        } catch (_: Exception) {
        }
    }

    /**
     * [rescheduleAll], but only when something has cleared this app's alarms.
     *
     * Called on every process start. With meeting nudges on, calendar syncs
     * and the hourly sweep start the process all day; with them off (the
     * default) neither does, and days can pass between two starts. Alarms
     * survive process death and app updates; a reboot (BootReceiver re-arms)
     * or a force-stop clears them, and both also discard every PendingIntent
     * the app holds. So a far-future sentinel alarm that is still registered
     * proves those did not happen.
     *
     * Revoking "Alarms & reminders" clears only the app's exact alarms, and
     * kills the process: the reminders went, and the sentinel, armed
     * inexact, stayed, so they were never re-armed. Whether the last full
     * re-arm had exact alarms is therefore kept too, and any change of it
     * re-arms everything (which also turns inexact reminders exact once the
     * user allows exact alarms) at the next start, which with nudges off is
     * usually the next time the app is opened. So does a start that finds no
     * record of what is armed: the first one after an update from a build
     * that armed one alarm per reminder, whose alarms beyond the nearest
     * [MAX_ARMED] are cancelled by that pass. Otherwise the action-item
     * re-arm — a pass over every meeting file — is skipped unless a reminder
     * waits for a free place ([topUp]).
     */
    fun rescheduleAllIfCleared(context: Context) {
        pruneDeliveries(context)
        val sentinel = try {
            PendingIntent.getBroadcast(
                context,
                SENTINEL_REQUEST,
                sentinelIntent(context),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            ) != null
        } catch (_: Exception) {
            false
        }
        val recorded = prefs(context, ALARM_PREFS).contains(KEY_ARMED_ITEMS)
        // That build also kept the alarms of a meeting it moved to Recently
        // deleted, which the pass, reading only the library, cannot find.
        // Nothing that reading them throws may stop the pass.
        if (!recorded) runCatching { cancelTrashed(context) }
        if (!recorded ||
            needsFullReArm(sentinel, armedExact(context), canExact(alarmManager(context)))
        ) {
            rescheduleAll(context)
        } else {
            topUp(context)
            // Still re-read the calendar as every start did: one provider
            // query, and it keeps the nudge set current.
            quietly { scheduleNextCalendarNudge(context) }
        }
    }

    /**
     * Cancels the alarms of the reminders of the meetings in Recently
     * deleted, as many as a sweep looks for ([Cap.SWEEP_MAX]), so that a
     * phone an older build left at Android's limit has room for the pass
     * that follows. Their own reminders are not due while they are there.
     */
    private fun cancelTrashed(context: Context) {
        var looked = 0
        for ((meetingId, tasks) in com.meetily.mobile.data.MeetingTrash(context).remindedTasks()) {
            for (task in tasks) {
                if (looked++ >= Cap.SWEEP_MAX) return
                cancelCode(context, itemCode(meetingId, task))
            }
        }
    }

    /**
     * Re-arms the nearest [MAX_ARMED] future, not-done action-item
     * reminders ([Cap]) + the nudge chain, and delivers any reminder that
     * fell due while its alarm was gone.
     *
     * Alarms vanish on reboot and force-stop, and a restored backup carries
     * reminder times no alarm was ever armed for. Skipping every past time
     * here meant a reminder due while the phone was off never appeared at
     * all, while the meeting still showed it as set — so an overdue one is
     * posted now, late but not lost. Not one a backup brought with it,
     * though: those count as delivered ([markRestored]).
     *
     * The sentinel and the recorded exactness, which are what tells the
     * next start that the alarms are armed, are set whatever became of the
     * pass. Left for after it, one refused alarm meant no sentinel, and
     * every start from then on ran the whole pass again and died at the
     * same alarm.
     */
    fun rescheduleAll(context: Context) {
        val exact = try {
            canExact(alarmManager(context))
        } catch (_: Exception) {
            false
        }
        try {
            rearmItems(context, sweep = true)
        } catch (_: Throwable) {
            // Not armed this time, for want of memory perhaps; the next
            // start tries again (topUp, or this pass when it has never
            // completed).
            quietly {
                prefs(context, ALARM_PREFS).edit()
                    .putBoolean(KEY_WAITING, true)
                    .putBoolean(KEY_STALE, true)
                    .apply()
            }
        } finally {
            quietly { scheduleNextCalendarNudge(context) }
            armSentinel(context)
            quietly {
                prefs(context, ALARM_PREFS).edit().putBoolean(KEY_ARMED_EXACT, exact).apply()
            }
        }
    }

    /**
     * Whether [rescheduleAllIfCleared] has to re-arm every reminder: the
     * sentinel is gone, or exact alarms were allowed or taken away since the
     * last full re-arm ([armedExact] null: never recorded). Pure — unit-tested.
     */
    fun needsFullReArm(sentinelArmed: Boolean, armedExact: Boolean?, exactNow: Boolean): Boolean =
        !sentinelArmed || armedExact != exactNow

    private const val ALARM_PREFS = "reminder_alarms"
    private const val KEY_ARMED_EXACT = "armed_exact"

    private fun armedExact(context: Context): Boolean? {
        val prefs = prefs(context, ALARM_PREFS)
        return if (prefs.contains(KEY_ARMED_EXACT)) prefs.getBoolean(KEY_ARMED_EXACT, false) else null
    }

    private fun prefs(context: Context, name: String) =
        context.getSharedPreferences(name, Context.MODE_PRIVATE)

    /**
     * Arms the marker [rescheduleAllIfCleared] looks for: a non-waking alarm
     * a year out. If it ever fires, the receiver ignores it and the next
     * start simply re-arms everything once.
     */
    private fun armSentinel(context: Context) {
        try {
            alarmManager(context).set(
                AlarmManager.RTC,
                System.currentTimeMillis() + 365L * 24 * 60 * 60_000L,
                PendingIntent.getBroadcast(
                    context,
                    SENTINEL_REQUEST,
                    sentinelIntent(context),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
        } catch (_: Exception) {
        }
    }

    private fun sentinelIntent(context: Context): Intent =
        Intent(context, ReminderReceiver::class.java).setAction(ACTION_SENTINEL)

    /** A reminder more overdue than this is stale news; it is not posted late. */
    const val OVERDUE_GRACE_MS = 24L * 60 * 60 * 1000

    enum class ReArm { ARM, DELIVER_NOW, SKIP }

    /**
     * What [rescheduleAll] does with one reminder. [delivered] must say
     * whether this exact reminder time was already notified: without it,
     * every app start would re-post every past reminder. Pure — unit-tested.
     *
     * Compared without subtracting the reminder's time, which a file can
     * set to anything: from a time near the smallest Long, nowMs minus it
     * overflowed, and the reminder counted as only just due.
     */
    fun reArmDecision(remindAtMs: Long, done: Boolean, delivered: Boolean, nowMs: Long): ReArm =
        when {
            done -> ReArm.SKIP
            remindAtMs > nowMs -> ReArm.ARM
            delivered -> ReArm.SKIP
            remindAtMs >= nowMs - OVERDUE_GRACE_MS -> ReArm.DELIVER_NOW
            else -> ReArm.SKIP
        }

    /*
     * Delivery record for action-item reminders, keyed on (meeting, task,
     * reminder time) so choosing a new time is a new reminder. Kept out of
     * the meeting file on purpose: a screen holding an older copy of the
     * meeting writes the whole object back, which would erase a flag stored
     * there and re-post the reminder on the next start.
     *
     * The task is in the key as a digest, never as text: the record outlives
     * the meeting (nothing here is told when one is erased), and the text of
     * the last reminded tasks stayed on the phone after Delete permanently.
     * Keys written before carried the text; they are rewritten as digests,
     * and everything past the grace window dropped, on every start.
     *
     * A meeting a backup restore wrote has one more entry, "r|meeting" to
     * the time of the restore: every reminder of it due by then counts as
     * delivered (markRestored). It goes with the rest once the grace window
     * has made those reminders stale news anyway.
     */
    private const val DELIVERY_PREFS = "reminder_delivery"
    private const val KEY_DELIVERED = "delivered"
    private const val DIGEST_KEY_PREFIX = "d|"
    private const val RESTORED_KEY_PREFIX = "r|"

    /*
     * Restore marks not yet in the record, one line per meeting: the time,
     * then the meeting's id URL-encoded, so that no id can break a line. A
     * restore marks each meeting before its file lands, and appending a
     * line costs the same for the last meeting of a large restore as for
     * the first; rewriting the record for each made a restore of n meetings
     * take time in n squared. A mark counts once it is written
     * (deliveredMap). The end of the restore (restoreEnded), or the first
     * start after a process that died during one (pruneDeliveries), moves
     * the marks into the record in one write and deletes the file.
     */
    private const val RESTORE_LOG = "reminder_restored"

    private fun restoreLog(context: Context) = java.io.File(context.noBackupFilesDir, RESTORE_LOG)

    /**
     * Appends a mark at [atMs] for each of [meetingIds] to [file] (see
     * [RESTORE_LOG]) in one write, so a process that dies part way leaves
     * at most one line without its end. Throws when it could not.
     */
    internal fun appendRestoreMarks(file: java.io.File, meetingIds: Collection<String>, atMs: Long) {
        val lines = StringBuilder()
        for (id in meetingIds) {
            val encoded = java.net.URLEncoder.encode(id, "UTF-8")
            // Read back as another id, it would mark the wrong meeting.
            require(java.net.URLDecoder.decode(encoded, "UTF-8") == id) { "unmarkable meeting id" }
            lines.append(atMs).append(' ').append(encoded).append('\n')
        }
        // Begin on a line of its own: a write cut short before this one
        // left a line without its end, which must not take this mark with it.
        lines.insert(0, '\n')
        java.io.FileOutputStream(file, true).use { it.write(lines.toString().toByteArray(Charsets.UTF_8)) }
    }

    /**
     * The marks in [file] as record entries ([restoredKey] to time); none
     * when it cannot be read. Read line by line, so memory is the marks, not
     * the text. A log too large to hold even so is deleted: a mark only keeps
     * a restored meeting's past reminders from being posted, and an
     * unreadable log would otherwise stop every reminder from firing.
     */
    internal fun readRestoreMarks(file: java.io.File): Map<String, Long> =
        try {
            if (!file.exists()) {
                emptyMap()
            } else {
                val complete = endsWithLineEnd(file)
                file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    restoreMarks(if (complete) lines else lines.withoutLast())
                }
            }
        } catch (_: java.io.IOException) {
            emptyMap()
        } catch (_: OutOfMemoryError) {
            runCatching { file.delete() }
            emptyMap()
        }

    /** True when [file] is empty or its last byte ends a line. */
    private fun endsWithLineEnd(file: java.io.File): Boolean =
        java.io.RandomAccessFile(file, "r").use { raf ->
            val length = raf.length()
            if (length == 0L) return@use true
            raf.seek(length - 1)
            raf.read() == '\n'.code
        }

    /** This sequence without its last element. */
    private fun <T> Sequence<T>.withoutLast(): Sequence<T> = sequence {
        val each = this@withoutLast.iterator()
        if (!each.hasNext()) return@sequence
        var held = each.next()
        while (each.hasNext()) {
            val next = each.next()
            yield(held)
            held = next
        }
    }

    /**
     * The marks a restore log's [text] holds, as record entries. A line
     * without its end (the process died writing it) and a line that does
     * not read are left out; of two marks for one meeting the later
     * counts. Pure — unit-tested.
     */
    fun restoreMarks(text: String): Map<String, Long> =
        restoreMarks(text.substringBeforeLast('\n', "").splitToSequence('\n'))

    /** The marks in [lines], each a whole line without its end, as record entries. Pure — unit-tested. */
    fun restoreMarks(lines: Sequence<String>): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for (line in lines) {
            val space = line.indexOf(' ')
            if (space <= 0) continue
            val at = line.substring(0, space).toLongOrNull() ?: continue
            val id = try {
                java.net.URLDecoder.decode(line.substring(space + 1), "UTF-8")
            } catch (_: IllegalArgumentException) {
                continue
            }
            if (id.isEmpty()) continue
            val key = restoredKey(id)
            out[key] = maxOf(at, out[key] ?: at)
        }
        return out
    }

    /** [entries] with [marks] over them, the later time where both hold one. Pure — unit-tested. */
    fun withRestoreMarks(entries: Map<String, Long>, marks: Map<String, Long>): Map<String, Long> {
        if (marks.isEmpty()) return entries
        val out = LinkedHashMap(entries)
        for ((key, at) in marks) out[key] = maxOf(at, out[key] ?: at)
        return out
    }

    /** The record's key for one reminder; the task only as a digest. Pure — unit-tested. */
    fun deliveryKey(meetingId: String, task: String, atMs: Long): String =
        "$DIGEST_KEY_PREFIX$meetingId|$atMs|${taskDigest(task)}"

    /** First 16 hex digits of the task's SHA-256: enough to tell a meeting's tasks apart. */
    fun taskDigest(task: String): String {
        val hex = "0123456789abcdef"
        val out = StringBuilder(16)
        for (byte in java.security.MessageDigest.getInstance("SHA-256")
            .digest(task.toByteArray(Charsets.UTF_8)).take(8)
        ) {
            val b = byte.toInt() and 0xff
            out.append(hex[b shr 4]).append(hex[b and 0xf])
        }
        return out.toString()
    }

    /**
     * [entries] as they should be stored at [nowMs]: keys that still carry a
     * task's text rewritten as digests, and anything past twice the grace
     * window dropped — nothing will ever ask about it again (compared as
     * [reArmDecision] does, without an overflow). Pure — unit-tested.
     */
    fun tidyDeliveries(entries: Map<String, Long>, nowMs: Long): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for ((key, at) in entries) {
            if (at < nowMs - 2 * OVERDUE_GRACE_MS) continue
            val tidy = if (key.startsWith(DIGEST_KEY_PREFIX) || key.startsWith(RESTORED_KEY_PREFIX)) {
                key
            } else {
                // Written before: "meeting|time|task text".
                val parts = key.split('|', limit = 3)
                val legacyAt = parts.getOrNull(1)?.toLongOrNull()
                if (parts.size != 3 || legacyAt == null) continue
                deliveryKey(parts[0], parts[2], legacyAt)
            }
            out[tidy] = at
        }
        return out
    }

    private fun storedDeliveries(context: Context): Map<String, Long> = try {
        val json = JSONObject(
            prefs(context, DELIVERY_PREFS).getString(KEY_DELIVERED, "{}") ?: "{}"
        )
        val out = LinkedHashMap<String, Long>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            out[key] = json.optLong(key)
        }
        out
    } catch (_: Exception) {
        emptyMap()
    }

    /** Stores [entries] as the record; with [now], on disk before it returns, and false when that failed. */
    private fun storeDeliveries(context: Context, entries: Map<String, Long>, now: Boolean = false): Boolean {
        val json = JSONObject()
        for ((key, at) in entries) json.put(key, at)
        val edit = prefs(context, DELIVERY_PREFS).edit().putString(KEY_DELIVERED, json.toString())
        if (now) return edit.commit()
        edit.apply()
        return true
    }

    /** Stores [entries], which hold the restore log's marks, and deletes the log once they are on disk. */
    private fun settleRestoreLog(context: Context, entries: Map<String, Long>) {
        if (storeDeliveries(context, entries, now = true)) restoreLog(context).delete()
    }

    private fun deliveredMap(context: Context, stored: Map<String, Long> = storedDeliveries(context)) =
        tidyDeliveries(
            withRestoreMarks(stored, readRestoreMarks(restoreLog(context))),
            System.currentTimeMillis()
        )

    /**
     * Rewrites the delivery record tidied (see [tidyDeliveries]) when that
     * changes it, with the marks a restore whose process died left in its
     * log ([RESTORE_LOG]).
     */
    @Synchronized
    fun pruneDeliveries(context: Context) {
        val stored = storedDeliveries(context)
        val tidy = deliveredMap(context, stored)
        if (restoreLog(context).exists()) {
            settleRestoreLog(context, tidy)
        } else if (tidy != stored) {
            storeDeliveries(context, tidy)
        }
    }

    @Synchronized
    fun wasDelivered(context: Context, meetingId: String, task: String, atMs: Long): Boolean =
        deliveredIn(deliveredMap(context), meetingId, task, atMs)

    /** The record's key for a meeting a backup restore wrote; see [markRestored]. */
    fun restoredKey(meetingId: String): String = "$RESTORED_KEY_PREFIX$meetingId"

    /**
     * Whether [entries] count the reminder as delivered: it was, or its
     * meeting came out of a backup at or after the reminder's time
     * ([markRestored]). Pure — unit-tested.
     */
    fun deliveredIn(entries: Map<String, Long>, meetingId: String, task: String, atMs: Long): Boolean {
        if (entries.containsKey(deliveryKey(meetingId, task, atMs))) return true
        val restoredAt = entries[restoredKey(meetingId)] ?: return false
        return atMs <= restoredAt
    }

    /**
     * Records that a backup restore is writing the meetings [meetingIds]
     * now: every reminder of theirs whose time has passed by now counts as
     * delivered, so it is never posted late. Called for each meeting
     * before its file lands, so each mark is a line added to the restore
     * log ([RESTORE_LOG]), not a rewrite of the record; [restoreEnded]
     * moves them into it. Throws when the mark could not be written, and
     * the meeting is then not restored.
     *
     * A backup is a file from outside. Its reminders due within the last
     * day used to be posted the moment the restore finished, on the
     * reminders channel, with whatever text the file gave them. Reminders
     * still to come are armed as before.
     */
    @Synchronized
    fun markRestored(context: Context, meetingIds: Collection<String>) {
        if (meetingIds.isEmpty()) return
        appendRestoreMarks(restoreLog(context), meetingIds, System.currentTimeMillis())
    }

    /**
     * The end of a backup restore, however it ended: the meetings
     * [meetingIds] it wrote are marked again as of now, for their
     * reminders that fell due while it ran, and every mark of the restore
     * log goes into the delivery record in one write ([markRestored]).
     */
    @Synchronized
    fun restoreEnded(context: Context, meetingIds: Collection<String>) {
        if (meetingIds.isEmpty() && !restoreLog(context).exists()) return
        val now = System.currentTimeMillis()
        val map = LinkedHashMap(deliveredMap(context))
        for (id in meetingIds) map[restoredKey(id)] = now
        settleRestoreLog(context, map)
    }

    /**
     * Records this reminder as delivered and returns true, or returns false
     * when it already was. Atomic, because the alarm and the start-up sweep
     * can both reach the same overdue reminder at once.
     */
    @Synchronized
    fun claimDelivery(context: Context, meetingId: String, task: String, atMs: Long): Boolean {
        val key = deliveryKey(meetingId, task, atMs)
        // Tidied while rewriting: old text keys go, and so does whatever is
        // past the grace window.
        val map = deliveredMap(context)
        if (deliveredIn(map, meetingId, task, atMs)) return false
        storeDeliveries(context, map + (key to atMs))
        return true
    }

    private fun canExact(manager: AlarmManager): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            try {
                manager.canScheduleExactAlarms()
            } catch (_: Exception) {
                false
            }
        } else {
            true
        }

    /**
     * Arms what [operation] builds at [atMs], and says whether Android took
     * the alarm. Never throws: building the PendingIntent (which fails for
     * one too large to hand over) and both AlarmManager calls are inside
     * the guard.
     */
    private fun scheduleAt(context: Context, atMs: Long, operation: () -> PendingIntent): Boolean =
        try {
            val manager = alarmManager(context)
            val pending = operation()
            // setAndAllowWhileIdle is the only INEXACT alarm API exempt from
            // Doze; the old setWindow fallback could be deferred for hours on
            // a phone sitting idle on a desk — exactly the situation during a
            // workday.
            armGuarded(
                canExact(manager),
                exact = { manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pending) },
                inexact = { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pending) }
            )
        } catch (_: Exception) {
            false
        }

    /**
     * One alarm set through [exact] or [inexact], with nothing let out;
     * false when no alarm was set. Android refuses an alarm by throwing: an
     * app's 501st (IllegalStateException), or an exact one when that
     * permission went after it was checked (SecurityException, answered
     * with the inexact call). Only the SecurityException used to be caught,
     * and its fallback not at all, so any other refusal ended the process
     * from whichever thread was arming. Pure — unit-tested.
     */
    internal fun armGuarded(canExact: Boolean, exact: () -> Unit, inexact: () -> Unit): Boolean =
        try {
            if (canExact) exact() else inexact()
            true
        } catch (_: SecurityException) {
            try {
                inexact()
                true
            } catch (_: Exception) {
                false
            }
        } catch (_: Exception) {
            false
        }

    /**
     * [atMs] is the reminder's time, which an [Approach] step needs when it
     * fires. The task goes as its digest, never as text: Android keeps an
     * alarm's extras for as long as it is armed, and a task too large to
     * hand over could never be armed at all. Replacing an older build's
     * alarm under the same code replaces its extras, text included.
     */
    private fun actionItemIntent(
        context: Context,
        meetingId: String,
        task: String,
        atMs: Long
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            itemCode(meetingId, task),
            Intent(context, ReminderReceiver::class.java)
                .setAction(ACTION_ITEM_REMINDER)
                .putExtra(EXTRA_MEETING_ID, meetingId)
                .putExtra(EXTRA_TASK_DIGEST, taskDigest(task))
                .putExtra(EXTRA_CODE, itemCode(meetingId, task))
                .putExtra(EXTRA_REMIND_AT, atMs),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun nudgeIntent(
        context: Context,
        slot: Int,
        eventId: Long,
        beginMs: Long
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            NudgeTiming.requestCode(slot),
            Intent(context, ReminderReceiver::class.java)
                .setAction(ACTION_CALENDAR_NUDGE)
                .putExtra(EXTRA_EVENT_ID, eventId)
                .putExtra(EXTRA_EVENT_BEGIN, beginMs),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    /** The nudges' [Approach] step: a one-off refresh, apart from the hourly one. */
    private fun approachIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            APPROACH_REQUEST,
            Intent(context, ReminderReceiver::class.java).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun refreshIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REFRESH_REQUEST,
            Intent(context, ReminderReceiver::class.java).setAction(ACTION_REFRESH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun alarmManager(context: Context): AlarmManager =
        context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
}
