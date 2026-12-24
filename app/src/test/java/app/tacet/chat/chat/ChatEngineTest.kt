package app.tacet.chat.chat

import app.tacet.chat.chat.ChatEngine.History
import app.tacet.chat.chat.ChatMessage.State
import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.Receipt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatEngineTest {

    private val provider = ScriptedProvider()
    private val store = MemoryStore()
    private val default = ModelChoice(ProviderId.OPENROUTER, "some/model")
    private val defaults = mapOf(ProviderId.OPENROUTER to default)

    private fun test(work: suspend CoroutineScope.(ChatEngine) -> Unit) = runBlocking {
        val engine = ChatEngine(provider.forAll(), store, this, defaults)
        engine.openHistory()
        work(engine)
        engine.stopAll()
    }

    private suspend fun ChatEngine.ask(text: String) = send(text) { error("Not saved") }
    private suspend fun ChatEngine.waitForReplies() = replying.first { it.isEmpty() }

    @Test
    fun `a reply continues while another chat is open`() = test { engine ->
        val finish = CompletableDeferred<Unit>()
        provider.next = flow {
            emit(ChatEvent.Text("Hel"))
            finish.await()
            emit(ChatEvent.Text("lo"))
            emit(ChatEvent.Finished(Receipt()))
        }
        engine.ask("Hi")
        val first = engine.current.value
        first.messages.first { it.lastOrNull()?.text == "Hel" }

        engine.startNew()
        assertNotSame(first, engine.current.value)
        assertEquals(setOf(first), engine.replying.value)

        // The running chat is opened as it is and not from its older copy on disk.
        engine.open(first.id!!)
        assertSame(first, engine.current.value)

        engine.startNew()
        finish.complete(Unit)
        engine.waitForReplies()
        assertEquals("Hello", store.load(first.id!!)!!.messages.last().text)
    }

    @Test
    fun `stopping ends only the open chat's reply`() = test { engine ->
        provider.next = flow { awaitCancellation() }
        engine.ask("One")
        val first = engine.current.value
        first.messages.first { it.size == 2 }
        engine.startNew()
        engine.ask("Two")
        val second = engine.current.value
        second.messages.first { it.size == 2 }

        engine.stop()
        engine.replying.first { it == setOf(first) }
        assertEquals(State.Stopped, second.messages.value.last().state)
        assertEquals(State.Writing, first.messages.value.last().state)
    }

    @Test
    fun `deleting a chat stops its reply and leaves nothing behind`() = test { engine ->
        provider.next = flow { awaitCancellation() }
        engine.ask("Hi")
        val chat = engine.current.value
        chat.messages.first { it.size == 2 }
        engine.delete(chat.id!!)
        assertTrue(engine.replying.value.isEmpty())
        assertTrue(engine.chats.value.isEmpty())
        assertNull(engine.current.value.id)
    }

    @Test
    fun `a new chat starts with the choice that was used last`() = test { engine ->
        val choice = ModelChoice(ProviderId.OPENROUTER, "other/model")
        engine.current.value.choose(choice)
        provider.next = flowOf(ChatEvent.Finished(Receipt()))
        engine.ask("Hi")
        engine.waitForReplies()

        val afterRestart = ChatEngine(provider.forAll(), store, this, defaults)
        afterRestart.openHistory()
        assertEquals(choice, afterRestart.current.value.choice.value)
    }

    @Test
    fun `an empty chat moves to a provider that has a key, and a started one stays`() = runBlocking {
        var usable = setOf<ProviderId>()
        val claude = ModelChoice(ProviderId.ANTHROPIC, "claude")
        val engine = ChatEngine(provider.forAll { it in usable }, store, this, defaults + (ProviderId.ANTHROPIC to claude))
        engine.openHistory()
        engine.loadModels()
        assertEquals(default, engine.current.value.choice.value)

        usable = setOf(ProviderId.ANTHROPIC)
        engine.loadModels()
        assertEquals(claude, engine.current.value.choice.value)

        provider.next = flowOf(ChatEvent.Finished(Receipt()))
        engine.ask("Hi")
        engine.waitForReplies()
        usable = setOf(ProviderId.OPENROUTER)
        engine.loadModels()
        assertEquals(claude, engine.current.value.choice.value)
        engine.startNew()
        engine.current.value.choice.first { it == default }
        engine.stopAll()
    }

    @Test
    fun `says that the history cannot be read and deletes it only on request`() = test { engine ->
        provider.next = flowOf(ChatEvent.Finished(Receipt()))
        engine.ask("Hi")
        engine.waitForReplies()

        store.isBroken = true
        engine.openHistory()
        assertEquals(History.UNREADABLE, engine.history.value)
        assertEquals(1, engine.chats.value.size)

        engine.eraseHistory()
        assertEquals(History.READY, engine.history.value)
        assertTrue(engine.chats.value.isEmpty())
    }

    @Test
    fun `gives a question back when it could not be saved`() = test { engine ->
        store.isBroken = true
        val returned = CompletableDeferred<Unit>()
        engine.send("Hi") { returned.complete(Unit) }
        returned.await()
        assertTrue(provider.requests.isEmpty())
        store.isBroken = false
    }

    @Test
    fun `erasing more happens when the chats are gone and no reply is running`() = test { engine ->
        provider.next = flow { awaitCancellation() }
        engine.ask("Hi")
        engine.chats.first { it.isNotEmpty() }
        var wasReady = false
        engine.eraseHistory {
            wasReady = engine.replying.value.isEmpty() && engine.chats.value.isEmpty()
            store.isBroken = true
        }
        assertTrue(wasReady)
        // The history is opened only after that, here with the fault from in between.
        assertEquals(History.UNREADABLE, engine.history.value)
    }

    @Test
    fun `a temporary chat leaves nothing but its cost`() = test { engine ->
        provider.next = flowOf(ChatEvent.Text("Hello"), ChatEvent.Finished(Receipt(cost = 0.5)))
        engine.showTemporary(true)
        engine.ask("A secret")
        engine.waitForReplies()
        engine.ask("And one more")
        engine.waitForReplies()
        val chat = engine.current.value
        assertEquals(4, chat.messages.value.size)
        // The model still gets the whole conversation.
        assertEquals(3, provider.requests.last().turns.size)
        assertTrue(store.chats.value.isEmpty())
        assertEquals(listOf(0.5, 0.5), store.usage.map { it.receipt.cost })

        // Opening the history again, as after a return to the app, must not turn it into a saved chat.
        engine.openHistory()
        assertSame(chat, engine.current.value)
    }

    @Test
    fun `a temporary chat stays and keeps replying while other chats are open`() = test { engine ->
        val finish = CompletableDeferred<Unit>()
        provider.next = flow {
            emit(ChatEvent.Text("Hel"))
            finish.await()
            emit(ChatEvent.Text("lo"))
            emit(ChatEvent.Finished(Receipt()))
        }
        val before = engine.current.value
        engine.showTemporary(true)
        engine.ask("Hi")
        val chat = engine.current.value
        chat.messages.first { it.lastOrNull()?.text == "Hel" }

        engine.showTemporary(false)
        assertSame(before, engine.current.value)
        provider.next = flowOf(ChatEvent.Finished(Receipt()))
        engine.ask("Saved")
        engine.chats.first { it.size == 1 }
        engine.startNew()
        finish.complete(Unit)
        engine.waitForReplies()

        engine.showTemporary(true)
        assertSame(chat, engine.current.value)
        assertEquals("Hello", chat.messages.value.last().text)
        assertEquals(State.Done, chat.messages.value.last().state)
        // A tap on its notification finds it too.
        engine.showTemporary(false)
        engine.open(chat.id!!)
        assertSame(chat, engine.current.value)
        assertEquals(listOf("Saved"), engine.chats.value.map { it.title })
    }

    @Test
    fun `closing the app or starting another temporary chat ends the old one and its reply`() = test { engine ->
        provider.next = flow {
            emit(ChatEvent.Text("Hel"))
            awaitCancellation()
        }
        for (end in listOf(engine::closeTemporary, engine::startNewTemporary)) {
            engine.showTemporary(true)
            engine.ask("Hi")
            val chat = engine.current.value
            chat.messages.first { it.lastOrNull()?.text == "Hel" }
            end()
            engine.waitForReplies()
            assertEquals(State.Stopped, chat.messages.value.last().state)
            assertNotSame(chat, engine.current.value)
            assertNotSame(chat, engine.temporary.value)
            engine.closeTemporary()
        }
        assertEquals(false, engine.current.value.isTemporary)
    }

    @Test
    fun `deleting the chat behind a temporary one does not leave the temporary one`() = test { engine ->
        provider.next = flowOf(ChatEvent.Finished(Receipt()))
        engine.ask("Hi")
        engine.waitForReplies()
        val saved = engine.current.value
        engine.showTemporary(true)
        engine.deleteOlderThan(Long.MAX_VALUE)
        assertEquals(1, engine.chats.value.size)
        engine.delete(saved.id!!)
        assertTrue(engine.current.value.isTemporary)
        engine.showTemporary(false)
        assertNull(engine.current.value.id)
        assertTrue(engine.current.value.messages.value.isEmpty())
    }

    @Test
    fun `erasing everything also forgets the temporary chat`() = test { engine ->
        engine.showTemporary(true)
        engine.eraseHistory()
        assertNull(engine.temporary.value)
        assertEquals(false, engine.current.value.isTemporary)
    }

    @Test
    fun `old chats are deleted, but not the open one and not one that gets a reply`() = test { engine ->
        provider.next = flowOf(ChatEvent.Finished(Receipt()))
        engine.ask("Old")
        engine.waitForReplies()
        engine.startNew()
        provider.next = flow { awaitCancellation() }
        engine.ask("Replying")
        engine.chats.first { it.size == 2 }
        engine.startNew()
        provider.next = flowOf(ChatEvent.Finished(Receipt()))
        engine.ask("Open")
        engine.current.value.messages.first { it.lastOrNull()?.state == State.Done && it.size == 2 }

        engine.deleteOlderThan(Long.MAX_VALUE)
        assertEquals(listOf("Open", "Replying"), engine.chats.value.map { it.title })
        engine.stopAll()
        engine.startNew()
        engine.deleteOlderThan(Long.MAX_VALUE)
        assertTrue(engine.chats.value.isEmpty())
    }
}
