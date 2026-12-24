package app.tacet.chat.chat

import app.tacet.chat.provider.Effort
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.Receipt
import java.io.IOException
import kotlinx.coroutines.flow.StateFlow

/** What a chat is sent with. [effort] is null for the model's own default. */
data class ModelChoice(val provider: ProviderId, val model: String, val effort: Effort? = null)

/** A chat as the history list shows it. */
data class ChatSummary(val id: Long, val title: String, val changedAt: Long)

/**
 * What a model should keep in mind in one chat. A chat has its own copy, so changing or deleting a saved prompt
 * does not change old chats.
 */
data class Instructions(val name: String, val text: String)

/** Instructions that the user keeps for more than one chat. */
data class SavedPrompt(val id: Long, val instructions: Instructions)

data class SavedChat(
    val id: Long,
    val title: String,
    val choice: ModelChoice,
    /** Of all branches, oldest first. */
    val messages: List<ChatMessage>,
    /** The end of the branch that was on the screen. */
    val last: Long? = null,
    val instructions: Instructions? = null,
    val searchesWeb: Boolean = false,
)

/** What one reply used. It holds no text and outlives its chat, so the totals stay right. */
data class Usage(
    val sentAt: Long,
    val durationMs: Long,
    val choice: ModelChoice,
    val receipt: Receipt,
    /** The last letters of the key that paid for it. */
    val keyEnding: String? = null,
)

/** The phone could not read or save chats. */
class StoreException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Where one chat puts its messages. Every function can throw a [StoreException]. */
interface ChatRecord {
    suspend fun create(title: String, choice: ModelChoice, instructions: Instructions? = null, searchesWeb: Boolean = false): Long
    suspend fun setChoice(chatId: Long, choice: ModelChoice)
    suspend fun setInstructions(chatId: Long, instructions: Instructions?)
    suspend fun setSearchesWeb(chatId: Long, isOn: Boolean)

    /** Returns the id of the new message, which is now the last one on the screen. */
    suspend fun add(chatId: Long, message: ChatMessage): Long

    /** Remembers the end of the branch that is on the screen. */
    suspend fun setLast(chatId: Long, messageId: Long)

    /** Saves a message again. [usage] replaces what was noted for the same message before. */
    suspend fun save(message: ChatMessage, usage: Usage? = null)
    suspend fun remove(messageId: Long)
}

/** Keeps chats on the phone. Every function can throw a [StoreException]. */
interface ChatStore : ChatRecord {
    /** Newest first. */
    val chats: StateFlow<List<ChatSummary>>

    suspend fun open()

    /** The choice of the chat that was used last. */
    suspend fun lastChoice(): ModelChoice?

    /** The models that were used last, newest first and without the effort. */
    suspend fun recentModels(): List<ModelChoice>
    suspend fun load(chatId: Long): SavedChat?

    /** The chats that contain every word of [text], in the order of [chats]. */
    suspend fun search(text: String): List<Found>
    suspend fun delete(chatId: Long)

    /** Deletes every chat without a new message since [time], except those in [keep]. */
    suspend fun deleteOlderThan(time: Long, keep: Set<Long>)

    /** Notes what a reply used when its chat is not saved. */
    suspend fun log(usage: Usage)

    /** Deletes all chats together with their key. This also works when they cannot be read. */
    suspend fun erase()
}

/** Keeps the saved prompts, in the same encrypted place as the chats. Every function can throw a [StoreException]. */
interface PromptStore {
    /** By name. */
    val prompts: StateFlow<List<SavedPrompt>>

    /** Adds a prompt, or changes the one with this [id]. */
    suspend fun savePrompt(id: Long?, instructions: Instructions)
    suspend fun deletePrompt(id: Long)
}
