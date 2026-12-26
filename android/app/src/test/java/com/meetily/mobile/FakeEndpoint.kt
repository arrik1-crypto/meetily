package com.meetily.mobile

import com.meetily.mobile.data.AppSettings
import com.meetily.mobile.security.EndpointApproval
import com.meetily.mobile.security.EndpointOrigin
import com.meetily.mobile.security.EndpointTrust
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject

/**
 * A plain http AI endpoint on this machine for the tests of what the app
 * sends and what it makes of the answer: counts connections, keeps requests
 * and answers each with [content]. Not a test itself.
 */
class FakeEndpoint(private val content: String = "[]") : Closeable {
    private val server = ServerSocket(0, 50, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
    val connections = AtomicInteger()
    val requests = CopyOnWriteArrayList<String>()
    val address = "http://127.0.0.1:${server.localPort}/v1"

    init {
        Thread {
            while (true) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    return@Thread
                }
                connections.incrementAndGet()
                Thread { answer(socket) }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun answer(socket: Socket) {
        try {
            socket.use { s ->
                s.soTimeout = 10_000
                val read = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = s.getInputStream().read(buffer)
                    if (n < 0) return
                    read.write(buffer, 0, n)
                    val text = read.toString("ISO-8859-1")
                    val head = text.indexOf("\r\n\r\n")
                    val length = Regex("(?i)content-length: *(\\d+)").find(text)?.groupValues?.get(1)?.toInt()
                    if (head > 0 && length != null && text.length >= head + 4 + length) break
                }
                requests.add(read.toString("UTF-8"))
                val body = """{"choices":[{"message":{"content":${JSONObject.quote(content)}}}]}"""
                    .toByteArray(Charsets.UTF_8)
                s.getOutputStream().write(
                    "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\n\r\n".toByteArray() + body
                )
            }
        } catch (_: Exception) {
        }
    }

    /** Settings with this endpoint saved, confirmed and in use, until [close]. */
    fun inUse(): FakeContext {
        val context = FakeContext()
        val origin = EndpointOrigin.parse(address)!!.key
        AppSettings(context).apply {
            useLlm = true
            llmEngine = "endpoint"
            saveEndpoint(
                address, "key", origin, null, "",
                EndpointApproval.Record(origin = origin, httpAck = "loopback")
            )
        }
        EndpointTrust.init(context)
        return context
    }

    override fun close() {
        server.close()
        val field = EndpointTrust::class.java.getDeclaredField("appContext")
        field.isAccessible = true
        field.set(null, null)
    }
}
