package app.tacet.chat.provider.direct

import app.tacet.chat.provider.KeyedHttp
import app.tacet.chat.provider.ModelInfo
import app.tacet.chat.provider.integer
import app.tacet.chat.provider.listIn
import app.tacet.chat.provider.number
import app.tacet.chat.provider.objectAt
import app.tacet.chat.provider.objectsAt
import app.tacet.chat.provider.openrouter.isForText
import app.tacet.chat.provider.openrouter.modelInfo
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** What a model costs per token, in dollars. */
internal class Price(
    private val input: Double,
    private val output: Double,
    private val cacheRead: Double = input,
    private val cacheWrite: Double = input,
    /** Prices for long prompts, by the number of tokens above which they apply. */
    private val long: Map<Int, Price> = emptyMap(),
) {
    /** [plain], [read] and [written] together are the whole prompt. */
    fun of(plain: Int, read: Int, written: Int, out: Int): Double {
        val limit = long.keys.filter { plain + read + written > it }.maxOrNull()
        if (limit != null) return long.getValue(limit).of(plain, read, written, out)
        return plain * input + read * cacheRead + written * cacheWrite + out * output
    }
}

internal class PublicModel(val info: ModelInfo, val price: Price?)

/**
 * OpenRouter's public list of models. Anthropic and OpenAI do not say what their models cost, and this list does.
 *
 * The request carries no key and nothing about the user. No chat depends on the list for its privacy.
 */
internal class PublicModels(
    private val http: KeyedHttp,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val loading = Mutex()
    private var models: Map<String, PublicModel>? = null
    private var loadedAt = 0L

    /** The models by their id at OpenRouter, in its order. Null when the list could never be loaded. */
    suspend fun get(): Map<String, PublicModel>? = loading.withLock {
        if (models == null || clock() - loadedAt > MAX_AGE_MS) {
            load()?.let {
                models = it
                loadedAt = clock()
            }
        }
        models
    }

    private suspend fun load(): Map<String, PublicModel>? = try {
        val answer = http.getText("models", apiKey = null)
        if (answer.isSuccessful) withContext(Dispatchers.Default) { read(answer.body) } else null
    } catch (_: IOException) {
        null
    }

    companion object {
        private const val MAX_AGE_MS = 24 * 60 * 60 * 1_000L

        fun read(body: String): Map<String, PublicModel>? = listIn(body)
            ?.filter { it.isForText() }
            ?.mapNotNull { model -> modelInfo(model)?.let { PublicModel(it, price(model.objectAt("pricing"))) } }
            ?.associateBy { it.info.id }

        private fun price(pricing: JsonObject?): Price? {
            val input = pricing?.number("prompt") ?: return null
            return Price(
                input = input,
                output = pricing.number("completion") ?: return null,
                cacheRead = pricing.number("input_cache_read") ?: input,
                cacheWrite = pricing.number("input_cache_write") ?: input,
                long = pricing.objectsAt("overrides").orEmpty()
                    .mapNotNull { long -> long.integer("min_prompt_tokens")?.let { from -> price(long)?.let { from to it } } }
                    .toMap(),
            )
        }
    }
}
