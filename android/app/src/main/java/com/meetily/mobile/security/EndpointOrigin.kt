package com.meetily.mobile.security

import java.net.URI
import java.util.Locale

/**
 * Where an endpoint address leads: scheme, host and port, the part of a URL
 * that names one server. The path is not part of it, so ".../v1" and
 * ".../api" on the same server are one origin.
 *
 * The API key, the "send automatically" consent and the confirmation of a
 * plain http address each belong to the origin they were given for. Nothing
 * is normalised beyond case and the default port: "localhost" and
 * "127.0.0.1", or a name with and without a trailing dot, are different
 * origins, which costs one more question and never skips one. Pure;
 * unit-tested.
 */
class EndpointOrigin private constructor(
    val scheme: String,
    /** As java.net.URI gives it, lower-cased; an IPv6 literal keeps its brackets. */
    val host: String,
    val port: Int
) {
    /**
     * What is stored and compared: "scheme://host:port".
     */
    val key: String get() = "$scheme://$host:$port"

    override fun toString(): String = key

    companion object {

        /** Null unless [baseUrl] is http or https with a host java.net.URI can read. */
        fun parse(baseUrl: String): EndpointOrigin? = try {
            val uri = URI(baseUrl.trim())
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            val host = uri.host?.lowercase(Locale.ROOT)
            if ((scheme != "http" && scheme != "https") || host.isNullOrEmpty()) {
                null
            } else {
                val port = if (uri.port >= 0) uri.port else if (scheme == "http") 80 else 443
                EndpointOrigin(scheme, host, port)
            }
        } catch (_: Exception) {
            null
        }

        /**
         * How to name [from] and [to] side by side in a question: their hosts
         * when those differ, the whole origins when only the scheme or port
         * does, so the two never read the same.
         */
        fun labels(from: EndpointOrigin, to: EndpointOrigin): Pair<String, String> =
            if (from.host != to.host) from.host to to.host else from.key to to.key
    }
}
