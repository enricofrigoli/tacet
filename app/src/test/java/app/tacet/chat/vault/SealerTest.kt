package app.tacet.chat.vault

import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SealerTest {

    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val sealer = Sealer { key }
    private val secret = "sk-or-v1-0123456789abcdef"

    @Test
    fun `opens what it sealed`() {
        val record = sealer.seal(secret.toByteArray(), "a")
        assertEquals(secret, sealer.open(record, "a").decodeToString())
    }

    @Test
    fun `hides the secret and never repeats a record`() {
        val first = sealer.seal(secret.toByteArray(), "a")
        val second = sealer.seal(secret.toByteArray(), "a")
        assertNotEquals(first, second)
        assertFalse(Base64.getDecoder().decode(first).decodeToString().contains("sk-or"))
    }

    @Test
    fun `refuses a record that belongs elsewhere`() {
        val record = sealer.seal(secret.toByteArray(), "a")
        assertThrows(GeneralSecurityException::class.java) { sealer.open(record, "b") }
    }

    @Test
    fun `refuses every changed or shortened record`() {
        val bytes = Base64.getDecoder().decode(sealer.seal(secret.toByteArray(), "a"))
        for (i in bytes.indices) {
            val changed = bytes.copyOf().also { it[i] = (it[i] + 1).toByte() }
            assertThrows("byte $i", GeneralSecurityException::class.java) { sealer.open(encode(changed), "a") }
            val shortened = bytes.copyOf(i)
            assertThrows("length $i", GeneralSecurityException::class.java) { sealer.open(encode(shortened), "a") }
        }
        assertThrows(GeneralSecurityException::class.java) { sealer.open("not base64!", "a") }
    }

    private fun encode(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
}
