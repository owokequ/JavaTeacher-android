package com.javateacher.core

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Versioned password-protected envelope around the unchanged portable JSON backup. */
internal object BackupEncryption {
    private val magic = "JTBACK01".encodeToByteArray()
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private const val TAG_BITS = TAG_BYTES * 8
    private const val ITERATIONS = 600_000
    private val headerSize = magic.size + SALT_BYTES + NONCE_BYTES
    val overhead: Int get() = headerSize + TAG_BYTES

    fun isEncrypted(bytes: ByteArray): Boolean = bytes.size >= magic.size &&
        magic.indices.all { bytes[it] == magic[it] }

    fun encrypt(json: ByteArray, password: CharArray): ByteArray {
        require(password.size in 8..1024) { "Пароль должен содержать от 8 до 1024 символов." }
        val random = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val header = magic + salt + nonce
        val cipher = cipher(Cipher.ENCRYPT_MODE, password, salt, nonce)
        cipher.updateAAD(header)
        val result = ByteArray(header.size + cipher.getOutputSize(json.size))
        header.copyInto(result)
        cipher.doFinal(json, 0, json.size, result, header.size)
        return result
    }

    fun decrypt(envelope: ByteArray, password: CharArray): ByteArray {
        require(isEncrypted(envelope) && envelope.size >= overhead) { "Повреждённая зашифрованная копия." }
        require(password.size in 8..1024) { "Неверный пароль или повреждённая копия." }
        val salt = envelope.copyOfRange(magic.size, magic.size + SALT_BYTES)
        val nonce = envelope.copyOfRange(magic.size + SALT_BYTES, headerSize)
        val cipher = cipher(Cipher.DECRYPT_MODE, password, salt, nonce)
        cipher.updateAAD(envelope, 0, headerSize)
        return try {
            cipher.doFinal(envelope, headerSize, envelope.size - headerSize)
        } catch (_: AEADBadTagException) {
            throw IllegalArgumentException("Неверный пароль или повреждённая копия.")
        }
    }

    private fun cipher(mode: Int, password: CharArray, salt: ByteArray, nonce: ByteArray): Cipher {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            }
        } finally {
            key.fill(0)
        }
    }
}
