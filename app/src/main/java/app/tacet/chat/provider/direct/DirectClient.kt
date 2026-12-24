package app.tacet.chat.provider.direct

import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.KeyCheck
import app.tacet.chat.provider.KeyedHttp
import app.tacet.chat.provider.LlmProvider
import app.tacet.chat.provider.ModelInfo
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.Problem.Kind
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.ReplyReader
import app.tacet.chat.provider.replyTo
import app.tacet.chat.vault.KeyReader
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A model that a company offers through its own API. */
internal class DirectModel(
    val info: ModelInfo,
    val price: Price?,
    /** The longest reply that a request may ask for. */
    val maxOutput: Int? = null,
    /** Whether the model decides by itself how much to think. */
    val thinks: Boolean = false,
)

/** The JSON that one company understands. */
internal interface DirectApi {
    val chatPath: String

    /** Goes along with `GET models`. */
    val listQuery: List<Pair<String, String>> get() = emptyList()

    /** Reads the answer to `GET models`. [known] is OpenRouter's public list, or null without it. */
    fun models(body: String, known: Map<String, PublicModel>?): Result<List<DirectModel>>
    fun requestBody(request: ChatRequest, model: DirectModel, showsThinking: Boolean): String
    fun replyReader(model: DirectModel, searches: Boolean = false): ReplyReader
    fun problem(status: Int, body: String): Problem

    /**
     * A request that is refused for free after the key was checked. It is needed where anyone can read the list
     * of [models], so that the list says nothing about the key.
     */
    fun keyTest(models: String): String? = null

    /** Whether the company refused only to show the thinking, which it does for accounts it has not verified. */
    fun refusesThinking(status: Int, body: String): Boolean = false

    class NotReadable(val kind: Kind) : Exception()
}

/** Talks to a company that runs the models itself. [ProviderId.privacy] says what it does with prompts. */
internal class DirectClient(
    private val api: DirectApi,
    /** Opens the way to the company. It can fail when the server has to be checked first. */
    private val connect: suspend () -> KeyedHttp,
    private val key: KeyReader,
    /** For companies whose own list says too little. */
    private val publicModels: PublicModels?,
    /** Explains errors that are more than ordinary trouble with the network. */
    private val problemOf: (IOException) -> Problem? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
) : LlmProvider {

    constructor(
        api: DirectApi,
        http: KeyedHttp,
        key: KeyReader,
        publicModels: PublicModels?,
        clock: () -> Long = System::currentTimeMillis,
    ) : this(api, { http }, key, publicModels, clock = clock)

    private val loading = Mutex()
    private var offered: List<DirectModel>? = null
    private var loadedAt = 0L

    /** Becomes false when the company refuses to show the thinking, so that later requests do not ask again. */
    private var showsThinking = true

    private val _models = MutableStateFlow<ModelList>(ModelList.Loading)
    override val models: StateFlow<ModelList> = _models.asStateFlow()

    override suspend fun checkKey(apiKey: String): KeyCheck = try {
        val http = connect()
        val list = http.getText(MODELS, apiKey, *api.listQuery.toTypedArray())
        val test = if (list.isSuccessful) api.keyTest(list.body) else null
        val answer = if (test == null) list else http.postText(api.chatPath, apiKey, test)
        val problem = if (answer.isSuccessful) null else api.problem(answer.status, answer.body)
        // The test itself is never accepted. What counts is that the key was not the reason.
        if (problem == null || (test != null && problem.kind in KEY_IS_FINE)) {
            KeyCheck.Accepted(status = null)
        } else {
            KeyCheck.Refused(problem)
        }
    } catch (e: IOException) {
        KeyCheck.Refused(problemOf(e) ?: Problem(Kind.UNREACHABLE))
    }

    override suspend fun loadModels() {
        val apiKey = key.read()
        if (apiKey == null) {
            _models.value = ModelList.Failed(Problem(Kind.NO_USABLE_KEY))
        } else {
            // Another key can belong to another account.
            showsThinking = true
            loading.withLock { load(apiKey) }
        }
    }

    private suspend fun currentModels(apiKey: String): List<DirectModel>? = loading.withLock {
        offered?.takeIf { clock() - loadedAt < MAX_AGE_MS } ?: load(apiKey)
    }

    private suspend fun load(apiKey: String): List<DirectModel>? {
        val loaded = try {
            val answer = connect().getText(MODELS, apiKey, *api.listQuery.toTypedArray())
            if (answer.isSuccessful) {
                api.models(answer.body, publicModels?.get())
            } else {
                offered = null
                _models.value = ModelList.Failed(api.problem(answer.status, answer.body))
                return null
            }
        } catch (e: IOException) {
            offered = null
            _models.value = ModelList.Failed(problemOf(e) ?: Problem(Kind.UNREACHABLE))
            return null
        }
        offered = loaded.getOrNull()
        loadedAt = clock()
        _models.value = loaded.fold(
            onSuccess = { list -> ModelList.Loaded(list.map { it.info }) },
            onFailure = { ModelList.Failed(Problem((it as? DirectApi.NotReadable)?.kind ?: Kind.UNEXPECTED)) },
        )
        return offered
    }

    override fun stream(request: ChatRequest): Flow<ChatEvent> = flow {
        val apiKey = key.read()
        if (apiKey == null) {
            emit(ChatEvent.Failed(Problem(Kind.NO_USABLE_KEY)))
            return@flow
        }
        val model = currentModels(apiKey)?.find { it.info.id == request.model }
        if (model == null) {
            val failed = models.value as? ModelList.Failed
            emit(ChatEvent.Failed(failed?.problem ?: Problem(Kind.MODEL_NOT_FOUND)))
            return@flow
        }

        fun send(onRefusal: () -> Unit): Flow<ChatEvent> {
            val asksForThinking = showsThinking
            val open = suspend { connect().postJson(api.chatPath, apiKey, api.requestBody(request, model, asksForThinking)) }
            return replyTo(open, api.replyReader(model, searches = request.search != null), problemOf) { status, answer ->
                if (api.refusesThinking(status, answer)) onRefusal()
                api.problem(status, answer)
            }
        }
        var isRefused = false
        send { isRefused = showsThinking }.collect { if (!isRefused) emit(it) }
        if (isRefused) {
            // The model has not seen the question yet, so this asks only once.
            showsThinking = false
            emitAll(send { })
        }
    }

    private companion object {
        const val MODELS = "models"
        val KEY_IS_FINE = setOf(Kind.NOT_ACCEPTED, Kind.OUT_OF_CREDIT, Kind.RATE_LIMITED)
        const val MAX_AGE_MS = 6 * 60 * 60 * 1_000L
    }
}
