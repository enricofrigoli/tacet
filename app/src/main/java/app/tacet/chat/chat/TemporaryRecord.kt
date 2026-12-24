package app.tacet.chat.chat

import java.util.concurrent.atomic.AtomicLong

/**
 * The record of a temporary chat. It keeps no message, no title and no choice, and passes on only what a reply
 * used. The messages live in the [ChatSession] and are gone with it.
 */
internal class TemporaryRecord(private val log: suspend (Usage) -> Unit) : ChatRecord {

    override suspend fun create(title: String, choice: ModelChoice, instructions: Instructions?, searchesWeb: Boolean) =
        ids.decrementAndGet()

    override suspend fun setChoice(chatId: Long, choice: ModelChoice) = Unit
    override suspend fun setInstructions(chatId: Long, instructions: Instructions?) = Unit
    override suspend fun setSearchesWeb(chatId: Long, isOn: Boolean) = Unit
    override suspend fun setLast(chatId: Long, messageId: Long) = Unit
    override suspend fun add(chatId: Long, message: ChatMessage) = ids.decrementAndGet()
    override suspend fun remove(messageId: Long) = Unit
    override suspend fun save(message: ChatMessage, usage: Usage?) {
        // The log cannot change an entry of a temporary chat later, so it gets only the final one.
        if (usage != null && message.state != ChatMessage.State.Writing) log(usage)
    }

    private companion object {
        /** Saved chats have positive ids, so the two can never be mixed up. */
        val ids = AtomicLong()
    }
}
