package app.tacet.chat.provider.openrouter

import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.KeyCheck
import app.tacet.chat.provider.KeyedHttp
import app.tacet.chat.provider.LlmProvider
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.replyTo
import app.tacet.chat.spending.KeyAccount
import app.tacet.chat.spending.LateCost
import app.tacet.chat.vault.KeyReader
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Talks to OpenRouter's Chat Completions API.
 *
 * A chat is sent only to a model on the list of providers with strict zero data retention. Without that list,
 * nothing is sent.
 */
internal class OpenRouterClient(
    private val http: KeyedHttp,
    private val key: KeyReader,
    private val clock: () -> Long = System::currentTimeMillis,
) : LlmProvider, KeyAccount {

    private val loading = Mutex()
    private var catalog: ZdrCatalog? = null
    private var loadedAt = 0L

    private val _models = MutableStateFlow<ModelList>(ModelList.Loading)
    override val models: StateFlow<ModelList> = _models.asStateFlow()

    override suspend fun loadModels() {
        val apiKey = key.read()
        if (apiKey == null) {
            _models.value = ModelList.Failed(Problem(Kind.NO_USABLE_KEY))
        } else {
            loading.withLock { load(apiKey) }
        }
    }

    /** Returns the list, loading it first when it is missing or old. */
    private suspend fun currentCatalog(apiKey: String): ZdrCatalog? = loading.withLock {
        catalog?.takeIf { clock() - loadedAt < MAX_AGE_MS } ?: load(apiKey)
    }

    private suspend fun load(apiKey: String): ZdrCatalog? {
        catalog = null
        val (problem, loaded) = try {
            coroutineScope {
                val userModels = async { http.getText("models/user", apiKey) }
                val zdrEndpoints = async { http.getText("endpoints/zdr", apiKey) }
                read(userModels.await(), zdrEndpoints.await())
            }
        } catch (_: IOException) {
            Problem(Kind.UNREACHABLE) to null
        }
        catalog = loaded
        loadedAt = clock()
        _models.value = if (loaded == null) {
            ModelList.Failed(problem ?: Problem(Kind.ZDR_UNKNOWN))
        } else {
            ModelList.Loaded(loaded.models, loaded.isAccountStrict)
        }
        return loaded
    }

    private suspend fun read(userModels: KeyedHttp.Answer, zdr: KeyedHttp.Answer): Pair<Problem?, ZdrCatalog?> {
        listOf(userModels, zdr).find { !it.isSuccessful }?.let {
            return OpenRouterWire.problemInBody(it.status, it.body) to null
        }
        return null to withContext(Dispatchers.Default) { ZdrCatalog.from(userModels.body, zdr.body) }
    }

    override suspend fun checkKey(apiKey: String): KeyCheck = withContext(Dispatchers.IO) {
        try {
            http.get("key", apiKey).execute().use { response ->
                val body = response.body.string()
                if (response.isSuccessful) {
                    OpenRouterWire.keyCheck(body)
                } else {
                    KeyCheck.Refused(OpenRouterWire.problemInBody(response.code, body))
                }
            }
        } catch (_: IOException) {
            KeyCheck.Refused(Problem(Kind.UNREACHABLE))
        }
    }

    override suspend fun ownKey(): KeyCheck = key.read()?.let { checkKey(it) } ?: KeyCheck.Refused(Problem(Kind.NO_USABLE_KEY))

    override suspend fun costOf(generationId: String): LateCost? = try {
        val answer = key.read()?.let { http.getText("generation", it, "id" to generationId) }
        if (answer?.isSuccessful == true) OpenRouterWire.lateCost(answer.body) else null
    } catch (_: IOException) {
        null
    }

    override fun stream(request: ChatRequest): Flow<ChatEvent> = flow {
        val apiKey = key.read()
        if (apiKey == null) {
            emit(ChatEvent.Failed(Problem(Kind.NO_USABLE_KEY)))
            return@flow
        }
        val catalog = currentCatalog(apiKey)
        if (catalog == null || !catalog.allows(request.model)) {
            val failed = models.value as? ModelList.Failed
            emit(ChatEvent.Failed(failed?.problem ?: Problem(Kind.NO_ZDR_PROVIDER)))
            return@flow
        }
        val open = suspend {
            // With many images, this takes a moment.
            val body = OpenRouterWire.requestBody(request, skip = catalog.keepersOf(request.model))
            http.postJson("chat/completions", apiKey, body)
        }
        emitAll(replyTo(open, OpenRouterReply(), problemIn = OpenRouterWire::problemInBody))
    }

    private companion object {
        const val MAX_AGE_MS = 6 * 60 * 60 * 1_000L
    }
}
