package com.meetily.mobile.security

import android.content.Context
import com.meetily.mobile.data.AppSettings

/**
 * The Android half of the endpoint checks: reads what Settings stored and
 * gives LlmClient its answer, and the wording of a failure.
 *
 * Its initialiser must not call any Android method: LlmClient refers to it,
 * and the unit tests load LlmClient on a framework that throws.
 */
object EndpointTrust {

    /** Said when a request comes before [init]; cannot happen in the app. */
    const val NOT_READY = "Nothing was sent: Recap is still starting. Try again."

    @Volatile
    private var appContext: Context? = null

    /** From RecapApp.onCreate, beside LocalLlm.init. */
    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** What may go with one request to the endpoint. */
    class Admission(
        /** Attach the stored API key. */
        val sendKey: Boolean,
        /** A key is stored and was not attached. */
        val keyWithheld: Boolean
    )

    /**
     * Whether, and with what, a request to [origin] may go now. Throws
     * EndpointGuard.BlockedEndpointException, before any socket, when
     * nothing may be sent.
     *
     * The key goes only to the origin it was entered or approved for, and
     * only when it is the stored key: a screen that read the address and
     * the key at different moments cannot pair an old key with a new
     * address.
     */
    @Suppress("UNUSED_PARAMETER")
    fun admit(origin: EndpointOrigin, vetted: EndpointGuard.Vetted, key: String): Admission {
        val context = appContext ?: throw EndpointGuard.BlockedEndpointException(NOT_READY)
        val settings = AppSettings(context)
        val sendKey = key == settings.llmApiKey &&
            EndpointApproval.sendKey(key, settings.llmApiKeyOrigin, origin.key)
        return Admission(sendKey = sendKey, keyWithheld = key.isNotEmpty() && !sendKey)
    }

    /** A string resource through the application context; [NOT_READY] before [init]. */
    fun text(resId: Int, vararg args: Any): String =
        try {
            appContext?.getString(resId, *args)
        } catch (_: Exception) {
            null
        } ?: NOT_READY
}
