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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiApiTest {

    private val model = OpenAiApi.models(OPENAI_MODELS, PublicModels.read(PUBLIC_MODELS)).getOrThrow().single()

    private fun body(effort: Effort?, showsThinking: Boolean = true) =
        OpenAiApi.requestBody(ChatRequest("gpt-6.2-sol", listOf(ChatTurn(Role.USER, "Hi")), effort), model, showsThinking)

    @Test
    fun `offers only models for chats that both lists know`() {
        assertEquals(ProviderId.OPENAI, model.info.provider)
        assertEquals("gpt-6.2-sol", model.info.id)
        assertEquals("GPT-6.2 Sol", model.info.name)
        assertEquals(Effort.MEDIUM, model.info.defaultEffort)
        // Thinking is mandatory for this one.
        assertFalse(Effort.NONE in model.info.efforts)
        assertTrue(model.info.seesPictures)
    }

    @Test
    fun `every request forbids storing the reply and carries nothing extra`() {
        assertEquals(
            Json.parseToJsonElement(
                """{"model":"gpt-6.2-sol","stream":true,"store":false,"input":[{"role":"user","content":"Hi"}],
                    "reasoning":{"effort":"high","summary":"auto"}}""",
            ),
            Json.parseToJsonElement(body(Effort.HIGH)),
        )
        for (effort in listOf(null) + Effort.entries) for (shows in listOf(true, false)) {
            assertTrue("\"store\":false" in body(effort, shows))
        }
    }

    @Test
    fun `reads thinking, text and usage`() {
        val reply = OpenAiReply(model.price)
        val events = listOf(
            """{"type":"response.created","response":{"id":"resp_1"}}""",
            """{"type":"response.in_progress","response":{"id":"resp_1"}}""",
            """{"type":"response.reasoning_summary_text.delta","item_id":"r","summary_index":0,"delta":"One"}""",
            """{"type":"response.reasoning_summary_text.delta","item_id":"r","summary_index":0,"delta":"."}""",
            """{"type":"response.reasoning_summary_text.delta","item_id":"r","summary_index":1,"delta":"Two."}""",
            """{"type":"response.output_text.delta","item_id":"m","delta":"Hel"}""",
            """{"type":"response.output_text.delta","item_id":"m","delta":"lo"}""",
            """{"type":"response.completed","response":{"id":"resp_1","usage":{"input_tokens":1000,"output_tokens":100,
                "input_tokens_details":{"cached_tokens":400,"cache_write_tokens":100},"output_tokens_details":{"reasoning_tokens":60}}}}""",
        ).flatMap { reply.accept(it) }
        assertEquals("One.\n\nTwo.", events.filterIsInstance<ChatEvent.Thinking>().joinToString("") { it.text })
        assertEquals("Hello", events.filterIsInstance<ChatEvent.Text>().joinToString("") { it.text })
        val receipt = (events.last() as ChatEvent.Finished).receipt
        // 500 new, 400 read from the cache, 100 written to it and 100 out.
        assertEquals(0.001 + 0.00004 + 0.00025 + 0.001, receipt.cost!!, 1e-12)
        assertEquals(
            Receipt("OpenAI", 1000, 100, null, tokensThinking = 60, generationId = "resp_1", isEstimate = true),
            receipt.copy(cost = null),
        )
    }

    @Test
    fun `long prompts cost more`() {
        val price = model.price!!
        assertEquals(272_000 * 0.000002, price.of(272_000, 0, 0, 0), 1e-9)
        assertEquals(300_000 * 0.000004 + 10 * 0.000015, price.of(300_000, 0, 0, 10), 1e-9)
        assertEquals(100_000 * 0.000004 + 200_000 * 0.0000002, price.of(100_000, 200_000, 0, 0), 1e-9)
    }

    @Test
    fun `reports replies that did not finish`() {
        fun last(event: String) = OpenAiReply(model.price).accept(event).single()
        val usage = """"usage":{"input_tokens":1000,"output_tokens":0}"""
        val cut = last("""{"type":"response.incomplete","response":{"incomplete_details":{"reason":"max_output_tokens"},$usage}}""")
        assertTrue((cut as ChatEvent.Finished).receipt.hitLengthLimit)
        val filtered = last("""{"type":"response.incomplete","response":{"incomplete_details":{"reason":"content_filter"},$usage}}""")
        assertEquals(Problem(Kind.DECLINED), (filtered as ChatEvent.Failed).problem)
        assertEquals(0.002, filtered.receipt!!.cost!!, 1e-9)
        val failed = last("""{"type":"response.failed","response":{"error":{"code":"server_error","message":"Oops"}}}""")
        assertEquals(Problem(Kind.PROVIDER_DOWN, "Oops"), (failed as ChatEvent.Failed).problem)
        val error = last("""{"type":"error","code":"rate_limit_exceeded","message":"Slow down"}""")
        assertEquals(Problem(Kind.RATE_LIMITED, "Slow down"), (error as ChatEvent.Failed).problem)
        assertEquals(Problem(Kind.CONNECTION_LOST), OpenAiReply(null).end().problem)
    }

    @Test
    fun `explains errors by their code and status`() {
        fun kind(status: Int, code: String?) =
            OpenAiApi.problem(status, """{"error":{"message":"x","type":"any","code":${code?.let { "\"$it\"" }}}}""").kind
        assertEquals(Kind.KEY_REJECTED, kind(401, "invalid_api_key"))
        assertEquals(Kind.OUT_OF_CREDIT, kind(429, "insufficient_quota"))
        assertEquals(Kind.OUT_OF_CREDIT, kind(429, "project_spend_limit_exceeded"))
        assertEquals(Kind.RATE_LIMITED, kind(429, "rate_limit_exceeded"))
        assertEquals(Kind.BLOCKED, kind(403, "unsupported_country_region_territory"))
        assertEquals(Kind.DECLINED, kind(403, "misalignment_policy_violation"))
        assertEquals(Kind.MODEL_NOT_FOUND, kind(404, "model_not_found"))
        assertEquals(Kind.NOT_ACCEPTED, kind(400, null))
        assertEquals(Problem(Kind.PROVIDER_DOWN), OpenAiApi.problem(503, "Service unavailable"))
    }

    @Test
    fun `recognises only the refusal to show thinking`() {
        fun refuses(status: Int, param: String) = OpenAiApi.refusesThinking(status, """{"error":{"param":"$param"}}""")
        assertTrue(refuses(400, "reasoning.summary"))
        assertFalse(refuses(400, "reasoning.effort"))
        assertFalse(refuses(401, "reasoning.summary"))
    }
}
