package app.tacet.chat.provider

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** What happens to a prompt after the reply, from more to less private. */
enum class Privacy {
    /** The phone checks a proof that nobody can read or keep it, before it sends anything. */
    VERIFIED,

    /** Zero data retention: nobody on the way keeps it. */
    ZDR,

    /** The company keeps it for about 30 days, and longer if it looks like abuse. */
    KEPT_30_DAYS,
}

/** The services that can hold an API key. [host] is the only address that key may be sent to. */
enum class ProviderId(val host: String, val privacy: Privacy) {
    OPENROUTER("openrouter.ai", Privacy.ZDR),

    /** Reached only through `TinfoilServer`, which checks the server first. */
    TINFOIL("inference.tinfoil.sh", Privacy.VERIFIED),
    ANTHROPIC("api.anthropic.com", Privacy.KEPT_30_DAYS),
    OPENAI("api.openai.com", Privacy.KEPT_30_DAYS),
}

/** A service that answers chats. The rest of the app reaches it through [Providers]. */
interface LlmProvider {

    /** Asks the provider about [apiKey]. Nothing is stored. */
    suspend fun checkKey(apiKey: String): KeyCheck

    /** The models that may be used, as far as they are known. */
    val models: StateFlow<ModelList>

    /** Loads [models] again. A failure ends up in there too. */
    suspend fun loadModels()

    /** Sends the chat and emits the reply as it arrives. Cancelling the collector closes the connection. */
    fun stream(request: ChatRequest): Flow<ChatEvent>
}

/** Prices are in dollars per million tokens. They are null when nobody reports them. */
data class ModelInfo(
    val provider: ProviderId,
    val id: String,
    val name: String,
    val contextLength: Int?,
    val priceIn: Double?,
    val priceOut: Double?,
    /** The levels this model accepts, from less to more. Empty when there is nothing to choose. */
    val efforts: List<Effort>,
    val defaultEffort: Effort?,
    /** Whether the model can look at images. Without a clear yes from the provider, it counts as no. */
    val seesPictures: Boolean = false,
    /** Whether the model can search the web. Again, only a clear yes counts. */
    val canSearch: Boolean = false,
)

sealed interface ModelList {
    data object Loading : ModelList

    /** [isAccountStrict] is false when an OpenRouter account would also allow providers that keep prompts. */
    data class Loaded(val models: List<ModelInfo>, val isAccountStrict: Boolean = true) : ModelList
    data class Failed(val problem: Problem) : ModelList
}

enum class Role { USER, ASSISTANT }

data class ChatTurn(val role: Role, val text: String, val pictures: List<Picture> = emptyList())

/** How long a model thinks before it answers. More thinking costs more. */
enum class Effort { NONE, MINIMAL, LOW, MEDIUM, HIGH, XHIGH, MAX }

/** [effort] is null for the model's own default. [instructions] go in front of the chat, where the provider wants them. */
data class ChatRequest(
    val model: String,
    val turns: List<ChatTurn>,
    val effort: Effort? = null,
    val instructions: String? = null,
    /** Null when the web is off. */
    val search: WebSearch? = null,
)

/**
 * A reply is at most one [Started], any number of [Thinking], [Text] and [Web] events, then exactly one
 * [Finished] or [Failed].
 */
sealed interface ChatEvent {
    /** The provider works on the reply, so it may cost something even if it is stopped. */
    data class Started(val receipt: Receipt) : ChatEvent
    data class Thinking(val text: String) : ChatEvent
    data class Text(val text: String) : ChatEvent
    data class Web(val step: WebStep) : ChatEvent
    data class Finished(val receipt: Receipt) : ChatEvent

    /** [receipt] is there when the provider said what the unfinished reply used. */
    data class Failed(val problem: Problem, val receipt: Receipt? = null) : ChatEvent
}

/** What a reply used. A field is null when the provider did not report it. */
data class Receipt(
    val servedBy: String? = null,
    val tokensIn: Int? = null,
    val tokensOut: Int? = null,
    /** In dollars. */
    val cost: Double? = null,
    val hitLengthLimit: Boolean = false,
    /** The part of [tokensOut] that was spent on thinking. */
    val tokensThinking: Int? = null,
    /** The provider's own number for this reply. It can be used to look up the cost later. */
    val generationId: String? = null,
    /** Whether the app calculated [cost] from a price list, because the provider reports only tokens. */
    val isEstimate: Boolean = false,
)

/** Why a request failed. [detail] is the provider's own message, if it sent one. */
data class Problem(val kind: Kind, val detail: String? = null) {
    enum class Kind {
        NO_USABLE_KEY,
        KEY_REJECTED,
        OUT_OF_CREDIT,
        BLOCKED,
        NO_ZDR_PROVIDER,
        ZDR_UNKNOWN,
        MODEL_NOT_FOUND,
        RATE_LIMITED,
        PROVIDER_DOWN,
        UNREACHABLE,
        CONNECTION_LOST,
        INTERRUPTED,

        /** The model or a filter of the company declined to answer. */
        DECLINED,

        /** The provider found something wrong with the request, or a limit was reached. Its own words say what. */
        NOT_ACCEPTED,

        /** The settings do not allow this provider. */
        NOT_ALLOWED,

        /** The server could not prove what it runs, so nothing was sent. */
        NOT_VERIFIED,

        /** The public list with the details of the models is missing. */
        MODELS_UNKNOWN,
        UNEXPECTED,
    }
}

sealed interface KeyCheck {
    /** [status] is null when the provider says nothing about the key's limits. */
    data class Accepted(val status: KeyStatus?) : KeyCheck

    /** A key that can create and delete other keys. It must never be stored on the phone. */
    data object AdminKey : KeyCheck
    data class Refused(val problem: Problem) : KeyCheck
}

/** Amounts are in US dollars. [limit] is null when the key has no spending limit. */
data class KeyStatus(
    val limit: Double?,
    val remaining: Double?,
    val expiresAt: String?,
    /** What the key has spent since midnight, Monday and the first of the month in UTC, from this app or not. */
    val usedToday: Double? = null,
    val usedThisWeek: Double? = null,
    val usedThisMonth: Double? = null,
)
