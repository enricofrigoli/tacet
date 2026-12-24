package app.tacet.chat.vault

import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts small secrets with AES-256-GCM.
 *
 * Every record is bound to a context, such as the provider it belongs to. A record that was changed,
 * or that is opened with another context, fails to open.
 *
 * Record layout before Base64: version (1 byte), nonce length (1 byte), nonce, ciphertext with tag.
 */
class Sealer(private val masterKey: () -> SecretKey) {

    fun seal(secret: ByteArray, context: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // The nonce is chosen by the cipher. The Android Keystore does not allow anything else.
        cipher.init(Cipher.ENCRYPT_MODE, masterKey())
        cipher.updateAAD(context.toByteArray())
        val ciphertext = cipher.doFinal(secret)
        val record = byteArrayOf(VERSION, cipher.iv.size.toByte()) + cipher.iv + ciphertext
        return Base64.getEncoder().encodeToString(record)
    }

    /** Throws [GeneralSecurityException] when the record cannot be opened. */
    fun open(record: String, context: String): ByteArray {
        val bytes = try {
            Base64.getDecoder().decode(record)
        } catch (e: IllegalArgumentException) {
            throw GeneralSecurityException("Record is not Base64", e)
        }
        val nonceLength = bytes.getOrElse(1) { 0 }.toInt()
        val bodyStart = 2 + nonceLength
        // A record that is too short for the tag is refused here, because ciphers disagree on how to report it.
        if (bytes.firstOrNull() != VERSION || nonceLength <= 0 || bytes.size < bodyStart + TAG_BITS / 8) {
            throw GeneralSecurityException("Unknown record format")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(TAG_BITS, bytes, 2, nonceLength))
        cipher.updateAAD(context.toByteArray())
        return cipher.doFinal(bytes, bodyStart, bytes.size - bodyStart)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val VERSION: Byte = 1
    }
}
