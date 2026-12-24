package app.tacet.chat.provider

import app.tacet.chat.provider.Problem.Kind
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** All providers. A provider can be used when it has a key and the settings allow it. */
class Providers(
    private val clients: Map<ProviderId, LlmProvider>,
    /** The last letters of the stored key, or null when there is none. */
    private val keyEndings: suspend (ProviderId) -> String?,
    private val isAllowed: (ProviderId) -> Boolean,
) {
    private val usable = MutableStateFlow(emptySet<ProviderId>())

    /** The models of every provider that can be used. Call [loadModels] after a key or the settings have changed. */
    val models: Flow<Map<ProviderId, ModelList>> = combine(
        usable,
        combine(clients.map { (id, client) -> client.models.map { id to it } }) { it.toMap() },
    ) { ids, lists -> lists.filterKeys { it in ids } }

    suspend fun canUse(provider: ProviderId) = provider in clients && isAllowed(provider) && keyEnding(provider) != null

    suspend fun keyEnding(provider: ProviderId): String? = keyEndings(provider)

    suspend fun loadModels() {
        val ids = clients.keys.filter { canUse(it) }.toSet()
        usable.value = ids
        coroutineScope { ids.forEach { launch { clients.getValue(it).loadModels() } } }
    }

    /** See [LlmProvider.stream]. The settings are checked here too, so nothing gets past them. */
    fun stream(provider: ProviderId, request: ChatRequest): Flow<ChatEvent> = flow {
        if (isAllowed(provider)) {
            emitAll(clients.getValue(provider).stream(request))
        } else {
            emit(ChatEvent.Failed(Problem(Kind.NOT_ALLOWED)))
        }
    }
}
