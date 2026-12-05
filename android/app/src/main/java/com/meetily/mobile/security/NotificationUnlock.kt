package com.meetily.mobile.security

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.meetily.mobile.AlignService
import com.meetily.mobile.ClearVoiceService
import com.meetily.mobile.ImportService
import com.meetily.mobile.ModelDownloadService
import com.meetily.mobile.PassageService
import com.meetily.mobile.R
import com.meetily.mobile.RecordingService

/**
 * Notification buttons that end or pause work need the phone unlocked.
 *
 * A notification button that starts a service runs straight from the lock
 * screen: Android asks for the unlock only before opening a screen. On a lock
 * screen that shows notification contents, anyone who picked up the phone
 * could so finish or pause the owner's recording, or cancel an import or
 * another job, with no PIN. From Android 12 the button itself can ask for
 * the unlock ([button]); before that the service leaves a tap made on a
 * locked phone alone and says why ([refuses]).
 *
 * Mark on the recording notification stays as it is: it only adds a bookmark,
 * and is meant to work from a locked phone. So do the playback controls.
 */
object NotificationUnlock {

    /**
     * On a service intent: the tap came from a notification button. The same
     * actions are also sent from Recap's own screens (the import screen's
     * Cancel, Settings' Cancel on a download), and those, unmarked, are never
     * held back.
     */
    const val EXTRA_FROM_NOTIFICATION = "com.meetily.mobile.extra.FROM_NOTIFICATION"

    /** From this Android version the system asks for the unlock itself. */
    private const val SYSTEM_ASKS_FROM_SDK = Build.VERSION_CODES.S

    /** The service actions whose notification buttons end or pause work. */
    private val ACTIONS = setOf(
        RecordingService.ACTION_TOGGLE_PAUSE,
        RecordingService.ACTION_FINISH,
        ImportService.ACTION_CANCEL,
        ImportService.ACTION_CANCEL_BATCH,
        ClearVoiceService.ACTION_CANCEL,
        PassageService.ACTION_CANCEL,
        AlignService.ACTION_CANCEL,
        ModelDownloadService.ACTION_CANCEL
    )

    /** Whether the notification button sending [action] needs the phone unlocked. */
    fun needsUnlock(action: String?): Boolean = action != null && action in ACTIONS

    /**
     * The intent of a notification button that sends [action] to [service],
     * marked as coming from the notification.
     */
    fun intent(context: Context, service: Class<*>, action: String): Intent =
        Intent(context, service).setAction(action).putExtra(EXTRA_FROM_NOTIFICATION, true)

    /**
     * A notification button that Android 12 and later send only from an
     * unlocked phone: tapped on the lock screen, the system asks for the
     * unlock first. Earlier versions ignore the request; see [refuses].
     */
    fun button(icon: Int, title: CharSequence, intent: PendingIntent): NotificationCompat.Action =
        NotificationCompat.Action.Builder(icon, title, intent)
            .setAuthenticationRequired(true)
            .build()

    /**
     * True when the service must leave [intent] alone: a notification button
     * that needs the phone unlocked, tapped while it is locked, on an Android
     * version that does not ask for the unlock itself. A short message says
     * what to do. Main thread (onStartCommand).
     */
    fun refuses(context: Context, intent: Intent?): Boolean {
        val refused = refuses(
            action = intent?.action,
            fromNotification = intent?.getBooleanExtra(EXTRA_FROM_NOTIFICATION, false) == true,
            sdkInt = Build.VERSION.SDK_INT
        ) { AppLock.deviceLocked(context) }
        if (refused) {
            try {
                Toast.makeText(
                    context.applicationContext, R.string.notif_unlock_first, Toast.LENGTH_SHORT
                ).show()
            } catch (_: Exception) {
            }
        }
        return refused
    }

    /** The rule behind [refuses]; [deviceLocked] is asked only when it decides. */
    fun refuses(
        action: String?,
        fromNotification: Boolean,
        sdkInt: Int,
        deviceLocked: () -> Boolean
    ): Boolean =
        fromNotification && needsUnlock(action) && sdkInt < SYSTEM_ASKS_FROM_SDK && deviceLocked()
}
