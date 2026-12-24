package app.tacet.chat.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.tacet.chat.provider.ProviderId
import app.tacet.chat.vault.KeySetup
import app.tacet.chat.vault.KeySlots
import app.tacet.chat.vault.StoredKey
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class KeyViewModel(
    private val keys: KeySlots,
    private val setup: KeySetup,
    private val onChanged: () -> Unit,
) : ViewModel() {

    /** What is known about each stored key. Null until the storage has been read. */
    val stored: StateFlow<Map<ProviderId, StoredKey>?> =
        combine(ProviderId.entries.map { keys.stored(it) }) { found ->
            ProviderId.entries.zip(found).mapNotNull { (provider, key) -> key?.let { provider to it } }.toMap()
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The provider that the key screen is about. */
    var provider by mutableStateOf(ProviderId.OPENROUTER)
        private set

    var isChecking by mutableStateOf(false)
        private set

    /** How the last attempt to add a key ended. */
    var result by mutableStateOf<KeySetup.Result?>(null)
        private set

    fun choose(provider: ProviderId) {
        // A key that is being checked belongs to the provider it was typed for.
        if (isChecking) return
        this.provider = provider
        clearResult()
    }

    fun save(typed: String) {
        if (isChecking) return
        isChecking = true
        result = null
        viewModelScope.launch {
            result = setup.checkAndSave(provider, typed)
            isChecking = false
            if (result is KeySetup.Result.Saved) onChanged()
        }
    }

    /** Forgets how the last attempt ended, before the key screen opens again. */
    fun clearResult() {
        result = null
    }

    fun remove(provider: ProviderId) {
        clearResult()
        viewModelScope.launch {
            keys.delete(provider)
            onChanged()
        }
    }
}
