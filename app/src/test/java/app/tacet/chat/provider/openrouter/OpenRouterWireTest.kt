package app.tacet.chat.provider.openrouter

import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.ChatTurn
import app.tacet.chat.provider.Effort
import app.tacet.chat.provider.KeyCheck
import app.tacet.chat.provider.KeyStatus
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.Receipt
import app.tacet.chat.provider.Role
import app.tacet.chat.provider.WebSearch
import app.tacet.chat.provider.WebStep
import app.tacet.chat.spending.LateCost
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class OpenRouterWireTest {

    @Test
    fun `every request requires zero data retention and carries nothing extra`() {
        val request = ChatRequest(
            "some/model",
            listOf(ChatTurn(Role.USER, "Hi \"there\"\n"), ChatTurn(Role.ASSISTANT, "Hello")),
        )
        val expected = """
            {"model":"some/model",
             "messages":[{"role":"user","content":"Hi \"there\"\n"},{"role":"assistant","content":"Hello"}],
             "stream":true,
             "provider":{"zdr":true,"data_collection":"deny"}}
        """
        assertEquals(
            Json.parseToJsonElement(expected).jsonObject,
            Json.parseToJsonElement(OpenRouterWire.requestBody(request)).jsonObject,
        )
    }

    @Test
    fun `a search changes nothing about zero data retention and opens only pages that the user named`() {
        fun body(search: WebSearch) = Json.parseToJsonElement(
            OpenRouterWire.requestBody(ChatRequest("m", listOf(ChatTurn(Role.USER, "Hi")), search = search), skip = listOf("keeper")),
        ).jsonObject
        val searching = """{"type":"openrouter:web_search","parameters":{"engine":"exa","max_results":5,"max_uses":5}}"""
        val plain = body(WebSearch(hasDocuments = true))
        assertEquals(Json.parseToJsonElement("[$searching]"), plain["tools"])
        assertEquals(Json.parseToJsonElement("""{"zdr":true,"data_collection":"deny","ignore":["keeper"]}"""), plain["provider"])
        assertEquals(
            Json.parseToJsonElement(
                """[$searching,{"type":"openrouter:web_fetch",
                    "parameters":{"engine":"openrouter","allowed_domains":["a.example"],"max_uses":5}}]""",
            ),
            body(WebSearch(sites = listOf("a.example")))["tools"],
        )
    }

    @Test
    fun `reads what the model does on the web and what it names as a source`() {
        val reply = OpenRouterReply()
        val events = listOf(
            """{"choices":[{"delta":{"reasoning_details":[{"type":"reasoning.server_tool_call","tool_name":"openrouter:web_search",
                "arguments":"{\"query\":\"bread news\"}","result":"{}"}]}}]}""",
            """{"choices":[{"delta":{"reasoning_details":[{"type":"reasoning.server_tool_call","tool_name":"openrouter:web_fetch",
                "arguments":"{\"url\":\"https://a.example/x\"}"},{"type":"reasoning.server_tool_call","arguments":"not json"}]}}]}""",
            """{"choices":[{"delta":{"content":"New bread.","annotations":[{"type":"url_citation","url_citation":
                {"url":"https://bread.example/1","title":"Bread","content":"...","start_index":0,"end_index":3}},
                {"type":"url_citation","url_citation":{"url":"file:///etc/passwd","title":"Bad"}},{"type":"file"}]}}]}""",
        ).flatMap(reply::accept)
        assertEquals(
            listOf(
                ChatEvent.Web(WebStep(WebStep.Kind.SEARCH, "bread news")),
                ChatEvent.Web(WebStep(WebStep.Kind.OPEN, "https://a.example/x")),
                ChatEvent.Web(WebStep(WebStep.Kind.CITED, "https://bread.example/1", "Bread")),
                ChatEvent.Text("New bread."),
            ),
            events,
        )
    }

    @Test
    fun `reads limit and expiry of a key`() {
        val body = """{"data":{"label":"sk-or-v1-abc...123","limit":1,"limit_remaining":0.75,
            "limit_reset":"monthly","expires_at":"2027-06-30T00:00:00Z","is_management_key":false,
            "is_provisioning_key":false}}"""
        assertEquals(
            KeyCheck.Accepted(KeyStatus(1.0, 0.75, "2027-06-30T00:00:00Z")),
            OpenRouterWire.keyCheck(body),
        )
    }

    @Test
    fun `reads what a key has spent and what a stopped reply cost`() {
        val key = """{"data":{"limit":null,"usage":9.5,"usage_daily":0.25,"usage_weekly":1.5,"usage_monthly":4}}"""
        assertEquals(KeyCheck.Accepted(KeyStatus(null, null, null, 0.25, 1.5, 4.0)), OpenRouterWire.keyCheck(key))
        val reply = """{"data":{"id":"gen-1","total_cost":0.002,"tokens_prompt":9,"native_tokens_prompt":12,
            "native_tokens_completion":34,"native_tokens_reasoning":null,"cancelled":true}}"""
        assertEquals(LateCost(0.002, 12, 34, null), OpenRouterWire.lateCost(reply))
        assertEquals(null, OpenRouterWire.lateCost("""{"error":{"code":404,"message":"Not found"}}"""))
    }

    @Test
    fun `reads a key without limit or expiry`() {
        val body = """{"data":{"limit":null,"limit_remaining":null,"limit_reset":null,"is_management_key":false}}"""
        assertEquals(
            KeyCheck.Accepted(KeyStatus(null, null, null)),
            OpenRouterWire.keyCheck(body),
        )
    }

    @Test
    fun `recognises keys that can manage other keys`() {
        assertEquals(KeyCheck.AdminKey, OpenRouterWire.keyCheck("""{"data":{"is_management_key":true}}"""))
        assertEquals(KeyCheck.AdminKey, OpenRouterWire.keyCheck("""{"data":{"is_provisioning_key":true}}"""))
    }

    @Test
    fun `explains errors by status`() {
        fun kind(status: Int, message: String = "x") =
            OpenRouterWire.problemInBody(status, """{"error":{"code":$status,"message":"$message"}}""").kind

        assertEquals(Kind.KEY_REJECTED, kind(401))
        assertEquals(Kind.OUT_OF_CREDIT, kind(402))
        assertEquals(Kind.BLOCKED, kind(403))
        assertEquals(Kind.RATE_LIMITED, kind(429))
        assertEquals(Kind.PROVIDER_DOWN, kind(503))
        assertEquals(Kind.MODEL_NOT_FOUND, kind(404, "No endpoints found"))
        assertEquals(Kind.MODEL_NOT_FOUND, kind(400, "foo is not a valid model ID"))
        assertEquals(
            Kind.NO_ZDR_PROVIDER,
            kind(404, "No endpoints found matching your data policy (Zero data retention)."),
        )
    }

    @Test
    fun `survives an error body that is not JSON`() {
        assertEquals(Problem(Kind.PROVIDER_DOWN), OpenRouterWire.problemInBody(502, "<html>Bad gateway</html>"))
    }

    @Test
    fun `builds a receipt from the closing chunks`() {
        val reply = OpenRouterReply()
        reply.accept("""{"provider":"Azure","choices":[{"delta":{"content":"Hi"},"finish_reason":null}]}""")
        reply.accept("""{"choices":[{"delta":{"content":""},"finish_reason":"stop"}]}""")
        reply.accept(
            """{"choices":[{"delta":{},"finish_reason":"stop"}],
                "usage":{"prompt_tokens":12,"completion_tokens":34,"cost":0.00042}}""",
        )
        assertEquals(ChatEvent.Finished(Receipt("Azure", 12, 34, 0.00042)), reply.end())
    }

    @Test
    fun `shows thinking once when it arrives in both fields`() {
        val chunk = """{"choices":[{"delta":{"reasoning":"Hmm","content":"",
            "reasoning_details":[{"type":"reasoning.text","text":"Hmm"}]}}]}"""
        assertEquals(listOf(ChatEvent.Thinking("Hmm")), OpenRouterReply().accept(chunk))
    }

    @Test
    fun `falls back to the plain thinking field and ignores encrypted thinking`() {
        val chunk = """{"choices":[{"delta":{"reasoning":"Hmm","content":"Hi",
            "reasoning_details":[{"type":"reasoning.encrypted","data":"xyz"}]}}]}"""
        assertEquals(
            listOf(ChatEvent.Thinking("Hmm"), ChatEvent.Text("Hi")),
            OpenRouterReply().accept(chunk),
        )
    }

    @Test
    fun `reports an error that arrives in the middle of a stream`() {
        val events = OpenRouterReply().accept(
            """{"error":{"code":429,"message":"Slow down"},"choices":[{"delta":{},"finish_reason":"error"}]}""",
        )
        assertEquals(listOf(ChatEvent.Failed(Problem(Kind.RATE_LIMITED, "Slow down"))), events)
    }

    @Test
    fun `marks a reply that hit the length limit`() {
        val reply = OpenRouterReply()
        reply.accept("""{"choices":[{"delta":{"content":"Hi"},"finish_reason":"length"}]}""")
        assertEquals(ChatEvent.Finished(Receipt(hitLengthLimit = true)), reply.end())
    }

    @Test
    fun `a stream without a finish reason was cut off`() {
        val reply = OpenRouterReply()
        reply.accept("""{"choices":[{"delta":{"content":"Hi"}}]}""")
        assertEquals(ChatEvent.Failed(Problem(Kind.CONNECTION_LOST)), reply.end())
    }

    @Test
    fun `sends the chosen thinking effort`() {
        val body = Json.parseToJsonElement(OpenRouterWire.requestBody(ChatRequest("m", emptyList(), Effort.XHIGH)))
        assertEquals(Json.parseToJsonElement("""{"effort":"xhigh"}"""), body.jsonObject["reasoning"])
    }

    @Test
    fun `reports the generation once and repeats it in the receipt`() {
        val reply = OpenRouterReply()
        val first = reply.accept("""{"id":"gen-1","provider":"Azure","choices":[{"delta":{"content":"Hi"}}]}""")
        val started = Receipt(servedBy = "Azure", generationId = "gen-1")
        assertEquals(listOf(ChatEvent.Started(started), ChatEvent.Text("Hi")), first)
        reply.accept(
            """{"id":"gen-1","choices":[{"delta":{},"finish_reason":"stop"}],
                "usage":{"completion_tokens":9,"completion_tokens_details":{"reasoning_tokens":4}}}""",
        )
        val receipt = Receipt("Azure", tokensOut = 9, tokensThinking = 4, generationId = "gen-1")
        assertEquals(ChatEvent.Finished(receipt), reply.end())
    }
}
