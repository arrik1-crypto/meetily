package com.meetily.mobile.reminders

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.meetily.mobile.MeetingDetailActivity
import com.meetily.mobile.R
import com.meetily.mobile.RecordingActivity
import com.meetily.mobile.RecordingService
import com.meetily.mobile.data.ActionItem
import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.data.CalendarHelper
import com.meetily.mobile.data.Meeting
import com.meetily.mobile.data.MeetingStore
import com.meetily.mobile.search.MeetingGroups

/**
 * Fires action-item reminders and calendar "record this?" nudges.
 *
 * Not exported: only Recap's own alarms reach it (AlarmManager delivers a
 * PendingIntent with the app's identity). It used to be exported for the
 * calendar provider's broadcast, which let any app fire these internal
 * actions on demand; that broadcast now lands in [CalendarChangedReceiver].
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            // Off the main thread too: it reads the meeting's file, which a
            // long meeting makes megabytes.
            Reminders.ACTION_ITEM_REMINDER -> {
                val pending = goAsync()
                Thread {
                    try {
                        fireActionItem(context, intent)
                    } catch (_: Exception) {
                    } finally {
                        pending.finish()
                    }
                }.start()
            }
            // Off the main thread: matching events against the library reads
            // every meeting file, and this fires as a meeting starts — just
            // when the user may be opening the recorder.
            Reminders.ACTION_CALENDAR_NUDGE -> {
                val pending = goAsync()
                Thread {
                    try {
                        fireNudge(context, intent)
                    } catch (_: Exception) {
                        // A calendar read or the re-arm that failed: this
                        // thread has no one else to catch it.
                    } finally {
                        pending.finish()
                    }
                }.start()
            }
            // Hourly sweep: re-arm, which is how a newly arrived meeting gets
            // a nudge without the app being opened. Calendar syncs arrive at
            // CalendarChangedReceiver, the only exported entry point.
            Reminders.ACTION_REFRESH -> {
                try {
                    Reminders.scheduleNextCalendarNudge(context)
                } catch (_: Exception) {
                }
                // The same sweep arms action-item reminders that wait for a
                // place among the armed ones (Reminders.Cap). Off the main
                // thread: that reads every meeting's action items.
                if (Reminders.needsTopUp(context)) {
                    val pending = goAsync()
                    Thread {
                        try {
                            Reminders.topUp(context)
                        } catch (_: Exception) {
                        } finally {
                            pending.finish()
                        }
                    }.start()
                }
            }
        }
    }

    private fun fireActionItem(context: Context, intent: Intent) {
        val meetingId = intent.getStringExtra(Reminders.EXTRA_MEETING_ID) ?: return
        // The task as its digest; an alarm an older build armed carries the
        // text itself, until the first full pass arms it again.
        val digest = intent.getStringExtra(Reminders.EXTRA_TASK_DIGEST)
        val task = if (digest == null) intent.getStringExtra(Reminders.EXTRA_TASK) ?: return else null
        // The place it held, which is freed even when its item is gone.
        val code = task?.let { Reminders.itemCode(meetingId, it) }
            ?: intent.getIntExtra(Reminders.EXTRA_CODE, 0)
        val target = intent.getLongExtra(Reminders.EXTRA_REMIND_AT, 0L)
        var rearmed = false
        try {
            // Validate against current state: the item may be done or deleted.
            // Its title and action items are all it needs.
            val meeting = MeetingStore(context).loadFields(meetingId, MeetingStore.ACTION_FIELDS) ?: return
            val item = itemFor(meeting.actionItems, digest, task, target) ?: return
            // Without exact alarms a reminder is approached in steps (see
            // Reminders.Approach): this is one of them, so arm the next.
            if (target > 0L && Reminders.Approach.isStep(target, System.currentTimeMillis())) {
                if (!item.done && item.remindAtMs == target) {
                    rearmed = Reminders.scheduleActionItem(context, meetingId, item.task, target)
                }
                return
            }
            postActionItem(context, meeting, item)
        } finally {
            // This alarm is spent, whatever it found: the nearest reminder
            // waiting for a place among the armed ones takes it.
            if (!rearmed) Reminders.spent(context, code)
        }
    }

    private fun fireNudge(context: Context, intent: Intent) {
        try {
            if (!AppSettings(context).meetingNudges) return
            val now = System.currentTimeMillis()
            // A recording started in the last few minutes is for THIS meeting,
            // so stay quiet. One still running from the previous meeting must
            // not silence the next one — the back-to-back work pattern.
            if (Reminders.NudgeTiming.suppressedByRecording(
                    RecordingService.runningSinceMs, now
                )
            ) {
                return
            }
            // Confirm an event really is starting around now (the calendar can
            // change between arming and firing). The acceptance window must be
            // wider than the alarm's own window: without the exact-alarm
            // permission — denied by default on Android 14+ — the alarm fires
            // anywhere inside a several-minute band, and a tighter check here
            // silently swallowed the notification.
            // Nudge EVERY event starting around now, not just one: two
            // meetings at the same time are a routine work-calendar shape.
            // Dedupe by occurrence keeps the widened window from repeating.
            val candidates = CalendarHelper.findCurrentEvents(context)
                .filter { Reminders.NudgeTiming.accepts(it.beginMs, it.endMs, now) }
                .take(3)
            if (candidates.isEmpty()) return
            ensureChannel(
                context, CHANNEL_NUDGES,
                context.getString(R.string.nudges_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            )
            // Read once per firing, not once per candidate event.
            val seriesKeys by lazy { librarySeriesKeys(context, candidates.map { it.title }) }
            for (event in candidates) {
                val key = Reminders.NudgeTiming.nudgeKey(event.eventId, event.beginMs)
                if (NudgeState.alreadyPosted(context, key)) continue
                // Per-event codes/ids: two meetings starting at once must not
                // overwrite each other's notification or share stale extras.
                val eventCode = 9200 + (event.eventId % 400).toInt()
                val record = PendingIntent.getActivity(
                    context,
                    eventCode,
                    Intent(context, RecordingActivity::class.java)
                        // Naming the event is what separates "started from
                        // THIS meeting's nudge" from any other way of
                        // starting a recording.
                        .putExtra(RecordingActivity.EXTRA_NUDGE_TITLE, event.title)
                        .putExtra(RecordingActivity.EXTRA_NUDGE_EVENT_ID, event.eventId)
                        // Load-bearing, not decoration. eventCode is
                        // id % 400, so two events 400 apart share a request
                        // code, and PendingIntent.filterEquals() ignores
                        // extras but compares data — without a distinct URI,
                        // FLAG_UPDATE_CURRENT would rewrite the first
                        // event's extras and the notification would start a
                        // recording named after the wrong meeting.
                        .setData(nudgeUri(event.eventId, event.beginMs))
                        // A back-to-back meeting's nudge, tapped while the
                        // last one records, reaches that screen rather than
                        // stacking a second one over it.
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        ),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                // What a lock screen that hides notification contents
                // shows in its place: that a meeting is starting, not which.
                val publicVersion = NotificationCompat.Builder(context, CHANNEL_NUDGES)
                    .setSmallIcon(R.drawable.ic_mic)
                    .setContentTitle(context.getString(R.string.nudge_notif_public))
                    .setContentText(context.getString(R.string.nudge_notif_body))
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .build()
                val builder = NotificationCompat.Builder(context, CHANNEL_NUDGES)
                    .setSmallIcon(R.drawable.ic_mic)
                    .setContentTitle(
                        context.getString(R.string.nudge_notif_title, event.title)
                    )
                    .setContentText(context.getString(R.string.nudge_notif_body))
                    .setContentIntent(record)
                    .setAutoCancel(true)
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setPublicVersion(publicVersion)
                    // Stay up for roughly the meeting instead of a flat 20 min,
                    // so a phone face-down through the meeting still shows it.
                    .setTimeoutAfter(
                        (event.endMs - now).coerceIn(20 * 60_000L, 3 * 60 * 60_000L)
                    )
                // When this event matches a known recurring series, offer a
                // pre-meeting brief: last time's outcomes + open items.
                if (hasSeriesHistory(seriesKeys, event.title)) {
                    val brief = PendingIntent.getActivity(
                        context,
                        eventCode + 500,
                        Intent(context, com.meetily.mobile.PreMeetingBriefActivity::class.java)
                            .putExtra(
                                com.meetily.mobile.PreMeetingBriefActivity.EXTRA_QUERY,
                                event.title
                            )
                            // Same collision, same fix: the brief carries the
                            // event title as an extra too.
                            .setData(nudgeUri(event.eventId, event.beginMs))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    )
                    builder.addAction(
                        R.drawable.ic_sparkle,
                        context.getString(R.string.nudge_prep_action),
                        brief
                    )
                }
                notify(context, eventCode, builder.build())
                NudgeState.markPosted(context, key)
            }
        } finally {
            // This alarm's own occurrence is spent, whether it posted or bailed
            // (recording already running, event not found). Recording that is
            // what stops the re-arm below from handing the same event a past
            // trigger again, which would fire every few seconds until it starts.
            val eventId = intent.getLongExtra(Reminders.EXTRA_EVENT_ID, 0L)
            val begin = intent.getLongExtra(Reminders.EXTRA_EVENT_BEGIN, 0L)
            if (eventId != 0L && begin != 0L) {
                val key = Reminders.NudgeTiming.nudgeKey(eventId, begin)
                if (!NudgeState.alreadyPosted(context, key)) NudgeState.markPosted(context, key)
            }
            // Keep the chain alive no matter what this firing decided.
            Reminders.scheduleNextCalendarNudge(context)
        }
    }

    /**
     * Those of [titles], normalized, that a meeting in the library has;
     * titles and dates only are read, one meeting at a time.
     */
    private fun librarySeriesKeys(context: Context, titles: List<String>): Set<String> =
        try {
            seriesKeys(
                titles.mapTo(HashSet()) { MeetingGroups.normalizeTitle(it) },
                MeetingGroups.Untitled.of(context)
            ) { visit -> MeetingStore(context).forEachPartial(MeetingStore.HEADER_FIELDS, visit) }
        } catch (_: Exception) {
            emptySet()
        }

    /** True when the library holds at least one past meeting of this series. */
    private fun hasSeriesHistory(libraryKeys: Set<String>, eventTitle: String): Boolean {
        val key = MeetingGroups.normalizeTitle(eventTitle)
        return key.isNotBlank() && key in libraryKeys
    }

    /**
     * A URI unique to one occurrence, so PendingIntents for two events whose
     * ids are congruent modulo 400 stay distinct. Nothing resolves it — it
     * exists purely so [PendingIntent.filterEquals] can tell them apart.
     */
    private fun nudgeUri(eventId: Long, beginMs: Long): android.net.Uri =
        android.net.Uri.parse("recap://nudge/$eventId/$beginMs")

    companion object {
        private const val CHANNEL_REMINDERS = "reminders"
        private const val CHANNEL_NUDGES = "nudges"

        /**
         * Which of [wanted], the normalized titles of events, are the title
         * of a meeting that [scan] goes through. The library's own titles
         * are not kept: all of them can be more than the heap holds.
         * Untitled recordings are no series, and the brief would find none
         * for them (MeetingGroups.Untitled). Pure apart from [scan];
         * unit-tested.
         */
        internal fun seriesKeys(
            wanted: Set<String>,
            untitled: MeetingGroups.Untitled,
            scan: ((Meeting, Int) -> Unit) -> Unit
        ): Set<String> {
            val found = HashSet<String>()
            scan { meeting, _ ->
                val key = MeetingGroups.normalizeTitle(meeting.title)
                if (key in wanted && !untitled.isUntitled(meeting.title, meeting.createdAtMs)) found.add(key)
            }
            return found
        }

        /**
         * The action item of [items] an alarm was armed for: the one whose
         * task has [digest] (Reminders.taskDigest), or, for an alarm an
         * older build armed, whose task is [task]. Of two with the same
         * task, which share one alarm, the one whose reminder time is the
         * alarm's [target]. Null when the meeting has none (reworded or
         * removed since); a done item is returned, and the caller leaves it
         * alone. Pure — unit-tested.
         */
        internal fun itemFor(
            items: List<ActionItem>,
            digest: String?,
            task: String?,
            target: Long
        ): ActionItem? {
            val same = items.filter {
                if (digest != null) Reminders.taskDigest(it.task) == digest else it.task == task
            }
            return same.firstOrNull { it.remindAtMs == target } ?: same.firstOrNull()
        }

        /**
         * Posts the reminder for [item], at most once per reminder time.
         * Shared by the alarm and by [Reminders.rescheduleAll], which posts
         * reminders that fell due while their alarm was gone; the delivery
         * claim is what keeps the two from both notifying.
         */
        fun postActionItem(context: Context, meeting: Meeting, item: ActionItem) {
            if (item.done) return
            // A cleared reminder has no business firing.
            val at = item.remindAtMs ?: return
            if (!Reminders.claimDelivery(context, meeting.id, item.task, at)) return
            val meetingId = meeting.id
            val task = item.task

            ensureChannel(
                context, CHANNEL_REMINDERS,
                context.getString(R.string.reminders_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            )
            val open = PendingIntent.getActivity(
                context,
                Reminders.itemCode(meetingId, task),
                Intent(context, MeetingDetailActivity::class.java)
                    .putExtra(MeetingDetailActivity.EXTRA_MEETING_ID, meetingId)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            // What a lock screen that hides notification contents shows in
            // its place: that a reminder is due, never the task or the
            // meeting. A lock screen set to show contents, and the unlocked
            // phone, show the reminder in full whatever is set here; the
            // app lock's description says that notifications keep their text.
            val publicVersion = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
                .setSmallIcon(R.drawable.ic_check)
                .setContentTitle(context.getString(R.string.reminder_notif_public))
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build()
            val notification = NotificationCompat.Builder(context, CHANNEL_REMINDERS)
                .setSmallIcon(R.drawable.ic_check)
                .setContentTitle(task)
                .setContentText(
                    context.getString(R.string.reminder_notif_from, meeting.title)
                )
                .setStyle(NotificationCompat.BigTextStyle().bigText(task))
                .setContentIntent(open)
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
                // Whose reminder this is, for dismissFor: nothing shows it.
                .addExtras(
                    android.os.Bundle().apply { putString(Reminders.EXTRA_MEETING_ID, meetingId) }
                )
                .build()
            notify(context, Reminders.itemCode(meetingId, task), notification)
        }

        /**
         * Takes down the reminder notifications showing for meeting
         * [meetingId], whose action items are [tasks] now: it has gone to
         * Recently deleted or been erased, and each shows a task's text and
         * the meeting's title. Only this channel's notifications are
         * touched.
         */
        fun dismissFor(context: Context, meetingId: String, tasks: Collection<String>) {
            try {
                val manager =
                    context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val codes = tasks.mapTo(HashSet()) { Reminders.itemCode(meetingId, it) }
                for (posted in manager.activeNotifications) {
                    val about = posted.notification.extras?.getString(Reminders.EXTRA_MEETING_ID)
                    if (isReminderOf(posted.notification.channelId, posted.id, about, meetingId, codes)) {
                        manager.cancel(posted.tag, posted.id)
                    }
                }
            } catch (_: Exception) {
            }
        }

        /**
         * Whether a showing notification is a reminder of meeting
         * [meetingId]: on the reminders channel, and either marked with the
         * meeting ([taggedMeeting]; this also finds one whose task has
         * since been reworded or removed) or, for one posted before they
         * were marked, with the id of one of its action items ([codes]).
         * Pure — unit-tested.
         */
        internal fun isReminderOf(
            channel: String?,
            id: Int,
            taggedMeeting: String?,
            meetingId: String,
            codes: Set<Int>
        ): Boolean =
            channel == CHANNEL_REMINDERS &&
                if (taggedMeeting != null) taggedMeeting == meetingId else id in codes

        private fun ensureChannel(
            context: Context,
            id: String,
            name: String,
            importance: Int
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager =
                    context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                manager.createNotificationChannel(NotificationChannel(id, name, importance))
            }
        }

        private fun notify(context: Context, id: Int, notification: android.app.Notification) {
            val manager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            try {
                manager.notify(id, notification)
            } catch (_: SecurityException) {
            }
        }
    }
}
