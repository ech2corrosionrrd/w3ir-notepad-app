package com.w3ir.notepad.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the text of private (locked) notes at rest. */
interface NoteCipher {
    fun isEncrypted(stored: String): Boolean
    fun encrypt(plain: String): String
    /** @throws Exception when the payload is corrupt or the key is gone. */
    fun decrypt(stored: String): String
}

/**
 * AES-256-GCM with a non-exportable key held in the Android Keystore (TEE/StrongBox when present).
 * A copied database file is useless without the device that created it.
 * Stored format: "enc1:<base64 iv>:<base64 ciphertext+tag>".
 */
class KeystoreNoteCipher : NoteCipher {

    @Volatile
    private var cachedKey: SecretKey? = null

    override fun isEncrypted(stored: String): Boolean = stored.startsWith(PREFIX)

    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        initWithRetry { cipher.init(Cipher.ENCRYPT_MODE, it) }
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return PREFIX + enc.encodeToString(cipher.iv) + ":" + enc.encodeToString(ct)
    }

    override fun decrypt(stored: String): String {
        require(isEncrypted(stored)) { "Not an encrypted payload" }
        val body = stored.removePrefix(PREFIX)
        val sep = body.indexOf(':')
        require(sep > 0) { "Malformed payload" }
        val dec = Base64.getDecoder()
        val iv = dec.decode(body.substring(0, sep))
        val ct = dec.decode(body.substring(sep + 1))
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val spec = GCMParameterSpec(TAG_BITS, iv)
        initWithRetry { cipher.init(Cipher.DECRYPT_MODE, it, spec) }
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    private inline fun initWithRetry(block: (SecretKey) -> Unit) {
        try {
            block(getOrCreateKey())
        } catch (_: GeneralSecurityException) {
            cachedKey = null
            block(getOrCreateKey())
        }
    }

    private fun getOrCreateKey(): SecretKey =
        cachedKey ?: synchronized(this) {
            cachedKey ?: loadOrGenerateKey().also { cachedKey = it }
        }

    private fun loadOrGenerateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    companion object {
        private const val PREFIX = "enc1:"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "w3ir_private_notes_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val TAG_BITS = 128
    }
}
