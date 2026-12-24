package app.tacet.chat.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLockTest {

    private var settings: Settings? = Settings(isLockOn = true, lockAfterMinutes = 1)
    private var hasScreenLock = true
    private var now = 1_000L
    private val lock = AppLock({ settings }, { hasScreenLock }, { now })

    private fun leaveFor(ms: Long) {
        lock.onHidden()
        now += ms
        lock.onShown()
    }

    @Test
    fun `is closed at the start and opens only after a confirmation`() {
        lock.onShown()
        assertTrue(lock.isClosed(settings!!))
        lock.open()
        assertFalse(lock.isClosed(settings!!))
    }

    @Test
    fun `closes after the chosen time and not before`() {
        lock.open()
        leaveFor(59_999)
        assertFalse(lock.isClosed(settings!!))
        // A short visit starts the time again.
        leaveFor(59_999)
        assertFalse(lock.isClosed(settings!!))
        leaveFor(60_000)
        assertTrue(lock.isClosed(settings!!))
    }

    @Test
    fun `closes at once when the user wants that, or when the settings are unknown`() {
        settings = Settings(isLockOn = true, lockAfterMinutes = 0)
        lock.open()
        leaveFor(0)
        assertTrue(lock.isClosed(settings!!))
        lock.open()
        settings = null
        leaveFor(1)
        assertTrue(lock.isClosed(Settings(isLockOn = true)))
    }

    @Test
    fun `is never closed when it is off or when the phone has no PIN to ask for`() {
        assertFalse(lock.isClosed(Settings()))
        hasScreenLock = false
        assertFalse(lock.isClosed(settings!!))
    }
}
