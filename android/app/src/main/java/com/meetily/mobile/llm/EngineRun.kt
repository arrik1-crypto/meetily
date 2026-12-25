package com.meetily.mobile.llm

import android.content.Context
import com.meetily.mobile.data.AppSettings

/**
 * The engine one AI run uses, decided once when the run begins and handed to
 * every step of it.
 *
 * A run can take many requests over many minutes (a long meeting goes in
 * windows), with Settings open to the user all the while. Each step used to
 * ask the setting for itself, so choosing the private endpoint while a run
 * worked on the phone sent the rest of that run there.
 *
 * A run that began on the device ends there, whatever is chosen meanwhile.
 * One that began with the endpoint asks [maySend] before each request, and
 * stops once the on-device engine, another address, Local-only AI or no AI
 * at all has been chosen. A request already sent is not called back.
 */
class EngineRun internal constructor(
    /** Every answer of this run comes from this phone; it never opens a connection. */
    val onDevice: Boolean,
    /** Where this run may send at the moment it is asked; see [endpointFor]. */
    private val endpointNow: () -> String?
) {

    /** Whether this run may send its next request, to [baseUrl], now. */
    fun maySend(baseUrl: String): Boolean = !onDevice && endpointNow() == baseUrl

    companion object {

        /** A run beginning now, with the engine chosen now. */
        fun begin(context: Context): EngineRun {
            // The application's context: a run can outlive the screen that began it.
            val settings = AppSettings(context.applicationContext)
            val localOnly = settings.localOnlyLlm
            return EngineRun(EngineRouting.staysOnDevice(settings.llmEngine)) {
                endpointFor(
                    settings.useLlm, settings.llmEngine, settings.llmBaseUrl,
                    restricted = settings.localOnlyLlm && !localOnly
                )
            }
        }

        /**
         * The address a run may send to with these settings, or null when it
         * may not send: AI is off, the on-device engine answers, or
         * Local-only AI was turned on after the run began with it off
         * ([restricted]; EndpointGuard was asked with it off). Pure;
         * unit-tested.
         */
        internal fun endpointFor(
            useLlm: Boolean,
            engine: String,
            baseUrl: String,
            restricted: Boolean
        ): String? =
            if (useLlm && !EngineRouting.staysOnDevice(engine) && !restricted) baseUrl else null
    }
}
