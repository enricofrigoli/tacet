package app.tacet.chat.provider.direct

import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.ChatTurn
import app.tacet.chat.provider.Effort
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.Receipt
import app.tacet.chat.provider.Role
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class AnthropicApiTest {

    private val models = AnthropicApi.models(CLAUDE_MODELS, PublicModels.read(PUBLIC_MODELS)).getOrThrow()
    private val opus = models.first()
    private val turns = listOf(ChatTurn(Role.USER, "Hi"), ChatTurn(Role.ASSISTANT, "Hello"), ChatTurn(Role.USER, "More"))
    private val levels = listOf(Effort.LOW, Effort.MEDIUM, Effort.HIGH, Effort.XHIGH, Effort.MAX)

    private fun body(model: DirectModel, effort: Effort?) =
        Json.parseToJsonElement(AnthropicApi.requestBody(ChatRequest(model.info.id, turns, effort), model, showsThinking = true))

    @Test
    fun `reads what each model can do and costs`() {
        assertEquals(ProviderId.ANTHROPIC, opus.info.provider)
        assertEquals("Claude Opus 5.6", opus.info.name)
        assertEquals(levels, opus.info.efforts)
        assertEquals(4.0, opus.info.priceIn!!, 1e-9)
        assertEquals(20.0, opus.info.priceOut!!, 1e-9)
        assertEquals(emptyList<Effort>(), models[1].info.efforts)
        // Without a clear yes, the app does not offer to send images.
        assertEquals(listOf(true, false), models.map { it.info.seesPictures })
    }

    @Test
    fun `offers to turn thinking off only where that works`() {
        val list = CLAUDE_MODELS.replaceFirst("\"disabled\":{\"supported\":false}", "\"disabled\":{\"supported\":true}")
        val model = AnthropicApi.models(list, known = null).getOrThrow().first()
        assertEquals(listOf(Effort.NONE) + levels, model.info.efforts)
        assertEquals(
            Json.parseToJsonElement("""{"model":"claude-opus-5-6","max_tokens":64000,"stream":true,"messages":$MESSAGES,"thinking":{"type":"disabled"}}"""),
            body(model, Effort.NONE),
        )
    }

    @Test
    fun `sends the chat and nothing extra`() {
        assertEquals(
            Json.parseToJsonElement(
                """{"model":"claude-opus-5-6","max_tokens":64000,"stream":true,"messages":$MESSAGES,
                    "thinking":{"type":"adaptive","display":"summarized"},"output_config":{"effort":"xhigh"}}""",
            ),
            body(opus, Effort.XHIGH),
        )
        // This model knows neither levels nor adaptive thinking.
        assertEquals(
            Json.parseToJsonElement("""{"model":"claude-haiku-4-5-20251001","max_tokens":64000,"stream":true,"messages":$MESSAGES}"""),
            body(models[1], Effort.HIGH),
        )
    }

    @Test
    fun `finds the names of the public list`() {
        assertEquals("anthropic/claude-opus-5.6", AnthropicApi.publicId("claude-opus-5-6"))
        assertEquals("anthropic/claude-haiku-4.5", AnthropicApi.publicId("claude-haiku-4-5-20251001"))
        assertEquals("anthropic/claude-fable-5", AnthropicApi.publicId("claude-fable-5"))
    }

    @Test
    fun `reads thinking, text and usage`() {
        val reply = AnthropicReply(opus.price)
        val events = listOf(
            """{"type":"message_start","message":{"id":"msg_1","usage":{"input_tokens":10,"cache_read_input_tokens":1000,"cache_creation_input_tokens":100,"output_tokens":1}}}""",
            """{"type":"ping"}""",
            """{"type":"content_block_start","content_block":{"type":"thinking","thinking":""}}""",
            """{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"One."}}""",
            """{"type":"content_block_delta","delta":{"type":"signature_delta","signature":"abc"}}""",
            """{"type":"content_block_stop"}""",
            """{"type":"content_block_start","content_block":{"type":"thinking","thinking":""}}""",
            """{"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"Two."}}""",
            """{"type":"content_block_start","content_block":{"type":"text","text":""}}""",
            """{"type":"content_block_delta","delta":{"type":"text_delta","text":"Hello"}}""",
            """{"type":"something_new"}""",
            """{"type":"message_delta","delta":{"stop_reason":"max_tokens"},"usage":{"output_tokens":50,"output_tokens_details":{"thinking_tokens":40}}}""",
            """{"type":"message_stop"}""",
        ).flatMap { reply.accept(it) }
        val finished = events.last() as ChatEvent.Finished
        assertEquals(
            listOf(
                ChatEvent.Started(Receipt("Anthropic", generationId = "msg_1")),
                ChatEvent.Thinking("One."), ChatEvent.Thinking("\n\n"), ChatEvent.Thinking("Two."),
                ChatEvent.Text("Hello"),
            ),
            events.dropLast(1),
        )
        // 10 new, 1,000 read from the cache, 100 written to it and 50 out.
        assertEquals(0.00004 + 0.0002 + 0.0005 + 0.001, finished.receipt.cost!!, 1e-12)
        assertEquals(
            Receipt("Anthropic", 1110, 50, null, hitLengthLimit = true, tokensThinking = 40, generationId = "msg_1", isEstimate = true),
            finished.receipt.copy(cost = null),
        )
    }

    @Test
    fun `a refusal is not an answer, and it can cost something`() {
        val reply = AnthropicReply(opus.price)
        reply.accept("""{"type":"message_start","message":{"id":"msg_1","usage":{"input_tokens":1000,"output_tokens":0}}}""")
        reply.accept("""{"type":"message_delta","delta":{"stop_reason":"refusal","stop_details":{"category":"cyber","explanation":"Not this."}},"usage":{"output_tokens":0}}""")
        val failed = reply.accept("""{"type":"message_stop"}""").single() as ChatEvent.Failed
        assertEquals(Problem(Kind.DECLINED, "Not this."), failed.problem)
        assertEquals(0.004, failed.receipt!!.cost!!, 1e-9)
    }

    @Test
    fun `reports errors and a stream that ends too early`() {
        val error = AnthropicReply(null).accept("""{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""")
        assertEquals(Problem(Kind.PROVIDER_DOWN, "Overloaded"), (error.single() as ChatEvent.Failed).problem)
        assertEquals(Problem(Kind.CONNECTION_LOST), AnthropicReply(null).end().problem)
    }

    @Test
    fun `explains errors by their type`() {
        fun kind(status: Int, type: String, details: String = "null") =
            AnthropicApi.problem(status, """{"type":"error","error":{"type":"$type","message":"x","details":$details}}""").kind
        assertEquals(Kind.KEY_REJECTED, kind(401, "authentication_error"))
        assertEquals(Kind.OUT_OF_CREDIT, kind(402, "billing_error"))
        assertEquals(Kind.OUT_OF_CREDIT, kind(429, "rate_limit_error", """{"error_code":"enforced_spend_limit_reached"}"""))
        assertEquals(Kind.RATE_LIMITED, kind(429, "rate_limit_error"))
        assertEquals(Kind.MODEL_NOT_FOUND, kind(404, "not_found_error"))
        assertEquals(Kind.PROVIDER_DOWN, kind(529, "overloaded_error"))
        assertEquals(Kind.NOT_ACCEPTED, kind(400, "invalid_request_error"))
        assertEquals(Problem(Kind.PROVIDER_DOWN), AnthropicApi.problem(502, "<html>Bad gateway</html>"))
        assertEquals(Problem(Kind.UNEXPECTED), AnthropicApi.problem(200, "<html>Log in to this Wi-Fi</html>"))
    }

    private companion object {
        const val MESSAGES =
            """[{"role":"user","content":"Hi"},{"role":"assistant","content":"Hello"},{"role":"user","content":"More"}]"""
    }
}
