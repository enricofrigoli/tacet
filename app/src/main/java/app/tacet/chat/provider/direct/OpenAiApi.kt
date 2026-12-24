package app.tacet.chat.provider.direct

import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.ChatTurn
import app.tacet.chat.provider.Effort
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.Receipt
import app.tacet.chat.provider.ReplyReader
import app.tacet.chat.provider.integer
import app.tacet.chat.provider.listIn
import app.tacet.chat.provider.objectAt
import app.tacet.chat.provider.parse
import app.tacet.chat.provider.roleName
import app.tacet.chat.provider.text
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** OpenAI's Responses API. */
internal object OpenAiApi : DirectApi {

    override val chatPath = "responses"

    /**
     * OpenAI's list has only names, and most of them are not for chats. A model counts when the public list knows
     * it too, because only that one says what it can do.
     */
    override fun models(body: String, known: Map<String, PublicModel>?): Result<List<DirectModel>> {
        val offered = listIn(body)?.mapNotNull { it.text("id") }?.toSet()
            ?: return Result.failure(DirectApi.NotReadable(Kind.UNEXPECTED))
        if (known == null) return Result.failure(DirectApi.NotReadable(Kind.MODELS_UNKNOWN))
        return Result.success(
            known.filterKeys { it.startsWith(PREFIX) && it.removePrefix(PREFIX) in offered }.values.map { model ->
                val info = model.info
                DirectModel(
                    info = info.copy(
                        provider = ProviderId.OPENAI,
                        id = info.id.removePrefix(PREFIX),
                        name = info.name.substringAfter(": "),
                    ),
                    price = model.price,
                    thinks = info.efforts.isNotEmpty(),
                )
            },
        )
    }

    override fun requestBody(request: ChatRequest, model: DirectModel, showsThinking: Boolean) = buildJsonObject {
        put("model", request.model)
        put("stream", true)
        // Not an option on purpose: without this, OpenAI also keeps every reply where its website shows it.
        put("store", false)
        request.instructions?.let { put("instructions", it) }
        putJsonArray("input") {
            for (turn in request.turns) addJsonObject {
                put("role", turn.roleName)
                if (turn.pictures.isEmpty()) put("content", turn.text) else putJsonArray("content") { addParts(turn) }
            }
        }
        if (model.thinks) {
            val effort = request.effort?.takeIf { it in model.info.efforts }
            putJsonObject("reasoning") {
                if (effort != null) put("effort", effort.name.lowercase())
                if (showsThinking && effort != Effort.NONE) put("summary", "auto")
            }
        }
    }.toString()

    private fun JsonArrayBuilder.addParts(turn: ChatTurn) {
        if (turn.text.isNotEmpty()) addJsonObject {
            put("type", "input_text")
            put("text", turn.text)
        }
        for (picture in turn.pictures) addJsonObject {
            put("type", "input_image")
            put("image_url", picture.dataUrl())
        }
    }

    override fun replyReader(model: DirectModel, searches: Boolean) = OpenAiReply(model.price)

    override fun refusesThinking(status: Int, body: String) =
        status == 400 && parse(body)?.objectAt("error")?.text("param") == "reasoning.summary"

    override fun problem(status: Int, body: String): Problem {
        val error = parse(body)?.objectAt("error")
        val code = error?.text("code")
        val message = error?.text("message")
        val kind = when {
            code in USED_UP || error?.text("type") == "insufficient_quota" -> Kind.OUT_OF_CREDIT
            code in DECLINED -> Kind.DECLINED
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

    /** For errors in the middle of a reply, which have no status. */
    fun problem(code: String?, message: String?) = Problem(
        when (code) {
            in USED_UP -> Kind.OUT_OF_CREDIT
            in DECLINED -> Kind.DECLINED
            "rate_limit_exceeded" -> Kind.RATE_LIMITED
            "server_error", "server_is_overloaded" -> Kind.PROVIDER_DOWN
            else -> Kind.UNEXPECTED
        },
        message?.takeIf { it.isNotBlank() },
    )

    private const val PREFIX = "openai/"
    private val USED_UP = setOf(
        "insufficient_quota",
        "credit_balance_exhausted",
        "organization_spend_limit_exceeded",
        "project_spend_limit_exceeded",
        "api_key_spend_limit_exceeded",
        "organization_usage_limit_exceeded",
    )
    private val DECLINED = setOf("invalid_prompt", "misalignment_policy_violation", "content_filter")
}

/** Collects the events of one streamed response. */
internal class OpenAiReply(private val price: Price?) : ReplyReader {
    private var id: String? = null
    private var textPart: String? = null
    private var thinkingPart: String? = null

    override fun accept(data: String): List<ChatEvent> {
        val event = parse(data) ?: return listOf(ChatEvent.Failed(Problem(Kind.UNEXPECTED), receipt(null)))
        val response = event.objectAt("response")
        val delta = event.text("delta").orEmpty()
        return when (event.text("type")) {
            "response.created" -> {
                id = response?.text("id")
                listOf(ChatEvent.Started(Receipt(servedBy = NAME, generationId = id)))
            }
            // A refusal in the model's own words is an answer too.
            "response.output_text.delta", "response.refusal.delta" -> {
                val part = event.text("item_id")
                val gap = if (textPart != null && textPart != part) "\n\n" else ""
                textPart = part
                if (delta.isEmpty()) emptyList() else listOf(ChatEvent.Text(gap + delta))
            }
            "response.reasoning_summary_text.delta" -> {
                val part = "${event.text("item_id")} ${event.text("summary_index")}"
                val gap = if (thinkingPart != null && thinkingPart != part) "\n\n" else ""
                thinkingPart = part
                if (delta.isEmpty()) emptyList() else listOf(ChatEvent.Thinking(gap + delta))
            }
            "response.completed" -> listOf(ChatEvent.Finished(receipt(response)))
            "response.incomplete" -> listOf(incomplete(response))
            "response.failed" -> {
                val error = response?.objectAt("error")
                listOf(ChatEvent.Failed(OpenAiApi.problem(error?.text("code"), error?.text("message")), receipt(response)))
            }
            "error" -> {
                // The documentation shows the fields at the top, other errors have them one level down.
                val error = event.objectAt("error") ?: event
                listOf(ChatEvent.Failed(OpenAiApi.problem(error.text("code"), error.text("message")), receipt(null)))
            }
            else -> emptyList()
        }
    }

    override fun end() = ChatEvent.Failed(Problem(Kind.CONNECTION_LOST), receipt(null))

    private fun incomplete(response: JsonObject?): ChatEvent {
        val reason = response?.objectAt("incomplete_details")?.text("reason")
        return if (reason == "max_output_tokens") {
            ChatEvent.Finished(receipt(response).copy(hitLengthLimit = true))
        } else {
            ChatEvent.Failed(OpenAiApi.problem(reason, message = null), receipt(response))
        }
    }

    private fun receipt(response: JsonObject?): Receipt {
        val usage = response?.objectAt("usage")
        val tokensIn = usage?.integer("input_tokens")
        val tokensOut = usage?.integer("output_tokens")
        val details = usage?.objectAt("input_tokens_details")
        val read = details?.integer("cached_tokens") ?: 0
        val written = details?.integer("cache_write_tokens") ?: 0
        return Receipt(
            servedBy = NAME,
            tokensIn = tokensIn,
            tokensOut = tokensOut,
            cost = if (tokensIn == null || tokensOut == null) {
                null
            } else {
                price?.of(tokensIn - read - written, read, written, tokensOut)
            },
            tokensThinking = usage?.objectAt("output_tokens_details")?.integer("reasoning_tokens"),
            generationId = id,
            isEstimate = true,
        )
    }

    private companion object {
        const val NAME = "OpenAI"
    }
}
