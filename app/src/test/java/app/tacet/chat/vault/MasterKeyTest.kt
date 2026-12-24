package app.tacet.chat.vault

import java.security.InvalidAlgorithmParameterException
import java.security.InvalidKeyException
import java.security.ProviderException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MasterKeyTest {

    private fun generate(inSecurityChip: Boolean) = if (inSecurityChip) "chip" else "processor"

    @Test
    fun `prefers the security chip and does without one that fails`() {
        assertEquals("chip", chipOrProcessor(::generate) { true })
        assertEquals("processor", chipOrProcessor(::generate) { false })
        for (error in listOf(ProviderException("No chip"), InvalidAlgorithmParameterException())) {
            assertEquals("processor", chipOrProcessor({ if (it) throw error else generate(false) }) { true })
        }
        for (error in listOf(ProviderException("Busy"), InvalidKeyException())) {
            assertEquals("processor", chipOrProcessor(::generate) { throw error })
        }
    }

    @Test
    fun `does not hide an error of the processor`() {
        assertThrows(ProviderException::class.java) { chipOrProcessor<String>({ throw ProviderException() }) { true } }
    }
}
