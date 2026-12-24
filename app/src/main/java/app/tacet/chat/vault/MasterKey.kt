package app.tacet.chat.vault

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * Tries the security chip first. Many phones have none, and some report an error. Then the key belongs in the main
 * processor, which every phone has. A new key takes the place of one that does not work.
 */
internal fun <K> chipOrProcessor(generate: (inSecurityChip: Boolean) -> K, works: (K) -> Boolean): K {
    try {
        val key = generate(true)
        if (works(key)) return key
    } catch (_: ProviderException) {
        // A missing chip is reported in this way too.
    } catch (_: GeneralSecurityException) {
        // The chip does not know this kind of key.
    }
    return generate(false)
}

/**
 * The AES-256 key that seals all API keys.
 *
 * It is created inside the phone's security chip, if there is one that works, and otherwise in the protected area of
 * the main processor. The app can use it but never read it, and it works only while the phone is unlocked. The app lock is separate from it, because the user can turn that off.
 */
internal object MasterKey {

    private const val STORE = "AndroidKeyStore"
    private const val ALIAS = "tacet.master.v1"
    private const val CIPHER = "AES/GCM/NoPadding"

    @Synchronized
    fun get(): SecretKey {
        val keyStore = KeyStore.getInstance(STORE).apply { load(null) }
        return keyStore.getKey(ALIAS, null) as? SecretKey ?: create()
    }

    /** After this, nothing that the key sealed can ever be opened again. The next use creates a new key. */
    @Synchronized
    fun delete() {
        try {
            KeyStore.getInstance(STORE).apply { load(null) }.deleteEntry(ALIAS)
        } catch (_: GeneralSecurityException) {
            // The sealed records are deleted as well, so there is nothing left for the key to open.
        }
    }

    /** Asks Android where the key really is, instead of assuming that the request was honoured. */
    fun place(): KeyPlace? = try {
        val key = get()
        val info = SecretKeyFactory.getInstance(key.algorithm, STORE)
            .getKeySpec(key, KeyInfo::class.java) as KeyInfo
        when (info.securityLevel) {
            KeyProperties.SECURITY_LEVEL_STRONGBOX -> KeyPlace.SECURITY_CHIP
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> KeyPlace.SECURE_PROCESSOR
            else -> KeyPlace.SOFTWARE
        }
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: ProviderException) {
        null
    }

    private fun create(): SecretKey = chipOrProcessor(::generate, ::works)

    /** Uses the key once. A few chips create a key and then report an error when it is used. */
    private fun works(key: SecretKey): Boolean {
        val probe = ByteArray(32) { it.toByte() }
        val sealing = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key) }
        val sealed = sealing.doFinal(probe)
        val opening = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealing.iv)) }
        return opening.doFinal(sealed).contentEquals(probe)
    }

    private fun generate(inSecurityChip: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUnlockedDeviceRequired(true)
            .setIsStrongBoxBacked(inSecurityChip)
            .build()
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE)
        generator.init(spec)
        return generator.generateKey()
    }
}
