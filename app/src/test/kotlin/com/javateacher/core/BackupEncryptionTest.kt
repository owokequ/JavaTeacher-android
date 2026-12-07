package com.javateacher.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupEncryptionTest {
    @Test
    fun passwordBackupRoundTripsAndRejectsWrongPasswordOrTampering() {
        val json = "{\"note\":\"Мои данные\"}".encodeToByteArray()
        val password = "correct password".toCharArray()
        val envelope = BackupEncryption.encrypt(json, password)
        assertTrue(BackupEncryption.isEncrypted(envelope))
        assertFalse(BackupEncryption.isEncrypted(json))
        assertArrayEquals(json, BackupEncryption.decrypt(envelope, password))
        assertFalse(envelope.contentEquals(BackupEncryption.encrypt(json, password)))
        assertThrows(IllegalArgumentException::class.java) {
            BackupEncryption.decrypt(envelope, "wrong password".toCharArray())
        }
        val modified = envelope.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
        assertThrows(IllegalArgumentException::class.java) { BackupEncryption.decrypt(modified, password) }
        assertThrows(IllegalArgumentException::class.java) { BackupEncryption.decrypt(envelope.copyOf(8), password) }
    }
}
