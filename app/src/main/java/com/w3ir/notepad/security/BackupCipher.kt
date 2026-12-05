package com.w3ir.notepad.security

import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-based AES-256-GCM encryption for portable backups (.w3ir).
 *
 * Uses PBKDF2-HMAC-SHA256 with a random 128-bit salt and a random 96-bit GCM IV.
 * Format v2 GZIP-compresses the JSON payload before encryption; v1 (uncompressed) remains
 * readable for backward compatibility. Pure JVM so it is covered by fast unit tests.
 */
object BackupCipher {

    const val FORMAT_V1 = "w3ir-enc-v1"
    const val FORMAT = "w3ir-enc-v2"
    private val SUPPORTED_FORMATS = setOf(FORMAT_V1, FORMAT)
    /** New passwords only; older backups with shorter passwords still open. */
    const val MIN_PASSWORD_LENGTH = 10
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    /**
     * OWASP 2023 guidance for PBKDF2-HMAC-SHA256. The count is stored in each file, so backups made
     * with the earlier 120 000 still decrypt (decrypt() accepts 1 000..1 000 000).
     */
    const val DEFAULT_ITERATIONS = 600_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val MAX_DECOMPRESSED_BYTES = 64 * 1024 * 1024

    class WrongPasswordException : Exception("Wrong backup password or corrupted archive")

    fun isEncryptedBackup(raw: String): Boolean {
        val trimmed = raw.trimStart()
        if (!trimmed.startsWith("{")) return false
        return runCatching { JSONObject(trimmed).optString("format") in SUPPORTED_FORMATS }.getOrDefault(false)
    }

    fun encrypt(plainJson: String, password: String, iterations: Int = DEFAULT_ITERATIONS): String {
        require(password.isNotEmpty()) { "Password must not be empty" }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }
        val key = deriveKey(password, salt, iterations)
        val payload = gzip(plainJson.toByteArray(StandardCharsets.UTF_8))
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val ct = cipher.doFinal(payload)
        val enc = Base64.getEncoder()
        return JSONObject().apply {
            put("app", "W3irNotepad")
            put("format", FORMAT)
            put("compression", "gzip")
            put("kdf", KDF_ALGORITHM)
            put("iterations", iterations)
            put("salt", enc.encodeToString(salt))
            put("iv", enc.encodeToString(iv))
            put("ciphertext", enc.encodeToString(ct))
        }.toString(2)
    }

    fun decrypt(envelope: String, password: String): String {
        val obj = JSONObject(envelope)
        val format = obj.optString("format")
        require(format in SUPPORTED_FORMATS) { "Unsupported encrypted backup format" }
        val iterations = obj.getInt("iterations")
        require(iterations in 1_000..1_000_000) { "Invalid KDF iterations" }
        val dec = Base64.getDecoder()
        val salt = dec.decode(obj.getString("salt"))
        val iv = dec.decode(obj.getString("iv"))
        val ct = dec.decode(obj.getString("ciphertext"))
        val key = deriveKey(password, salt, iterations)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val rawBytes = try {
            cipher.doFinal(ct)
        } catch (_: AEADBadTagException) {
            throw WrongPasswordException()
        }
        val plainBytes = if (format == FORMAT && obj.optString("compression") == "gzip") {
            gunzipLimited(rawBytes)
        } else {
            rawBytes
        }
        return String(plainBytes, StandardCharsets.UTF_8)
    }

    private fun gzip(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(input) }
        return out.toByteArray()
    }

    private fun gunzipLimited(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        GZIPInputStream(ByteArrayInputStream(input)).use { gis ->
            while (true) {
                val n = gis.read(buf)
                if (n < 0) break
                total += n
                require(total <= MAX_DECOMPRESSED_BYTES) { "Backup exceeds maximum decompressed size" }
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        try {
            val encoded = SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
            return SecretKeySpec(encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
