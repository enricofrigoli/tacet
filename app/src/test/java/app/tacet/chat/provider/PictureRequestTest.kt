package app.tacet.chat.provider

import app.tacet.chat.provider.direct.AnthropicApi
import app.tacet.chat.provider.direct.DirectApi
import app.tacet.chat.provider.direct.DirectModel
import app.tacet.chat.provider.direct.OpenAiApi
import app.tacet.chat.provider.direct.TinfoilApi
import app.tacet.chat.provider.openrouter.OpenRouterWire
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** How each provider gets images and instructions. The other tests show that requests without them have nothing extra. */
class PictureRequestTest {

    private val picture = Picture(byteArrayOf(-1, -40, -1, 0))
    private val data = "/9j/AA=="
    private val request = ChatRequest(
        "m",
        listOf(
            ChatTurn(Role.USER, "What is this?", listOf(picture, picture)),
            ChatTurn(Role.ASSISTANT, "A cat"),
            ChatTurn(Role.USER, "", listOf(picture)),
        ),
        instructions = "Be brief.",
    )

    private fun json(text: String) = Json.parseToJsonElement(text)
    private fun DirectApi.body(): JsonObject {
        val model = DirectModel(ModelInfo(ProviderId.OPENAI, "m", "M", null, null, null, emptyList(), null), price = null)
        return json(requestBody(request, model, showsThinking = true)) as JsonObject
    }

    private val chatCompletions: JsonElement = json(
        """[{"role":"system","content":"Be brief."},
            {"role":"user","content":[{"type":"text","text":"What is this?"},
                {"type":"image_url","image_url":{"url":"data:image/jpeg;base64,$data"}},
                {"type":"image_url","image_url":{"url":"data:image/jpeg;base64,$data"}}]},
            {"role":"assistant","content":"A cat"},
            {"role":"user","content":[{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,$data"}}]}]""",
    )

    @Test
    fun `OpenRouter, still with zero data retention`() {
        val body = json(OpenRouterWire.requestBody(request)) as JsonObject
        assertEquals(chatCompletions, body["messages"])
        assertEquals(json("""{"zdr":true,"data_collection":"deny"}"""), body["provider"])
    }

    @Test
    fun `Tinfoil`() = assertEquals(chatCompletions, TinfoilApi().body()["messages"])

    @Test
    fun `Anthropic, with the images first`() {
        val image = """{"type":"image","source":{"type":"base64","media_type":"image/jpeg","data":"$data"}}"""
        val body = AnthropicApi.body()
        assertEquals(json("\"Be brief.\""), body["system"])
        assertEquals(
            json(
                """[{"role":"user","content":[$image,$image,{"type":"text","text":"What is this?"}]},
                    {"role":"assistant","content":"A cat"},{"role":"user","content":[$image]}]""",
            ),
            body["messages"],
        )
    }

    @Test
    fun `OpenAI, still without storing anything`() {
        val image = """{"type":"input_image","image_url":"data:image/jpeg;base64,$data"}"""
        val body = OpenAiApi.body()
        assertEquals(json("\"Be brief.\""), body["instructions"])
        assertEquals(json("false"), body["store"])
        assertEquals(
            json(
                """[{"role":"user","content":[{"type":"input_text","text":"What is this?"},$image,$image]},
                    {"role":"assistant","content":"A cat"},{"role":"user","content":[$image]}]""",
            ),
            body["input"],
        )
    }
}
