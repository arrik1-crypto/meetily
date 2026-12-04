package com.meetily.mobile

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

/**
 * A TLS server on 127.0.0.1 for EndpointCertificateTest, presenting the
 * identity in [fixture] (a TlsFixtures key store). It counts completed
 * handshakes and the application bytes it read, and answers a complete HTTP
 * request with 200 and a two-byte body. Not a test itself.
 *
 * With [plain] it is an ordinary TCP server instead: [silent] accepts and
 * never writes; otherwise it answers anything with an HTTP line.
 */
class TlsTestServer(
    fixture: String?,
    private val plain: Boolean = false,
    private val silent: Boolean = false
) : Closeable {

    private val server: ServerSocket
    val handshakes = AtomicInteger()
    val appBytes = AtomicLong()
    val accepted = AtomicInteger()
    private val open = AtomicInteger()

    /** The text of the last complete request, "" before one. */
    @Volatile
    var request = ""
        private set

    init {
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        server = if (plain || fixture == null) {
            ServerSocket(0, 50, loopback)
        } else {
            val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            keys.init(TlsFixtures.keyStore(fixture), TlsFixtures.PASSWORD.toCharArray())
            val context = SSLContext.getInstance("TLS")
            context.init(keys.keyManagers, null, null)
            context.serverSocketFactory.createServerSocket(0, 50, loopback) as SSLServerSocket
        }
        val acceptor = Thread {
            while (true) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    return@Thread
                }
                accepted.incrementAndGet()
                open.incrementAndGet()
                val worker = Thread {
                    try {
                        serve(socket)
                    } finally {
                        open.decrementAndGet()
                    }
                }
                worker.isDaemon = true
                worker.start()
            }
        }
        acceptor.isDaemon = true
        acceptor.start()
    }

    val port: Int get() = server.localPort

    private fun serve(socket: Socket) {
        try {
            socket.use { s ->
                s.soTimeout = 3_000
                if (silent) {
                    // Holds the connection and never answers, until the client gives up.
                    while (s.getInputStream().read() >= 0) Unit
                    return
                }
                if (s is SSLSocket) {
                    try {
                        s.startHandshake()
                    } catch (_: Exception) {
                        return
                    }
                    handshakes.incrementAndGet()
                }
                val input = s.getInputStream()
                val buffer = ByteArrayOutputStream()
                val chunk = ByteArray(4096)
                while (true) {
                    val n = input.read(chunk)
                    if (n <= 0) return
                    appBytes.addAndGet(n.toLong())
                    buffer.write(chunk, 0, n)
                    if (plain) {
                        s.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray())
                        return
                    }
                    val text = buffer.toString("UTF-8")
                    val head = text.indexOf("\r\n\r\n")
                    if (head < 0) continue
                    val length = text.substring(0, head).split("\r\n")
                        .firstOrNull { it.lowercase().startsWith("content-length:") }
                        ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
                    if (text.length - head - 4 < length) continue
                    request = text
                    s.getOutputStream().write(
                        "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".toByteArray()
                    )
                    s.getOutputStream().flush()
                    return
                }
            }
        } catch (_: Exception) {
        }
    }

    /**
     * Waits until every connection accepted so far has ended, so the
     * counters are read after the server is done with the client. A client
     * that got any TLS answer was accepted before it could see one.
     */
    fun await(timeoutMs: Long = 10_000) {
        val end = System.currentTimeMillis() + timeoutMs
        while (open.get() > 0 && System.currentTimeMillis() < end) Thread.sleep(10)
        check(open.get() == 0) { "the server still has a connection open" }
    }

    override fun close() {
        try {
            server.close()
        } catch (_: Exception) {
        }
    }
}
