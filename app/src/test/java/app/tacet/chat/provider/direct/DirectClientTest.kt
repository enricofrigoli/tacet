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
import app.tacet.chat.provider.Role
import app.tacet.chat.provider.TinyServer
import app.tacet.chat.provider.objectAt
import app.tacet.chat.provider.parse
import app.tacet.chat.provider.text
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs both companies' clients against local servers, with made-up keys. */
class DirectClientTest {

    private val company = TinyServer()
    private val publicList = TinyServer()
    private var now = 0L

    private fun client(api: DirectApi, key: String? = "sk-made-up") = DirectClient(
        api,
        KeyedHttp(company.address.toHttpUrl(), headersOf("anthropic-version", AnthropicApi.VERSION)),
        { key },
        PublicModels(KeyedHttp(publicList.address.toHttpUrl())) { now },
    ) { now }

    private fun DirectClient.ask(model: String, effort: Effort? = null) = runBlocking {
        withTimeout(10_000) { stream(ChatRequest(model, listOf(ChatTurn(Role.USER, "Hi")), effort)).toList() }
    }

    private fun TinyServer.json(body: String, status: Int = 200) = respond(status, "application/json", body)
    private fun TinyServer.events(vararg data: String) =
        respond(200, "text/event-stream", data.joinToString("") { "event: any\ndata: $it\n\n" })

    @After
    fun stopServers() {
        company.close()
        publicList.close()
    }

    @Test
    fun `asks Claude and calculates the cost`() {
        company.json(CLAUDE_MODELS)
        publicList.json(PUBLIC_MODELS)
        company.events(
            """{"type":"message_start","message":{"id":"msg_1","usage":{"input_tokens":10,"output_tokens":1}}}""",
            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hello"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":100}}""",
            """{"type":"message_stop"}""",
        )
        val events = client(AnthropicApi).ask("claude-opus-5-6", Effort.HIGH)
        assertEquals(ChatEvent.Text("Hello"), events[1])
        val receipt = (events.last() as ChatEvent.Finished).receipt
        assertEquals(0.00204, receipt.cost!!, 1e-9)
        assertTrue(receipt.isEstimate)

        val list = company.nextRequest()
        assertEquals("GET /api/v1/models?limit=1000 HTTP/1.1", list.line)
        val chat = company.nextRequest()
        assertEquals("POST /api/v1/messages HTTP/1.1", chat.line)
        for (request in listOf(list, chat)) {
            assertEquals("Bearer sk-made-up", request.headers["authorization"])
            assertEquals("2026-10-21", request.headers["anthropic-version"])
        }
        assertEquals("high", parse(chat.body)!!.objectAt("output_config")!!.text("effort"))
    }

    @Test
    fun `the public list is loaded without a key and only once a day`() {
        val client = client(AnthropicApi)
        repeat(3) { company.json(CLAUDE_MODELS) }
        repeat(2) { publicList.json(PUBLIC_MODELS) }
        runBlocking { client.loadModels() }
        val request = publicList.nextRequest()
        assertNull(request.headers["authorization"])
        assertFalse(request.headers.toString(), request.headers.toString().contains("made-up"))
        assertEquals("", request.body)

        runBlocking { client.loadModels() }
        assertEquals(0, publicList.requestCount())
        now += 25 * 60 * 60 * 1_000L
        runBlocking { client.loadModels() }
        assertEquals(1, publicList.requestCount())
    }

    @Test
    fun `without the public list, Claude has no prices and OpenAI has no models`() {
        company.json(CLAUDE_MODELS)
        publicList.json("Sorry", status = 500)
        val claude = client(AnthropicApi).also { runBlocking { it.loadModels() } }.models.value as ModelList.Loaded
        assertEquals(listOf("claude-opus-5-6", "claude-haiku-4-5-20251001"), claude.models.map { it.id })
        assertNull(claude.models.first().priceIn)

        company.json(OPENAI_MODELS)
        publicList.json("Sorry", status = 500)
        val openAi = client(OpenAiApi).also { runBlocking { it.loadModels() } }
        assertEquals(ModelList.Failed(Problem(Kind.MODELS_UNKNOWN)), openAi.models.value)
    }

    @Test
    fun `asks OpenAI once more without the summary when the account may not see it`() {
        company.json(OPENAI_MODELS)
        publicList.json(PUBLIC_MODELS)
        company.json(
            """{"error":{"message":"Your organization must be verified","type":"invalid_request_error","param":"reasoning.summary"}}""",
            status = 400,
        )
        val answer = arrayOf(
            """{"type":"response.created","response":{"id":"resp_1"}}""",
            """{"type":"response.output_text.delta","item_id":"a","delta":"Hello"}""",
            """{"type":"response.completed","response":{"usage":{"input_tokens":10,"output_tokens":5}}}""",
        )
        repeat(2) { company.events(*answer) }
        val client = client(OpenAiApi)
        repeat(2) {
            val events = client.ask("gpt-6.2-sol")
            assertEquals(3, events.size)
            assertTrue(events.last() is ChatEvent.Finished)
        }
        company.nextRequest()
        val chats = List(3) { company.nextRequest().body }
        // Later questions do not ask for the summary again. Every request forbids storing the reply.
        assertEquals(listOf(true, false, false), chats.map { "summary" in it })
        for (chat in chats) assertTrue(chat, "\"store\":false" in chat)
        assertEquals(0, company.requestCount())
    }

    @Test
    fun `sends no chat without a key, without a list or for an unknown model`() {
        assertEquals(listOf(ChatEvent.Failed(Problem(Kind.NO_USABLE_KEY))), client(AnthropicApi, key = null).ask("claude-opus-5-6"))
        assertEquals(0, company.requestCount())

        company.json("""{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}""", status = 401)
        assertEquals(
            listOf(ChatEvent.Failed(Problem(Kind.KEY_REJECTED, "invalid x-api-key"))),
            client(AnthropicApi).ask("claude-opus-5-6"),
        )
        company.json(CLAUDE_MODELS)
        publicList.json(PUBLIC_MODELS)
        assertEquals(listOf(ChatEvent.Failed(Problem(Kind.MODEL_NOT_FOUND))), client(AnthropicApi).ask("claude-2"))
        repeat(2) { assertTrue(company.nextRequest().line.startsWith("GET ")) }
        assertEquals(0, company.requestCount())
    }

    @Test
    fun `never carries the key to another host`() {
        val other = TinyServer()
        company.respond(307, "text/plain", "", "Location: ${other.address}models")
        val check = runBlocking { client(AnthropicApi).checkKey("sk-made-up") }
        assertTrue(check is KeyCheck.Refused)
        assertEquals(0, other.requestCount())
        other.close()
    }

    @Test
    fun `checks a key before it is stored`() {
        company.json(OPENAI_MODELS)
        company.json("""{"error":{"message":"Incorrect API key","type":"invalid_request_error","code":"invalid_api_key"}}""", status = 401)
        val client = client(OpenAiApi, key = null)
        runBlocking {
            assertEquals(KeyCheck.Accepted(status = null), client.checkKey("sk-new"))
            assertEquals("Bearer sk-new", company.nextRequest().headers["authorization"])
            assertEquals(KeyCheck.Refused(Problem(Kind.KEY_REJECTED, "Incorrect API key")), client.checkKey("sk-new"))
        }
    }
}
