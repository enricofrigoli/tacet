package app.tacet.chat.provider.openrouter

import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.ChatTurn
import app.tacet.chat.provider.KeyCheck
import app.tacet.chat.provider.KeyStatus
import app.tacet.chat.provider.KeyedHttp
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.Receipt
import app.tacet.chat.provider.Role
import app.tacet.chat.provider.TinyServer
import app.tacet.chat.provider.writeHead
import app.tacet.chat.spending.LateCost
import app.tacet.chat.vault.KeyReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenRouterClientTest {

    private val server = TinyServer()
    private val request = ChatRequest("some/model", listOf(ChatTurn(Role.USER, "Hi")))

    private fun client(key: String? = "sk-or-test") =
        OpenRouterClient(KeyedHttp(server.address.toHttpUrl()), KeyReader { key })

    private fun events(key: String? = "sk-or-test") =
        runBlocking { withTimeout(10_000) { client(key).stream(request).toList() } }

    /** Answers the two requests for the lists that come before the first chat. */
    private fun respondWithLists(safetyRetention: Boolean = false) {
        // The two requests run at the same time, so each answer depends on what was asked.
        repeat(2) {
            server.respondTo { request, socket ->
                val body = if ("models/user" in request.line) {
                    """{"data":[{"id":"some/model","architecture":{"input_modalities":["text"],"output_modalities":["text"]}}]}"""
                } else {
                    """{"data":[{"model_id":"some/model","tag":"keeper/us","safety_retention":true},
                        {"model_id":"some/model","tag":"good","safety_retention":$safetyRetention}]}"""
                }
                socket.getOutputStream().writeHead(200, "application/json", null, body)
            }
        }
    }

    private fun skipLists() = repeat(2) { assertTrue(server.nextRequest().line.startsWith("GET ")) }

    @After
    fun stopServer() = server.close()

    @Test
    fun `streams a reply`() {
        respondWithLists()
        server.respond(
            200,
            "text/event-stream",
            """
            : OPENROUTER PROCESSING

            data: {"provider":"Azure","choices":[{"delta":{"reasoning":"Greeting."}}]}

            data: {"provider":"Azure","choices":[{"delta":{"content":"Hel"}}]}

            data: {"provider":"Azure","choices":[{"delta":{"content":"lo"},"finish_reason":"stop"}]}

            data: {"choices":[{"delta":{},"finish_reason":"stop"}],"usage":{"prompt_tokens":3,"completion_tokens":5,"cost":0.001}}

            data: [DONE]


            """.trimIndent(),
        )
        assertEquals(
            listOf(
                ChatEvent.Thinking("Greeting."),
                ChatEvent.Text("Hel"),
                ChatEvent.Text("lo"),
                ChatEvent.Finished(Receipt("Azure", 3, 5, 0.001)),
            ),
            events(),
        )

        skipLists()
        val sent = server.nextRequest()
        assertEquals("POST /api/v1/chat/completions HTTP/1.1", sent.line)
        assertEquals("Bearer sk-or-test", sent.headers["authorization"])
        assertTrue(sent.body.contains("\"zdr\":true"))
        assertTrue(sent.body.contains("\"ignore\":[\"keeper/us\"]"))
        // OpenRouter's optional app-name headers would only add tracking.
        assertFalse(sent.headers.keys.any { it == "http-referer" || it.startsWith("x-") })
    }

    @Test
    fun `sends nothing without a key`() {
        assertEquals(listOf(ChatEvent.Failed(Problem(Kind.NO_USABLE_KEY))), events(key = null))
        assertEquals(0, server.requestCount())
    }

    @Test
    fun `passes on a refusal`() {
        respondWithLists()
        val message = "No endpoints found matching your data policy (Zero data retention)."
        server.respond(404, "application/json", """{"error":{"code":404,"message":"$message"}}""")
        assertEquals(listOf(ChatEvent.Failed(Problem(Kind.NO_ZDR_PROVIDER, message))), events())
    }

    @Test
    fun `treats a success response without a stream as a failure`() {
        respondWithLists()
        server.respond(200, "application/json", """{"error":{"code":502,"message":"Provider failed"}}""")
        assertEquals(listOf(ChatEvent.Failed(Problem(Kind.UNEXPECTED, "Provider failed"))), events())
    }

    @Test
    fun `never carries the key to another host`() {
        respondWithLists()
        TinyServer().use { other ->
            server.respond(302, "text/plain", "", "Location: ${other.address}chat/completions")
            assertEquals(listOf(ChatEvent.Failed(Problem(Kind.UNEXPECTED))), events())
            assertEquals(0, other.requestCount())
        }
    }

    @Test
    fun `keeps the text and reports a connection that drops`() {
        respondWithLists()
        server.respond(
            200,
            "text/event-stream",
            "data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n\ndata: {\"choi",
        )
        assertEquals(
            listOf(ChatEvent.Text("Hel"), ChatEvent.Failed(Problem(Kind.CONNECTION_LOST))),
            events(),
        )
    }

    @Test(timeout = 10_000)
    fun `stopping closes the connection`() {
        respondWithLists()
        val closedByClient = CountDownLatch(1)
        server.respondWith { socket ->
            socket.getOutputStream().writeHead(
                200, "text/event-stream", null, "data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}\n\n",
            )
            // The reply never ends, so this returns only when the client hangs up.
            runCatching { socket.getInputStream().read() }
            closedByClient.countDown()
        }
        val first = runBlocking { client().stream(request).first() }
        assertEquals(ChatEvent.Text("Hel"), first)
        assertTrue(closedByClient.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun `reports a server that cannot be reached`() {
        server.close()
        assertEquals(listOf(ChatEvent.Failed(Problem(Kind.UNREACHABLE))), events())
        assertEquals(
            KeyCheck.Refused(Problem(Kind.UNREACHABLE)),
            runBlocking { client().checkKey("sk-or-test") },
        )
    }

    @Test
    fun `checks a key before it is stored`() {
        server.respond(200, "application/json", """{"data":{"limit":1,"limit_remaining":1}}""")
        assertTrue(runBlocking { client().checkKey("sk-or-candidate") } is KeyCheck.Accepted)
        val sent = server.nextRequest()
        assertEquals("GET /api/v1/key HTTP/1.1", sent.line)
        assertEquals("Bearer sk-or-candidate", sent.headers["authorization"])

        server.respond(401, "application/json", """{"error":{"code":401,"message":"User not found."}}""")
        assertEquals(
            KeyCheck.Refused(Problem(Kind.KEY_REJECTED, "User not found.")),
            runBlocking { client().checkKey("sk-or-candidate") },
        )
    }

    @Test
    fun `sends no chat to a model that only keepers offer`() {
        respondWithLists(safetyRetention = true)
        assertEquals(listOf(ChatEvent.Failed(Problem(Kind.NO_ZDR_PROVIDER))), events())
        skipLists()
        assertEquals(0, server.requestCount())
    }

    @Test
    fun `sends no chat when the lists cannot be loaded or read`() {
        repeat(2) { server.respond(503, "text/plain", "") }
        assertEquals(listOf(ChatEvent.Failed(Problem(Kind.PROVIDER_DOWN))), events())
        repeat(2) { server.respond(200, "application/json", "{}") }
        assertEquals(listOf(ChatEvent.Failed(Problem(Kind.ZDR_UNKNOWN))), events())
        repeat(2) { skipLists() }
        assertEquals(0, server.requestCount())
    }

    @Test
    fun `asks about its own key and a stopped reply`() = runBlocking {
        server.respond(200, "application/json", """{"data":{"usage_daily":0.5}}""")
        assertEquals(KeyCheck.Accepted(KeyStatus(null, null, null, usedToday = 0.5)), client().ownKey())
        assertEquals("GET /api/v1/key HTTP/1.1", server.nextRequest().line)
        server.respond(200, "application/json", """{"data":{"total_cost":0.002}}""")
        assertEquals(LateCost(0.002, null, null, null), client().costOf("gen-1&x"))
        assertEquals("GET /api/v1/generation?id=gen-1%26x HTTP/1.1", server.nextRequest().line)
        server.respond(404, "application/json", "{}")
        assertEquals(null, client().costOf("gen-1"))
        assertEquals(KeyCheck.Refused(Problem(Kind.NO_USABLE_KEY)), client(key = null).ownKey())
    }

    @Test
    fun `loads the lists again when they are old`() {
        var now = 0L
        val client = OpenRouterClient(KeyedHttp(server.address.toHttpUrl()), KeyReader { "sk-or-test" }) { now }
        fun ask() = runBlocking { withTimeout(10_000) { client.stream(request).toList() } }
        respondWithLists()
        server.respond(503, "text/plain", "")
        ask()
        server.respond(503, "text/plain", "")
        ask()
        now += 7 * 60 * 60 * 1_000
        respondWithLists()
        server.respond(503, "text/plain", "")
        ask()
        val lines = List(server.requestCount()) { server.nextRequest().line.substringBefore(' ') }
        assertEquals(listOf("GET", "GET", "POST", "POST", "GET", "GET", "POST"), lines)
    }
}
