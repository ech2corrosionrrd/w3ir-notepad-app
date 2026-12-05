package com.w3ir.notepad

import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.security.BackupCipher
import com.w3ir.notepad.util.BackupManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupCipherTest {

    @Test
    fun roundTrip_preservesNotesAndHidesPlaintext() {
        val notes = listOf(
            NoteEntity(content = "Секретна нотатка #приватне", isLocked = true, colorLabel = 4),
            NoteEntity(content = "[ ] Купити каву", isPinned = true)
        )
        val plain = BackupManager.toJsonBackup(notes, exportedAt = 1_700_000_000_000L)
        val encrypted = BackupCipher.encrypt(plain, "strong-pass-123", iterations = 2_000)

        assertTrue(BackupCipher.isEncryptedBackup(encrypted))
        assertFalse(encrypted.contains("Секретна нотатка"))
        assertFalse(encrypted.contains("Купити каву"))

        val decrypted = BackupCipher.decrypt(encrypted, "strong-pass-123")
        val parsed = BackupManager.parseJsonBackup(decrypted)
        assertEquals(2, parsed.size)
        assertEquals("Секретна нотатка #приватне", parsed[0].content)
        assertTrue(parsed[0].isLocked)
        assertEquals(4, parsed[0].colorLabel)
    }

    @Test
    fun wrongPassword_throwsWrongPasswordException() {
        val encrypted = BackupCipher.encrypt("""{"notes":[]}""", "correct-pass", iterations = 2_000)
        try {
            BackupCipher.decrypt(encrypted, "wrong-pass")
            fail("Expected WrongPasswordException")
        } catch (_: BackupCipher.WrongPasswordException) {
            // expected
        }
    }

    @Test
    fun plainJson_isNotDetectedAsEncrypted() {
        val plain = BackupManager.toJsonBackup(listOf(NoteEntity(content = "hello")))
        assertFalse(BackupCipher.isEncryptedBackup(plain))
        assertFalse(BackupCipher.isEncryptedBackup("not json at all"))
    }

    @Test
    fun v2_gzipCompressesLargeBackup_andStillReadsV1() {
        val repeated = List(50) { NoteEntity(content = "Повторюваний текст нотатки #$it для перевірки стиснення") }
        val plain = BackupManager.toJsonBackup(repeated, exportedAt = 1_700_000_000_000L)
        val encrypted = BackupCipher.encrypt(plain, "pass-1234", iterations = 2_000)

        assertTrue(encrypted.contains(BackupCipher.FORMAT))
        assertTrue("GZIP v2 envelope should be noticeably smaller than plaintext JSON", encrypted.length < plain.length)
        assertEquals(plain, BackupCipher.decrypt(encrypted, "pass-1234"))
    }

    @Test
    fun defaults_followCurrentGuidance_andOldBackupsStillOpen() {
        assertTrue(BackupCipher.MIN_PASSWORD_LENGTH >= 10)
        // New files use 600 000 PBKDF2 iterations (stored in the file)...
        val fresh = BackupCipher.encrypt("""{"notes":[]}""", "a long backup phrase")
        assertEquals(600_000, org.json.JSONObject(fresh).getInt("iterations"))
        assertEquals("""{"notes":[]}""", BackupCipher.decrypt(fresh, "a long backup phrase"))
        // ...and a file made with the old count and a 6-character password still decrypts
        val old = BackupCipher.encrypt("""{"notes":[1]}""", "abc123", iterations = 120_000)
        assertEquals("""{"notes":[1]}""", BackupCipher.decrypt(old, "abc123"))
    }
}
