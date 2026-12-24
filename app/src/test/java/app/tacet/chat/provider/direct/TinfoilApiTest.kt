package app.tacet.chat.provider.direct

import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.ChatTurn
import app.tacet.chat.provider.Effort
import app.tacet.chat.provider.KeyCheck
import app.tacet.chat.provider.KeyedHttp
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.Receipt
import app.tacet.chat.provider.Role
import app.tacet.chat.provider.TinyServer
import app.tacet.chat.provider.WebSearch
import app.tacet.chat.provider.WebStep
import app.tacet.chat.provider.parse
import app.tacet.chat.provider.text
import java.io.IOException
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The check of the real server needs Android, so it is in `TinfoilServerTest`. */
class TinfoilApiTest {

    private val api = TinfoilApi(cacheSecret = "made-up")
    private val models = api.models(TINFOIL_MODELS, known = null).getOrThrow().associateBy { it.info.id }
    private val server = TinyServer()
    private val http = KeyedHttp(server.address.toHttpUrl(), TinfoilApi.HEADERS)
    private var untrusted: IOException? = null
    private val client = DirectClient(
        api, { untrusted?.let { throw it } ?: http }, { "tk_made_up" }, publicModels = null, { Problem(Kind.NOT_VERIFIED) },
    )

    @After
    fun stopServer() = server.close()

    private fun request(model: String, effort: Effort? = null) = ChatRequest(model, listOf(ChatTurn(Role.USER, "Hi")), effort)
    private fun body(model: String, effort: Effort? = null) = api.requestBody(request(model, effort), models.getValue(model), true)
    private fun ask() = runBlocking { withTimeout(20_000) { client.stream(request("gpt-oss-120b")).toList() } }
    private fun check() = runBlocking { withTimeout(20_000) { client.checkKey("tk_typed") } }

    private fun TinyServer.json(body: String, status: Int = 200) = respond(status, "application/json", body)

    /** A streamed reply over a connection that stays open, as the real server sends it. */
    private fun TinyServer.reply(trailer: String?, hasEnd: Boolean = true) = respondWith { socket ->
        val events = listOf(
            """{"id":"c","choices":[{"delta":{"content":"Hello"},"finish_reason":"stop"}]}""",
            """{"id":"c","choices":[],"usage":{"prompt_tokens":1000,"completion_tokens":100}}""",
            "[DONE]",
        ).joinToString("") { "data: $it\n\n" }
        val end = if (hasEnd) "0\r\n" + (trailer?.let { "X-Tinfoil-Usage-Metrics: $it\r\n" } ?: "") + "\r\n" else ""
        socket.getOutputStream().apply {
            write(
                ("HTTP/1.1 200 Test\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n" +
                    "${events.length.toString(16)}\r\n$events\r\n$end").toByteArray(),
            )
            flush()
        }
        if (!hasEnd) runCatching { socket.getInputStream().read() }
    }

    @Test
    fun `offers the models for chats with prices in dollars`() {
        assertEquals(listOf("deepseek-v4-1-flash", "gpt-oss-120b", "llama3-3-70b", "no-price"), models.keys.toList())
        val deepSeek = models.getValue("deepseek-v4-1-flash").info
        assertEquals("DeepSeek V4.1 Flash", deepSeek.name)
        assertEquals(1_048_576, deepSeek.contextLength)
        assertEquals(0.6, deepSeek.priceIn!!, 1e-9)
        assertEquals(1.45, deepSeek.priceOut!!, 1e-9)
        assertEquals(listOf(Effort.NONE, Effort.LOW, Effort.HIGH, Effort.XHIGH, Effort.MAX), deepSeek.efforts)
        assertTrue(models.getValue("llama3-3-70b").info.efforts.isEmpty())
        assertNull(models.getValue("no-price").price)
        assertTrue(api.models("<html>", known = null).isFailure)
        assertEquals(listOf("deepseek-v4-1-flash"), models.values.filter { it.info.seesPictures }.map { it.info.id })
    }

    @Test
    fun `a request carries the chat, the effort and a secret for the cache`() {
        assertEquals(
            Json.parseToJsonElement(
                """{"model":"gpt-oss-120b","stream":true,"stream_options":{"include_usage":true},"reasoning_effort":"low",
                    "user_cache_secret":"made-up","messages":[{"role":"user","content":"Hi"}]}""",
            ),
            Json.parseToJsonElement(body("gpt-oss-120b", Effort.LOW)),
        )
        assertFalse("reasoning_effort" in body("gpt-oss-120b", Effort.MAX))
        assertFalse("reasoning_effort" in body("gpt-oss-120b"))
        fun secret() = parse(TinfoilApi().requestBody(request("gpt-oss-120b"), models.getValue("gpt-oss-120b"), true))!!
            .text("user_cache_secret")!!
        assertEquals(64, secret().length)
        assertNotEquals(secret(), secret())
    }

    @Test
    fun `shows the real cost, which comes after the reply`() {
        server.json(TINFOIL_MODELS)
        server.reply("prompt=1000,completion=100,total=1100,model=gpt-oss-120b,cost_usd=0.000321")
        val events = ask()
        assertEquals(ChatEvent.Text("Hello"), events[1])
        val receipt = (events.last() as ChatEvent.Finished).receipt
        assertEquals(0.000321, receipt.cost!!, 1e-12)
        assertFalse(receipt.isEstimate)
        assertEquals("Tinfoil", receipt.servedBy)
        assertEquals("GET /api/v1/models HTTP/1.1", server.nextRequest().line)
        val chat = server.nextRequest()
        assertEquals("POST /api/v1/chat/completions HTTP/1.1", chat.line)
        assertEquals("Bearer tk_made_up", chat.headers["authorization"])
        assertEquals("true", chat.headers["x-tinfoil-request-usage-metrics"])
        assertEquals("web_search", chat.headers["x-tinfoil-events"])
    }

    @Test
    fun `without the real cost, it is estimated`() {
        val estimate = (1000 * 0.15 + 100 * 0.6) / 1_000_000
        server.json(TINFOIL_MODELS)
        for (trailer in listOf(null, "prompt=1000,completion=100", "cost_usd=NaN", "cost_usd=")) {
            server.reply(trailer)
            val receipt = (ask().last() as ChatEvent.Finished).receipt
            assertEquals(trailer, estimate, receipt.cost!!, 1e-12)
            assertTrue(trailer, receipt.isEstimate)
        }
        // The reply is complete, so a connection that never ends costs only a few seconds.
        server.reply(trailer = null, hasEnd = false)
        assertEquals(estimate, (ask().last() as ChatEvent.Finished).receipt.cost!!, 1e-12)
    }

    @Test
    fun `reads thinking, text and usage, and cached tokens cost less`() {
        val reply = api.replyReader(models.getValue("deepseek-v4-1-flash"))
        val events = listOf(
            """{"id":"c","choices":[{"index":0,"delta":{"role":"assistant","content":""},"finish_reason":null}]}""",
            // The old field repeats the new one. It must not show up twice.
            """{"id":"c","choices":[{"index":0,"delta":{"reasoning":"Hmm","reasoning_content":"Hmm"}}]}""",
            """{"id":"c","choices":[{"index":0,"delta":{"content":"Hello"}}]}""",
            """{"id":"c","choices":[{"index":0,"delta":{"content":""},"finish_reason":"stop"}]}""",
            """{"id":"c","choices":[],"usage":{"prompt_tokens":1000,"completion_tokens":100,
                "prompt_tokens_details":{"cached_tokens":600}}}""",
        ).flatMap(reply::accept)
        val started = ChatEvent.Started(Receipt(servedBy = "Tinfoil", generationId = "c"))
        assertEquals(listOf(started, ChatEvent.Thinking("Hmm"), ChatEvent.Text("Hello")), events)
        val receipt = (reply.end() as ChatEvent.Finished).receipt
        assertEquals((400 * 0.6 + 600 * 0.01 + 100 * 1.45) / 1_000_000, receipt.cost!!, 1e-12)
    }

    @Test
    fun `a reply that breaks off keeps what it used, and an unknown price is not shown as free`() {
        val reply = api.replyReader(models.getValue("gpt-oss-120b"))
        reply.accept("""{"id":"c","choices":[{"delta":{"content":"Hel"}}],"usage":{"prompt_tokens":1000000,"completion_tokens":0}}""")
        val broken = reply.end() as ChatEvent.Failed
        assertEquals(Kind.CONNECTION_LOST, broken.problem.kind)
        assertEquals(0.15, broken.receipt!!.cost!!, 1e-9)
        val failed = reply.accept("""{"error":{"message":"Worker crashed","code":500}}""").single()
        assertEquals(Problem(Kind.PROVIDER_DOWN, "Worker crashed"), (failed as ChatEvent.Failed).problem)

        val free = api.replyReader(models.getValue("no-price"))
        free.accept("""{"id":"c","choices":[{"delta":{"content":"Hi"},"finish_reason":"stop"}],"usage":{"prompt_tokens":5,"completion_tokens":1}}""")
        assertNull((free.end() as ChatEvent.Finished).receipt.cost)
    }

    private fun report(json: String) = "\n<tinfoil-event>$json</tinfoil-event>\n"
    private val searching = report("""{"type":"tinfoil.web_search_call","status":"in_progress","action":{"type":"search","query":"bread news"}}""")
    private val found = report(
        """{"type":"tinfoil.web_search_call","status":"completed","action":{"type":"search","query":"bread news"},
            "sources":[{"url":"https://bread.example/1","title":"Bread"},{"url":"javascript:alert(1)","title":"Bad"}]}""",
    )
    private val opening = report("""{"type":"tinfoil.web_search_call","status":"in_progress","action":{"type":"open_page","url":"https://bread.example/2"}}""")

    @Test
    fun `asks for a search and keeps documents away from addresses`() {
        fun options(search: WebSearch?) =
            parse(api.requestBody(request("gpt-oss-120b").copy(search = search), models.getValue("gpt-oss-120b"), true))!!["web_search_options"]
        assertNull(options(null))
        assertEquals(Json.parseToJsonElement("{}"), options(WebSearch()))
        assertEquals(Json.parseToJsonElement("""{"external_web_access":false}"""), options(WebSearch(hasDocuments = true)))
        assertEquals(Json.parseToJsonElement("{}"), options(WebSearch(sites = listOf("a.example"), hasDocuments = true)))
        assertEquals(listOf("deepseek-v4-1-flash"), models.values.filter { it.info.canSearch }.map { it.info.id })
    }

    @Test
    fun `takes reports about a search out of the text, wherever they are cut`() {
        val whole = "Let me look.$searching$found${opening}Bread is **new**.\nReally. a < b"
        val steps = listOf(
            WebStep(WebStep.Kind.SEARCH, "bread news"),
            WebStep(WebStep.Kind.FOUND, "https://bread.example/1", "Bread"),
            WebStep(WebStep.Kind.OPEN, "https://bread.example/2"),
        )
        for (size in listOf(1, 2, 7, 40, 5_000)) {
            val reports = TinfoilReports()
            val pieces = whole.chunked(size)
            val read = pieces.mapIndexed { i, piece -> reports.read(piece, isLast = i == pieces.lastIndex) }
            assertEquals("$size", "Let me look.Bread is **new**.\nReally. a < b", read.joinToString("") { it.first })
            assertEquals("$size", steps, read.flatMap { it.second })
        }
        // A report that never ends is not shown.
        assertEquals("Hi" to emptyList<WebStep>(), TinfoilReports().read("Hi\n<tinfoil-event>{\"type\"", isLast = true))
    }

    @Test
    fun `a search adds its price to an estimate`() {
        fun costAfter(text: String, searches: Boolean): Double {
            val reply = api.replyReader(models.getValue("gpt-oss-120b"), searches)
            reply.accept("""{"id":"c","choices":[{"delta":{"content":${Json.encodeToString(text)}},"finish_reason":"stop"}],
                "usage":{"prompt_tokens":1000000,"completion_tokens":0}}""")
            return (reply.end() as ChatEvent.Finished).receipt.cost!!
        }
        assertEquals(0.20, costAfter(searching + "Hi", searches = true), 1e-9)
        assertEquals(0.15, costAfter("Hi", searches = true), 1e-9)
        assertEquals(0.15, costAfter(searching + "Hi", searches = false), 1e-9)
    }

    @Test
    fun `sends nothing when the server cannot prove what it runs`() {
        untrusted = IOException("made-up")
        val refused = Problem(Kind.NOT_VERIFIED)
        assertEquals(KeyCheck.Refused(refused), check())
        assertEquals(listOf(ChatEvent.Failed(refused)), ask())
        assertEquals(ModelList.Failed(refused), client.models.value)
        assertEquals(0, server.requestCount())
        // Also when the server was fine while the models were loaded.
        untrusted = null
        server.json(TINFOIL_MODELS)
        runBlocking { client.loadModels() }
        server.nextRequest()
        untrusted = IOException("made-up")
        assertEquals(listOf(ChatEvent.Failed(refused)), ask())
        assertEquals(0, server.requestCount())
    }

    @Test
    fun `checks a key with a request that cannot cost anything`() {
        // The list is public, so it says nothing about the key.
        server.json(TINFOIL_MODELS)
        server.json(REFUSED_KEY, 401)
        assertEquals(KeyCheck.Refused(Problem(Kind.KEY_REJECTED, "Incorrect API key provided.")), check())
        server.nextRequest()
        val test = server.nextRequest()
        assertEquals("Bearer tk_typed", test.headers["authorization"])
        assertEquals("""{"model":"deepseek-v4-1-flash","max_tokens":0,"messages":[]}""", test.body)

        for ((status, isAccepted) in listOf(400 to true, 402 to true, 429 to true, 403 to false, 500 to false)) {
            server.json(TINFOIL_MODELS)
            server.json("""{"error":{"message":"Made up"}}""", status)
            assertEquals("$status", isAccepted, check() is KeyCheck.Accepted)
        }
    }

    @Test
    fun `explains what went wrong`() {
        fun kindOf(status: Int, code: String) = api.problem(status, """{"error":{"message":"m","code":"$code"}}""").kind
        assertEquals(Kind.KEY_REJECTED, api.problem(401, REFUSED_KEY).kind)
        assertEquals(Kind.OUT_OF_CREDIT, kindOf(429, "insufficient_quota"))
        assertEquals(Kind.OUT_OF_CREDIT, kindOf(402, "insufficient_quota"))
        assertEquals(Kind.RATE_LIMITED, kindOf(429, "rate_limit_exceeded"))
        assertEquals(Kind.MODEL_NOT_FOUND, kindOf(404, "model_not_found"))
        assertEquals(Problem(Kind.PROVIDER_DOWN), api.problem(503, "<html>"))
    }

    private companion object {
        /** The real answer to a made-up key. */
        const val REFUSED_KEY = """{"error":{"message":"Incorrect API key provided.","type":"invalid_request_error",
            "param":null,"code":"invalid_api_key"}}"""
    }
}
