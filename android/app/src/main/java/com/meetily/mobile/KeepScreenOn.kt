package com.meetily.mobile

/**
 * Whether the recording screen holds the display on.
 *
 * It did for every session, all meeting long, which was the largest cost to
 * the battery of a default recording: the microphone records on with the
 * screen off, and there is only a clock to see. It is held on where that
 * buys something: words arriving to be read, or a capture that a locked
 * screen would end (DeviceAudioLock). Anywhere else the phone's own timeout
 * applies. Pure, so it is unit-tested; RecordingActivity applies it.
 */
object KeepScreenOn {

    /**
     * [active] and [finishing]: a session runs, and is not being saved yet.
     * [captureOver]: it runs, but records nothing more and waits for Finish.
     * [deviceAudio]: it captures device audio, which a locked screen ends
     * from Android 15 on, during a pause too. [liveWords]: words are being
     * transcribed as they are said, which they are not in a pause ([paused]).
     */
    fun wanted(
        active: Boolean,
        finishing: Boolean,
        captureOver: Boolean,
        deviceAudio: Boolean,
        liveWords: Boolean,
        paused: Boolean
    ): Boolean = active && !finishing && !captureOver && (deviceAudio || (liveWords && !paused))
}
