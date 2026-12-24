package app.tacet.chat.vault

import java.security.InvalidKeyException
import java.security.ProviderException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Runs work with the master key, which Android refuses to use while the phone is locked.
 *
 * The app can start behind the lock screen, for example after a tap on a notification. Without waiting, a
 * history that is fine would look unreadable.
 */
class UnlockedPhone(private val pauseMs: Long = 200, private val isLocked: () -> Boolean = { false }) {

    suspend fun <T> run(work: () -> T): T = withContext(Dispatchers.IO) {
        // The key can still be refused for a moment after Android reports the phone as unlocked.
        repeat(RETRIES) {
            while (isLocked()) delay(pauseMs)
            try {
                return@withContext work()
            } catch (_: InvalidKeyException) {
                delay(pauseMs)
            } catch (_: ProviderException) {
                delay(pauseMs)
            }
        }
        work()
    }

    private companion object {
        const val RETRIES = 5
    }
}
