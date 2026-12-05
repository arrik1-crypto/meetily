package com.meetily.mobile

import android.content.Context
import android.os.Build
import android.speech.SpeechRecognizer
import androidx.annotation.StringRes

/**
 * Which recognizer a meeting on Android's speech service uses, and what
 * Settings says about it.
 *
 * The phone's offline recognizer needs three things at once: "Prefer
 * on-device transcription" on, Android 12 or later, and a build that names
 * an on-device recognition service. In every other case the default
 * recognizer runs, and that one may send the audio to its servers.
 * RecordingService, the text under the switch and the confirmations in
 * Settings all decide through [decide], so what the screen says is what the
 * recording does.
 *
 * [onDeviceOnPhone] is the only part that asks Android. The rest is pure, so
 * it can be unit tested.
 */
object RecognizerChoice {

    enum class Kind {
        /** The phone's offline recognizer (createOnDeviceSpeechRecognizer). */
        ON_DEVICE,

        /**
         * The default recognizer, asked to work offline
         * (RecognizerIntent.EXTRA_PREFER_OFFLINE). A recognizer is free to
         * ignore the request, so this is never described as on-device.
         */
        DEFAULT_ASKED_OFFLINE,

        /** The default recognizer, free to use its servers. */
        DEFAULT
    }

    /**
     * The phone's two parts of the test: Android 12+, and an on-device
     * recognition service. A phone that cannot answer counts as having
     * none, which is the answer that names the servers.
     */
    fun onDeviceOnPhone(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return try {
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        } catch (_: Exception) {
            false
        }
    }

    /** [preferOffline] is the switch; [onDeviceOnPhone] is the phone's answer. */
    fun decide(preferOffline: Boolean, onDeviceOnPhone: Boolean): Kind = when {
        !preferOffline -> Kind.DEFAULT
        onDeviceOnPhone -> Kind.ON_DEVICE
        else -> Kind.DEFAULT_ASKED_OFFLINE
    }

    /** Only the default recognizer is sent the request; the offline one has no use for it. */
    fun asksOffline(kind: Kind): Boolean = kind == Kind.DEFAULT_ASKED_OFFLINE

    /**
     * The text under "Prefer on-device transcription": what this phone will
     * do with the switch as it stands. It used to be one sentence ending
     * "Keeps audio fully on-device", shown just the same on a phone that has
     * no offline recognizer to keep it there.
     */
    @StringRes
    fun descriptionRes(preferOffline: Boolean, onDeviceOnPhone: Boolean): Int =
        when (decide(preferOffline, onDeviceOnPhone)) {
            Kind.ON_DEVICE -> R.string.setting_prefer_offline_desc_used
            Kind.DEFAULT_ASKED_OFFLINE -> R.string.setting_prefer_offline_desc_none
            Kind.DEFAULT ->
                if (onDeviceOnPhone) R.string.setting_prefer_offline_desc_unused
                else R.string.setting_prefer_offline_desc_none
        }

    /**
     * The body of the speech-service confirmation. Servers are left out only
     * when the offline recognizer will be used; a phone that has none is told
     * so, where it used to read "unless … your phone supports it".
     */
    @StringRes
    fun warningRes(preferOffline: Boolean, onDeviceOnPhone: Boolean): Int =
        when (decide(preferOffline, onDeviceOnPhone)) {
            Kind.ON_DEVICE -> R.string.privacy_system_engine_body_offline
            Kind.DEFAULT_ASKED_OFFLINE -> R.string.privacy_system_engine_body_no_offline
            Kind.DEFAULT ->
                if (onDeviceOnPhone) R.string.privacy_system_engine_body
                else R.string.privacy_system_engine_body_no_offline
        }

    /**
     * SpeechRecognizer's ERROR_LANGUAGE_NOT_SUPPORTED and
     * ERROR_LANGUAGE_UNAVAILABLE, from Android 12. As numbers, so the check
     * reads the same on any phone.
     */
    private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
    private const val ERROR_LANGUAGE_UNAVAILABLE = 13

    /**
     * Whether a recognizer [error] means the offline speech model this
     * session asked for is not there: "Prefer on-device transcription" was
     * on for it ([kind] is not DEFAULT), and the recognizer answered that the
     * language is not available to it, or not downloaded yet. The recording
     * status then says so and points to the language pack and the switch,
     * instead of a bare error code. Other errors say what they always said:
     * what a recognizer sends for a missing model before Android 12 is not
     * documented.
     */
    fun missingOfflineModel(kind: Kind, error: Int): Boolean =
        kind != Kind.DEFAULT &&
            (error == ERROR_LANGUAGE_NOT_SUPPORTED || error == ERROR_LANGUAGE_UNAVAILABLE)

    /**
     * Turning "Prefer on-device transcription" off needs the servers warning
     * while the speech service is the engine. With the on-device engine the
     * switch changes nothing, and switching engines asks for itself.
     */
    fun offNeedsWarning(checked: Boolean, speechServiceSelected: Boolean): Boolean =
        !checked && speechServiceSelected
}
