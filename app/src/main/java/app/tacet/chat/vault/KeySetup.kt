package app.tacet.chat.vault

import app.tacet.chat.provider.KeyCheck
import app.tacet.chat.provider.KeyStatus
import app.tacet.chat.provider.LlmProvider
import app.tacet.chat.provider.Problem
import app.tacet.chat.provider.ProviderId
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException

/** Checks a typed key and stores it only if it is safe to keep on a phone. */
class KeySetup(
    private val keys: KeySlots,
    private val clients: Map<ProviderId, LlmProvider>,
    private val clearClipboard: () -> Unit,
) {
    sealed interface Result {
        /** [status] is null when the provider says nothing about the key's limits. */
        data class Saved(val provider: ProviderId, val status: KeyStatus?) : Result
        data object WrongFormat : Result
        data object AdminKey : Result
        data class Refused(val problem: Problem) : Result
        data object NotStored : Result
    }

    suspend fun checkAndSave(provider: ProviderId, typed: String): Result {
        val apiKey = typed.trim()
        // Both checks come first, so that a key is never sent to a provider it does not belong to.
        if (ADMIN.matches(apiKey)) return Result.AdminKey
        if (!formatOf(provider).matches(apiKey)) return Result.WrongFormat
        return when (val check = clients.getValue(provider).checkKey(apiKey)) {
            is KeyCheck.Accepted -> store(provider, apiKey, check.status)
            KeyCheck.AdminKey -> Result.AdminKey
            is KeyCheck.Refused -> Result.Refused(check.problem)
        }
    }

    private suspend fun store(provider: ProviderId, apiKey: String, status: KeyStatus?): Result {
        try {
            keys.save(provider, apiKey)
        } catch (_: GeneralSecurityException) {
            return Result.NotStored
        } catch (_: ProviderException) {
            return Result.NotStored
        } catch (_: IOException) {
            return Result.NotStored
        }
        clearClipboard()
        return Result.Saved(provider, status)
    }

    private companion object {
        /** Anthropic, OpenAI and Tinfoil show in the key itself that it can manage the account. */
        val ADMIN = Regex("(sk-(ant-)?admin|admin_).*")

        fun formatOf(provider: ProviderId) = when (provider) {
            ProviderId.OPENROUTER -> Regex("sk-or-[A-Za-z0-9_-]{10,}")
            ProviderId.TINFOIL -> Regex("tk_[A-Za-z0-9_-]{10,}")
            ProviderId.ANTHROPIC -> Regex("sk-ant-api[A-Za-z0-9_-]{10,}")
            ProviderId.OPENAI -> Regex("sk-(?!or-|ant-)[A-Za-z0-9_-]{10,}")
        }
    }
}
