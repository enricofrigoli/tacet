package app.tacet.chat.provider.direct

import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.ChatTurn
import app.tacet.chat.provider.Effort
import app.tacet.chat.provider.ModelInfo
import app.tacet.chat.provider.Picture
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
import app.tacet.chat.provider.supports
import app.tacet.chat.provider.text
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Anthropic's Messages API. */
internal object AnthropicApi : DirectApi {

    /** Goes with every request. A newer version can change the format of the answers. */
    const val VERSION = "2026-10-21"

    override val chatPath = "messages"

    /** Anthropic sends 20 models at a time by default. */
    override val listQuery = listOf("limit" to "1000")

    override fun models(body: String, known: Map<String, PublicModel>?): Result<List<DirectModel>> {
        val list = listIn(body) ?: return Result.failure(DirectApi.NotReadable(Kind.UNEXPECTED))
        return Result.success(list.mapNotNull { model(it, known.orEmpty()) })
    }

    private fun model(model: JsonObject, known: Map<String, PublicModel>): DirectModel? {
        val id = model.text("id") ?: return null
        val capabilities = model.objectAt("capabilities")
        val thinking = capabilities?.objectAt("thinking")?.objectAt("types")
        val thinks = thinking.supports("adaptive")
        val public = known[publicId(id)]
        return DirectModel(
            info = ModelInfo(
                provider = ProviderId.ANTHROPIC,
                id = id,
                name = model.text("display_name") ?: id,
                contextLength = model.integer("max_input_tokens"),
                priceIn = public?.info?.priceIn,
                priceOut = public?.info?.priceOut,
                efforts = buildList {
                    // Older models do not think unless they are asked to, so there is nothing to turn off.
                    if (thinks && thinking.supports("disabled")) add(Effort.NONE)
                    addAll(LEVELS.filter { capabilities?.objectAt("effort").supports(it.name.lowercase()) })
                },
                // Anthropic does not report it.
                defaultEffort = null,
                seesPictures = capabilities.supports("image_input"),
            ),
            price = public?.price,
            maxOutput = model.integer("max_tokens"),
            thinks = thinks,
        )
    }

    /** `claude-haiku-4-5-20251001` is `anthropic/claude-haiku-4.5` in the public list. */
    fun publicId(id: String) =
        "anthropic/" + id.replace(Regex("-\\d{8}$"), "").replace(Regex("(\\d)-(\\d+)$"), "$1.$2")

    override fun requestBody(request: ChatRequest, model: DirectModel, showsThinking: Boolean) = buildJsonObject {
        put("model", request.model)
        // Anthropic requires a limit. Thinking counts towards it.
        put("max_tokens", minOf(MAX_TOKENS, model.maxOutput ?: MAX_TOKENS))
        put("stream", true)
        request.instructions?.let { put("system", it) }
        putJsonArray("messages") {
            for (turn in request.turns) addJsonObject {
                put("role", turn.roleName)
                if (turn.pictures.isEmpty()) put("content", turn.text) else putJsonArray("content") { addParts(turn) }
            }
        }
        val effort = request.effort?.takeIf { it in model.info.efforts }
        if (effort == Effort.NONE) {
            putJsonObject("thinking") { put("type", "disabled") }
        } else {
            if (model.thinks) {
                putJsonObject("thinking") {
                    put("type", "adaptive")
                    if (showsThinking) put("display", "summarized")
                }
            }
            if (effort != null) putJsonObject("output_config") { put("effort", effort.name.lowercase()) }
        }
    }.toString()

    /** Claude works best when the images come before the text. */
    private fun JsonArrayBuilder.addParts(turn: ChatTurn) {
        for (picture in turn.pictures) addJsonObject {
            put("type", "image")
            putJsonObject("source") {
                put("type", "base64")
                put("media_type", Picture.TYPE)
                put("data", picture.base64())
            }
        }
        if (turn.text.isNotEmpty()) addJsonObject {
            put("type", "text")
            put("text", turn.text)
        }
    }

    override fun replyReader(model: DirectModel, searches: Boolean) = AnthropicReply(model.price)

    override fun problem(status: Int, body: String): Problem {
        val error = parse(body)?.objectAt("error")
        if (error?.objectAt("details")?.text("error_code") == "enforced_spend_limit_reached") {
            return Problem(Kind.OUT_OF_CREDIT, error.text("message"))
        }
        val type = error?.text("type") ?: when (status) {
            401 -> "authentication_error"
            403 -> "permission_error"
            404 -> "not_found_error"
            429 -> "rate_limit_error"
            in 500..599 -> "api_error"
            else -> null
        }
        return problem(type, error?.text("message"))
    }

    fun problem(type: String?, message: String?) = Problem(
        when (type) {
            "authentication_error" -> Kind.KEY_REJECTED
            "billing_error" -> Kind.OUT_OF_CREDIT
            "permission_error" -> Kind.BLOCKED
            "not_found_error" -> Kind.MODEL_NOT_FOUND
            "rate_limit_error" -> Kind.RATE_LIMITED
            "api_error", "timeout_error", "overloaded_error" -> Kind.PROVIDER_DOWN
            "invalid_request_error", "request_too_large" -> Kind.NOT_ACCEPTED
            else -> Kind.UNEXPECTED
        },
        message?.takeIf { it.isNotBlank() },
    )

    private val LEVELS = listOf(Effort.LOW, Effort.MEDIUM, Effort.HIGH, Effort.XHIGH, Effort.MAX)
    private const val MAX_TOKENS = 64_000
}

/** Collects the events of one streamed message. */
internal class AnthropicReply(private val price: Price?) : ReplyReader {
    private var id: String? = null
    private val usage = mutableMapOf<String, Int>()
    private var tokensThinking: Int? = null
    private var stop: JsonObject? = null
    private var hasThought = false

    override fun accept(data: String): List<ChatEvent> {
        val event = parse(data) ?: return listOf(ChatEvent.Failed(Problem(Kind.UNEXPECTED), receipt()))
        return when (event.text("type")) {
            "message_start" -> {
                val message = event.objectAt("message")
                id = message?.text("id")
                note(message?.objectAt("usage"))
                listOf(ChatEvent.Started(Receipt(servedBy = NAME, generationId = id)))
            }
            "content_block_start" -> {
                // Several blocks of thinking would run into each other without a gap.
                val isThinking = event.objectAt("content_block")?.text("type") == "thinking"
                if (isThinking && hasThought) listOf(ChatEvent.Thinking("\n\n")) else emptyList()
            }
            "content_block_delta" -> listOfNotNull(event.objectAt("delta")?.let { part(it) })
            "message_delta" -> {
                stop = event.objectAt("delta") ?: stop
                note(event.objectAt("usage"))
                emptyList()
            }
            "message_stop" -> listOf(finish())
            "error" -> {
                val error = event.objectAt("error")
                listOf(ChatEvent.Failed(AnthropicApi.problem(error?.text("type"), error?.text("message")), receipt()))
            }
            // The documentation says that new kinds of events can appear at any time.
            else -> emptyList()
        }
    }

    override fun end() = ChatEvent.Failed(Problem(Kind.CONNECTION_LOST), receipt())

    private fun part(delta: JsonObject): ChatEvent? = when (delta.text("type")) {
        "text_delta" -> delta.text("text")?.takeIf { it.isNotEmpty() }?.let { ChatEvent.Text(it) }
        "thinking_delta" -> delta.text("thinking")?.takeIf { it.isNotEmpty() }?.let {
            hasThought = true
            ChatEvent.Thinking(it)
        }
        else -> null
    }

    private fun finish(): ChatEvent = when (stop?.text("stop_reason")) {
        "refusal" -> ChatEvent.Failed(
            Problem(Kind.DECLINED, stop?.objectAt("stop_details")?.text("explanation")),
            receipt(),
        )
        "max_tokens", "model_context_window_exceeded" -> ChatEvent.Finished(receipt().copy(hitLengthLimit = true))
        else -> ChatEvent.Finished(receipt())
    }

    /** The counts in later events replace the earlier ones. An event does not have to repeat all of them. */
    private fun note(counts: JsonObject?) {
        for (name in listOf(IN, READ, WRITTEN, OUT)) counts?.integer(name)?.let { usage[name] = it }
        tokensThinking = counts?.objectAt("output_tokens_details")?.integer("thinking_tokens") ?: tokensThinking
    }

    private fun receipt(): Receipt {
        val (plain, read, written) = listOf(IN, READ, WRITTEN).map { usage[it] ?: 0 }
        val out = usage[OUT]
        val isKnown = IN in usage && out != null
        return Receipt(
            servedBy = NAME,
            tokensIn = if (isKnown) plain + read + written else null,
            tokensOut = out.takeIf { isKnown },
            cost = if (isKnown) price?.of(plain, read, written, out!!) else null,
            tokensThinking = tokensThinking,
            generationId = id,
            isEstimate = true,
        )
    }

    private companion object {
        const val NAME = "Anthropic"
        const val IN = "input_tokens"
        const val READ = "cache_read_input_tokens"
        const val WRITTEN = "cache_creation_input_tokens"
        const val OUT = "output_tokens"
    }
}
