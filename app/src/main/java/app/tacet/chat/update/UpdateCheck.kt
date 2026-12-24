package app.tacet.chat.update

import app.tacet.chat.settings.Settings
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Looks for a new version when the app is opened, at most once a day. The settings keep what it found. */
class UpdateCheck(
    /** Null for a version that nobody has published, such as one from another build. */
    val current: Version?,
    private val newest: suspend () -> Release?,
    private val change: ((Settings) -> Settings) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class State { IDLE, CHECKING, FAILED }

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state.asStateFlow()

    private var triedAt: Long? = null

    suspend fun checkIfDue(settings: Settings) {
        if (!settings.checksForUpdates || !isOlderThan(DAY_MS, settings.lastUpdateCheck)) return
        // Without the internet, every start of the app would try again.
        triedAt?.let { if (!isOlderThan(HOUR_MS, it)) return }
        check()
    }

    suspend fun check() {
        if (_state.value == State.CHECKING) return
        _state.value = State.CHECKING
        val now = clock()
        triedAt = now
        _state.value = try {
            val found = newest()
            change { it.copy(lastUpdateCheck = now, foundRelease = found) }
            State.IDLE
        } catch (_: IOException) {
            State.FAILED
        } finally {
            // When the check is cancelled, the next one must not wait for it.
            if (_state.value == State.CHECKING) _state.value = State.IDLE
        }
    }

    /** What was found, unless this version is already here. */
    fun updateIn(settings: Settings): Release? = settings.foundRelease?.takeIf { current != null && it.version > current }

    /** The update that the app still has to tell the user about. "Later" counts for one version. */
    fun toAnnounce(settings: Settings): Release? =
        updateIn(settings)?.takeIf { settings.checksForUpdates && it.version != settings.postponed }

    /** A time in the future counts as old, because the clock was wrong then. */
    private fun isOlderThan(age: Long, time: Long) = clock() - time !in 0 until age

    private companion object {
        const val HOUR_MS = 60 * 60 * 1_000L
        const val DAY_MS = 24 * HOUR_MS
    }
}
