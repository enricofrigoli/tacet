package app.tacet.chat.chat

import app.tacet.chat.provider.Role
import org.junit.Assert.assertEquals
import org.junit.Test

class MessageTreeTest {

    private fun question(id: Long, parent: Long?) = ChatMessage(id, Role.USER, "Q$id", parent = parent)
    private fun reply(id: Long, parent: Long?) = ChatMessage(id, Role.ASSISTANT, "A$id", parent = parent)
    private fun MessageTree.ids() = path.map { it.id }

    /** 1 is answered by 2 and 5. 3 and 7 follow 2, and 8 answers 7. 6 is another version of 1. */
    private val all = listOf(
        question(1, null), reply(2, 1), question(3, 2), reply(4, 3), reply(5, 1), question(6, null), question(7, 2), reply(8, 7),
    )

    @Test
    fun `shows one branch`() {
        assertEquals(listOf(1L, 2L, 3L, 4L), MessageTree(all, 4).ids())
        assertEquals(listOf(1L, 2L, 7L, 8L), MessageTree(all, 8).ids())
        assertEquals(listOf(1L, 5L), MessageTree(all, 5).ids())
        assertEquals(listOf(6L), MessageTree(all, 6).ids())
        assertEquals(emptyList<Long>(), MessageTree().ids())
    }

    @Test
    fun `finds the versions of a message and the newest branch through each`() {
        val tree = MessageTree(all, 4)
        assertEquals(listOf(1L, 6L), tree.versionsOf(tree[1]))
        assertEquals(listOf(2L, 5L), tree.versionsOf(tree[5]))
        assertEquals(listOf(3L, 7L), tree.versionsOf(tree[3]))
        assertEquals(listOf(8L), tree.versionsOf(tree[8]))
        assertEquals(listOf(5L, 8L, 4L, 6L), listOf(1L, 2L, 3L, 6L).map { tree.endAfter(it) })
    }

    @Test
    fun `comes to an end with damaged links`() {
        assertEquals(listOf(2L), MessageTree(listOf(question(1, 2), reply(2, 2)), 2).ids())
        assertEquals(listOf(1L, 2L), MessageTree(listOf(question(1, 2), reply(2, 1)), 2).ids())
        assertEquals(listOf(2L), MessageTree(listOf(reply(2, 99)), 2).ids())
        assertEquals(2L, MessageTree(listOf(question(1, 2), reply(2, 1)), 2).endAfter(1))
    }
}
