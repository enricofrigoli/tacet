package app.tacet.chat.provider

import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A local HTTP server for tests. It answers each connection with the next queued response. */
internal class TinyServer : AutoCloseable {

    class Request(val line: String, val headers: Map<String, String>, val body: String)

    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val responses = LinkedBlockingQueue<(Request, Socket) -> Unit>()
    private val requests = LinkedBlockingQueue<Request>()

    val address = "http://127.0.0.1:${server.localPort}/api/v1/"

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use {
                    val request = read(it.getInputStream())
                    requests += request
                    responses.poll(5, TimeUnit.SECONDS)?.invoke(request, it)
                }
            }
        }
    }

    fun respond(status: Int, contentType: String, body: String, extraHeader: String? = null) =
        respondWith { socket -> socket.getOutputStream().writeHead(status, contentType, extraHeader, body) }

    fun respondWith(response: (Socket) -> Unit) = respondTo { _, socket -> response(socket) }

    fun respondTo(response: (Request, Socket) -> Unit) {
        responses += response
    }

    fun nextRequest(): Request = requireNotNull(requests.poll(5, TimeUnit.SECONDS)) { "No request arrived" }

    fun requestCount() = requests.size

    override fun close() = server.close()

    private fun read(input: InputStream): Request {
        val head = buildString {
            while (!endsWith("\r\n\r\n")) {
                val byte = input.read()
                if (byte < 0) break
                append(byte.toChar())
            }
        }.trim().lines()
        val headers = head.drop(1).associate {
            it.substringBefore(":").trim().lowercase() to it.substringAfter(":").trim()
        }
        val length = headers["content-length"]?.toInt() ?: 0
        return Request(head.first(), headers, input.readNBytes(length).decodeToString())
    }
}

/** Writes a response head and [body]. The connection closes when the handler returns. */
internal fun OutputStream.writeHead(status: Int, contentType: String, extraHeader: String?, body: String) {
    val head = listOfNotNull(
        "HTTP/1.1 $status Test",
        "Content-Type: $contentType",
        "Connection: close",
        extraHeader,
    )
    write((head.joinToString("\r\n") + "\r\n\r\n" + body).toByteArray())
    flush()
}
