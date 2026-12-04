package com.meetily.mobile

import com.meetily.mobile.TlsFixtures.A
import com.meetily.mobile.TlsFixtures.A2
import com.meetily.mobile.TlsFixtures.B
import com.meetily.mobile.TlsFixtures.LEAF
import com.meetily.mobile.TlsFixtures.NONAME
import com.meetily.mobile.TlsFixtures.NOSAN
import com.meetily.mobile.TlsFixtures.ROOT
import com.meetily.mobile.security.EndpointCertificate
import com.meetily.mobile.security.EndpointCertificate.Found
import com.meetily.mobile.security.EndpointCertificate.Handshake
import com.meetily.mobile.security.EndpointCertificate.Question
import com.meetily.mobile.security.EndpointGuard
import com.meetily.mobile.security.PinnedAddressSocketFactory
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.TrustManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * An approved certificate for the user's own https server: the request goes
 * only to a server that holds that certificate's key, nothing is written to
 * any other, every other address keeps the platform's own check, and the
 * check at Save never trusts what it notes. Real TLS on 127.0.0.1; the host
 * is always named 127.0.0.1, never localhost, which may resolve to ::1.
 *
 * The assertions are on outcomes (refused, nothing written), not on the
 * exception classes a given JDK uses.
 */
class EndpointCertificateTest {

    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    private val pinned = listOf(loopback)
    private val host = "127.0.0.1"

    private fun open(server: TlsTestServer, path: String = "/v1/chat/completions"): HttpsURLConnection =
        URL("https://$host:${server.port}$path").openConnection(Proxy.NO_PROXY) as HttpsURLConnection

    /** As LlmClient prepares a request: a POST with the key, before connect(). */
    private fun asRequest(connection: HttpURLConnection) {
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Authorization", "Bearer secret-key")
    }

    /** connect() must fail as a TLS failure; nothing reaches [server]. */
    private fun assertRefusedWithNothingSent(server: TlsTestServer, connection: HttpsURLConnection) {
        try {
            connection.connect()
            fail("the handshake should have failed")
        } catch (e: Exception) {
            assertTrue("a TLS failure: $e", EndpointCertificate.isTlsFailure(e))
        } finally {
            connection.disconnect()
        }
        server.await()
        assertEquals(0L, server.appBytes.get())
        assertEquals("", server.request)
    }

    // --- The request path ---------------------------------------------------

    @Test(timeout = 20_000)
    fun theApprovedCertificateIsAccepted() {
        TlsTestServer(TlsFixtures.A_P12).use { server ->
            val connection = open(server)
            EndpointCertificate.select(connection, pinned, A)
            asRequest(connection)
            connection.connect()
            EndpointCertificate.requireApproved(connection, A)
            connection.outputStream.use { it.write("{\"model\":\"m\"}".toByteArray()) }
            assertEquals(200, connection.responseCode)
            connection.disconnect()
            server.await()
            assertTrue(server.request.contains("{\"model\":\"m\"}"))
            assertTrue(server.request.contains("Bearer secret-key"))
        }
    }

    @Test(timeout = 20_000)
    fun aDifferentCertificateIsRefusedAndNothingIsSent() {
        // Another server at the address: another self-signed certificate,
        // one issued by an authority, and the approved one's issuer turned around.
        val cases = listOf(
            TlsFixtures.B_P12 to A,
            TlsFixtures.LEAF_P12 to A,
            TlsFixtures.A_P12 to LEAF
        )
        for ((fixture, approved) in cases) {
            TlsTestServer(fixture).use { server ->
                val connection = open(server)
                EndpointCertificate.select(connection, pinned, approved)
                asRequest(connection)
                assertRefusedWithNothingSent(server, connection)
            }
        }
    }

    @Test(timeout = 20_000)
    fun withoutAnApprovalTheRequestKeepsThePlatformsOwnCheck() {
        TlsTestServer(TlsFixtures.A_P12).use { server ->
            // Not pinned (a cloud address with Local-only AI off): untouched.
            val cloud = open(server)
            val before = cloud.sslSocketFactory
            EndpointCertificate.select(cloud, emptyList(), null)
            assertSame(before, cloud.sslSocketFactory)

            // Pinned: the address pin over the platform's factory, as before,
            // and the platform does not know this server's certificate.
            val local = open(server)
            EndpointCertificate.select(local, pinned, null)
            assertTrue(local.sslSocketFactory is PinnedAddressSocketFactory)
            asRequest(local)
            assertRefusedWithNothingSent(server, local)
        }
        // Plain http is left alone.
        val http = URL("http://$host:1/").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        EndpointCertificate.select(http, pinned, null)
    }

    @Test
    fun anApprovedCertificateIsNeverUsedWithoutTheAddressPinOrOverHttp() {
        val unpinned = URL("https://$host:1/").openConnection(Proxy.NO_PROXY) as HttpsURLConnection
        try {
            EndpointCertificate.select(unpinned, emptyList(), A)
            fail("an approved certificate needs checked addresses")
        } catch (_: IllegalArgumentException) {
        }
        val http = URL("http://$host:1/").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try {
            EndpointCertificate.select(http, pinned, A)
            fail("an approved certificate needs https")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test(timeout = 20_000)
    fun onlyThatCertificateItselfIsAccepted() {
        // The approved certificate is the authority that issued the server's:
        // the platform accepts the chain, requireApproved does not.
        TlsTestServer(TlsFixtures.LEAF_P12).use { server ->
            val connection = open(server)
            connection.sslSocketFactory =
                PinnedAddressSocketFactory(EndpointCertificate.trustOnly(ROOT), pinned)
            asRequest(connection)
            connection.connect()
            try {
                EndpointCertificate.requireApproved(connection, ROOT)
                fail("the server's own certificate is not the approved one")
            } catch (e: Exception) {
                assertTrue(EndpointCertificate.isTlsFailure(e))
            } finally {
                connection.disconnect()
            }
            server.await()
            assertEquals(0L, server.appBytes.get())
        }
        // A new certificate with the approved one's name and key.
        TlsTestServer(TlsFixtures.A2_P12).use { server ->
            assertEquals(Handshake.REFUSED, handshakeWith(server, A))
            server.await()
            assertEquals(0L, server.appBytes.get())
        }
    }

    @Test(timeout = 20_000)
    fun theHostNameIsStillChecked() {
        TlsTestServer(TlsFixtures.NONAME_P12).use { server ->
            assertEquals(Handshake.REFUSED, handshakeWith(server, NONAME))
        }
        TlsTestServer(TlsFixtures.NOSAN_P12).use { server ->
            assertEquals(Handshake.REFUSED, handshakeWith(server, NOSAN))
        }
    }

    @Test(timeout = 20_000)
    fun aServerCertificateIssuedByAPrivateAuthorityCanBeApprovedAlone() {
        TlsTestServer(TlsFixtures.LEAF_P12).use { server ->
            assertEquals(Handshake.VERIFIED, handshakeWith(server, LEAF))
        }
    }

    private fun handshakeWith(server: TlsTestServer, approved: java.security.cert.X509Certificate): Handshake =
        EndpointCertificate.handshake(
            host, server.port, pinned, EndpointCertificate.trustOnly(approved), approved
        )

    // --- The check at Save never trusts ---------------------------------------

    @Test
    fun theRecorderRejectsEverything() {
        val recorder = EndpointCertificate.Recorder()
        try {
            recorder.checkServerTrusted(arrayOf(A), "ECDHE_ECDSA")
            fail("the recorder must reject")
        } catch (_: CertificateException) {
        }
        assertEquals(A, recorder.certificate)
        for (chain in listOf(null, emptyArray<java.security.cert.X509Certificate>())) {
            try {
                EndpointCertificate.Recorder().checkServerTrusted(chain, "ECDHE_ECDSA")
                fail("the recorder must reject")
            } catch (_: CertificateException) {
            }
        }
        try {
            recorder.checkClientTrusted(arrayOf(A), "ECDHE_ECDSA")
            fail("the recorder must reject")
        } catch (_: CertificateException) {
        }
        assertEquals(0, recorder.acceptedIssuers.size)
    }

    @Test(timeout = 20_000)
    fun recordingNotesTheCertificateAndCompletesNoHandshake() {
        TlsTestServer(TlsFixtures.A_P12).use { server ->
            assertEquals(A, EndpointCertificate.record(host, server.port, pinned))
            val recorder = EndpointCertificate.Recorder()
            val context = SSLContext.getInstance("TLS")
            context.init(null, arrayOf<TrustManager>(recorder), null)
            assertNotEquals(
                Handshake.VERIFIED,
                EndpointCertificate.handshake(host, server.port, pinned, context.socketFactory, null)
            )
            server.await()
            assertEquals(0, server.handshakes.get())
            assertEquals(0L, server.appBytes.get())
        }
    }

    // --- What the check at Save finds ----------------------------------------

    private fun checkAgainst(
        fixture: String,
        platform: javax.net.ssl.SSLSocketFactory? = null
    ): Found = TlsTestServer(fixture).use { server ->
        val found = EndpointCertificate.check(host, server.port, pinned, platform)
        server.await()
        assertEquals("nothing is written during the check", 0L, server.appBytes.get())
        found
    }

    private fun assertOffered(expected: java.security.cert.X509Certificate, found: Found) {
        assertTrue("offered: $found", found is Found.Offered)
        assertEquals(expected, (found as Found.Offered).certificate)
    }

    @Test(timeout = 60_000)
    fun theCheckOffersOnlyACertificateThatWouldVerifyTheServer() {
        assertOffered(A, checkAgainst(TlsFixtures.A_P12))
        assertOffered(B, checkAgainst(TlsFixtures.B_P12))
        assertOffered(A2, checkAgainst(TlsFixtures.A2_P12))
        assertOffered(LEAF, checkAgainst(TlsFixtures.LEAF_P12))
        // Standing in for a server Android trusts by itself.
        assertSame(
            Found.PlatformTrusted,
            checkAgainst(TlsFixtures.LEAF_P12, EndpointCertificate.trustOnly(ROOT))
        )
        // Not naming the address: approving it would not work.
        assertSame(Found.Unusable, checkAgainst(TlsFixtures.NONAME_P12))
        assertSame(Found.Unusable, checkAgainst(TlsFixtures.NOSAN_P12))
    }

    @Test(timeout = 20_000)
    fun noHttpsAnswerIsNoAnswer() {
        // Something that is not TLS on the port.
        TlsTestServer(null, plain = true).use { server ->
            assertSame(Found.NoAnswer, EndpointCertificate.check(host, server.port, pinned))
        }
        // Nothing on the port.
        val closed = ServerSocket(0, 1, loopback).use { it.localPort }
        assertSame(Found.NoAnswer, EndpointCertificate.check(host, closed, pinned))
        // A server that accepts and never answers.
        TlsTestServer(null, plain = true, silent = true).use { server ->
            assertSame(
                Found.NoAnswer,
                EndpointCertificate.check(host, server.port, pinned, timeoutMs = 300)
            )
        }
    }

    @Test
    fun theCheckIsMadeOnlyForAnApprovableHost() {
        // No lookup and no socket: it returns at once.
        for (name in listOf("api.example.com", "nas.lan", "8.8.8.8", "")) {
            assertSame(Found.NoAnswer, EndpointCertificate.checkAt(name, 443))
        }
    }

    @Test
    fun whatSaveSays() {
        val offered = Found.Offered(A)
        for (changed in listOf(true, false)) {
            assertEquals(Question.NONE, EndpointCertificate.question(Found.PlatformTrusted, changed))
            assertEquals(Question.APPROVE, EndpointCertificate.question(offered, changed))
            assertEquals(Question.UNUSABLE, EndpointCertificate.question(Found.Unusable, changed))
        }
        assertEquals(Question.NO_ANSWER, EndpointCertificate.question(Found.NoAnswer, true))
        assertEquals(Question.NONE, EndpointCertificate.question(Found.NoAnswer, false))
    }

    // --- Who can have one ------------------------------------------------------

    @Test
    fun onlyLocalhostAndPrivateIpLiteralsAreApprovable() {
        for (host in listOf(
            "192.168.1.50", "10.0.0.2", "172.16.0.1", "127.0.0.1", "100.64.0.1",
            "169.254.1.1", "[::1]", "[fd00::1]", "localhost", "LOCALHOST"
        )) {
            assertTrue(host, EndpointCertificate.approvable(host))
        }
        for (host in listOf(
            "8.8.8.8", "100.128.0.1", "api.example.com", "nas.lan", "ollama.local",
            "host.example.ts.net", "localhost.example.com", "[2001:db8::1]", "0.0.0.0", ""
        )) {
            assertFalse(host, EndpointCertificate.approvable(host))
        }
    }

    @Test
    fun theAddressesComeFromTheTextAlone() {
        assertEquals(listOf(InetAddress.getByName("192.168.1.50")), EndpointCertificate.addressesOf("192.168.1.50"))
        assertEquals(listOf(loopback), EndpointCertificate.addressesOf("127.0.0.1"))
        assertEquals(listOf(InetAddress.getByName("fd00::1")), EndpointCertificate.addressesOf("[fd00::1]"))
        val local = EndpointCertificate.addressesOf("localhost")
        assertTrue(local.isNotEmpty() && local.all { it.isLoopbackAddress })
        assertTrue(EndpointCertificate.addressesOf("8.8.8.8").isEmpty())
        assertTrue(EndpointCertificate.addressesOf("nas.lan").isEmpty())
    }

    // --- Stored form and display ---------------------------------------------

    @Test
    fun theStoredFormReadsBackAndNothingElseDoes() {
        assertEquals(A, EndpointCertificate.decode(EndpointCertificate.encode(A)))
        assertEquals(LEAF, EndpointCertificate.decode(EndpointCertificate.encode(LEAF)))
        assertNull(EndpointCertificate.decode(""))
        assertNull(EndpointCertificate.decode("not base64!"))
        assertNull(EndpointCertificate.decode(Base64.getEncoder().encodeToString(ByteArray(200) { 7 })))
        val large = Base64.getEncoder().encodeToString(ByteArray(EndpointCertificate.MAX_ENCODED_BYTES + 1))
        assertNull(EndpointCertificate.decode(large))
        assertFalse(EndpointCertificate.encode(A).contains('\n'))
    }

    @Test
    fun theFingerprintIsSha256InFourLinesOfEightPairs() {
        val shown = EndpointCertificate.fingerprint(A)
        val lines = shown.split('\n')
        assertEquals(4, lines.size)
        val pair = Regex("[0-9A-F]{2}")
        for (line in lines) {
            val pairs = line.split(':')
            assertEquals(8, pairs.size)
            assertTrue(pairs.all { pair.matches(it) })
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(A.encoded)
        val independent = digest.joinToString("") { String.format(java.util.Locale.ROOT, "%02X", it) }
        assertEquals(independent, shown.replace(":", "").replace("\n", ""))
        assertNotEquals(shown, EndpointCertificate.fingerprint(B))
    }

    @Test
    fun tlsFailuresAreToldApart() {
        val handshake = SSLHandshakeException("bad certificate")
        assertTrue(EndpointCertificate.isTlsFailure(handshake))
        assertTrue(
            EndpointCertificate.isTlsFailure(RuntimeException(java.io.IOException(handshake)))
        )
        assertTrue(EndpointCertificate.isTlsFailure(CertificateException("expired")))
        assertFalse(EndpointCertificate.isTlsFailure(ConnectException("refused")))
        assertFalse(EndpointCertificate.isTlsFailure(SocketTimeoutException("timed out")))
        assertFalse(EndpointCertificate.isTlsFailure(EndpointGuard.BlockedEndpointException("pin")))
    }
}
