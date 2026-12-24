package app.tacet.chat.chat

/**
 * All messages of a chat, each after the one it follows.
 *
 * Asking again and editing a question start a branch next to the old one, so nothing is overwritten. [last] is the end
 * of the branch on the screen.
 */
data class MessageTree(val all: List<ChatMessage> = emptyList(), val last: Long? = null) {

    private val places: Map<Long, Int> by lazy { all.withIndex().associate { (i, message) -> message.id to i } }

    /** The branch on the screen, from the first message to [last]. Only this one is sent. */
    val path: List<ChatMessage> by lazy {
        buildList {
            var place = places[last]
            while (place != null) {
                val message = all[place]
                add(message)
                // A message can only follow an older one. This also ends the walk if the saved links are damaged.
                val before = place
                place = places[message.parent]?.takeIf { it < before }
            }
        }.asReversed()
    }

    operator fun get(id: Long): ChatMessage = all[places.getValue(id)]

    /** The versions of a message, oldest first: the same question in other words, or other replies to it. */
    fun versionsOf(message: ChatMessage): List<Long> =
        all.filter { it.parent == message.parent && it.role == message.role }.map { it.id }

    /** The end of the newest branch through the message [id]. */
    fun endAfter(id: Long): Long {
        var end = places.getValue(id)
        while (true) {
            val next = all.indexOfLast { it.parent == all[end].id }
            if (next <= end) return all[end].id
            end = next
        }
    }
}
