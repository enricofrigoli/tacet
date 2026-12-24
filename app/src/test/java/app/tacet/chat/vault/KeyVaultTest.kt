package app.tacet.chat.vault

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.tacet.chat.provider.ChatEvent
import app.tacet.chat.provider.ChatRequest
import app.tacet.chat.provider.KeyCheck
import app.tacet.chat.provider.KeyStatus
import app.tacet.chat.provider.LlmProvider
import app.tacet.chat.provider.ModelList
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.provider.ProviderId.OPENROUTER
import java.io.File
import javax.crypto.KeyGenerator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KeyVaultTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val apiKey = "sk-or-v1-0123456789abcdef4f2a"
    private var masterKey = newMasterKey()
    private lateinit var file: File
    private lateinit var store: DataStore<Preferences>
    private lateinit var vault: KeyVault

    @Before
    fun createVault() {
        file = File(folder.root, "vault.preferences_pb")
        store = PreferenceDataStoreFactory.create { file }
        vault = KeyVault(store, Sealer { masterKey }) { KeyPlace.SECURITY_CHIP }
    }

    @Test
    fun `deletes the key of a provider that is gone, and nothing else`() = runBlocking {
        vault.save(OPENROUTER, apiKey)
        store.edit { for (name in listOf("PRIVATEMODE.sealed", "PRIVATEMODE.last_four", "history.sealed")) it[stringPreferencesKey(name)] = "x" }
        vault.deleteRetired()
        val left = store.data.first().asMap().keys.map { it.name }.toSet()
        assertEquals(setOf("OPENROUTER.sealed", "OPENROUTER.last_four", "history.sealed"), left)
        assertEquals(apiKey, vault.readerFor(OPENROUTER).read())
    }

    @Test
    fun `gives a saved key to its reader and only the last four characters to screens`() = runBlocking {
        vault.save(OPENROUTER, apiKey)
        assertEquals(apiKey, vault.readerFor(OPENROUTER).read())
        assertEquals(StoredKey("4f2a", KeyPlace.SECURITY_CHIP), vault.stored(OPENROUTER).first())
    }

    @Test
    fun `leaves no readable key on disk`() = runBlocking {
        vault.save(OPENROUTER, apiKey)
        val content = file.readBytes().toString(Charsets.ISO_8859_1)
        assertTrue(content.isNotEmpty())
        assertFalse(content.contains("sk-or"))
        assertFalse(content.contains("0123456789"))
    }

    @Test
    fun `forgets a deleted key`() = runBlocking {
        vault.save(OPENROUTER, apiKey)
        vault.delete(OPENROUTER)
        assertNull(vault.stored(OPENROUTER).first())
        assertNull(vault.readerFor(OPENROUTER).read())
    }

    @Test
    fun `asks for the key again when the master key is gone`() = runBlocking {
        vault.save(OPENROUTER, apiKey)
        masterKey = newMasterKey()
        assertNull(vault.readerFor(OPENROUTER).read())
    }

    @Test
    fun `setup stores only keys that belong on a phone`() = runBlocking {
        var clipboardCleared = 0
        val status = KeyStatus(1.0, 1.0, null)
        val refusal = Problem(Problem.Kind.KEY_REJECTED)
        val answers = mapOf(
            "sk-or-v1-accepted00" to KeyCheck.Accepted(status),
            "sk-or-v1-admin00000" to KeyCheck.AdminKey,
            "sk-or-v1-rejected00" to KeyCheck.Refused(refusal),
        )
        val setup = KeySetup(vault, mapOf(OPENROUTER to FakeProvider(answers))) { clipboardCleared++ }

        assertEquals(KeySetup.Result.WrongFormat, setup.checkAndSave(OPENROUTER, "sk-ant-something-else"))
        assertEquals(KeySetup.Result.WrongFormat, setup.checkAndSave(OPENROUTER, "sk-or-v1-two words"))
        assertEquals(KeySetup.Result.AdminKey, setup.checkAndSave(OPENROUTER, "sk-or-v1-admin00000"))
        assertEquals(KeySetup.Result.Refused(refusal), setup.checkAndSave(OPENROUTER, "sk-or-v1-rejected00"))
        assertNull(vault.stored(OPENROUTER).first())
        assertEquals(0, clipboardCleared)

        assertEquals(KeySetup.Result.Saved(OPENROUTER, status), setup.checkAndSave(OPENROUTER, "  sk-or-v1-accepted00\n"))
        assertEquals("sk-or-v1-accepted00", vault.readerFor(OPENROUTER).read())
        assertEquals(1, clipboardCleared)
    }

    @Test
    fun `sends a key only to the provider it belongs to`() = runBlocking {
        val sent = mutableListOf<Pair<ProviderId, String>>()
        val clients = ProviderId.entries.associateWith { id ->
            FakeProvider(emptyMap()) { key -> KeyCheck.Accepted(status = null).also { sent += id to key } }
        }
        val setup = KeySetup(vault, clients) { }
        val keys = mapOf(
            OPENROUTER to "sk-or-v1-0123456789ab",
            ProviderId.TINFOIL to "tk_0123456789abcdefghij",
            ProviderId.ANTHROPIC to "sk-ant-api03-0123456789-AA",
            ProviderId.OPENAI to "sk-proj-0123456789_ab",
        )
        for (provider in ProviderId.entries) for ((owner, key) in keys) {
            val result = setup.checkAndSave(provider, key)
            val expected = if (provider == owner) KeySetup.Result.Saved(provider, null) else KeySetup.Result.WrongFormat
            assertEquals("$owner's key for $provider", expected, result)
        }
        assertEquals(keys.toList(), sent)
        for ((owner, key) in keys) assertEquals(key, vault.readerFor(owner).read())

        // These can manage the account, or belong to a subscription. They are not even sent.
        assertEquals(KeySetup.Result.AdminKey, setup.checkAndSave(ProviderId.ANTHROPIC, "sk-ant-admin01-0123456789"))
        assertEquals(KeySetup.Result.AdminKey, setup.checkAndSave(ProviderId.OPENAI, "sk-admin-0123456789"))
        assertEquals(KeySetup.Result.AdminKey, setup.checkAndSave(ProviderId.TINFOIL, "admin_0123456789abcdef"))
        assertEquals(KeySetup.Result.WrongFormat, setup.checkAndSave(ProviderId.ANTHROPIC, "sk-ant-oat01-0123456789"))
        assertEquals(4, sent.size)
    }

    private fun newMasterKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private class FakeProvider(
        private val answers: Map<String, KeyCheck>,
        private val check: (String) -> KeyCheck = { answers.getValue(it) },
    ) : LlmProvider {
        override suspend fun checkKey(apiKey: String) = check(apiKey)
        override val models = MutableStateFlow<ModelList>(ModelList.Loading)
        override suspend fun loadModels() = Unit
        override fun stream(request: ChatRequest): Flow<ChatEvent> = emptyFlow()
    }
}
