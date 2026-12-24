package com.meetily.mobile

import androidx.annotation.StringRes
import com.meetily.mobile.data.RecordingSpace
import com.meetily.mobile.whisper.MeetingAudioWriter

/**
 * Why a session's capture is over while the session itself still waits for
 * Finish, and what is said about it. In every case the clock has stopped
 * and nothing more is recorded; device audio that Android ended says so in
 * its own words (DeviceAudioLock).
 */
enum class CaptureEnd(
    /** The recording screen's status line. */
    @StringRes val status: Int,
    /** The notification's one line. */
    @StringRes val line: Int,
    /** The longer account, for the notification and the screen. */
    @StringRes val detail: Int
) {
    /** The microphone stopped delivering sound, or could not be opened. */
    SOURCE(
        R.string.services_capture_ended_status,
        R.string.services_notif_capture_ended,
        R.string.services_notif_capture_ended_detail
    ),

    /** The audio could not be written: the phone is full. */
    STORAGE_FULL(
        R.string.services_storage_full_status,
        R.string.services_notif_storage_full,
        R.string.services_storage_full_detail
    ),

    /** The audio could not be encoded or written, for any other reason. */
    NOT_SAVED(
        R.string.services_not_saved_status,
        R.string.services_notif_not_saved,
        R.string.services_not_saved_detail
    ),

    /** The same, and not even the beginning was saved. */
    NOTHING_SAVED(
        R.string.services_nothing_saved_status,
        R.string.services_notif_not_saved,
        R.string.services_nothing_saved_detail
    ),

    /** The phone is full, and not even the beginning was saved. */
    STORAGE_FULL_NOTHING_SAVED(
        R.string.services_storage_full_nothing_status,
        R.string.services_notif_storage_full,
        R.string.services_storage_full_nothing_detail
    );

    companion object {
        /**
         * The end of a session that recorded audio alone when its writer
         * gave up. [anyKept]: there is something in the file, or in memory
         * for Finish to put there.
         */
        fun of(failure: MeetingAudioWriter.Failure, anyKept: Boolean): CaptureEnd =
            if (failure == MeetingAudioWriter.Failure.STORAGE_FULL) {
                if (anyKept) STORAGE_FULL else STORAGE_FULL_NOTHING_SAVED
            } else {
                if (anyKept) NOT_SAVED else NOTHING_SAVED
            }
    }
}

/**
 * What a session that records on says about its audio, in place of
 * "Recording": on the screen's status line, where it stays as the status
 * comes and goes, and in the notification.
 */
enum class AudioNotice(@StringRes val status: Int, @StringRes val line: Int) {
    SPACE_LOW(R.string.services_space_low_status, R.string.services_notif_space_low),
    SPACE_ALMOST_FULL(
        R.string.services_space_almost_full_status,
        R.string.services_notif_space_almost_full
    ),

    /** Live words go on, but their audio is no longer kept: the phone is full. */
    AUDIO_LOST_FULL(R.string.services_audio_lost_full_status, R.string.services_notif_audio_lost),

    /** The same, for any other reason. */
    AUDIO_LOST(R.string.services_audio_lost_status, R.string.services_notif_audio_lost);

    /** The audio is not being kept any more, for good. */
    val audioLost: Boolean get() = this == AUDIO_LOST_FULL || this == AUDIO_LOST

    companion object {
        fun of(level: RecordingSpace.Level): AudioNotice? = when (level) {
            RecordingSpace.Level.ENOUGH -> null
            RecordingSpace.Level.LOW -> SPACE_LOW
            RecordingSpace.Level.ALMOST_FULL -> SPACE_ALMOST_FULL
        }

        /** What a session with live words says when its writer gave up. */
        fun of(failure: MeetingAudioWriter.Failure): AudioNotice =
            if (failure == MeetingAudioWriter.Failure.STORAGE_FULL) AUDIO_LOST_FULL else AUDIO_LOST
    }
}
