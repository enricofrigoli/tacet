package app.tacet.chat.chat

import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.KeyCheck
import app.tacet.chat.provider.LlmProvider
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.Providers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

/** Answers every request with [next]. */
internal class ScriptedProvider : LlmProvider {
    var next: Flow<ChatEvent> = flowOf()
    val requests = mutableListOf<ChatRequest>()
    override suspend fun checkKey(apiKey: String): KeyCheck = error("Not used here")
    override val models = MutableStateFlow<ModelList>(ModelList.Loading)
    override suspend fun loadModels() = Unit
    override fun stream(request: ChatRequest): Flow<ChatEvent> {
        requests += request
        return next
    }
}

/** All providers are answered by [this] one, and all have a key unless [withKey] says otherwise. */
internal fun ScriptedProvider.forAll(withKey: (ProviderId) -> Boolean = { true }) =
    Providers(ProviderId.entries.associateWith { this }, keyEndings = { if (withKey(it)) "1a2b" else null }, isAllowed = { true })

/** Keeps chats in memory. The real store needs Android and is tested in `androidTest`. */
internal class MemoryStore : ChatStore {
    var isBroken = false
    private val logged = mutableListOf<Usage>()
    private val usageOf = mutableMapOf<Long, Usage>()

    /** What temporary chats and saved ones used. */
    val usage: List<Usage> get() = logged + usageOf.values
    override val chats = MutableStateFlow<List<ChatSummary>>(emptyList())
    private val saved = mutableMapOf<Long, SavedChat>()
    private var nextId = 1L

    private fun <T> run(work: () -> T): T {
        if (isBroken) throw StoreException("Broken for this test")
        return work().also { chats.value = saved.values.map { ChatSummary(it.id, it.title, it.id) }.reversed() }
    }

    override suspend fun open() = run {}
    override suspend fun lastChoice() = run { saved.values.lastOrNull()?.choice }
    override suspend fun recentModels() = run { usage.map { it.choice.copy(effort = null) }.reversed().distinct() }
    override suspend fun create(title: String, choice: ModelChoice, instructions: Instructions?, searchesWeb: Boolean) = run {
        nextId++.also { saved[it] = SavedChat(it, title, choice, emptyList(), instructions = instructions, searchesWeb = searchesWeb) }
    }
    override suspend fun load(chatId: Long) = run { saved[chatId] }
    override suspend fun setChoice(chatId: Long, choice: ModelChoice) = run {
        saved[chatId] = saved.getValue(chatId).copy(choice = choice)
    }
    override suspend fun setInstructions(chatId: Long, instructions: Instructions?) = run {
        saved[chatId] = saved.getValue(chatId).copy(instructions = instructions)
    }
    override suspend fun setSearchesWeb(chatId: Long, isOn: Boolean) = run {
        saved[chatId] = saved.getValue(chatId).copy(searchesWeb = isOn)
    }
    override suspend fun setLast(chatId: Long, messageId: Long) = run {
        saved[chatId] = saved.getValue(chatId).copy(last = messageId)
    }
    override suspend fun search(text: String): List<Found> = error("The real store is tested in androidTest")
    override suspend fun add(chatId: Long, message: ChatMessage) = run {
        nextId++.also { id ->
            edit(chatId) { it + message.copy(id = id) }
            saved[chatId] = saved.getValue(chatId).copy(last = id)
        }
    }
    override suspend fun save(message: ChatMessage, usage: Usage?) = run {
        usage?.let { usageOf[message.id] = it }
        for (chatId in saved.keys.toList()) edit(chatId) { list -> list.map { if (it.id == message.id) message else it } }
    }
    override suspend fun remove(messageId: Long) = run {
        for (chatId in saved.keys.toList()) edit(chatId) { list -> list.filter { it.id != messageId } }
    }
    override suspend fun delete(chatId: Long) = run { saved -= chatId }
    override suspend fun deleteOlderThan(time: Long, keep: Set<Long>) = run {
        saved.keys.removeAll { it < time && it !in keep }
        Unit
    }
    override suspend fun log(usage: Usage) = run { logged += usage }
    override suspend fun erase() {
        isBroken = false
        run { saved.clear() }
    }

    private fun edit(chatId: Long, change: (List<ChatMessage>) -> List<ChatMessage>) {
        val chat = saved.getValue(chatId)
        saved[chatId] = chat.copy(messages = change(chat.messages))
    }
}
