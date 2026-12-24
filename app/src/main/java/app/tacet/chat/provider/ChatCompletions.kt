package app.tacet.chat.provider

import app.tacet.chat.provider.Problem.Kind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Headers

internal val ChatTurn.roleName get() = if (role == Role.USER) "user" else "assistant"

/** The instructions and the messages of a chat, as `{"role": ..., "content": ...}`. */
internal fun JsonArrayBuilder.addMessages(request: ChatRequest) {
    request.instructions?.let { text ->
        addJsonObject {
            put("role", "system")
            put("content", text)
        }
    }
    for (turn in request.turns) addJsonObject {
        put("role", turn.roleName)
        if (turn.pictures.isEmpty()) {
            put("content", turn.text)
        } else {
            putJsonArray("content") {
                // OpenRouter recommends the text first.
                if (turn.text.isNotEmpty()) addJsonObject {
                    put("type", "text")
                    put("text", turn.text)
                }
                for (picture in turn.pictures) addJsonObject {
                    put("type", "image_url")
                    putJsonObject("image_url") { put("url", picture.dataUrl()) }
                }
            }
        }
    }
}

/** What a status means where a provider has no rules of its own. [isUsedUp] says that its error is about money. */
internal fun chatCompletionsProblem(status: Int, message: String?, isUsedUp: Boolean = false): Problem {
    val kind = when {
        isUsedUp || status == 402 -> Kind.OUT_OF_CREDIT
        status == 401 -> Kind.KEY_REJECTED
        status == 403 -> Kind.BLOCKED
        status == 404 -> Kind.MODEL_NOT_FOUND
        status == 429 -> Kind.RATE_LIMITED
        status == 408 || status in 500..599 -> Kind.PROVIDER_DOWN
        status in 400..499 -> Kind.NOT_ACCEPTED
        else -> Kind.UNEXPECTED
    }
    return Problem(kind, message?.takeIf { it.isNotBlank() })
}

/** Takes the reports about a web search out of the text of a reply. */
internal interface SearchReports {
    /** Text that could be the start of a report is held back until more arrives, or until the [last][isLast] piece. */
    fun read(text: String, isLast: Boolean): Pair<String, List<WebStep>>
}

/** Collects the chunks of one streamed reply in the Chat Completions format, which several providers share. */
internal class ChatCompletionsReply(
    private val problemOf: (status: Int, message: String?) -> Problem,
    /** Who answers, unless the chunks say it. */
    private var servedBy: String? = null,
    /** Calculates the cost for a provider that reports only tokens. `read` counts the tokens from its cache. */
    private val estimate: ((plain: Int, read: Int, out: Int) -> Double?)? = null,
    /** Finds the real cost for a provider that sends it after the reply. It replaces the estimate. */
    private val costIn: ((trailer: Headers) -> Double?)? = null,
    /** For a provider that reports a web search inside the text. */
    private val reports: SearchReports? = null,
    /** What a web search adds to an estimate. */
    private val searchPrice: Double = 0.0,
) : ReplyReader {
    private var hasSearched = false
    private var realCost: Double? = null
    private var usage: JsonObject? = null
    private var finishReason: String? = null
    private var generationId: String? = null

    override fun accept(data: String): List<ChatEvent> {
        val chunk = parse(data)
            ?: return listOf(failed(Problem(Kind.UNEXPECTED)))
        chunk.objectAt("error")?.let { error ->
            // Errors in the middle of a stream arrive with HTTP status 200, so the real one is in here.
            return listOf(failed(problemOf(error.integer("code") ?: 502, error.text("message"))))
        }

        servedBy = chunk.text("provider") ?: servedBy
        usage = chunk.objectAt("usage") ?: usage
        val isFirst = generationId == null
        generationId = generationId ?: chunk.text("id")
        val choice = (chunk["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
        finishReason = choice?.text("finish_reason") ?: finishReason
        val delta = choice?.objectAt("delta")
        return buildList {
            if (isFirst && generationId != null) {
                add(ChatEvent.Started(Receipt(servedBy = servedBy, generationId = generationId)))
            }
            if (delta == null) return@buildList
            thinkingIn(delta)?.let { add(ChatEvent.Thinking(it)) }
            val content = delta.text("content").orEmpty()
            val (text, reported) = reports?.read(content, isLast = finishReason != null) ?: (content to emptyList())
            val steps = reported + webStepsIn(delta)
            if (steps.any { it.kind == WebStep.Kind.SEARCH }) hasSearched = true
            steps.forEach { add(ChatEvent.Web(it)) }
            if (text.isNotEmpty()) add(ChatEvent.Text(text))
        }
    }

    /** The sources of the reply. OpenRouter also puts what the model does on the web next to its thinking. */
    private fun webStepsIn(delta: JsonObject): List<WebStep> {
        val calls = delta.objectsAt("reasoning_details").orEmpty()
            .filter { it.text("type") == "reasoning.server_tool_call" }
            .mapNotNull { call ->
                val arguments = call.text("arguments")?.let(::parse)
                when (call.text("tool_name")) {
                    "openrouter:web_search" -> WebStep.of(WebStep.Kind.SEARCH, arguments?.text("query"))
                    "openrouter:web_fetch" -> WebStep.of(WebStep.Kind.OPEN, arguments?.text("url"))
                    else -> null
                }
            }
        val cited = delta.objectsAt("annotations").orEmpty()
            .filter { it.text("type") == "url_citation" }
            // Some send the fields without the inner object.
            .map { it.objectAt("url_citation") ?: it }
            .mapNotNull { WebStep.of(WebStep.Kind.CITED, it.text("url"), it.text("title")) }
        return calls + cited
    }

    /** A stream that stops without a finish reason was cut off. */
    override fun end(): ChatEvent {
        if (finishReason == null) return failed(Problem(Kind.CONNECTION_LOST))
        return ChatEvent.Finished(receipt())
    }

    override val needsTrailer = costIn != null

    override fun acceptTrailer(trailer: Headers) {
        realCost = costIn?.invoke(trailer)
    }

    private fun failed(problem: Problem) = ChatEvent.Failed(problem, usage?.let { receipt() })

    private fun receipt(): Receipt {
        val tokensIn = usage?.integer("prompt_tokens")
        val tokensOut = usage?.integer("completion_tokens")
        val read = usage?.objectAt("prompt_tokens_details")?.integer("cached_tokens") ?: 0
        return Receipt(
            servedBy = servedBy,
            tokensIn = tokensIn,
            tokensOut = tokensOut,
            cost = realCost ?: when {
                estimate == null -> usage?.number("cost")
                tokensIn == null || tokensOut == null -> null
                else -> estimate(tokensIn - read, read, tokensOut)?.plus(if (hasSearched) searchPrice else 0.0)
            },
            hitLengthLimit = finishReason == "length",
            tokensThinking = usage?.objectAt("completion_tokens_details")?.integer("reasoning_tokens"),
            generationId = generationId,
            isEstimate = estimate != null && realCost == null,
        )
    }

    /**
     * The same thinking text can arrive twice, as `reasoning_details` and as a plain `reasoning`
     * string. The details are the documented form, so the string is only a fallback.
     */
    private fun thinkingIn(delta: JsonObject): String? {
        val details = (delta["reasoning_details"] as? JsonArray).orEmpty()
            .filterIsInstance<JsonObject>()
            .mapNotNull { it.text("text") ?: it.text("summary") }
            .joinToString("")
        return details.ifEmpty { delta.text("reasoning") }?.takeIf { it.isNotEmpty() }
    }
}
