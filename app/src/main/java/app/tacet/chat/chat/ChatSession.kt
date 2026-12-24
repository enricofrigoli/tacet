package app.tacet.chat.chat

import app.tacet.chat.document.Document
import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.ChatTurn
import app.tacet.chat.provider.Effort
import app.tacet.chat.provider.Picture
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.Providers
import app.tacet.chat.provider.Receipt
import app.tacet.chat.provider.Role
import app.tacet.chat.provider.WebSearch
import app.tacet.chat.provider.WebStep
import app.tacet.chat.provider.sitesIn
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

data class ChatMessage(
    val id: Long,
    val role: Role,
    val text: String = "",
    val thinking: String = "",
    val state: State = State.Done,
    val receipt: Receipt? = null,
    /** The model that wrote a reply. */
    val model: String? = null,
    /** The provider that the reply was asked from. Null in replies from before there was more than one. */
    val provider: ProviderId? = null,
    /** How a reply was asked for. Null in questions and while a reply still arrives. */
    val timing: Timing? = null,
    /** The message that this one follows. Null for the first one, see [MessageTree]. */
    val parent: Long? = null,
    /** What the user attached to a question. */
    val pictures: List<Picture> = emptyList(),
    val documents: List<Document> = emptyList(),
    /** What the model did on the web for a reply. */
    val web: List<WebStep> = emptyList(),
) {
    /** Every image that is sent along, also those that a document consists of. */
    val allPictures: List<Picture> get() = documents.flatMap { it.pages } + pictures

    /** Long documents go in front of the question, because models read them better that way. */
    internal fun asTurn() = ChatTurn(
        role,
        (documents.map { it.forModel() } + text).filter { it.isNotEmpty() }.joinToString("\n\n"),
        allPictures,
    )

    sealed interface State {
        data object Writing : State
        data object Done : State
        data object Stopped : State
        data class Failed(val problem: Problem) : State
    }
}

/** [effort] is null for the model's own default. */
data class Timing(val sentAt: Long, val durationMs: Long, val effort: Effort?)

/**
 * One conversation. It is saved from the first question on, and a reply is saved while it arrives. A temporary
 * chat is not saved at all.
 *
 * [answer] and [retry] run until the reply is complete. Cancel the coroutine to stop a reply.
 */
class ChatSession(
    private val providers: Providers,
    private val store: ChatRecord,
    choice: ModelChoice,
    saved: SavedChat? = null,
    /** Whether the chat is kept only here, in memory. */
    val isTemporary: Boolean = false,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Null until the first question is saved. */
    var id: Long? = saved?.id
        private set

    private val _title = MutableStateFlow(saved?.title)
    val title: StateFlow<String?> = _title.asStateFlow()

    private val _choice = MutableStateFlow(choice)
    val choice: StateFlow<ModelChoice> = _choice.asStateFlow()

    private val _instructions = MutableStateFlow(saved?.instructions)
    val instructions: StateFlow<Instructions?> = _instructions.asStateFlow()

    private val _searchesWeb = MutableStateFlow(saved?.searchesWeb == true)

    /** Whether the model may search the web in this chat. */
    val searchesWeb: StateFlow<Boolean> = _searchesWeb.asStateFlow()

    private val _tree = MutableStateFlow(
        saved?.messages.orEmpty().let { all -> MessageTree(all, saved?.last?.takeIf { id -> all.any { it.id == id } } ?: all.lastOrNull()?.id) },
    )

    /** The messages of all branches. */
    val tree: StateFlow<MessageTree> = _tree.asStateFlow()

    private val _messages = MutableStateFlow(_tree.value.path)

    /** The branch on the screen. */
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _saveFailed = MutableStateFlow(false)
    val saveFailed: StateFlow<Boolean> = _saveFailed.asStateFlow()

    /**
     * Whether [choice] would hand this chat to a less private provider. Every request carries the whole chat, so
     * the user must agree to that first.
     */
    fun isLessPrivateWith(choice: ModelChoice): Boolean =
        messages.value.isNotEmpty() && choice.provider.privacy > this.choice.value.provider.privacy

    suspend fun choose(choice: ModelChoice) {
        _choice.value = choice
        saving { id?.let { store.setChoice(it, choice) } }
    }

    /** Sets what the model should keep in mind from the next reply on. */
    suspend fun instruct(instructions: Instructions?) {
        _instructions.value = instructions
        saving { id?.let { store.setInstructions(it, instructions) } }
    }

    suspend fun searchWeb(isOn: Boolean) {
        _searchesWeb.value = isOn
        saving { id?.let { store.setSearchesWeb(it, isOn) } }
    }

    /** Saves a question. Returns false when that failed, and then nothing may be sent. */
    suspend fun ask(text: String, pictures: List<Picture> = emptyList(), documents: List<Document> = emptyList()): Boolean = saving {
        val title = titleFor(text.ifBlank { documents.firstOrNull()?.name.orEmpty() })
        val chatId = id ?: store.create(title, choice.value, instructions.value, searchesWeb.value).also {
            id = it
            _title.value = title
        }
        append(chatId, question(text, pictures, documents, after = tree.value.last))
    }

    /** Saves another version of [question]. The old one stays, with everything that followed it. */
    suspend fun edit(
        question: ChatMessage, text: String, pictures: List<Picture>, documents: List<Document> = emptyList(),
    ): Boolean = saving {
        append(checkNotNull(id), question(text, pictures, documents, after = question.parent))
    }

    private fun question(text: String, pictures: List<Picture>, documents: List<Document>, after: Long?) =
        ChatMessage(id = 0, Role.USER, text, parent = after, pictures = pictures, documents = documents)

    /** Asks for another version of [reply]. The old one stays, unless there is nothing in it and nothing follows it. */
    suspend fun retry(reply: ChatMessage) {
        val question = reply.parent ?: return
        val isReady = saving {
            store.setLast(checkNotNull(id), question)
            update { it.copy(last = question) }
            if (reply.text.isEmpty() && tree.value.all.none { it.parent == reply.id }) {
                store.remove(reply.id)
                update { it.copy(all = it.all - reply) }
            }
        }
        if (isReady) answer()
    }

    /** Shows the newest branch through the message [id]. */
    suspend fun show(id: Long) {
        update { it.copy(last = it.endAfter(id)) }
        saving { store.setLast(checkNotNull(this.id), checkNotNull(tree.value.last)) }
    }

    suspend fun answer() {
        val chatId = checkNotNull(id) { "Ask first" }
        val choice = choice.value
        val turns = messages.value.map { it.asTurn() }.filter { it.text.isNotEmpty() || it.pictures.isNotEmpty() }
        val sentAt = clock()
        val search = if (searchesWeb.value) webSearch() else null
        // Without the date, a model searches for news from the time of its training.
        val today = if (search == null) null else "Today is ${Instant.ofEpochMilli(sentAt).atZone(ZoneId.systemDefault()).toLocalDate()}."
        val told = listOfNotNull(instructions.value?.text, today).joinToString("\n\n").ifEmpty { null }
        val request = ChatRequest(choice.model, turns, choice.effort, told, search)
        val keyEnding = providers.keyEnding(choice.provider)
        var reply = 0L
        val isReady = saving {
            reply = append(chatId, writing(choice, tree.value.last))
        }
        if (!isReady) return

        // Noted from the start on. If Android ends the app, the reply still counts, and its cost can be asked for later.
        fun usage() = tree.value[reply].receipt?.let { Usage(sentAt, clock() - sentAt, choice, it, keyEnding) }
        var savedAt = sentAt
        try {
            providers.stream(choice.provider, request).collect { event ->
                change(reply) { it.with(event) }
                if (clock() - savedAt >= SAVE_EVERY_MS) {
                    saving { store.save(tree.value[reply], usage()) }
                    savedAt = clock()
                }
            }
        } catch (e: CancellationException) {
            change(reply) { if (it.state == ChatMessage.State.Writing) it.copy(state = ChatMessage.State.Stopped) else it }
            throw e
        } finally {
            change(reply) { it.copy(timing = Timing(sentAt, clock() - sentAt, choice.effort)) }
            saving { store.save(tree.value[reply], usage()) }
        }
    }

    private fun webSearch(): WebSearch {
        val questions = messages.value.filter { it.role == Role.USER }
        return WebSearch(sites = sitesIn(questions.map { it.text }), hasDocuments = questions.any { it.documents.isNotEmpty() })
    }

    private fun writing(choice: ModelChoice, question: Long?) = ChatMessage(
        id = 0,
        role = Role.ASSISTANT,
        state = ChatMessage.State.Writing,
        model = choice.model,
        provider = choice.provider,
        parent = question,
    )

    private fun ChatMessage.with(event: ChatEvent) = when (event) {
        // Kept from the start on, so that a reply that breaks off still says who answered.
        is ChatEvent.Started -> copy(receipt = event.receipt)
        is ChatEvent.Thinking -> copy(thinking = thinking + event.text)
        is ChatEvent.Text -> copy(text = text + event.text)
        is ChatEvent.Web -> if (web.size >= MAX_WEB_STEPS || web.any { it.kind == event.step.kind && it.text == event.step.text }) {
            this
        } else {
            copy(web = web + event.step)
        }
        is ChatEvent.Finished -> copy(state = ChatMessage.State.Done, receipt = event.receipt)
        is ChatEvent.Failed -> copy(state = ChatMessage.State.Failed(event.problem), receipt = event.receipt ?: receipt)
    }

    private suspend fun append(chatId: Long, message: ChatMessage): Long {
        val id = store.add(chatId, message)
        update { MessageTree(it.all + message.copy(id = id), last = id) }
        return id
    }

    private fun change(id: Long, edit: (ChatMessage) -> ChatMessage) =
        update { tree -> tree.copy(all = tree.all.map { if (it.id == id) edit(it) else it }) }

    private fun update(edit: (MessageTree) -> MessageTree) {
        _tree.update(edit)
        _messages.value = _tree.value.path
    }

    /** Stopping a reply must not stop the saving, so this always runs to its end. */
    private suspend fun saving(work: suspend () -> Unit): Boolean = withContext(NonCancellable) {
        try {
            work()
            _saveFailed.value = false
            true
        } catch (_: StoreException) {
            _saveFailed.value = true
            false
        }
    }

    private companion object {
        const val SAVE_EVERY_MS = 1_000L
        const val MAX_WEB_STEPS = 200
    }
}

/**
 * The first words of a chat. No model is asked for a title, because that would be one more request. The title is empty
 * when the chat starts with nothing but images.
 */
internal fun titleFor(text: String): String {
    val line = text.trim().lineSequence().first().trim()
    if (line.length <= MAX_TITLE) return line
    val cut = line.take(MAX_TITLE)
    // One more character shows whether the last word is complete.
    val words = line.take(MAX_TITLE + 1).substringBeforeLast(' ', cut)
    return words.trimEnd { !it.isLetterOrDigit() }.ifEmpty { cut } + "…"
}

private const val MAX_TITLE = 60
