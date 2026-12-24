package app.tacet.chat.chat

import app.tacet.chat.chat.ChatMessage.State
import app.tacet.chat.document.Document
import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.ChatTurn
import app.tacet.chat.provider.Effort
import app.tacet.chat.provider.Picture
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.Receipt
import app.tacet.chat.provider.Role
import app.tacet.chat.provider.WebSearch
import app.tacet.chat.provider.WebStep
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSessionTest {

    private val provider = ScriptedProvider()
    private val store = MemoryStore()
    private var now = 0L
    private val session = newSession()
    private val receipt = Receipt("Azure", 1, 2, 0.5)
    private val failure = Problem(Problem.Kind.PROVIDER_DOWN)
    private val picture = Picture(byteArrayOf(1, 2, 3))

    @Test
    fun `collects a reply`() = runBlocking {
        provider.next = flowOf(
            ChatEvent.Thinking("Hm"),
            ChatEvent.Thinking("m"),
            ChatEvent.Text("Hel"),
            ChatEvent.Text("lo"),
            ChatEvent.Finished(receipt),
        )
        ask(session, "Hi")
        val (question, answer) = session.messages.value
        assertEquals("Hi", question.text)
        assertEquals("Hello", answer.text)
        assertEquals("Hmm", answer.thinking)
        assertEquals(State.Done, answer.state)
        assertEquals(receipt, answer.receipt)
    }

    @Test
    fun `sends the whole chat, without thinking`() = runBlocking {
        provider.next = flowOf(ChatEvent.Thinking("Hmm"), ChatEvent.Text("Hello"), ChatEvent.Finished(receipt))
        ask(session, "Hi")
        ask(session, "And now?")
        assertEquals(
            ChatRequest(
                "some/model",
                listOf(
                    ChatTurn(Role.USER, "Hi"),
                    ChatTurn(Role.ASSISTANT, "Hello"),
                    ChatTurn(Role.USER, "And now?"),
                ),
            ),
            provider.requests.last(),
        )
    }

    @Test
    fun `keeps what arrived when the user stops`() = runBlocking {
        provider.next = flow {
            emit(ChatEvent.Text("Hel"))
            awaitCancellation()
        }
        val running = launch { ask(session, "Hi") }
        session.messages.first { it.lastOrNull()?.text == "Hel" }
        running.cancelAndJoin()
        assertEquals("Hel", session.messages.value.last().text)
        assertEquals(State.Stopped, session.messages.value.last().state)
    }

    @Test
    fun `trying again puts a new reply next to the failed one`() = runBlocking {
        provider.next = flowOf(ChatEvent.Text("Hel"), ChatEvent.Failed(failure))
        ask(session, "Hi")
        assertEquals(State.Failed(failure), session.messages.value.last().state)

        provider.next = flowOf(ChatEvent.Text("Hello"), ChatEvent.Finished(receipt))
        session.retry(session.messages.value.last())
        assertEquals(listOf("Hi", "Hello"), session.messages.value.map { it.text })
        assertEquals(listOf(ChatTurn(Role.USER, "Hi")), provider.requests.last().turns)
        assertEquals(listOf("Hi", "Hel", "Hello"), session.tree.value.all.map { it.text })
    }

    @Test
    fun `trying again removes a reply without text, unless something follows it`() = runBlocking {
        provider.next = flowOf(ChatEvent.Failed(failure))
        ask(session, "Hi")
        provider.next = flowOf(ChatEvent.Failed(failure))
        session.retry(session.messages.value.last())
        assertEquals(listOf("Hi", ""), session.tree.value.all.map { it.text })

        val failed = session.messages.value.last()
        provider.next = flowOf(ChatEvent.Text("Hello"), ChatEvent.Finished(receipt))
        ask(session, "Are you there?")
        session.retry(failed)
        assertEquals(listOf("Hi", "Hello"), session.messages.value.map { it.text })
        session.show(failed.id)
        assertEquals(listOf("Hi", "", "Are you there?", "Hello"), session.messages.value.map { it.text })
    }

    @Test
    fun `editing a question keeps the old one with everything after it`() = runBlocking {
        fun replyWith(text: String) {
            provider.next = flowOf(ChatEvent.Text(text), ChatEvent.Finished(receipt))
        }
        replyWith("One")
        ask(session, "First")
        replyWith("Two")
        ask(session, "Second")
        val question = session.messages.value.first()
        replyWith("New")
        assertTrue(session.edit(question, "First, in other words", listOf(picture)))
        session.answer()
        assertEquals(listOf("First, in other words", "New"), session.messages.value.map { it.text })
        // Nothing from the other branch is sent.
        assertEquals(listOf(ChatTurn(Role.USER, "First, in other words", listOf(picture))), provider.requests.last().turns)

        val versions = session.tree.value.versionsOf(session.messages.value.first())
        assertEquals(listOf(question.id, session.messages.value.first().id), versions)
        session.show(question.id)
        assertEquals(listOf("First", "One", "Second", "Two"), session.messages.value.map { it.text })

        val saved = store.load(session.id!!)!!
        val reopened = ChatSession(provider.forAll(), store, saved.choice, saved)
        assertEquals(session.messages.value, reopened.messages.value)
        reopened.show(versions.last())
        assertEquals(listOf("First, in other words", "New"), reopened.messages.value.map { it.text })
    }

    @Test
    fun `sends images and instructions, and saves them with the chat`() = runBlocking {
        val instructions = Instructions("Short", "Answer in one sentence.")
        session.instruct(instructions)
        provider.next = flowOf(ChatEvent.Text("A cat"), ChatEvent.Finished(receipt))
        assertTrue(session.ask("", listOf(picture)))
        session.answer()
        val request = provider.requests.last()
        assertEquals("Answer in one sentence.", request.instructions)
        assertEquals(listOf(ChatTurn(Role.USER, "", listOf(picture))), request.turns)
        val saved = store.load(session.id!!)!!
        assertEquals("", saved.title)
        assertEquals(instructions, saved.instructions)

        session.instruct(null)
        ask(session, "And now?")
        assertEquals(null, provider.requests.last().instructions)
        // The image goes along with every later question, because the provider keeps nothing.
        assertEquals(listOf(picture), provider.requests.last().turns.first().pictures)
        assertEquals(null, store.load(session.id!!)!!.instructions)
    }

    @Test
    fun `searches the web only while it is on, and saves what was found`() = runBlocking {
        val source = WebStep(WebStep.Kind.CITED, "https://bread.example/1", "Bread")
        provider.next = flowOf(ChatEvent.Web(source), ChatEvent.Web(source), ChatEvent.Text("New"), ChatEvent.Finished(Receipt()))
        ask(session, "Anything new?")
        assertEquals(null, provider.requests.last().search)
        assertEquals(null, provider.requests.last().instructions)

        session.searchWeb(true)
        session.ask("See https://Bread.example/a?b=c, and (http://two.example)", documents = listOf(Document("a.txt", "https://bad.example/")))
        session.answer()
        val request = provider.requests.last()
        assertEquals(WebSearch(sites = listOf("bread.example", "two.example"), hasDocuments = true), request.search)
        assertTrue(request.instructions!!, request.instructions!!.matches(Regex("Today is \\d{4}-\\d\\d-\\d\\d\\.")))
        val saved = store.load(session.id!!)!!
        assertTrue(saved.searchesWeb)
        assertEquals(listOf(source), saved.messages.last().web)
        session.searchWeb(false)
        assertFalse(store.load(session.id!!)!!.searchesWeb)
    }

    @Test
    fun `saves a chat with everything needed to go on later`() = runBlocking {
        provider.next = flowOf(ChatEvent.Thinking("Hmm"), ChatEvent.Text("Hello"), ChatEvent.Finished(receipt))
        ask(session, "Hi")
        val saved = store.load(session.id!!)!!
        assertEquals("Hi", saved.title)
        assertEquals(session.messages.value, saved.messages)

        val reopened = ChatSession(provider.forAll(), store, saved.choice, saved)
        ask(reopened, "And now?")
        assertEquals(listOf("Hi", "Hello", "And now?"), provider.requests.last().turns.map { it.text })
        assertEquals(1, store.chats.value.size)
    }

    @Test
    fun `saves a long reply while it arrives`() = runBlocking {
        provider.next = flow {
            emit(ChatEvent.Text("Hel"))
            now += 5_000
            emit(ChatEvent.Text("lo"))
            awaitCancellation()
        }
        val running = launch { ask(session, "Hi") }
        session.messages.first { it.lastOrNull()?.text == "Hello" }
        yield()
        val saved = store.load(session.id!!)!!.messages.last()
        assertEquals("Hello", saved.text)
        assertEquals(State.Writing, saved.state)
        running.cancelAndJoin()
        assertEquals(State.Stopped, store.load(session.id!!)!!.messages.last().state)
    }

    @Test
    fun `logs what every reply used, also when it is stopped`() = runBlocking {
        provider.next = flow {
            now += 250
            emit(ChatEvent.Finished(receipt))
        }
        ask(session, "Hi")
        val started = Receipt(servedBy = "Azure", generationId = "gen-1")
        provider.next = flow {
            emit(ChatEvent.Started(started))
            emit(ChatEvent.Text("Hel"))
            awaitCancellation()
        }
        val running = launch { ask(session, "More") }
        session.messages.first { it.lastOrNull()?.text == "Hel" }
        running.cancelAndJoin()
        provider.next = flowOf(ChatEvent.Failed(failure))
        ask(session, "Never reached a model")

        assertEquals(listOf(receipt, started), store.usage.map { it.receipt })
        assertEquals(250, store.usage.first().durationMs)
        assertEquals(ModelChoice(ProviderId.OPENROUTER, "some/model"), store.usage.first().choice)
    }

    @Test
    fun `sends nothing that could not be saved`() = runBlocking {
        store.isBroken = true
        assertFalse(session.ask("Hi"))
        assertTrue(session.saveFailed.value)
        assertTrue(provider.requests.isEmpty())
        assertTrue(session.messages.value.isEmpty())
    }

    @Test
    fun `makes a title from the first words`() {
        assertEquals("Hi there", titleFor("\n Hi there \nsecond line"))
        val long = titleFor("Please explain, in simple words and with examples, why bread dough needs rest")
        assertEquals("Please explain, in simple words and with examples, why bread…", long)
        assertEquals("x".repeat(60) + "…", titleFor("x".repeat(100)))
    }

    @Test
    fun `asks before a chat goes to a less private provider`() = runBlocking {
        val claude = ModelChoice(ProviderId.ANTHROPIC, "claude")
        // There is nothing to hand over yet.
        assertFalse(session.isLessPrivateWith(claude))
        provider.next = flowOf(ChatEvent.Text("Hello"), ChatEvent.Finished(receipt))
        ask(session, "Hi")
        assertTrue(session.isLessPrivateWith(claude))
        assertFalse(session.isLessPrivateWith(ModelChoice(ProviderId.OPENROUTER, "other/model")))
        assertFalse(session.isLessPrivateWith(ModelChoice(ProviderId.TINFOIL, "sealed")))

        session.choose(claude)
        assertFalse(session.isLessPrivateWith(ModelChoice(ProviderId.OPENROUTER, "some/model")))
        assertFalse(session.isLessPrivateWith(ModelChoice(ProviderId.ANTHROPIC, "claude-2")))

        // Only the sealed server could read this one so far.
        session.choose(ModelChoice(ProviderId.TINFOIL, "sealed"))
        assertTrue(session.isLessPrivateWith(ModelChoice(ProviderId.OPENROUTER, "some/model")))
    }

    @Test
    fun `a failed reply can cost something, and every reply says who was asked`() = runBlocking {
        session.choose(ModelChoice(ProviderId.ANTHROPIC, "claude"))
        val cost = Receipt("Anthropic", 10, 0, 0.004, isEstimate = true)
        provider.next = flowOf(ChatEvent.Failed(Problem(Problem.Kind.DECLINED), cost))
        ask(session, "Hi")
        val reply = session.messages.value.last()
        assertEquals(ProviderId.ANTHROPIC, reply.provider)
        assertEquals(cost, reply.receipt)
        assertEquals(cost, store.usage.single().receipt)
        assertEquals(ProviderId.ANTHROPIC, store.usage.single().choice.provider)
    }

    @Test
    fun `a reply that breaks off still says who answered`() = runBlocking {
        val started = Receipt(servedBy = "Azure", generationId = "gen-1")
        provider.next = flowOf(ChatEvent.Started(started), ChatEvent.Text("Hel"), ChatEvent.Failed(failure))
        ask(session, "Hi")
        assertEquals(started, session.messages.value.last().receipt)
        assertEquals(started, store.usage.single().receipt)
    }

    @Test
    fun `notes what a reply used while it arrives, once and with its key`() = runBlocking {
        val started = Receipt(servedBy = "Azure", generationId = "gen-1")
        provider.next = flow {
            emit(ChatEvent.Started(started))
            now += 1_500
            emit(ChatEvent.Text("Hel"))
            // If Android ended the app here, this would be all that is left.
            assertEquals(started, store.usage.single().receipt)
            now += 500
            emit(ChatEvent.Finished(receipt))
        }
        session.choose(ModelChoice(ProviderId.OPENROUTER, "some/model", Effort.HIGH))
        ask(session, "Hi")
        val usage = store.usage.single()
        assertEquals(receipt, usage.receipt)
        assertEquals("1a2b", usage.keyEnding)
        assertEquals(2_000L, usage.durationMs)
        assertEquals(Timing(0, 2_000, Effort.HIGH), session.messages.value.last().timing)
    }

    @Test
    fun `logs a reply of a temporary chat only once`() = runBlocking {
        val temporary = ChatSession(provider.forAll(), TemporaryRecord(store::log), session.choice.value, isTemporary = true) { now }
        provider.next = flow {
            emit(ChatEvent.Started(Receipt(generationId = "gen-1")))
            now += 5_000
            emit(ChatEvent.Text("Hello"))
            emit(ChatEvent.Finished(receipt))
        }
        ask(temporary, "Hi")
        assertEquals(receipt, store.usage.single().receipt)
    }

    private fun newSession() = ChatSession(provider.forAll(), store, ModelChoice(ProviderId.OPENROUTER, "some/model")) { now }

    private suspend fun ask(session: ChatSession, text: String) {
        assertTrue(session.ask(text))
        session.answer()
    }
}
