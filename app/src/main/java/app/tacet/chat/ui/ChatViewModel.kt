package app.tacet.chat.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.tacet.chat.Incoming
import app.tacet.chat.chat.ChatEngine
import app.tacet.chat.chat.ChatMessage
import app.tacet.chat.chat.ChatSession
import app.tacet.chat.chat.Found
import app.tacet.chat.chat.Instructions
import app.tacet.chat.chat.ModelChoice
import app.tacet.chat.chat.PromptStore
import app.tacet.chat.chat.SavedPrompt
import app.tacet.chat.chat.StoreException
import app.tacet.chat.document.DocumentException
import app.tacet.chat.document.DocumentReader
import app.tacet.chat.picture.PictureReader
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.Picture
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.Role
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A message that is not sent yet. */
data class Draft(
    val text: String = "",
    val pictures: List<Picture> = emptyList(),
    val documents: List<Attachment> = emptyList(),
) {
    val isEmpty get() = text.isBlank() && pictures.isEmpty() && documents.isEmpty()
}

/** A question that the user is changing. The draft for the next message waits in the meantime. */
data class Editing(val chat: ChatSession, val question: ChatMessage, val draft: Draft)

/** A message to scroll to. [showsEnd] keeps the buttons below a reply in place. */
data class Target(val message: Long, val showsEnd: Boolean = false)

const val MAX_PICTURES = 8

class ChatViewModel(
    private val engine: ChatEngine,
    private val promptStore: PromptStore,
    private val pictures: PictureReader,
    private val documents: DocumentReader,
) : ViewModel() {

    val chat = engine.current
    val chats = engine.chats
    val history = engine.history
    val replying = engine.replying
    val temporary = engine.temporary
    val prompts = promptStore.prompts

    /** Empty until the app knows which providers have a key. */
    val models: StateFlow<Map<ProviderId, ModelList>> =
        engine.models.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    var recentModels by mutableStateOf<List<ModelChoice>>(emptyList())
        private set

    /** A choice that would hand the open chat to a less private provider. It waits for the user's answer. */
    var toConfirm by mutableStateOf<ModelChoice?>(null)
        private set

    /** Kept here, so that the same page is open again after the app lock. */
    var page by mutableStateOf(Page.CHAT)

    var isLoadingModels by mutableStateOf(false)
        private set

    /** Kept here and not in saved instance state, so unsent text and images are never handed to the system. */
    var draft: Draft
        get() = editing?.draft ?: drafts[chat.value.isTemporary] ?: Draft()
        set(value) {
            val isTemporary = chat.value.isTemporary
            if (editing == null) drafts[isTemporary] = value else edited = edited?.copy(draft = value)
        }

    /** One for the saved chats and one for the temporary chat, so that nothing moves out of a temporary chat. */
    private val drafts = mutableStateMapOf<Boolean, Draft>()

    private var edited by mutableStateOf<Editing?>(null)

    /** The question that is being changed in the open chat. */
    val editing: Editing? get() = edited?.takeIf { it.chat === chat.value }

    /** Why something is missing in the draft. */
    var attachProblem by mutableStateOf<AttachProblem?>(null)
        private set

    enum class AttachProblem { IMAGE_UNREADABLE, TOO_MANY_IMAGES, DOCUMENT_UNREADABLE, DOCUMENT_TOO_LARGE }

    /** How many files are being read. */
    private var reading by mutableIntStateOf(0)
    val isReading: Boolean get() = reading > 0

    /** Where to scroll to, after a search or when another version of a message is shown. */
    var target by mutableStateOf<Target?>(null)
        private set

    var search by mutableStateOf("")
        private set

    /** Null while there is nothing to search for. */
    var found by mutableStateOf<List<Found>?>(null)
        private set
    private var searching: Job? = null

    init {
        // A tap on a notification opens a chat, and then the user wants to see it.
        viewModelScope.launch {
            engine.current.drop(1).collect {
                page = Page.CHAT
                attachProblem = null
            }
        }
        openHistory()
        loadModels()
    }

    fun loadModels() {
        if (isLoadingModels) return
        isLoadingModels = true
        viewModelScope.launch {
            engine.loadModels()
            isLoadingModels = false
        }
    }

    fun loadRecentModels() {
        viewModelScope.launch { recentModels = engine.recentModels() }
    }

    fun choose(choice: ModelChoice) {
        val chat = chat.value
        if (chat.isLessPrivateWith(choice)) toConfirm = choice else viewModelScope.launch { chat.choose(choice) }
    }

    /** The user agreed: the new provider may read what is already in this chat. */
    fun confirmChoice() {
        val choice = toConfirm ?: return
        val chat = chat.value
        toConfirm = null
        viewModelScope.launch { chat.choose(choice) }
    }

    /** Leaves the open chat as it is and uses the new choice in another one. */
    fun startNewWithChoice() {
        toConfirm?.let { engine.startNew(it) }
        toConfirm = null
    }

    fun cancelChoice() {
        toConfirm = null
    }

    fun openHistory() {
        viewModelScope.launch { engine.openHistory() }
    }

    fun eraseHistory() {
        viewModelScope.launch { engine.eraseHistory() }
    }

    fun send() {
        val sent = draft.run { copy(text = text.trim()) }
        if (sent.isEmpty || isReading || chat.value in replying.value) return
        attachProblem = null
        target = null
        val change = editing
        if (change != null) {
            edited = null
            engine.edit(change.question, sent.text, sent.pictures, sent.documents.map { it.document }) { edited = change.copy(draft = sent) }
            return
        }
        val isTemporary = chat.value.isTemporary
        drafts.remove(isTemporary)
        engine.send(sent.text, sent.pictures, sent.documents.map { it.document }) {
            if (drafts[isTemporary]?.isEmpty != false) drafts[isTemporary] = sent
        }
    }

    fun edit(question: ChatMessage) {
        attachProblem = null
        edited = Editing(chat.value, question, Draft(question.text, question.pictures, question.documents.map { Attachment(it) }))
    }

    fun stopEditing() {
        edited = null
    }

    fun retry(reply: ChatMessage) {
        target = null
        engine.retry(reply)
    }

    fun stop() = engine.stop()

    fun showVersion(id: Long) {
        engine.showVersion(id)
        target = Target(id, showsEnd = chat.value.tree.value[id].role == Role.ASSISTANT)
    }

    fun reachedTarget() {
        target = null
    }

    fun newChat() = engine.startNew()

    fun showTemporary(isOn: Boolean) {
        val left = chat.value
        engine.showTemporary(isOn)
        // What was typed into a new chat before the user decided to make it temporary comes along.
        val isNew = left.messages.value.isEmpty() && chat.value.messages.value.isEmpty()
        if (isOn && !left.isTemporary && isNew && draft.isEmpty) drafts.remove(false)?.let { draft = it }
    }

    fun startNewTemporary() {
        engine.startNewTemporary()
        draft = Draft()
    }

    /** Puts something from outside into the message box. Only the user sends it. */
    fun receive(item: Incoming.Item) {
        page = Page.CHAT
        if (item.isShared) {
            stopEditing()
            if (chat.value.isTemporary || chat.value.messages.value.isNotEmpty()) engine.startNew()
            draft = draft.copy(text = listOf(draft.text, item.text).filter { it.isNotBlank() }.joinToString("\n\n"))
        }
        attach {
            for (file in item.files) if (documents.isImage(file)) addPicture(file) else addDocument(file)
        }
    }

    /** Sends a PDF as images of its pages, or as text again. */
    fun readAgain(old: Attachment, asImages: Boolean) {
        val file = old.file ?: return
        attach {
            val new = read(file, asImages) ?: return@attach
            change { draft -> draft.copy(documents = draft.documents.map { if (it == old) new else it }) }
        }
    }

    /** Changes the draft that was open when this began. The user may go to another chat while a file is read. */
    private inner class Attaching {
        private val isTemporary = chat.value.isTemporary
        private val isEdit = editing != null

        fun change(work: (Draft) -> Draft) {
            if (isEdit) edited = edited?.let { it.copy(draft = work(it.draft)) } else drafts[isTemporary] = work(drafts[isTemporary] ?: Draft())
        }

        suspend fun addPicture(file: Uri) {
            val picture = pictures.read(file)
            if (picture == null) {
                attachProblem = AttachProblem.IMAGE_UNREADABLE
                return
            }
            change { draft ->
                when {
                    picture in draft.pictures -> draft
                    draft.pictures.size >= MAX_PICTURES -> draft.also { attachProblem = AttachProblem.TOO_MANY_IMAGES }
                    else -> draft.copy(pictures = draft.pictures + picture)
                }
            }
        }

        suspend fun addDocument(file: Uri) {
            val new = read(file, asImages = false) ?: return
            change { draft -> if (draft.documents.any { it.document == new.document }) draft else draft.copy(documents = draft.documents + new) }
        }

        suspend fun read(file: Uri, asImages: Boolean): Attachment? = try {
            Attachment(documents.read(file, asImages), file)
        } catch (e: DocumentException) {
            attachProblem = when (e.reason) {
                DocumentException.Reason.UNREADABLE -> AttachProblem.DOCUMENT_UNREADABLE
                DocumentException.Reason.TOO_LARGE -> AttachProblem.DOCUMENT_TOO_LARGE
            }
            null
        }
    }

    private fun attach(work: suspend Attaching.() -> Unit) {
        attachProblem = null
        val attaching = Attaching()
        reading++
        viewModelScope.launch {
            try {
                attaching.work()
            } finally {
                reading--
            }
        }
    }

    fun searchWeb(isOn: Boolean) {
        val chat = chat.value
        viewModelScope.launch { chat.searchWeb(isOn) }
    }

    fun instruct(instructions: Instructions?) {
        val chat = chat.value
        viewModelScope.launch { chat.instruct(instructions) }
    }

    /**
     * Saves a prompt and uses it in the open chat, if it is new or was used there before. What is written new in a
     * temporary chat is used only there and never saved.
     */
    fun savePrompt(old: SavedPrompt?, new: Instructions, onDone: (isSaved: Boolean) -> Unit) {
        val chat = chat.value
        viewModelScope.launch {
            val isSaved = (old == null && chat.isTemporary) || keep { promptStore.savePrompt(old?.id, new) }
            if (isSaved && (old == null || chat.instructions.value == old.instructions)) chat.instruct(new)
            onDone(isSaved)
        }
    }

    fun deletePrompt(prompt: SavedPrompt, onDone: (isDeleted: Boolean) -> Unit) {
        viewModelScope.launch { onDone(keep { promptStore.deletePrompt(prompt.id) }) }
    }

    private suspend fun keep(work: suspend () -> Unit): Boolean = try {
        work()
        true
    } catch (_: StoreException) {
        false
    }

    fun open(chatId: Long, at: Long? = null) {
        viewModelScope.launch {
            engine.open(chatId, at)
            target = at?.let { Target(it) }
        }
    }

    fun searchFor(text: String) {
        search = text
        searching?.cancel()
        if (text.isBlank()) {
            found = null
            return
        }
        searching = viewModelScope.launch {
            // Waits for a pause in the typing.
            delay(150.milliseconds)
            found = engine.search(text)
        }
    }

    fun delete(chatId: Long) {
        viewModelScope.launch { engine.delete(chatId) }
    }

    fun countOlderThan(days: Int): Int {
        val limit = System.currentTimeMillis() - days.days.inWholeMilliseconds
        return chats.value.count { it.changedAt < limit }
    }

    fun stopAll() {
        viewModelScope.launch { engine.stopAll() }
    }
}
