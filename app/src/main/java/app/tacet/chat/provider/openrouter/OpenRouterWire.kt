package app.tacet.chat.provider.openrouter

import app.tacet.chat.provider.ChatCompletionsReply
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.KeyCheck
import app.tacet.chat.provider.KeyStatus
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.WebSearch
import app.tacet.chat.provider.addMessages
import app.tacet.chat.provider.flag
import app.tacet.chat.provider.number
import app.tacet.chat.provider.objectAt
import app.tacet.chat.provider.parse
import app.tacet.chat.provider.text
import app.tacet.chat.spending.LateCost
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Translates between the app's types and OpenRouter's JSON. */
internal object OpenRouterWire {

    /** [skip] names the providers that must not get this request. */
    fun requestBody(request: ChatRequest, skip: List<String> = emptyList()): String = buildJsonObject {
        put("model", request.model)
        putJsonArray("messages") { addMessages(request) }
        put("stream", true)
        request.effort?.let { effort -> putJsonObject("reasoning") { put("effort", effort.name.lowercase()) } }
        request.search?.let { search -> putJsonArray("tools") { addSearch(search) } }
        // Not an option on purpose: every OpenRouter request requires zero data retention.
        putJsonObject("provider") {
            put("zdr", true)
            put("data_collection", "deny")
            // The two rules above still allow providers that keep prompts to look for abuse.
            if (skip.isNotEmpty()) putJsonArray("ignore") { skip.forEach { add(it) } }
        }
    }.toString()

    /**
     * The rules below hold for the company that runs the model. The search company is another one, and it gets the words
     * of the search. It is named here, because OpenRouter would otherwise choose one by itself.
     */
    private fun JsonArrayBuilder.addSearch(search: WebSearch) {
        addJsonObject {
            put("type", "openrouter:web_search")
            putJsonObject("parameters") {
                put("engine", "exa")
                put("max_results", 5)
                put("max_uses", MAX_SEARCHES)
            }
        }
        // An address can carry text from the chat, so the model opens pages only where the user has named the server.
        if (search.sites.isNotEmpty()) addJsonObject {
            put("type", "openrouter:web_fetch")
            putJsonObject("parameters") {
                // OpenRouter loads the page itself, without another company.
                put("engine", "openrouter")
                putJsonArray("allowed_domains") { search.sites.forEach { add(it) } }
                put("max_uses", MAX_SEARCHES)
            }
        }
    }

    private const val MAX_SEARCHES = 5

    fun keyCheck(body: String): KeyCheck {
        val key = parse(body)?.objectAt("data")
            ?: return KeyCheck.Refused(Problem(Kind.UNEXPECTED))
        if (key.flag("is_management_key") || key.flag("is_provisioning_key")) return KeyCheck.AdminKey
        return KeyCheck.Accepted(
            KeyStatus(
                limit = key.number("limit"),
                remaining = key.number("limit_remaining"),
                expiresAt = key.text("expires_at"),
                usedToday = key.number("usage_daily"),
                usedThisWeek = key.number("usage_weekly"),
                usedThisMonth = key.number("usage_monthly"),
            ),
        )
    }

    /** Reads what OpenRouter knows about a finished reply. */
    fun lateCost(body: String): LateCost? {
        val reply = parse(body)?.objectAt("data") ?: return null
        return LateCost(
            cost = reply.number("total_cost") ?: return null,
            tokensIn = reply.number("native_tokens_prompt")?.toInt(),
            tokensOut = reply.number("native_tokens_completion")?.toInt(),
            tokensThinking = reply.number("native_tokens_reasoning")?.toInt(),
        )
    }

    /** Reads an error response. [status] is the HTTP status that came with it. */
    fun problemInBody(status: Int, body: String): Problem =
        problem(status, parse(body)?.objectAt("error")?.text("message"))

    fun problem(status: Int, message: String?): Problem {
        val kind = when (status) {
            401 -> Kind.KEY_REJECTED
            402 -> Kind.OUT_OF_CREDIT
            403 -> Kind.BLOCKED
            404 -> if (message.mentions("data policy")) Kind.NO_ZDR_PROVIDER else Kind.MODEL_NOT_FOUND
            429 -> Kind.RATE_LIMITED
            408, in 500..599 -> Kind.PROVIDER_DOWN
            else -> if (message.mentions("not a valid model")) Kind.MODEL_NOT_FOUND else Kind.UNEXPECTED
        }
        return Problem(kind, message?.takeIf { it.isNotBlank() })
    }

    private fun String?.mentions(words: String) = this?.contains(words, ignoreCase = true) == true
}

/** OpenRouter reports the company that answered and the exact cost by itself. */
internal fun OpenRouterReply() = ChatCompletionsReply(OpenRouterWire::problem)
