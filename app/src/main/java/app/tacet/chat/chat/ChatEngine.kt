package app.tacet.chat.chat

import app.tacet.chat.document.Document
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.Picture
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.Providers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Holds the open chat and runs the replies.
 *
 * Replies belong to the app and not to a screen, so one can continue while another chat is open. Call
 * everything here from the main thread, which is also where [scope] must run.
 */
class ChatEngine(
    private val providers: Providers,
    private val store: ChatStore,
    private val scope: CoroutineScope,
    /** For each provider, the model to start with. The first one is for the very first chat. */
    private val defaults: Map<ProviderId, ModelChoice>,
) {
    private val defaultChoice = defaults.values.first()

    enum class History { OPENING, READY, UNREADABLE }

    private val _history = MutableStateFlow(History.OPENING)
    val history: StateFlow<History> = _history.asStateFlow()
    val chats: StateFlow<List<ChatSummary>> = store.chats
    val models: Flow<Map<ProviderId, ModelList>> = providers.models

    private val _current = MutableStateFlow(ChatSession(providers, store, defaultChoice))
    val current: StateFlow<ChatSession> = _current.asStateFlow()

    /** The saved chat that is open, or the one to return to while a temporary chat is open. */
    private var regular = _current.value

    private val _temporary = MutableStateFlow<ChatSession?>(null)

    /** The temporary chat, if there is one. It exists only here, so it is gone when the app closes. */
    val temporary: StateFlow<ChatSession?> = _temporary.asStateFlow()

    private val replies = mutableMapOf<ChatSession, Job>()
    private val _replying = MutableStateFlow<Set<ChatSession>>(emptySet())

    /** The chats that are waiting for a reply or receiving one. */
    val replying: StateFlow<Set<ChatSession>> = _replying.asStateFlow()

    suspend fun openHistory() {
        _history.value = History.OPENING
        _history.value = try {
            store.open()
            val choice = store.lastChoice() ?: defaultChoice
            // A tap on a notification may have opened a chat in the meantime. A temporary chat must stay temporary.
            if (current.value.id == null && !current.value.isTemporary) startNew(choice)
            History.READY
        } catch (_: StoreException) {
            History.UNREADABLE
        }
    }

    /**
     * Deletes all chats, readable or not, and starts again with an empty history.
     *
     * [eraseMore] runs in between, when no reply is running and nothing uses the encryption key.
     */
    suspend fun eraseHistory(eraseMore: suspend () -> Unit = {}) {
        stopAll()
        try {
            store.erase()
        } catch (_: StoreException) {
            // Opening it again shows whether that is a problem.
        }
        eraseMore()
        closeTemporary()
        startNew(defaultChoice)
        openHistory()
    }

    /** Call this after a key or the settings have changed, too. */
    suspend fun loadModels() {
        chooseUsable()
        providers.loadModels()
    }

    /** Gives an empty chat a model that can answer, when its own provider has no key. */
    private suspend fun chooseUsable() {
        val chat = current.value
        if (chat.messages.value.isNotEmpty() || providers.canUse(chat.choice.value.provider)) return
        defaults.keys.find { providers.canUse(it) }?.let { chat.choose(defaults.getValue(it)) }
    }

    suspend fun recentModels(): List<ModelChoice> = try {
        store.recentModels()
    } catch (_: StoreException) {
        emptyList()
    }

    fun startNew(choice: ModelChoice = current.value.choice.value) {
        show(ChatSession(providers, store, choice))
        scope.launch { chooseUsable() }
    }

    /** Switches between the temporary chat and the saved one. Both stay, and so do their replies. */
    fun showTemporary(isOn: Boolean) {
        if (isOn) show(temporary.value ?: newTemporary()) else show(regular)
    }

    /** Replaces the temporary chat with an empty one. */
    fun startNewTemporary() {
        val new = newTemporary()
        closeTemporary()
        show(new)
    }

    /** Forgets the temporary chat. Nobody could read the rest of its reply, so that stops too. */
    fun closeTemporary() {
        val chat = temporary.value ?: return
        _temporary.value = null
        replies[chat]?.cancel()
        if (current.value === chat) show(regular)
    }

    private fun newTemporary() =
        ChatSession(providers, TemporaryRecord(store::log), current.value.choice.value, isTemporary = true)

    private fun show(chat: ChatSession) {
        if (chat.isTemporary) _temporary.value = chat else regular = chat
        _current.value = chat
    }

    /** Opens a saved chat. When [at] names one of its messages, the branch with that message is shown. */
    suspend fun open(chatId: Long, at: Long? = null) {
        // A chat that is receiving a reply is newer in memory than on disk.
        val running = (replies.keys + listOfNotNull(temporary.value)).find { it.id == chatId }
        try {
            val chat = running ?: store.load(chatId)?.let { ChatSession(providers, store, it.choice, it) } ?: return
            val isHidden = chat.tree.value.all.any { it.id == at } && chat.messages.value.none { it.id == at }
            if (at != null && isHidden && chat !in replies) chat.show(at)
            show(chat)
        } catch (_: StoreException) {
            _history.value = History.UNREADABLE
        }
    }

    /** [onNotSaved] is called when the phone could not save the question. Nothing is sent then. */
    fun send(
        text: String, pictures: List<Picture> = emptyList(), documents: List<Document> = emptyList(), onNotSaved: () -> Unit,
    ) {
        val session = current.value
        run(session) { if (session.ask(text, pictures, documents)) session.answer() else onNotSaved() }
    }

    /** Sends [question] again in other words. */
    fun edit(
        question: ChatMessage, text: String, pictures: List<Picture>, documents: List<Document>, onNotSaved: () -> Unit,
    ) {
        val session = current.value
        run(session) { if (session.edit(question, text, pictures, documents)) session.answer() else onNotSaved() }
    }

    fun retry(reply: ChatMessage) {
        val session = current.value
        run(session) { session.retry(reply) }
    }

    /** Shows another version of a message. A running reply belongs to the branch on the screen, so that one stays. */
    fun showVersion(id: Long) {
        val session = current.value
        if (session !in replies) scope.launch { session.show(id) }
    }

    /** Returns nothing when the chats cannot be read. */
    suspend fun search(text: String): List<Found> = try {
        store.search(text)
    } catch (_: StoreException) {
        emptyList()
    }

    fun stop() {
        replies[current.value]?.cancel()
    }

    suspend fun stopAll() {
        replies.values.toList().forEach { it.cancelAndJoin() }
    }

    suspend fun delete(chatId: Long) {
        replies.entries.find { it.key.id == chatId }?.value?.cancelAndJoin()
        try {
            store.delete(chatId)
        } catch (_: StoreException) {
            // The chat stays in the list, so the user can see that it is still there.
            return
        }
        if (regular.id == chatId) {
            val isOpen = current.value === regular
            regular = ChatSession(providers, store, regular.choice.value)
            if (isOpen) show(regular)
        }
    }

    /** Deletes chats without a new message since [time]. The open chat and running replies stay. */
    suspend fun deleteOlderThan(time: Long) {
        val inUse = (replies.keys + regular).mapNotNull { it.id }.toSet()
        try {
            store.deleteOlderThan(time, keep = inUse)
        } catch (_: StoreException) {
            // They stay in the list and are deleted the next time.
        }
    }

    private fun run(session: ChatSession, work: suspend () -> Unit) {
        if (session in replies) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                work()
            } finally {
                replies -= session
                _replying.value = replies.keys.toSet()
            }
        }
        replies[session] = job
        _replying.value = replies.keys.toSet()
        job.start()
    }
}
