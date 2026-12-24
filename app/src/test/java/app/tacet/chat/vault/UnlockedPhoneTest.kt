package app.tacet.chat.vault

import java.security.InvalidKeyException
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class UnlockedPhoneTest {

    @Volatile
    private var isLocked = true
    private var tries = 0
    private val phone = UnlockedPhone(pauseMs = 1) { isLocked }

    @Test
    fun `waits for the unlock and does not touch the key before it`() = runBlocking {
        val result = async { phone.run { ++tries } }
        delay(100)
        assertFalse(result.isCompleted)
        assertEquals(0, tries)
        isLocked = false
        assertEquals(1, withTimeout(5_000) { result.await() })
    }

    @Test
    fun `tries again when the key is refused right after the unlock`() = runBlocking {
        isLocked = false
        assertEquals("open", phone.run { if (++tries < 3) throw InvalidKeyException() else "open" })
    }

    @Test
    fun `gives up on a key that stays refused, and at once on a damaged record`() {
        isLocked = false
        assertThrows(InvalidKeyException::class.java) { runBlocking { phone.run { throw InvalidKeyException() } } }
        assertThrows(AEADBadTagException::class.java) {
            runBlocking { phone.run { tries++; throw AEADBadTagException() } }
        }
        assertEquals(1, tries)
    }
}
