package com.meetily.mobile.security

import org.json.JSONException
import java.io.IOException

/**
 * A failed or refused request to the AI endpoint.
 *
 * [savedText] is what may be written into a meeting (the header of an
 * on-device summary written instead, a Q&A answer) or shown in a
 * notification: fixed wording that names the endpoint's host at most. Never
 * the address in full, which can carry a user name and password, never the
 * server's own words, and never an exception's message, which for a header
 * the platform refuses quotes the header, API key and all. The exception's
 * message may say more; it is for screens that only show it.
 */
interface EndpointFailure {
    val savedText: String
}

/**
 * A request that passed the checks and then failed: no answer, an error
 * status, a reply that cannot be used, one too large or too slow.
 */
class LlmEndpointException(
    message: String,
    override val savedText: String,
    cause: Throwable? = null
) : Exception(message, cause), EndpointFailure

object EndpointFailures {

    /** Characters of an error's own text a screen may show; the rest is dropped. */
    const val MAX_DETAIL_CHARS = 300

    /** The first [EndpointFailure] in [error]'s cause chain, outermost first. */
    fun find(error: Throwable): EndpointFailure? {
        var e: Throwable? = error
        var depth = 0
        while (e != null && depth < MAX_CAUSES) {
            if (e is EndpointFailure) return e
            e = e.cause
            depth++
        }
        return null
    }

    fun savedText(error: Throwable): String? = find(error)?.savedText

    /**
     * Already one of the endpoint's own failures: an [EndpointFailure], or an
     * [EndpointUnreachableException] (a server never reached, which the
     * screens put in their own words) somewhere in the chain.
     */
    fun isTyped(error: Throwable): Boolean =
        find(error) != null || LocalNetworkAccess.unreachableIn(error) != null

    /**
     * What an untyped failure may show on a screen: the message of a
     * transport or parse error, cut to [MAX_DETAIL_CHARS]. Null for every
     * other kind, whose message the app did not write and cannot vouch for
     * (the platform's refusal of a header names the header's value). A parse
     * error's message ends with the whole input on Android, hence the cut.
     */
    fun detail(error: Throwable): String? =
        if (error is IOException || error is JSONException) {
            error.message?.take(MAX_DETAIL_CHARS)
        } else {
            null
        }

    private const val MAX_CAUSES = 8
}
