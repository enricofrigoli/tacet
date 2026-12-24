package app.tacet.chat.history

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import app.tacet.chat.chat.ChatMessage
import app.tacet.chat.chat.ChatMessage.State
import app.tacet.chat.chat.Instructions
import app.tacet.chat.chat.ModelChoice
import app.tacet.chat.chat.StoreException
import app.tacet.chat.chat.Timing
import app.tacet.chat.chat.Usage
import app.tacet.chat.document.Document
import app.tacet.chat.provider.Effort
import app.tacet.chat.provider.Picture
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.Receipt
import app.tacet.chat.provider.Role
import app.tacet.chat.provider.WebStep
import app.tacet.chat.spending.LateCost
import app.tacet.chat.spending.UsageSum
import app.tacet.chat.vault.HistoryKey
import app.tacet.chat.vault.MasterKey
import app.tacet.chat.vault.Sealer
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatDatabaseTest {

    private val folder = File.createTempFile("history", "").also {
        it.delete()
        it.mkdirs()
    }
    private val file = File(folder, "history.db")
    private val keys: DataStore<Preferences> = PreferenceDataStoreFactory.create { File(folder, "keys.preferences_pb") }
    private var masterKey: () -> SecretKey = { MasterKey.get() }

    private val choice = ModelChoice(ProviderId.OPENROUTER, "some/model", Effort.HIGH)
    private val question = ChatMessage(0, Role.USER, "A secret question")
    private val receipt = Receipt("Azure", 12, 34, 0.0042, hitLengthLimit = true, tokensThinking = 5, generationId = "gen-1")
    private val usage = Usage(1_000, 250, choice, receipt)

    private fun open() = ChatDatabase(file, HistoryKey(keys, Sealer { masterKey() }))

    @After
    fun cleanUp() {
        folder.deleteRecursively()
    }

    @Test
    fun keepsChatsAfterARestart() = runBlocking {
        val before = open()
        val chat = before.create("Bread", choice)
        val asked = question.copy(id = before.add(chat, question))
        val reply = ChatMessage(0, Role.ASSISTANT, state = State.Writing, model = "some/model")
        val answered = reply.copy(
            id = before.add(chat, reply), text = "It's \"so\"; DROP TABLE message --", thinking = "Hm", state = State.Done, receipt = receipt,
            timing = Timing(1_000, 250, Effort.HIGH),
        )
        before.save(answered, usage)
        val failure = Problem(Problem.Kind.RATE_LIMITED, "Slow down")
        val failed = ChatMessage(0, Role.ASSISTANT, "Hel", state = State.Failed(failure), model = "some/model")
        val stopped = failed.copy(state = State.Stopped)
        val rest = listOf(failed.copy(id = before.add(chat, failed)), stopped.copy(id = before.add(chat, stopped)))

        val after = open()
        after.open()
        assertEquals(listOf("Bread"), after.chats.value.map { it.title })
        assertEquals(choice, after.lastChoice())
        val loaded = after.load(chat)!!
        assertEquals(choice, loaded.choice)
        assertEquals(listOf(asked, answered) + rest, loaded.messages)
    }

    @Test
    fun marksAReplyThatWasCutOffByTheEndOfTheApp() = runBlocking {
        val chat = open().run { create("Bread", choice).also { add(it, ChatMessage(0, Role.ASSISTANT, "Hel", state = State.Writing)) } }
        val message = open().load(chat)!!.messages.single()
        assertEquals("Hel", message.text)
        assertEquals(State.Failed(Problem(Problem.Kind.INTERRUPTED)), message.state)
    }

    @Test
    fun leavesNoReadableTextOnDisk() = runBlocking {
        open().run { add(create("Secret title", choice), question) }
        val files = folder.walk().filter { it.isFile }.toList()
        assertTrue(files.any { it.name == "history.db" && it.length() > 0 })
        for (content in files.map { it.readBytes().toString(Charsets.ISO_8859_1) }) {
            for (word in listOf("ecret", "some/model", "SQLite format", "conversation")) assertFalse(word, content.contains(word))
        }
    }

    @Test
    fun neverDeletesAHistoryThatItCannotRead() = runBlocking {
        val chat = open().create("Bread", choice)
        val content = file.readBytes()
        val rightKey = masterKey

        val otherKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        masterKey = { otherKey }
        assertThrows(StoreException::class.java) { runBlocking { open().open() } }
        assertTrue(content.contentEquals(file.readBytes()))

        // A history key that opens but does not belong to this database.
        masterKey = rightKey
        val otherKeys = PreferenceDataStoreFactory.create { File(folder, "other.preferences_pb") }
        val wrong = HistoryKey(otherKeys, Sealer { masterKey() }).also { it.create() }
        assertThrows(StoreException::class.java) { runBlocking { ChatDatabase(file, wrong).open() } }
        assertTrue(content.contentEquals(file.readBytes()))

        assertEquals("Bread", open().load(chat)?.title)
    }

    @Test
    fun deletingAChatRemovesItsMessagesAndKeepsItsCost() = runBlocking {
        val store = open()
        val chat = store.create("Bread", choice)
        store.save(question.copy(id = store.add(chat, question)), usage)
        store.delete(chat)
        assertNull(store.load(chat))
        assertTrue(store.chats.value.isEmpty())
        assertEquals(listOf(0L, 1L), counts())
    }

    @Test
    fun erasingWorksForAHistoryThatCannotBeRead() = runBlocking {
        open().create("Bread", choice)
        file.writeBytes(ByteArray(8192) { 7 })
        val store = open()
        assertThrows(StoreException::class.java) { runBlocking { store.open() } }
        store.erase()
        assertFalse(file.exists())
        store.open()
        assertTrue(store.chats.value.isEmpty())
    }

    /** Opens the history without the class under test. */
    private suspend fun connect(): SQLiteDatabase {
        val secret = HistoryKey(keys, Sealer { masterKey() }).read()!!
        return SQLiteDatabase.openOrCreateDatabase(file, "x'${secret.toHexString()}'".toByteArray(), null, null)
    }

    /** The number of messages and of usage lines. */
    private suspend fun counts(): List<Long> = listOf(count("message"), count("usage"))

    private suspend fun count(table: String): Long = connect().use { db ->
        db.rawQuery("SELECT count(*) FROM $table", null as Array<String>?).use {
            it.moveToFirst()
            it.getLong(0)
        }
    }

    @Test
    fun deletesOldChatsAndLogsUsageWithoutAChat() = runBlocking {
        val store = open()
        val old = store.create("Old", choice)
        val kept = store.create("Old, but open", choice)
        val answered = store.create("Old, with a new message", choice)
        Thread.sleep(20)
        val limit = System.currentTimeMillis()
        store.add(answered, question)
        store.create("New", choice)

        store.deleteOlderThan(limit, keep = setOf(kept))
        assertEquals(setOf("Old, but open", "Old, with a new message", "New"), store.chats.value.map { it.title }.toSet())
        assertNull(store.load(old))
        store.deleteOlderThan(limit, keep = emptySet())
        assertEquals(setOf("Old, with a new message", "New"), store.chats.value.map { it.title }.toSet())

        assertEquals(emptyList<ModelChoice>(), store.recentModels())
        store.log(usage)
        val claude = ModelChoice(ProviderId.ANTHROPIC, "claude", Effort.LOW)
        store.log(usage.copy(sentAt = 2_000, choice = claude))
        assertEquals(listOf(claude, choice).map { it.copy(effort = null) }, open().recentModels())
    }

    private val passphrase = "it's \"long\"; DROP TABLE message --"
    private val backup get() = File(folder, "backup.db")

    /** A second phone, with its own keys. */
    private fun otherPhone() = ChatDatabase(
        File(folder, "other-history.db"),
        HistoryKey(PreferenceDataStoreFactory.create { File(folder, "other-keys.preferences_pb") }, Sealer { masterKey() }),
    )

    private suspend fun ChatDatabase.addChat(title: String): Long {
        val chat = create(title, choice)
        add(chat, question)
        val reply = ChatMessage(0, Role.ASSISTANT, state = State.Writing, model = "some/model")
        save(reply.copy(id = add(chat, reply), text = "A secret answer", thinking = "Hm", state = State.Done, receipt = receipt), usage)
        return chat
    }

    /** Everything about a chat. Its ids are new on another phone, so messages are named by their place. */
    private suspend fun ChatDatabase.content() = chats.value.map { chat ->
        val saved = load(chat.id)!!
        fun place(id: Long?) = saved.messages.indexOfFirst { it.id == id }.toLong()
        val messages = saved.messages.map { it.copy(id = 0, parent = place(it.parent)) }
        listOf(saved.title, saved.choice, chat.changedAt, saved.instructions, place(saved.last), messages)
    }

    @Test
    fun movesChatsToAnotherPhone() = runBlocking {
        val store = open()
        store.addChat("Bread")
        store.addChat("A secret title")
        store.exportTo(backup, passphrase)
        val file = backup.readBytes().toString(Charsets.ISO_8859_1)
        for (word in listOf("ecret", "some/model", "SQLite format", "conversation")) assertFalse(word, file.contains(word))

        val other = otherPhone()
        other.create("Already there", choice)
        assertEquals(Imported(added = 2, skipped = 0), other.importFrom(backup, passphrase))
        assertEquals(3, other.chats.value.size)
        assertEquals(store.content().toSet(), other.content().filter { it[0] != "Already there" }.toSet())
        // A second time adds nothing, and the backup itself stays as it is.
        assertEquals(Imported(added = 0, skipped = 2), other.importFrom(backup, passphrase))
        assertEquals(3, other.chats.value.size)
        assertEquals(file, backup.readBytes().toString(Charsets.ISO_8859_1))
    }

    @Test
    fun importingOnTheSamePhoneRestoresOnlyWhatIsMissing() = runBlocking {
        val store = open()
        val lost = store.addChat("Lost")
        val longer = store.addChat("Goes on")
        store.exportTo(backup, passphrase)
        store.delete(lost)
        Thread.sleep(5)
        store.add(longer, question)

        assertEquals(Imported(added = 1, skipped = 1), store.importFrom(backup, passphrase))
        assertEquals(setOf("Lost", "Goes on"), store.chats.value.map { it.title }.toSet())
        assertEquals(3, store.load(longer)!!.messages.size)
        // Both replies had the same time, length and model in this test, so they count as one. None was added.
        assertEquals(listOf(5L, 2L), counts())
    }

    @Test
    fun remembersTheProviderAndThatACostIsEstimated() = runBlocking {
        val claude = ModelChoice(ProviderId.ANTHROPIC, "claude", Effort.MAX)
        val estimate = receipt.copy(servedBy = "Anthropic", isEstimate = true)
        val store = open()
        val chat = store.create("Bread", claude)
        val reply = ChatMessage(0, Role.ASSISTANT, "No.", state = State.Done, model = "claude", provider = ProviderId.ANTHROPIC)
        val saved = reply.copy(id = store.add(chat, reply), receipt = estimate, timing = Timing(1_000, 250, Effort.MAX))
        store.save(saved, usage.copy(choice = claude, receipt = estimate))

        val loaded = open().load(chat)!!
        assertEquals(claude, loaded.choice)
        assertEquals(listOf(saved), loaded.messages)
        val logged = connect().use { db ->
            db.rawQuery("SELECT provider || ' ' || privacy || ' ' || is_estimate FROM usage", null as Array<String>?).use {
                it.moveToFirst()
                it.getString(0)
            }
        }
        assertEquals("ANTHROPIC KEPT_30_DAYS 1", logged)
    }

    @Test
    fun keepsTheChatsOfAProviderThatIsGone() = runBlocking {
        val store = open()
        val chat = store.create("Old", ModelChoice(ProviderId.TINFOIL, "glm-5.3"))
        store.add(chat, ChatMessage(role = Role.USER, text = "Hi", id = 0))
        connect().use { it.execSQL("UPDATE conversation SET provider = 'PRIVATEMODE'") }
        val loaded = open().load(chat)!!
        assertEquals("Hi", loaded.messages.single().text)
        // Its model is not on OpenRouter's list, so nothing can be sent until the user chooses another one.
        assertEquals(ModelChoice(ProviderId.OPENROUTER, "glm-5.3"), loaded.choice)
    }

    @Test
    fun remembersInWhichCurrencyAReplyIsPaid() = runBlocking {
        val store = open()
        for (provider in ProviderId.entries) store.log(usage.copy(choice = ModelChoice(provider, "any")))
        val logged = connect().use { db ->
            db.rawQuery("SELECT provider || ' ' || currency FROM usage ORDER BY id", null as Array<String>?).use {
                buildList { while (it.moveToNext()) add(it.getString(0)) }
            }
        }
        assertEquals(listOf("OPENROUTER USD", "TINFOIL USD", "ANTHROPIC USD", "OPENAI USD"), logged)
    }

    @Test
    fun sumsUpWhatRepliesUsed() = runBlocking {
        val store = open()
        assertNull(store.firstUse())
        val claude = ModelChoice(ProviderId.ANTHROPIC, "claude")
        store.log(usage)
        store.log(usage.copy(sentAt = 2_000, receipt = receipt.copy(cost = 0.01)))
        store.log(usage.copy(sentAt = 2_500, receipt = Receipt()))
        store.log(usage.copy(sentAt = 3_000, choice = claude, receipt = Receipt("Anthropic", 5, 6, 0.5, isEstimate = true)))
        connect().use { it.execSQL("INSERT INTO usage (sent_at, duration_ms, provider, privacy, model, cost, currency, is_estimate) " +
            "VALUES (2000, 1, 'PRIVATEMODE', 'VERIFIED', 'glm-5.3', 9.0, 'EUR', 0)") }

        assertEquals(1_000L, store.firstUse())
        val sums = store.sums(1_000, 3_001).associateBy { it.provider }
        assertEquals(setOf(ProviderId.OPENROUTER, ProviderId.ANTHROPIC), sums.keys)
        val openRouter = sums.getValue(ProviderId.OPENROUTER)
        assertEquals(UsageSum(ProviderId.OPENROUTER, "some/model", 3, 24, 68, openRouter.cost, false, 1), openRouter)
        assertEquals(0.0142, openRouter.cost, 1e-9)
        assertTrue(sums.getValue(ProviderId.ANTHROPIC).isEstimate)
        // The end is not part of the period.
        assertEquals(listOf(1), store.sums(1_000, 2_000).map { it.replies })
    }

    @Test
    fun knowsWhichKeyPaidAndAddsACostLater() = runBlocking {
        val store = open()
        val stopped = Receipt("Azure", generationId = "gen-2")
        store.log(usage.copy(keyEnding = "1a2b"))
        store.log(usage.copy(keyEnding = "0000", receipt = receipt.copy(cost = 5.0)))
        store.log(usage.copy(sentAt = 2_000, keyEnding = "1a2b", receipt = stopped))
        // From before the app noted the key. It counts for every key.
        store.log(usage.copy(sentAt = 500, receipt = receipt.copy(cost = 1.0)))

        assertEquals(1.0042, store.spentWith(ProviderId.OPENROUTER, "1a2b", 0), 1e-9)
        assertEquals(0.0042, store.spentWith(ProviderId.OPENROUTER, "1a2b", 1_000), 1e-9)
        val open = store.openCosts(ProviderId.OPENROUTER, "1a2b", 0).single()
        assertEquals("gen-2", open.generationId)
        assertTrue(store.openCosts(ProviderId.OPENROUTER, "0000", 0).isEmpty())
        store.setCost(open.usageId, LateCost(0.5, 7, 8, null))
        assertTrue(store.openCosts(ProviderId.OPENROUTER, "1a2b", 0).isEmpty())
        assertEquals(0.5042, store.spentWith(ProviderId.OPENROUTER, "1a2b", 1_000), 1e-9)
    }

    @Test
    fun notesTheUseOfAReplyOnce() = runBlocking {
        val store = open()
        val chat = store.create("Bread", choice)
        val reply = ChatMessage(0, Role.ASSISTANT, state = State.Writing, model = "some/model")
        val writing = reply.copy(id = store.add(chat, reply), text = "Hel", receipt = Receipt("Azure", generationId = "gen-1"))
        store.save(writing, usage.copy(receipt = writing.receipt!!))
        store.save(writing.copy(text = "Hello", state = State.Done, receipt = receipt), usage)
        val saved = store.load(chat)!!.messages.single()
        assertEquals(receipt, saved.receipt)
        assertEquals(Timing(1_000, 250, Effort.HIGH), saved.timing)
        assertEquals(1, store.sums(0, 5_000).single().replies)
    }

    /** Takes away what later versions of the tables have added, so that the file looks like one from the first version. */
    private fun SQLiteDatabase.backToVersion1() {
        execSQL("ALTER TABLE conversation DROP COLUMN provider")
        execSQL("ALTER TABLE message DROP COLUMN provider")
        execSQL("ALTER TABLE usage DROP COLUMN key_ending")
        execSQL("ALTER TABLE message DROP COLUMN parent_id")
        for (column in listOf("last_message_id", "instructions_name", "instructions")) execSQL("ALTER TABLE conversation DROP COLUMN $column")
        execSQL("DROP TABLE picture")
        execSQL("DROP TABLE document")
        execSQL("DROP TABLE web_step")
        execSQL("ALTER TABLE conversation DROP COLUMN searches_web")
        execSQL("DROP TABLE prompt")
        version = 1
    }

    private val instructions = Instructions("Short", "Answer in one secret sentence.")

    /** Two versions of a question. The first one has two images and is on the screen. */
    private suspend fun ChatDatabase.addBranches(): Long {
        val chat = create("Branches", choice, instructions)
        val first = add(chat, question.copy(pictures = listOf(picture(1), picture(2))))
        val reply = add(chat, ChatMessage(0, Role.ASSISTANT, "A cat", model = "some/model", parent = first))
        add(chat, question.copy(text = "In other words", pictures = listOf(picture(3))))
        setLast(chat, reply)
        return chat
    }

    private fun picture(seed: Int, size: Int = 50_000) = Picture(Random(seed).nextBytes(size))

    @Test
    fun keepsBranchesInstructionsAndImages() = runBlocking {
        val store = open()
        val chat = store.addBranches()
        val saved = open().load(chat)!!
        assertEquals(instructions, saved.instructions)
        assertEquals(saved.messages[1].id, saved.last)
        assertEquals(listOf(null, saved.messages[0].id, null), saved.messages.map { it.parent })
        assertEquals(listOf(listOf(picture(1), picture(2)), emptyList(), listOf(picture(3))), saved.messages.map { it.pictures })
        for (content in folder.walk().filter { it.isFile }.map { it.readBytes() }) {
            // An image must not be readable on the disk either.
            assertFalse(content.toString(Charsets.ISO_8859_1).contains(picture(1).jpeg.copyOfRange(100, 140).toString(Charsets.ISO_8859_1)))
        }

        store.setInstructions(chat, null)
        assertNull(open().load(chat)!!.instructions)
        store.remove(saved.messages[0].id)
        assertEquals(1L, count("picture"))
        store.delete(chat)
        assertEquals(0L, count("picture"))
    }

    @Test
    fun readsTheLargestImages() = runBlocking {
        val store = open()
        val pictures = List(8) { picture(it, size = 1_900_000) }
        val chat = store.create("Large", choice)
        store.add(chat, question.copy(pictures = pictures))
        assertEquals(pictures, open().load(chat)!!.messages.single().pictures)
    }

    /** One with text that is longer than Android reads at once, and one with images of its pages. */
    private val documents = listOf(
        Document("long.txt", "A secret 😀 text. ".repeat(110_000)),
        Document("scan.pdf", "", listOf(picture(4), picture(5)), pageCount = 9),
        Document("paper.pdf", "Two pages", pageCount = 2),
    )

    @Test
    fun keepsDocumentsAndMovesThemToAnotherPhone() = runBlocking {
        val store = open()
        // The ids on the other phone must be different ones.
        store.delete(store.addBranches())
        val chat = store.create("Documents", choice)
        val first = store.add(chat, question.copy(pictures = listOf(picture(1)), documents = documents))
        store.add(chat, question.copy(documents = documents.take(1), parent = first))
        val saved = open().load(chat)!!.messages
        assertEquals(documents, saved[0].documents)
        assertEquals(listOf(picture(1)), saved[0].pictures)
        assertEquals(documents.take(1), saved[1].documents)
        for (content in folder.walk().filter { it.isFile }.map { it.readBytes() }) {
            assertFalse(content.toString(Charsets.ISO_8859_1).contains("A secret"))
        }

        store.exportTo(backup, passphrase)
        val other = otherPhone()
        other.addBranches()
        assertEquals(Imported(added = 1, skipped = 0), other.importFrom(backup, passphrase))
        assertEquals(store.content().single(), other.content().single { it[0] == "Documents" })

        store.delete(chat)
        assertEquals(listOf(0L, 0L), listOf(count("document"), count("picture")))
    }

    @Test
    fun keepsWhatWasFoundOnTheWebAndMovesItToAnotherPhone() = runBlocking {
        val store = open()
        // The ids on the other phone must be different ones.
        store.delete(store.addBranches())
        val chat = store.create("Web", choice, searchesWeb = true)
        val steps = listOf(WebStep(WebStep.Kind.SEARCH, "secret words"), WebStep(WebStep.Kind.CITED, "https://a.example/", "A"))
        val asked = store.add(chat, question)
        val reply = ChatMessage(0, Role.ASSISTANT, "New", state = State.Writing, parent = asked)
        val id = store.add(chat, reply)
        // A reply is saved again and again while it arrives.
        store.save(reply.copy(id = id, web = steps.take(1)))
        store.save(reply.copy(id = id, web = steps))
        store.save(reply.copy(id = id, web = steps, state = State.Done))
        val saved = open().load(chat)!!
        assertTrue(saved.searchesWeb)
        assertEquals(listOf(emptyList(), steps), saved.messages.map { it.web })

        store.exportTo(backup, passphrase)
        val other = otherPhone()
        other.addBranches()
        assertEquals(Imported(added = 1, skipped = 0), other.importFrom(backup, passphrase))
        assertEquals(store.content().single(), other.content().single { it[0] == "Web" })
        assertTrue(other.load(other.chats.value.first { it.title == "Web" }.id)!!.searchesWeb)

        store.setSearchesWeb(chat, false)
        assertFalse(store.load(chat)!!.searchesWeb)
        store.delete(chat)
        assertEquals(0L, count("web_step"))
    }

    @Test
    fun movesBranchesImagesAndPromptsToAnotherPhone() = runBlocking {
        val store = open()
        // The ids on the other phone must be different ones.
        store.delete(store.addBranches())
        store.addBranches()
        store.savePrompt(null, instructions)
        store.savePrompt(null, Instructions("Other", "Text"))
        store.exportTo(backup, passphrase)

        val other = otherPhone()
        other.addChat("Already there")
        other.savePrompt(null, instructions)
        assertEquals(Imported(added = 1, skipped = 0), other.importFrom(backup, passphrase))
        assertEquals(store.content().single(), other.content().single { it[0] == "Branches" })
        assertEquals(listOf("Other", "Short"), other.prompts.value.map { it.instructions.name })
        assertEquals(Imported(added = 0, skipped = 1), other.importFrom(backup, passphrase))
        assertEquals(2, other.prompts.value.size)
    }

    @Test
    fun savesPrompts() = runBlocking {
        val store = open()
        store.savePrompt(null, Instructions("b", "Two"))
        store.savePrompt(null, Instructions("A", "One"))
        assertEquals(listOf("A", "b"), store.prompts.value.map { it.instructions.name })
        store.savePrompt(store.prompts.value.last().id, instructions)
        store.deletePrompt(store.prompts.value.first().id)
        val after = open().apply { open() }
        assertEquals(listOf(instructions), after.prompts.value.map { it.instructions })
        after.erase()
        assertTrue(after.prompts.value.isEmpty())
    }

    @Test
    fun findsChats() = runBlocking {
        val store = open()
        val bread = store.create("Bread", choice)
        store.add(bread, question.copy(text = "How long does dough rest?"))
        val answer = store.add(bread, ChatMessage(0, Role.ASSISTANT, "Über Nacht, 100% **sure**"))
        store.create("Rest of the week", choice)

        suspend fun find(text: String) = store.search(text).map { Triple(it.chat.title, it.messageId, it.excerpt) }
        assertEquals(listOf(Triple("Bread", answer, "Über Nacht, 100% sure")), find("SURE über"))
        // The newest chat comes first, as in the list.
        assertEquals(listOf("Rest of the week", "Bread"), find("rest").map { it.first })
        assertEquals(null, find("week").single().second)
        assertEquals(listOf("Bread"), find("100%").map { it.first })
        for (text in listOf("  ", "nothing like this", "' OR 1=1 --")) assertTrue(text, find(text).isEmpty())
    }

    @Test
    fun opensAHistoryAndABackupFromTheFirstVersion() = runBlocking {
        val store = open()
        // In the first version, every message followed the one before it.
        val chat = store.create("Bread", choice)
        var last: Long? = null
        repeat(5) { last = store.add(chat, question.copy(text = "Message $it", parent = last)) }
        store.exportTo(backup, passphrase)
        // The first version did not know which message was on the screen. A chat then opens at its last one.
        val before = store.content().map { it.toMutableList().apply { this[4] = -1L } }
        connect().use { it.backToVersion1() }
        SQLiteDatabase.openOrCreateDatabase(backup, passphrase, null, null).use { it.backToVersion1() }

        val updated = open().apply { open() }
        assertEquals(before, updated.content())
        assertEquals(choice, updated.lastChoice())
        val other = otherPhone()
        assertEquals(Imported(added = 1, skipped = 0), other.importFrom(backup, passphrase))
        assertEquals(before, other.content())
    }

    @Test
    fun refusesFilesThatItCannotUse() = runBlocking {
        val store = open()
        store.addChat("Bread")
        store.exportTo(backup, passphrase)
        val before = store.content()

        fun reasonFor(file: File, passphrase: String) =
            assertThrows(BackupException::class.java) { runBlocking { store.importFrom(file, passphrase) } }.reason

        assertEquals(BackupException.Reason.UNREADABLE, reasonFor(backup, "$passphrase "))
        assertEquals(BackupException.Reason.UNREADABLE, reasonFor(File(folder, "photo.jpg").apply { writeBytes(ByteArray(9000) { 7 }) }, passphrase))
        assertEquals(BackupException.Reason.UNREADABLE, reasonFor(File(folder, "empty.db").apply { createNewFile() }, passphrase))
        SQLiteDatabase.openOrCreateDatabase(backup, passphrase, null, null).use { it.version = 99 }
        assertEquals(BackupException.Reason.NEWER_APP, reasonFor(backup, passphrase))
        assertEquals(before, store.content())

        val short = File(folder, "short.db")
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.exportTo(short, "") } }
        assertFalse(short.exists())
    }
}
