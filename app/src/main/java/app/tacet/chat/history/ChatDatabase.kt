package app.tacet.chat.history

import android.content.ContentValues
import android.database.Cursor
import android.database.SQLException
import app.tacet.chat.chat.ChatMessage
import app.tacet.chat.chat.ChatMessage.State
import app.tacet.chat.chat.ChatStore
import app.tacet.chat.chat.ChatSummary
import app.tacet.chat.chat.Found
import app.tacet.chat.chat.Instructions
import app.tacet.chat.chat.ModelChoice
import app.tacet.chat.chat.PromptStore
import app.tacet.chat.chat.SavedChat
import app.tacet.chat.chat.SavedPrompt
import app.tacet.chat.chat.Search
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
import app.tacet.chat.spending.OpenCost
import app.tacet.chat.spending.UsageLog
import app.tacet.chat.spending.UsageSum
import app.tacet.chat.vault.HistoryKey
import java.io.File
import java.security.GeneralSecurityException
import java.security.ProviderException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.zetetic.database.Logger
import net.zetetic.database.NoopTarget
import net.zetetic.database.sqlcipher.SQLiteConnection
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteDatabaseHook

/**
 * The chat history in a database that SQLCipher encrypts as a whole.
 *
 * Text only ever goes into it as a parameter and never as part of a statement, because SQLite puts the
 * statement into its error messages.
 */
class ChatDatabase(private val file: File, private val key: HistoryKey) : ChatStore, PromptStore, ChatBackup, UsageLog {

    private val lock = Mutex()
    private var database: SQLiteDatabase? = null

    private val _chats = MutableStateFlow<List<ChatSummary>>(emptyList())
    override val chats: StateFlow<List<ChatSummary>> = _chats.asStateFlow()

    private val _prompts = MutableStateFlow<List<SavedPrompt>>(emptyList())
    override val prompts: StateFlow<List<SavedPrompt>> = _prompts.asStateFlow()

    override suspend fun open() = use {
        refresh(it)
        refreshPrompts(it)
    }

    override suspend fun lastChoice(): ModelChoice? = use { db ->
        db.rows("SELECT provider, model, effort FROM conversation ORDER BY changed_at DESC, id DESC LIMIT 1") {
            choice()
        }.firstOrNull()
    }

    override suspend fun recentModels(): List<ModelChoice> = use { db ->
        db.rows("SELECT provider, model, NULL AS effort FROM usage GROUP BY provider, model ORDER BY max(sent_at) DESC LIMIT 9") {
            choice()
        }
    }

    override suspend fun create(title: String, choice: ModelChoice, instructions: Instructions?, searchesWeb: Boolean): Long = use { db ->
        val now = System.currentTimeMillis()
        val id = db.insertOrThrow("conversation", null, ContentValues().apply {
            put("title", title)
            put("created_at", now)
            put("changed_at", now)
            putAll(choice.columns())
            putAll(instructions.columns())
            put("searches_web", searchesWeb)
        })
        refresh(db)
        id
    }

    override suspend fun load(chatId: Long): SavedChat? = use { db ->
        val chat = db.rows(
            """SELECT title, provider, model, effort, last_message_id, instructions_name, instructions, searches_web
            FROM conversation WHERE id = ?""",
            chatId,
        ) {
            SavedChat(
                chatId, getString(0), choice(), emptyList(),
                last = if (isNull(4)) null else getLong(4),
                instructions = getString(6)?.let { Instructions(getString(5).orEmpty(), it) },
                searchesWeb = getInt(7) != 0,
            )
        }.firstOrNull()
        val pictures = db.rows(PICTURES, chatId) { Triple(getLong(0), getLongOrNull(1), Picture(getBlob(2))) }
        val attached = pictures.filter { it.second == null }.groupBy({ it.first }, { it.third })
        val pages = pictures.groupBy({ it.second }, { it.third })
        val documents = db.rows(DOCUMENTS, chatId) { Triple(getLong(0), getLong(1), Document(getString(2), "", pageCount = getIntOrNull(3))) }
            .groupBy({ it.second }) { (id, _, document) -> document.copy(text = db.textOfDocument(id), pages = pages[id].orEmpty()) }
        val web = db.rows(WEB_STEPS, chatId) {
            named<WebStep.Kind>(getString(1))?.let { getLong(0) to WebStep(it, getString(2), getString(3)) }
        }.filterNotNull().groupBy({ it.first }, { it.second })
        chat?.copy(
            messages = db.rows(MESSAGES, chatId) { message() }.map {
                it.copy(pictures = attached[it.id].orEmpty(), documents = documents[it.id].orEmpty(), web = web[it.id].orEmpty())
            },
        )
    }

    override suspend fun search(text: String): List<Found> = use { db ->
        val search = Search(text)
        if (search.isEmpty) return@use emptyList()
        // The newest message counts. Reading them from old to new leaves that one in the map.
        val hits = db.rows("SELECT conversation_id, id, text FROM message ORDER BY id") {
            val message = getString(2)
            if (search.matches(message)) Triple(getLong(0), getLong(1), search.excerpt(message)) else null
        }.filterNotNull().associateBy { it.first }
        chats.value.mapNotNull { chat ->
            val hit = hits[chat.id]
            if (hit != null) Found(chat, hit.second, hit.third) else if (search.matches(chat.title)) Found(chat) else null
        }
    }

    override suspend fun setChoice(chatId: Long, choice: ModelChoice): Unit = use { db ->
        db.update("conversation", choice.columns(), "id = ?", arrayOf(chatId.toString()))
    }

    override suspend fun setInstructions(chatId: Long, instructions: Instructions?): Unit = use { db ->
        db.update("conversation", instructions.columns(), "id = ?", arrayOf(chatId.toString()))
    }

    override suspend fun setSearchesWeb(chatId: Long, isOn: Boolean): Unit = use { db ->
        db.execSQL("UPDATE conversation SET searches_web = ? WHERE id = ?", arrayOf(if (isOn) 1 else 0, chatId))
    }

    override suspend fun add(chatId: Long, message: ChatMessage): Long = use { db ->
        val now = System.currentTimeMillis()
        val values = message.columns().apply {
            put("conversation_id", chatId)
            put("parent_id", message.parent)
            put("role", message.role.name)
            put("model", message.model)
            put("provider", message.provider?.name)
            put("created_at", now)
        }
        db.inTransaction {
            val id = db.insertOrThrow("message", null, values)
            fun add(picture: Picture, document: Long?) = db.insertOrThrow("picture", null, ContentValues().apply {
                put("message_id", id)
                put("document_id", document)
                put("jpeg", picture.jpeg)
            })
            message.pictures.forEach { add(it, document = null) }
            for (document in message.documents) {
                val documentId = db.insertOrThrow("document", null, ContentValues().apply {
                    put("message_id", id)
                    put("name", document.name)
                    put("page_count", document.pageCount)
                    put("text", document.text)
                })
                document.pages.forEach { add(it, documentId) }
            }
            db.execSQL("UPDATE conversation SET changed_at = ?, last_message_id = ? WHERE id = ?", arrayOf(now, id, chatId))
            id
        }.also { refresh(db) }
    }

    override suspend fun setLast(chatId: Long, messageId: Long): Unit = use { db ->
        db.execSQL("UPDATE conversation SET last_message_id = ? WHERE id = ?", arrayOf(messageId, chatId))
    }

    override suspend fun save(message: ChatMessage, usage: Usage?): Unit = use { db ->
        db.inTransaction {
            val values = message.columns()
            if (usage != null) {
                val noted = db.rows("SELECT usage_id FROM message WHERE id = ? AND usage_id IS NOT NULL", message.id) { getLong(0) }
                if (noted.isEmpty()) {
                    values.put("usage_id", db.insertOrThrow("usage", null, usage.columns()))
                } else {
                    db.update("usage", usage.columns(), "id = ?", arrayOf(noted.single().toString()))
                }
            }
            db.update("message", values, "id = ?", arrayOf(message.id.toString()))
            // New steps are only ever added at the end.
            val saved = if (message.web.isEmpty()) 0 else {
                db.rows("SELECT count(*) FROM web_step WHERE message_id = ?", message.id) { getInt(0) }.single()
            }
            for (step in message.web.drop(saved)) {
                db.insertOrThrow("web_step", null, ContentValues().apply {
                    put("message_id", message.id)
                    put("kind", step.kind.name)
                    put("text", step.text)
                    put("title", step.title)
                })
            }
        }
    }

    override suspend fun remove(messageId: Long): Unit = use { db ->
        db.delete("message", "id = ?", arrayOf(messageId.toString()))
    }

    override suspend fun delete(chatId: Long) = use { db ->
        db.delete("conversation", "id = ?", arrayOf(chatId.toString()))
        refresh(db)
    }

    override suspend fun deleteOlderThan(time: Long, keep: Set<Long>) = use { db ->
        // The ids are numbers from this app, so they can be part of the statement.
        db.delete("conversation", "changed_at < ? AND id NOT IN (${keep.joinToString()})", arrayOf(time.toString()))
        refresh(db)
    }

    override suspend fun log(usage: Usage): Unit = use { db ->
        db.insertOrThrow("usage", null, usage.columns())
    }

    override suspend fun savePrompt(id: Long?, instructions: Instructions): Unit = use { db ->
        val values = ContentValues().apply {
            put("name", instructions.name)
            put("text", instructions.text)
        }
        if (id == null) db.insertOrThrow("prompt", null, values) else db.update("prompt", values, "id = ?", arrayOf(id.toString()))
        refreshPrompts(db)
    }

    override suspend fun deletePrompt(id: Long): Unit = use { db ->
        db.delete("prompt", "id = ?", arrayOf(id.toString()))
        refreshPrompts(db)
    }

    // Every amount is in dollars. The condition leaves out rows of a provider that is gone and used another currency.

    override suspend fun sums(from: Long, until: Long): List<UsageSum> = use { db ->
        db.rows(
            """SELECT provider, model, count(*), total(tokens_in), total(tokens_out), total(cost),
                max(is_estimate AND cost IS NOT NULL), sum(cost IS NULL)
            FROM usage WHERE sent_at >= ? AND sent_at < ? AND currency = 'USD' GROUP BY provider, model""",
            from, until,
        ) {
            named<ProviderId>(getString(0))?.let {
                UsageSum(it, getString(1), getInt(2), getLong(3), getLong(4), getDouble(5), getInt(6) != 0, getInt(7))
            }
        }.filterNotNull()
    }

    override suspend fun firstUse(): Long? = use { db ->
        db.rows("SELECT min(sent_at) FROM usage HAVING count(*) > 0") { getLong(0) }.firstOrNull()
    }

    override suspend fun spentWith(provider: ProviderId, keyEnding: String, from: Long): Double = use { db ->
        db.rows("SELECT total(cost) FROM usage WHERE $WITH_KEY", provider.name, from, keyEnding) { getDouble(0) }.single()
    }

    override suspend fun openCosts(provider: ProviderId, keyEnding: String, from: Long): List<OpenCost> = use { db ->
        db.rows(
            """SELECT id, generation_id FROM usage
            WHERE $WITH_KEY AND cost IS NULL AND generation_id IS NOT NULL ORDER BY sent_at DESC""",
            provider.name, from, keyEnding,
        ) { OpenCost(getLong(0), getString(1)) }
    }

    override suspend fun setCost(usageId: Long, late: LateCost): Unit = use { db ->
        val values = ContentValues().apply {
            put("cost", late.cost)
            put("is_estimate", false)
            late.tokensIn?.let { put("tokens_in", it) }
            late.tokensOut?.let { put("tokens_out", it) }
            late.tokensThinking?.let { put("tokens_thinking", it) }
        }
        db.update("usage", values, "id = ?", arrayOf(usageId.toString()))
    }

    override suspend fun exportTo(target: File, passphrase: String): Unit = use { db ->
        // With an empty passphrase, SQLCipher would write the file without any encryption.
        require(passphrase.length >= MIN_PASSPHRASE)
        db.rawExecSQL("ATTACH DATABASE ? AS export KEY ?", target.path, passphrase)
        try {
            db.rows("SELECT sqlcipher_export('export')") { }
            db.execSQL("PRAGMA export.user_version = $VERSION")
        } finally {
            db.execSQL("DETACH DATABASE export")
        }
    }

    override suspend fun importFrom(source: File, passphrase: String): Imported = use { db ->
        openBackup(source, passphrase).use { backup ->
            db.inTransaction {
                copyPrompts(backup, db)
                copyChats(backup, db, usageIds = copyUsage(backup, db))
            }
        }.also {
            refresh(db)
            refreshPrompts(db)
        }
    }

    private fun openBackup(source: File, passphrase: String): SQLiteDatabase {
        val backup = try {
            SQLiteDatabase.openDatabase(source.path, passphrase, null, SQLiteDatabase.OPEN_READWRITE, { _, _ -> }, Quiet)
        } catch (_: SQLException) {
            throw BackupException(BackupException.Reason.UNREADABLE)
        }
        try {
            // An empty file opens with any passphrase and has version 0.
            if (backup.version == 0) throw BackupException(BackupException.Reason.UNREADABLE)
            if (backup.version > VERSION) throw BackupException(BackupException.Reason.NEWER_APP)
            migrate(backup)
            return backup
        } catch (e: Exception) {
            backup.close()
            throw if (e is SQLException) BackupException(BackupException.Reason.UNREADABLE) else e
        }
    }

    /** Returns the new id for each old one. A reply that is already logged is not counted twice. */
    private fun copyUsage(from: SQLiteDatabase, to: SQLiteDatabase): Map<Long, Long> {
        fun ContentValues.identity() = listOf("sent_at", "duration_ms", "model").map { getAsString(it) }
        val here = to.rows("SELECT * FROM usage") { values() }.associate { it.identity() to it.getAsLong("id") }
        return from.rows("SELECT * FROM usage ORDER BY id") { values() }.associate { row ->
            row.getAsLong("id") to (here[row.identity()] ?: to.insertOrThrow("usage", null, row.without("id")))
        }
    }

    private fun copyPrompts(from: SQLiteDatabase, to: SQLiteDatabase) {
        val here = to.rows("SELECT name, text FROM prompt") { getString(0) to getString(1) }.toSet()
        for (prompt in from.rows("SELECT * FROM prompt ORDER BY id") { values() }) {
            if (prompt.getAsString("name") to prompt.getAsString("text") !in here) to.insertOrThrow("prompt", null, prompt.without("id"))
        }
    }

    private fun copyChats(from: SQLiteDatabase, to: SQLiteDatabase, usageIds: Map<Long, Long>): Imported {
        var added = 0
        var skipped = 0
        for (chat in from.rows("SELECT * FROM conversation ORDER BY id") { values() }) {
            // A chat that has gone on since the backup is newer here. One that is older here is added next to it.
            val here = to.rows(
                "SELECT id FROM conversation WHERE created_at = ? AND title = ? AND changed_at >= ?",
                chat.getAsLong("created_at"), chat.getAsString("title"), chat.getAsLong("changed_at"),
            ) { getLong(0) }
            if (here.isNotEmpty()) {
                skipped++
                continue
            }
            val oldId = chat.getAsLong("id")
            val last = chat.getAsLong("last_message_id")
            val newId = to.insertOrThrow("conversation", null, chat.without("id").without("last_message_id"))
            val messageIds = mutableMapOf<Long, Long>()
            for (message in from.rows("SELECT * FROM message WHERE conversation_id = ? ORDER BY id", oldId) { values() }) {
                val oldMessage = message.getAsLong("id")
                message.put("conversation_id", newId)
                message.put("parent_id", messageIds[message.getAsLong("parent_id")])
                message.getAsLong("usage_id")?.let { message.put("usage_id", usageIds[it]) }
                val newMessage = to.insertOrThrow("message", null, message.without("id"))
                messageIds[oldMessage] = newMessage
                for (step in from.rows("SELECT * FROM web_step WHERE message_id = ? ORDER BY id", oldMessage) { values() }) {
                    step.put("message_id", newMessage)
                    to.insertOrThrow("web_step", null, step.without("id"))
                }
                val documentIds = from.rows("SELECT id, name, page_count FROM document WHERE message_id = ? ORDER BY id", oldMessage) { values() }
                    .associate { document ->
                        val oldDocument = document.getAsLong("id")
                        document.put("message_id", newMessage)
                        document.put("text", from.textOfDocument(oldDocument))
                        oldDocument to to.insertOrThrow("document", null, document.without("id"))
                    }
                for (picture in from.rows("SELECT * FROM picture WHERE message_id = ? ORDER BY id", oldMessage) { values() }) {
                    picture.put("message_id", newMessage)
                    picture.put("document_id", documentIds[picture.getAsLong("document_id")])
                    to.insertOrThrow("picture", null, picture.without("id"))
                }
            }
            messageIds[last]?.let { to.execSQL("UPDATE conversation SET last_message_id = ? WHERE id = ?", arrayOf(it, newId)) }
            added++
        }
        return Imported(added, skipped)
    }

    /** The key goes first. Without it, whatever is left of the file cannot be read. */
    override suspend fun erase() = guarded {
        key.delete()
        database?.close()
        database = null
        SQLiteDatabase.deleteDatabase(file)
        _chats.value = emptyList()
        _prompts.value = emptyList()
    }

    private suspend fun <T> use(work: (SQLiteDatabase) -> T): T = guarded {
        work(database ?: connect().also { database = it })
    }

    private suspend fun <T> guarded(work: suspend () -> T): T = lock.withLock {
        withContext(Dispatchers.IO) {
            try {
                work()
            } catch (e: SQLException) {
                throw StoreException("The database reported an error", e)
            } catch (e: GeneralSecurityException) {
                throw StoreException("The history key could not be sealed", e)
            } catch (e: ProviderException) {
                throw StoreException("The history key could not be sealed", e)
            }
        }
    }

    private suspend fun connect(): SQLiteDatabase {
        // Without its key, an existing history must stay as it is. The key may work again later.
        val secret = key.read()
            ?: if (file.exists()) throw StoreException("The history key cannot be opened") else key.create()
        // The library writes to the phone's log unless it is told not to.
        Logger.setTarget(NoopTarget())
        System.loadLibrary("sqlcipher")
        val db = SQLiteDatabase.openOrCreateDatabase(
            file,
            // This form tells SQLCipher that it gets a finished key and not a password.
            "x'${secret.toHexString()}'".toByteArray(),
            null,
            // The usual handler deletes a database that it cannot read. This one leaves it alone.
            { _, _ -> },
            Quiet,
        )
        try {
            db.setForeignKeyConstraintsEnabled(true)
            db.rows("PRAGMA secure_delete = ON") { }
            migrate(db)
        } catch (e: SQLException) {
            db.close()
            throw e
        }
        return db
    }

    private fun migrate(db: SQLiteDatabase) {
        if (db.version > VERSION) throw SQLException("This history was written by a newer version of the app")
        if (db.version == VERSION) return
        db.inTransaction {
            if (db.version < 1) TABLES.forEach { db.execSQL(it) }
            if (db.version < 2) MORE_PROVIDERS.forEach { db.execSQL(it) }
            if (db.version < 3) db.execSQL(KEY_ENDING)
            if (db.version < 4) BRANCHES.forEach { db.execSQL(it) }
            if (db.version < 5) DOCUMENTS_AND_WEB.forEach { db.execSQL(it) }
            db.version = VERSION
        }
    }

    private fun refresh(db: SQLiteDatabase) {
        _chats.value = db.rows("SELECT id, title, changed_at FROM conversation ORDER BY changed_at DESC, id DESC") {
            ChatSummary(getLong(0), getString(1), getLong(2))
        }
    }

    private fun refreshPrompts(db: SQLiteDatabase) {
        _prompts.value = db.rows("SELECT id, name, text FROM prompt") {
            SavedPrompt(getLong(0), Instructions(getString(1), getString(2)))
        }.sortedBy { it.instructions.name.lowercase() }
    }

    private object Quiet : SQLiteDatabaseHook {
        override fun preKey(connection: SQLiteConnection) =
            connection.executeRaw("PRAGMA cipher_log_level = NONE", null, null)

        override fun postKey(connection: SQLiteConnection) = Unit
    }
}

private const val VERSION = 5

private val TABLES = listOf(
    """CREATE TABLE conversation (
        id INTEGER PRIMARY KEY,
        title TEXT NOT NULL,
        model TEXT NOT NULL,
        effort TEXT,
        created_at INTEGER NOT NULL,
        changed_at INTEGER NOT NULL
    )""",
    // Has no text and no link to a chat, because it stays when the chat is deleted.
    """CREATE TABLE usage (
        id INTEGER PRIMARY KEY,
        sent_at INTEGER NOT NULL,
        duration_ms INTEGER NOT NULL,
        provider TEXT NOT NULL,
        privacy TEXT NOT NULL,
        model TEXT NOT NULL,
        effort TEXT,
        served_by TEXT,
        tokens_in INTEGER,
        tokens_out INTEGER,
        tokens_thinking INTEGER,
        cost REAL,
        currency TEXT NOT NULL,
        is_estimate INTEGER NOT NULL,
        generation_id TEXT
    )""",
    """CREATE TABLE message (
        id INTEGER PRIMARY KEY,
        conversation_id INTEGER NOT NULL REFERENCES conversation(id) ON DELETE CASCADE,
        role TEXT NOT NULL,
        model TEXT,
        text TEXT NOT NULL,
        thinking TEXT NOT NULL,
        state TEXT NOT NULL,
        problem TEXT,
        problem_detail TEXT,
        hit_length_limit INTEGER NOT NULL,
        usage_id INTEGER REFERENCES usage(id) ON DELETE SET NULL,
        created_at INTEGER NOT NULL
    )""",
    "CREATE INDEX message_conversation ON message(conversation_id)",
    "CREATE INDEX message_usage ON message(usage_id)",
)

/** Version 2. Everything from before came from OpenRouter. */
private val MORE_PROVIDERS = listOf(
    "ALTER TABLE conversation ADD COLUMN provider TEXT NOT NULL DEFAULT 'OPENROUTER'",
    "ALTER TABLE message ADD COLUMN provider TEXT",
)

/** Version 3. Replies from before do not say which key paid for them. */
private const val KEY_ENDING = "ALTER TABLE usage ADD COLUMN key_ending TEXT"

/** Version 4: branches, instructions and images. Until then, every message followed the one before it. */
private val BRANCHES = listOf(
    "ALTER TABLE message ADD COLUMN parent_id INTEGER",
    """UPDATE message SET parent_id = (SELECT max(before.id) FROM message before
        WHERE before.conversation_id = message.conversation_id AND before.id < message.id)""",
    "ALTER TABLE conversation ADD COLUMN last_message_id INTEGER",
    "ALTER TABLE conversation ADD COLUMN instructions_name TEXT",
    "ALTER TABLE conversation ADD COLUMN instructions TEXT",
    "CREATE TABLE prompt (id INTEGER PRIMARY KEY, name TEXT NOT NULL, text TEXT NOT NULL)",
    """CREATE TABLE picture (
        id INTEGER PRIMARY KEY,
        message_id INTEGER NOT NULL REFERENCES message(id) ON DELETE CASCADE,
        jpeg BLOB NOT NULL
    )""",
    "CREATE INDEX picture_message ON picture(message_id)",
)

/** Version 5: documents and the web. Each image belongs to a message, and a page of a document also to that document. */
private val DOCUMENTS_AND_WEB = listOf(
    """CREATE TABLE document (
        id INTEGER PRIMARY KEY,
        message_id INTEGER NOT NULL REFERENCES message(id) ON DELETE CASCADE,
        name TEXT NOT NULL,
        page_count INTEGER,
        text TEXT NOT NULL
    )""",
    "CREATE INDEX document_message ON document(message_id)",
    "ALTER TABLE picture ADD COLUMN document_id INTEGER REFERENCES document(id) ON DELETE CASCADE",
    "CREATE INDEX picture_document ON picture(document_id)",
    "ALTER TABLE conversation ADD COLUMN searches_web INTEGER NOT NULL DEFAULT 0",
    """CREATE TABLE web_step (
        id INTEGER PRIMARY KEY,
        message_id INTEGER NOT NULL REFERENCES message(id) ON DELETE CASCADE,
        kind TEXT NOT NULL,
        text TEXT NOT NULL,
        title TEXT NOT NULL
    )""",
    "CREATE INDEX web_step_message ON web_step(message_id)",
)

/** Replies that do not name their key count for every key, because that can hide a gap but never invent one. */
private const val WITH_KEY = "provider = ? AND sent_at >= ? AND (key_ending = ? OR key_ending IS NULL)"

private const val MESSAGES = """
    SELECT m.id, m.role, m.text, m.thinking, m.state, m.problem, m.problem_detail, m.hit_length_limit, m.model,
           u.id, u.served_by, u.tokens_in, u.tokens_out, u.cost, u.tokens_thinking, u.generation_id,
           u.is_estimate, m.provider, u.sent_at, u.duration_ms, u.effort, m.parent_id
    FROM message m LEFT JOIN usage u ON u.id = m.usage_id
    WHERE m.conversation_id = ? ORDER BY m.id"""

private const val PICTURES = """
    SELECT p.message_id, p.document_id, p.jpeg FROM picture p JOIN message m ON m.id = p.message_id
    WHERE m.conversation_id = ? ORDER BY p.id"""

/** Without the text, see [textOfDocument]. */
private const val DOCUMENTS = """
    SELECT d.id, d.message_id, d.name, d.page_count FROM document d JOIN message m ON m.id = d.message_id
    WHERE m.conversation_id = ? ORDER BY d.id"""

private const val WEB_STEPS = """
    SELECT w.message_id, w.kind, w.text, w.title FROM web_step w JOIN message m ON m.id = w.message_id
    WHERE m.conversation_id = ? ORDER BY w.id"""

/** Reads the text of a document in pieces, because Android limits how much one row may hold while it is read. */
private fun SQLiteDatabase.textOfDocument(id: Long): String = buildString {
    val length = rows("SELECT length(text) FROM document WHERE id = ?", id) { getInt(0) }.single()
    // SQLite counts characters and not their bytes. The first one has the number 1.
    for (start in 1..length step PIECE) {
        append(rows("SELECT substr(text, ?, $PIECE) FROM document WHERE id = ?", start, id) { getString(0) }.single())
    }
}

/** Every character has at most four bytes, and there is room for two million. */
private const val PIECE = 400_000

private inline fun <T> SQLiteDatabase.inTransaction(work: () -> T): T {
    beginTransaction()
    try {
        return work().also { setTransactionSuccessful() }
    } finally {
        endTransaction()
    }
}

private fun <T> SQLiteDatabase.rows(statement: String, vararg values: Any, read: Cursor.() -> T): List<T> =
    rawQuery(statement, *values).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.read()) }
    }

private fun ModelChoice.columns() = ContentValues().apply {
    put("provider", provider.name)
    put("model", model)
    put("effort", effort?.name)
}

private fun Instructions?.columns() = ContentValues().also {
    it.put("instructions_name", this?.name)
    it.put("instructions", this?.text)
}

private fun Cursor.choice() = ModelChoice(
    provider = named<ProviderId>(getString(getColumnIndexOrThrow("provider"))) ?: ProviderId.OPENROUTER,
    model = getString(getColumnIndexOrThrow("model")),
    effort = named<Effort>(getString(getColumnIndexOrThrow("effort"))),
)

private fun ChatMessage.columns() = ContentValues().apply {
    val problem = (state as? State.Failed)?.problem
    put("text", text)
    put("thinking", thinking)
    put("state", state.columnName())
    put("problem", problem?.kind?.name)
    put("problem_detail", problem?.detail)
    put("hit_length_limit", receipt?.hitLengthLimit == true)
}

private fun State.columnName() = when (this) {
    State.Writing -> "WRITING"
    State.Done -> "DONE"
    State.Stopped -> "STOPPED"
    is State.Failed -> "FAILED"
}

private fun Usage.columns() = ContentValues().apply {
    put("sent_at", sentAt)
    put("duration_ms", durationMs)
    put("provider", choice.provider.name)
    put("privacy", choice.provider.privacy.name)
    put("model", choice.model)
    put("effort", choice.effort?.name)
    put("served_by", receipt.servedBy)
    put("tokens_in", receipt.tokensIn)
    put("tokens_out", receipt.tokensOut)
    put("tokens_thinking", receipt.tokensThinking)
    put("cost", receipt.cost)
    put("currency", "USD")
    put("is_estimate", receipt.isEstimate)
    put("generation_id", receipt.generationId)
    put("key_ending", keyEnding)
}

private fun Cursor.message() = ChatMessage(
    id = getLong(0),
    role = named<Role>(getString(1)) ?: Role.USER,
    text = getString(2),
    thinking = getString(3),
    state = when (getString(4)) {
        "DONE" -> State.Done
        "STOPPED" -> State.Stopped
        // Only a reply that is still running may be unfinished, and that one is never read from here.
        "WRITING" -> State.Failed(Problem(Problem.Kind.INTERRUPTED))
        else -> State.Failed(Problem(named<Problem.Kind>(getString(5)) ?: Problem.Kind.UNEXPECTED, getString(6)))
    },
    model = getString(8),
    provider = named<ProviderId>(getString(17)),
    parent = if (isNull(21)) null else getLong(21),
    timing = if (isNull(9)) null else Timing(getLong(18), getLong(19), named<Effort>(getString(20))),
    receipt = if (isNull(9)) {
        null
    } else {
        Receipt(
            servedBy = getString(10),
            tokensIn = if (isNull(11)) null else getInt(11),
            tokensOut = if (isNull(12)) null else getInt(12),
            cost = if (isNull(13)) null else getDouble(13),
            hitLengthLimit = getInt(7) != 0,
            tokensThinking = if (isNull(14)) null else getInt(14),
            generationId = getString(15),
            isEstimate = getInt(16) != 0,
        )
    },
)

private fun Cursor.getLongOrNull(column: Int): Long? = if (isNull(column)) null else getLong(column)
private fun Cursor.getIntOrNull(column: Int): Int? = if (isNull(column)) null else getInt(column)

private inline fun <reified T : Enum<T>> named(name: String?): T? = enumValues<T>().find { it.name == name }

private fun Cursor.values() = ContentValues().apply {
    for (column in 0 until columnCount) {
        val name = getColumnName(column)
        when (getType(column)) {
            Cursor.FIELD_TYPE_NULL -> putNull(name)
            Cursor.FIELD_TYPE_INTEGER -> put(name, getLong(column))
            Cursor.FIELD_TYPE_FLOAT -> put(name, getDouble(column))
            Cursor.FIELD_TYPE_BLOB -> put(name, getBlob(column))
            else -> put(name, getString(column))
        }
    }
}

private fun ContentValues.without(column: String) = apply { remove(column) }
