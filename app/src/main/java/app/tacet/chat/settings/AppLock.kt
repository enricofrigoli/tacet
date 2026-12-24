package app.tacet.chat.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Decides when the app must ask who is using it. Call everything from the main thread.
 *
 * The lock keeps people out of the screens. The keys and chats are encrypted with or without it.
 *
 * Its state is Compose state and not a flow, so that the first picture after a return already shows the lock.
 */
class AppLock(
    private val settings: () -> Settings?,
    /** Without a PIN on the phone, there is nothing to ask for. Removing the PIN takes the PIN. */
    private val hasScreenLock: () -> Boolean,
    /** Milliseconds that also count while the phone sleeps. */
    private val clock: () -> Long,
) {
    private var isOpen by mutableStateOf(false)
    private var hiddenAt: Long? = null

    fun isClosed(settings: Settings): Boolean = settings.isLockOn && !isOpen && hasScreenLock()

    /** Android confirmed the fingerprint or PIN. */
    fun open() {
        isOpen = true
    }

    fun onHidden() {
        hiddenAt = clock()
    }

    fun onShown() {
        val away = clock() - (hiddenAt ?: return)
        hiddenAt = null
        val limit = settings()?.lockAfterMinutes ?: 0
        if (away >= limit * 60_000L) isOpen = false
    }
}
