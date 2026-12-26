package com.meetily.mobile

import androidx.annotation.StringRes

/**
 * Device-audio capture and the lock screen.
 *
 * Device audio is AudioPlaybackCapture riding a MediaProjection, and on
 * Android 15 QPR1 and later "screen projection automatically stops when the
 * device screen is locked" (developer.android.com, Media projection, "Status
 * bar chip and auto stop"). RecordingActivity keeps the screen awake for a
 * device-audio session (KeepScreenOn), but only while it is in front; a user
 * watching a webinar in another app is on that app's screen timeout, and the
 * capture ends when it runs out.
 *
 * A quarterly platform release cannot be told apart from its base release
 * at runtime, so API 35 is treated as the line: a warning that turns out to
 * be early on an Android 15 phone without QPR1 costs nothing, while one that
 * is missing costs the rest of a meeting.
 *
 * Pure decisions only, so they can be unit tested. The dialog is
 * DeviceAudioLockDialog; the session state lives in RecordingService.
 */
object DeviceAudioLock {

    /** First API level on which locking the screen can end the projection. */
    const val STOPS_ON_LOCK_FROM_SDK = 35

    fun stopsOnLock(sdkInt: Int): Boolean = sdkInt >= STOPS_ON_LOCK_FROM_SDK

    /** Whether to explain the lock behaviour before asking for consent. */
    fun shouldWarnBeforeConsent(sdkInt: Int, dismissed: Boolean): Boolean =
        stopsOnLock(sdkInt) && !dismissed

    /**
     * The status line once Android has ended the capture. A locked screen is
     * named as a cause only where locking can end the projection; below
     * Android 15 the causes are the share being stopped or another app
     * starting one, and blaming the lock would send the user after the wrong
     * thing next time.
     */
    @StringRes
    fun endedStatusRes(sdkInt: Int): Int =
        if (stopsOnLock(sdkInt)) R.string.status_device_audio_ended
        else R.string.devaudio_status_ended_pre35

    /** The longer account of the same, for the notification and the screen. */
    @StringRes
    fun endedDetailRes(sdkInt: Int): Int =
        if (stopsOnLock(sdkInt)) R.string.devaudio_notif_ended_detail
        else R.string.devaudio_notif_ended_detail_pre35

    /**
     * What the lock screen says [line] is where the phone hides notification
     * contents: that the meeting is being saved, which capture ended, that
     * the recording is paused, or that it runs. Names nothing about the
     * meeting. Saving comes first: the microphone is already closed then,
     * whatever the line was.
     */
    @StringRes
    fun publicTitleRes(line: NotificationLine, finishing: Boolean): Int = when {
        finishing -> R.string.status_finishing
        line == NotificationLine.DEVICE_AUDIO_ENDED -> R.string.devaudio_notif_ended_public
        line == NotificationLine.CAPTURE_ENDED -> R.string.services_notif_capture_ended_public
        // The microphone is off then, and Android's own indicator with it.
        line == NotificationLine.PAUSED -> R.string.notif_recording_paused
        else -> R.string.notif_recording
    }

    /** What the ongoing recording notification says, in one line. */
    enum class NotificationLine {
        RECORDING,
        DEVICE_AUDIO_LIVE,
        MIC_NO_SIGNAL,
        PAUSED,
        DEVICE_AUDIO_ENDED,

        /**
         * The capture stopped for good: the microphone could not be opened,
         * a read failed, it stopped delivering audio, or the audio could
         * not be saved ([CaptureEnd]). Nothing more is recorded, and only
         * Finish is left.
         */
        CAPTURE_ENDED;

        /** Capture is over: no clock, no Resume, only Finish. */
        val ended: Boolean get() = this == DEVICE_AUDIO_ENDED || this == CAPTURE_ENDED
    }

    /**
     * Ended wins over everything, paused included: a capture Android has
     * stopped cannot be resumed, so "Paused" with a Resume button would
     * promise something the session can no longer do. [captureEnded] is the
     * same for a capture that stopped for any other reason ([CaptureEnd]).
     */
    fun notificationLine(
        paused: Boolean,
        micWarned: Boolean,
        deviceAudio: Boolean,
        deviceAudioEnded: Boolean,
        sdkInt: Int,
        captureEnded: Boolean = false
    ): NotificationLine = when {
        deviceAudioEnded -> NotificationLine.DEVICE_AUDIO_ENDED
        captureEnded -> NotificationLine.CAPTURE_ENDED
        paused -> NotificationLine.PAUSED
        micWarned -> NotificationLine.MIC_NO_SIGNAL
        deviceAudio && stopsOnLock(sdkInt) -> NotificationLine.DEVICE_AUDIO_LIVE
        else -> NotificationLine.RECORDING
    }
}
