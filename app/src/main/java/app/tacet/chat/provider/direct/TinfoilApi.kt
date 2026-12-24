package app.tacet.chat.provider.direct

import app.tacet.chat.provider.ChatCompletionsReply
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.Effort
import app.tacet.chat.provider.ModelInfo
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.addMessages
import app.tacet.chat.provider.chatCompletionsProblem
import app.tacet.chat.provider.flag
import app.tacet.chat.provider.integer
import app.tacet.chat.provider.listIn
import app.tacet.chat.provider.number
import app.tacet.chat.provider.objectAt
import app.tacet.chat.provider.parse
import app.tacet.chat.provider.text
import app.tacet.chat.provider.texts
import java.security.SecureRandom
import java.util.HexFormat
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Headers.Companion.headersOf

/** Tinfoil's Chat Completions format. Requests go only through [TinfoilServer]. */
internal class TinfoilApi(
    /** Separates this app's cached prompts from all others. It is new at every start, as in Tinfoil's own clients. */
    private val cacheSecret: String = HexFormat.of().formatHex(ByteArray(32).also { SecureRandom().nextBytes(it) }),
) : DirectApi {

    override val chatPath = "chat/completions"

    /** Their list needs no key. It has names, prices in US dollars and the levels of thinking. */
    override fun models(body: String, known: Map<String, PublicModel>?): Result<List<DirectModel>> {
        val list = listIn(body) ?: return Result.failure(DirectApi.NotReadable(Kind.UNEXPECTED))
        return Result.success(list.filter { it.text("type") == "chat" }.mapNotNull(::model))
    }

    private fun model(model: JsonObject): DirectModel? {
        val id = model.text("id") ?: return null
        val pricing = model.objectAt("pricing")
        val input = pricing?.number("inputTokenPricePer1M")
        val output = pricing?.number("outputTokenPricePer1M")
        val levels = model.texts("supported_efforts")
        return DirectModel(
            info = ModelInfo(
                provider = ProviderId.TINFOIL,
                id = id,
                name = model.text("name") ?: id,
                contextLength = model.integer("context_window"),
                priceIn = input,
                priceOut = output,
                efforts = Effort.entries.filter { it.name.lowercase() in levels },
                // Tinfoil does not report it.
                defaultEffort = null,
                seesPictures = model.flag("multimodal"),
                canSearch = model.flag("tool_calling"),
            ),
            price = if (input == null || output == null) {
                null
            } else {
                Price(input / MILLION, output / MILLION, (pricing.number("cachedInputTokenPricePer1M") ?: input) / MILLION)
            },
        )
    }

    /** A chat without messages. The server looks at the key first, and nothing in here could cost anything. */
    override fun keyTest(models: String): String? {
        val model = models(models, known = null).getOrNull()?.firstOrNull() ?: return null
        return buildJsonObject {
            put("model", model.info.id)
            put("max_tokens", 0)
            putJsonArray("messages") { }
        }.toString()
    }

    override fun requestBody(request: ChatRequest, model: DirectModel, showsThinking: Boolean) = buildJsonObject {
        put("model", request.model)
        put("stream", true)
        putJsonObject("stream_options") { put("include_usage", true) }
        // Tinfoil refuses a level that the model does not have.
        request.effort?.takeIf { it in model.info.efforts }?.let { put("reasoning_effort", it.name.lowercase()) }
        put("user_cache_secret", cacheSecret)
        request.search?.let { search ->
            putJsonObject("web_search_options") {
                // An address can carry text from the chat. With a document, the model reads only what the search finds,
                // unless the user has named a page.
                if (search.hasDocuments && search.sites.isEmpty()) put("external_web_access", false)
            }
        }
        putJsonArray("messages") { addMessages(request) }
    }.toString()

    override fun replyReader(model: DirectModel, searches: Boolean) = ChatCompletionsReply(
        problemOf = { status, message -> chatCompletionsProblem(status, message) },
        servedBy = "Tinfoil",
        estimate = { plain, read, out -> model.price?.of(plain, read, written = 0, out) },
        costIn = { trailer -> trailer[USAGE]?.let(::costIn) },
        reports = if (searches) TinfoilReports() else null,
        searchPrice = SEARCH_PRICE,
    )

    override fun problem(status: Int, body: String): Problem {
        val error = parse(body)?.objectAt("error")
        return chatCompletionsProblem(status, error?.text("message"), isUsedUp = error?.text("code") == "insufficient_quota")
    }

    companion object {
        /** Asks for the real cost, which arrives in a trailer after the reply, and for reports about a web search. */
        val HEADERS = headersOf("X-Tinfoil-Request-Usage-Metrics", "true", "X-Tinfoil-Events", "web_search")

        /** In dollars, for each reply that searches. */
        private const val SEARCH_PRICE = 0.05

        private const val USAGE = "X-Tinfoil-Usage-Metrics"
        private const val MILLION = 1_000_000.0

        /** Reads `prompt=67,completion=42,...,cost_usd=0.000042`. The cost is missing when Tinfoil does not know it. */
        private fun costIn(usage: String): Double? = usage.split(',')
            .firstOrNull { it.trim().startsWith("cost_usd=") }?.substringAfter('=')?.trim()?.toDoubleOrNull()
            ?.takeIf { it.isFinite() && it >= 0 }
    }
}
