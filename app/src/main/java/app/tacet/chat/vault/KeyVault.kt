package app.tacet.chat.vault

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.tacet.chat.provider.ProviderId
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** Where the key that seals the API keys lives. */
enum class KeyPlace {
    SECURITY_CHIP,

    /** The protected area of the main processor, on a phone without a security chip. */
    SECURE_PROCESSOR,

    /** The same place, because the phone's security chip reported an error. */
    PROCESSOR_NOT_CHIP,
    SOFTWARE,
}

/** What the screens may know about a stored API key. [sealedBy] is null when Android could not tell. */
data class StoredKey(val lastFour: String, val sealedBy: KeyPlace?)

/** The view of the vault that screens get. They can save or delete a key, but never read one. */
interface KeySlots {
    fun stored(provider: ProviderId): Flow<StoredKey?>
    suspend fun save(provider: ProviderId, apiKey: String)
    suspend fun delete(provider: ProviderId)
}

/** Handed to one provider client, which can read its own key and no other. */
fun interface KeyReader {
    /** Returns null when there is no key, or when the stored one can no longer be opened. */
    suspend fun read(): String?
}

/** Keeps API keys on disk in sealed form only. */
class KeyVault(
    private val store: DataStore<Preferences>,
    private val sealer: Sealer,
    private val phone: UnlockedPhone = UnlockedPhone(),
    private val keyPlace: () -> KeyPlace?,
) : KeySlots {

    override fun stored(provider: ProviderId): Flow<StoredKey?> = store.data
        .map { it[lastFourOf(provider)] }
        .distinctUntilChanged()
        .map { lastFour -> lastFour?.let { StoredKey(it, keyPlace()) } }
        .flowOn(Dispatchers.IO)

    override suspend fun save(provider: ProviderId, apiKey: String) {
        val record = phone.run { sealer.seal(apiKey.toByteArray(), contextOf(provider)) }
        store.edit {
            it[recordOf(provider)] = record
            it[lastFourOf(provider)] = apiKey.takeLast(4)
        }
    }

    override suspend fun delete(provider: ProviderId) {
        store.edit {
            it.remove(recordOf(provider))
            it.remove(lastFourOf(provider))
        }
    }

    /** Deletes the keys of providers that the app no longer supports. */
    suspend fun deleteRetired() {
        val retired = RETIRED.flatMap { listOf(stringPreferencesKey("$it.$SEALED"), stringPreferencesKey("$it.$LAST_FOUR")) }
        try {
            if (retired.any { it in store.data.first() }) store.edit { kept -> retired.forEach { kept.remove(it) } }
        } catch (_: IOException) {
            // The next start of the app tries again.
        }
    }

    /** The key is opened for each request and is not kept in memory between requests. */
    fun readerFor(provider: ProviderId) = KeyReader {
        val record = store.data.first()[recordOf(provider)] ?: return@KeyReader null
        try {
            phone.run { sealer.open(record, contextOf(provider)).decodeToString() }
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: ProviderException) {
            null
        }
    }

    private fun recordOf(provider: ProviderId) = stringPreferencesKey("${provider.name}.$SEALED")
    private fun lastFourOf(provider: ProviderId) = stringPreferencesKey("${provider.name}.$LAST_FOUR")

    /** Ties a record to its provider and address, so it cannot be swapped into another slot. */
    private fun contextOf(provider: ProviderId) = "tacet|${provider.name}|${provider.host}"

    private companion object {
        const val SEALED = "sealed"
        const val LAST_FOUR = "last_four"

        /** Named one by one, because the key of the history is in the same file. */
        val RETIRED = listOf("PRIVATEMODE")
    }
}
