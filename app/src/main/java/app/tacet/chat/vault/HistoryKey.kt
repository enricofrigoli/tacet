package app.tacet.chat.vault

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.security.SecureRandom
import kotlinx.coroutines.flow.first

/** The key of the encrypted chat history. The security chip seals it, like the API keys. */
class HistoryKey(
    private val store: DataStore<Preferences>,
    private val sealer: Sealer,
    private val phone: UnlockedPhone = UnlockedPhone(),
) {

    /** Returns null when there is no key, or when the stored one cannot be opened. */
    suspend fun read(): ByteArray? {
        val record = store.data.first()[RECORD] ?: return null
        return try {
            phone.run { sealer.open(record, CONTEXT) }
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: ProviderException) {
            null
        }
    }

    /** Replaces the key. A history that was encrypted with the old one can never be read again. */
    suspend fun create(): ByteArray {
        val key = ByteArray(LENGTH).also { SecureRandom().nextBytes(it) }
        val record = phone.run { sealer.seal(key, CONTEXT) }
        store.edit { it[RECORD] = record }
        return key
    }

    suspend fun delete() {
        store.edit { it.remove(RECORD) }
    }

    private companion object {
        const val LENGTH = 32
        const val CONTEXT = "tacet|history"
        val RECORD = stringPreferencesKey("history.sealed")
    }
}
