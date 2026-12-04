package com.meetily.mobile.security

import android.annotation.SuppressLint
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * A server certificate the user approved in Settings for their own AI
 * server: an https address on this phone or at a private IP address, whose
 * certificate Android does not trust by itself (one the user made for the
 * server, for example).
 *
 * Plain http identifies nobody: whoever answers at the address receives the
 * request. With an approved certificate a request is written only after
 * Android's own certificate validation succeeded with that certificate as
 * the only thing trusted, Android's own host name check passed, and the
 * server presented that same certificate. A device that holds the address on
 * another network, or an app that takes the port on this phone while the
 * user's server is down, does not have the server's private key and cannot
 * complete that handshake, so nothing is sent to it.
 *
 * Who can get an approval is decided from the text of the host alone
 * ([approvable]): "localhost", or an IP literal in a private range. Never
 * from a lookup, which the network the phone is on answers. A name, even
 * one ending in .lan or .local, keeps Android's own check whatever is
 * stored.
 *
 * Nothing here accepts a certificate by itself. Trust is built from the
 * platform's own pieces (a KeyStore holding the one certificate, its
 * TrustManagerFactory, an SSLContext), and no host name verifier is set
 * anywhere, so the platform's stays in force. The one trust manager in this
 * file, [Recorder], only notes what a server presented, so Settings can show
 * its fingerprint, and rejects it, always.
 *
 * Pure: java and javax.net.ssl only (the SuppressLint annotation is not kept
 * at run time). Unit-tested against TLS servers on 127.0.0.1.
 */
object EndpointCertificate {

    /** The largest certificate kept or shown, in DER bytes. */
    const val MAX_ENCODED_BYTES = 16 * 1024

    /** Connect and read limit of each handshake the check at Save makes. */
    const val HANDSHAKE_TIMEOUT_MS = 4_000

    // --- Who can have one ---------------------------------------------------

    /**
     * Whether a certificate can be approved for [host] (a URL's host, as
     * typed): "localhost", or an IP literal that EndpointGuard counts as
     * private. No public authority issues a certificate for these, and no
     * lookup can change what they mean. No lookup is made.
     */
    fun approvable(host: String): Boolean {
        if (host.equals("localhost", ignoreCase = true)) return true
        val literal = LocalNetworkAccess.literal(host) ?: return false
        return EndpointGuard.isPrivateAddress(literal)
    }

    /**
     * Where a connection to an [approvable] host may go, from the text
     * alone: the literal itself, or the two loopback addresses for
     * "localhost". Empty for any other host.
     */
    fun addressesOf(host: String): List<InetAddress> {
        if (!approvable(host)) return emptyList()
        if (host.equals("localhost", ignoreCase = true)) return LOOPBACK
        return listOfNotNull(LocalNetworkAccess.literal(host))
    }

    /** 127.0.0.1 and ::1, made from their bytes. */
    private val LOOPBACK: List<InetAddress> = listOf(
        InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)),
        InetAddress.getByAddress(ByteArray(16).also { it[15] = 1 })
    )

    // --- Stored form and display -------------------------------------------

    /** [certificate] as stored: Base64 of its DER bytes, on one line. */
    fun encode(certificate: X509Certificate): String =
        Base64.getEncoder().encodeToString(certificate.encoded)

    /**
     * The certificate [encode] stored; null for "", for more than
     * [MAX_ENCODED_BYTES], and for anything that does not read as one.
     */
    fun decode(stored: String): X509Certificate? {
        if (stored.isEmpty() || stored.length > (MAX_ENCODED_BYTES / 3 + 1) * 4) return null
        return try {
            val bytes = Base64.getDecoder().decode(stored)
            if (bytes.size > MAX_ENCODED_BYTES) {
                null
            } else {
                CertificateFactory.getInstance("X.509")
                    .generateCertificate(bytes.inputStream()) as? X509Certificate
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * SHA-256 of [certificate]'s DER bytes, as the usual tools print it: 32
     * upper-case pairs joined by colons, eight pairs to a line.
     */
    fun fingerprint(certificate: X509Certificate): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
        return digest.toList().chunked(8).joinToString("\n") { line ->
            line.joinToString(":") { byte ->
                val v = byte.toInt() and 0xFF
                "${HEX[v shr 4]}${HEX[v and 0x0F]}"
            }
        }
    }

    private const val HEX = "0123456789ABCDEF"

    // --- Trust --------------------------------------------------------------

    /**
     * A socket factory that trusts [certificate] and nothing else: the
     * platform's own validation, with that one certificate as its only
     * anchor. A new context on every call, so no TLS session made under one
     * trust setting can be resumed under another.
     */
    fun trustOnly(certificate: X509Certificate): SSLSocketFactory {
        val store = KeyStore.getInstance(KeyStore.getDefaultType())
        store.load(null, null)
        store.setCertificateEntry("approved", certificate)
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(store)
        val context = SSLContext.getInstance("TLS")
        context.init(null, factory.trustManagers, null)
        return context.socketFactory
    }

    /**
     * The one place a request's TLS trust is chosen.
     *
     * Without an approved certificate ([approved] null) these are the lines
     * LlmClient had: a constrained https request is pinned to its vetted
     * addresses ([pinned]) over the platform's own factory, and any other
     * request is left as the platform made it. With one, the request
     * trusts that certificate alone and is always pinned; a plain http
     * request cannot carry one.
     */
    fun select(connection: HttpURLConnection, pinned: List<InetAddress>, approved: X509Certificate?) {
        if (approved == null) {
            if (connection is HttpsURLConnection && pinned.isNotEmpty()) {
                connection.sslSocketFactory = PinnedAddressSocketFactory(connection.sslSocketFactory, pinned)
            }
            return
        }
        require(connection is HttpsURLConnection) { "An approved certificate needs https" }
        require(pinned.isNotEmpty()) { "An approved certificate is used only with checked addresses" }
        connection.sslSocketFactory = PinnedAddressSocketFactory(trustOnly(approved), pinned)
    }

    /**
     * Called after the platform accepted [connection]'s handshake, before
     * anything is written: refuses unless the server's own certificate is
     * [approved]. It can only refuse. Android's trust manager matches a
     * stored certificate by its name and key, so a certificate re-issued
     * with the same name and key would pass it; this binds the connection
     * to the approved certificate itself. Should the platform make the
     * connection again while sending, the new one is still held to the one
     * approved certificate by the platform's own validation.
     */
    fun requireApproved(connection: HttpsURLConnection, approved: X509Certificate) {
        val first = try {
            connection.serverCertificates?.firstOrNull()
        } catch (_: Exception) {
            null
        }
        val same = first is X509Certificate && MessageDigest.isEqual(first.encoded, approved.encoded)
        if (!same) throw SSLPeerUnverifiedException("The server's certificate is not the approved one")
    }

    /** Whether [error], or one of its causes, is a TLS or certificate failure. */
    fun isTlsFailure(error: Throwable): Boolean {
        var e: Throwable? = error
        var depth = 0
        while (e != null && depth < MAX_CAUSES) {
            if (e is SSLException || e is CertificateException) return true
            e = e.cause
            depth++
        }
        return false
    }

    private const val MAX_CAUSES = 8

    // --- The check at Save --------------------------------------------------

    /**
     * Notes the certificate a server presents, for Settings to show, and
     * rejects it: [checkServerTrusted] has no path that returns. Used only by
     * [record], whose connection writes nothing.
     */
    @SuppressLint("CustomX509TrustManager") // rejects everything; see above
    class Recorder : X509TrustManager {
        @Volatile
        var certificate: X509Certificate? = null
            private set

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            throw CertificateException("Not trusted")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            certificate = chain?.firstOrNull()
            throw CertificateException("Noted for display, never trusted")
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    /** How one handshake of the check at Save ended. */
    enum class Handshake { VERIFIED, REFUSED, NO_ANSWER }

    /**
     * One TLS handshake with [host]:[port] through the client a request
     * uses: connected only to [addresses], trusting what [factory] trusts
     * (null: the platform's own, as for any https address), with the
     * platform's host name check; [mustPresent], when given, must be the
     * server's certificate. No request is written: it connects and
     * disconnects. A refusal by the address pin counts as no answer.
     */
    fun handshake(
        host: String,
        port: Int,
        addresses: List<InetAddress>,
        factory: SSLSocketFactory?,
        mustPresent: X509Certificate?,
        timeoutMs: Int = HANDSHAKE_TIMEOUT_MS
    ): Handshake {
        var connection: HttpsURLConnection? = null
        return try {
            val conn = URL("https://$host:$port/").openConnection(Proxy.NO_PROXY) as HttpsURLConnection
            connection = conn
            conn.sslSocketFactory =
                PinnedAddressSocketFactory(factory ?: conn.sslSocketFactory, addresses, timeoutMs)
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.connect()
            if (mustPresent != null) requireApproved(conn, mustPresent)
            Handshake.VERIFIED
        } catch (e: Exception) {
            if (isTlsFailure(e)) Handshake.REFUSED else Handshake.NO_ANSWER
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * The certificate the server at [host]:[port] presents, noted by a
     * [Recorder] during a handshake that it then fails; null when none came.
     * Made through [handshake], so the server sees the same client greeting
     * as in the other handshakes and, choosing by server name, presents the
     * same certificate.
     */
    fun record(
        host: String,
        port: Int,
        addresses: List<InetAddress>,
        timeoutMs: Int = HANDSHAKE_TIMEOUT_MS
    ): X509Certificate? {
        val recorder = Recorder()
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<TrustManager>(recorder), null)
        val outcome = handshake(host, port, addresses, context.socketFactory, null, timeoutMs)
        // Cannot be VERIFIED: the recorder rejects whatever it is shown.
        if (outcome == Handshake.VERIFIED) return null
        return recorder.certificate
    }

    /** What the check at Save found. */
    sealed class Found {
        /** No https answer: the server is off, elsewhere, not https, or too slow. */
        object NoAnswer : Found()

        /** Android's own check accepts the server: there is nothing to approve. */
        object PlatformTrusted : Found()

        /** Trusting [certificate] alone verifies the server: it can be approved. */
        class Offered(val certificate: X509Certificate) : Found()

        /**
         * Android refuses the server's certificate even as the only one
         * trusted, usually because it does not name the address.
         */
        object Unusable : Found()
    }

    /**
     * The check at Save, for an approvable host reached at [addresses]. Up to
     * three handshakes and no request: Android's own check; if it refuses,
     * one that notes the certificate presented; then one that trusts that
     * certificate alone, so an approval is offered only when it would work
     * and only for a server that holds the certificate's key. [platform]
     * stands in for the platform's own factory in tests.
     */
    fun check(
        host: String,
        port: Int,
        addresses: List<InetAddress>,
        platform: SSLSocketFactory? = null,
        timeoutMs: Int = HANDSHAKE_TIMEOUT_MS
    ): Found = try {
        when (handshake(host, port, addresses, platform, null, timeoutMs)) {
            Handshake.VERIFIED -> Found.PlatformTrusted
            Handshake.NO_ANSWER -> Found.NoAnswer
            Handshake.REFUSED -> {
                val presented = record(host, port, addresses, timeoutMs)
                when {
                    presented == null -> Found.NoAnswer
                    presented.encoded.size > MAX_ENCODED_BYTES -> Found.Unusable
                    else -> when (
                        handshake(host, port, addresses, trustOnly(presented), presented, timeoutMs)
                    ) {
                        Handshake.VERIFIED -> Found.Offered(presented)
                        Handshake.REFUSED -> Found.Unusable
                        Handshake.NO_ANSWER -> Found.NoAnswer
                    }
                }
            }
        }
    } catch (_: Exception) {
        Found.NoAnswer
    }

    /**
     * [check] for [host]:[port] as Save has it. A host that is not
     * [approvable] returns at once, with no lookup and no socket; Settings
     * does not ask for one (EndpointApproval.shouldCheckCertificate).
     * Worker thread.
     */
    fun checkAt(host: String, port: Int): Found {
        val addresses = addressesOf(host)
        if (addresses.isEmpty()) return Found.NoAnswer
        return check(host, port, addresses)
    }

    /** What Save says after the check. */
    enum class Question { NONE, APPROVE, UNUSABLE, NO_ANSWER }

    /**
     * What Save says about [found]. "Could not check" only when the address
     * changed in this Save ([addressChanged]): a Save made away from the
     * server, for some other setting, says nothing, and the first request
     * says what to do.
     */
    fun question(found: Found, addressChanged: Boolean): Question = when (found) {
        Found.PlatformTrusted -> Question.NONE
        is Found.Offered -> Question.APPROVE
        Found.Unusable -> Question.UNUSABLE
        Found.NoAnswer -> if (addressChanged) Question.NO_ANSWER else Question.NONE
    }
}
