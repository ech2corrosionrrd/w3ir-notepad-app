package com.w3ir.notepad

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.w3ir.notepad.data.AppDatabase
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.data.NoteRepository
import com.w3ir.notepad.data.NoteTooLargeException
import com.w3ir.notepad.reminder.Repeat
import com.w3ir.notepad.security.KeystoreNoteCipher
import com.w3ir.notepad.util.BackupManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Repository against a real (in-memory) Room database and the real Android Keystore cipher:
 * private notes must never be stored as plaintext, and every path back must decrypt them.
 */
@RunWith(AndroidJUnit4::class)
class NoteRepositoryTest {

    private lateinit var db: AppDatabase
    private lateinit var repo: NoteRepository
    private val cipher = KeystoreNoteCipher()

    @Before
    fun setUp() {
        db = AppDatabase.inMemory(InstrumentationRegistry.getInstrumentation().targetContext)
        repo = NoteRepository(db, cipher)
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun lockedNote_isStoredEncrypted_withoutTags_andDecryptsBack() = runBlocking {
        val id = repo.saveNote(0L, "Пароль від Wi-Fi #секрет", isLocked = true)

        val stored = repo.getNoteById(id)!!
        assertTrue("stored as ciphertext", cipher.isEncrypted(stored.content))
        assertFalse(stored.content.contains("Wi-Fi"))
        assertEquals("tags of private notes are not stored", "", stored.tags)

        assertEquals("Пароль від Wi-Fi #секрет", repo.getNoteDecrypted(id)!!.content)
    }

    @Test
    fun editingALockedNote_keepsItEncrypted() = runBlocking {
        val id = repo.saveNote(0L, "v1", isLocked = true)
        // The editor passes isLocked=false for an existing note: the stored lock state must win
        repo.saveNote(id, "v2 secret", isLocked = false)
        val stored = repo.getNoteById(id)!!
        assertTrue(stored.isLocked)
        assertTrue(cipher.isEncrypted(stored.content))
        assertEquals("v2 secret", repo.getNoteDecrypted(id)!!.content)
    }

    @Test
    fun importingAnOversizedNote_skipsIt_andTheListStaysReadable() = runBlocking {
        val huge = "x".repeat(NoteRepository.MAX_STORED_BYTES + 1)
        // Fits as plain text, but not once encrypted and Base64-encoded
        val hugeWhenLocked = "y".repeat(NoteRepository.MAX_STORED_BYTES - 10)
        val largest = "z".repeat(NoteRepository.MAX_STORED_BYTES)
        val result = repo.importNotes(
            listOf(
                NoteEntity(content = huge),
                NoteEntity(content = hugeWhenLocked, isLocked = true),
                NoteEntity(content = largest),
                NoteEntity(content = "small #tag")
            )
        )
        assertEquals(2, result.imported)
        assertEquals(2, result.oversized)
        assertEquals(setOf(largest.length, 10), repo.getAllActiveNotesOnce().map { it.content.length }.toSet())
        assertEquals(listOf("#tag"), repo.getActiveTags())
    }

    @Test
    fun savingAnOversizedNote_failsInsteadOfStoringAnUnreadableRow() = runBlocking {
        val id = repo.saveNote(0L, "before")
        val res = runCatching { repo.saveNote(id, "x".repeat(NoteRepository.MAX_STORED_BYTES + 1)) }
        assertTrue(res.exceptionOrNull() is NoteTooLargeException)
        assertEquals("before", repo.getNoteById(id)!!.content)
    }

    @Test
    fun onlyAnEmptyExportFile_countsAsAPlaceholder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = java.io.File(context.cacheDir, "placeholder_test.w3ir")
        try {
            file.writeText("")
            assertTrue(BackupManager.isEmptyFile(context, android.net.Uri.fromFile(file)))
            file.writeText("old backup")
            assertFalse(BackupManager.isEmptyFile(context, android.net.Uri.fromFile(file)))
        } finally {
            file.delete()
        }
        assertFalse("unreadable is not empty", BackupManager.isEmptyFile(context, android.net.Uri.fromFile(file)))
    }

    @Test
    fun unlocking_restoresPlaintextAndTags() = runBlocking {
        val id = repo.saveNote(0L, "Купити #хліб", isLocked = true)
        repo.setLocked(id, false)
        val stored = repo.getNoteById(id)!!
        assertEquals("Купити #хліб", stored.content)
        assertEquals("#хліб", stored.tags)
        assertFalse(stored.isLocked)
    }

    @Test
    fun import_skipsDuplicates_andEncryptsPrivateNotes() = runBlocking {
        repo.saveNote(0L, "вже є")
        val result = repo.importNotes(
            listOf(
                NoteEntity(content = "вже є"),
                NoteEntity(content = "нова"),
                NoteEntity(content = "нова"),
                NoteEntity(content = "приватна", isLocked = true)
            )
        )
        assertEquals(2, result.imported)
        assertEquals(2, result.duplicates)
        val locked = repo.getAllActiveNotesOnce().single { it.isLocked }
        assertTrue(cipher.isEncrypted(locked.content))
    }

    @Test
    fun undoTrash_restoresPinAndRepeatingReminder() = runBlocking {
        val id = repo.saveNote(0L, "День народження")
        repo.setPinned(id, true)
        val future = System.currentTimeMillis() + 3_600_000L
        repo.setReminder(id, future, Repeat.YEARLY)
        val snapshot = repo.getNoteById(id)!!

        repo.moveToTrash(id)
        val next = repo.undoTrash(snapshot)

        val restored = repo.getNoteById(id)!!
        assertFalse(restored.isDeleted)
        assertTrue(restored.isPinned)
        assertEquals(future, next)
        assertEquals(future, restored.reminderAt)
        assertEquals(Repeat.YEARLY.code, restored.reminderRepeat)
        assertNotNull(restored.reminderAnchor)
    }

    @Test
    fun plaintextLockedNotes_getEncryptedOnStartup() = runBlocking {
        // e.g. written by an older version: locked flag set, text still plain
        db.noteDao().insert(NoteEntity(content = "старий секрет", isLocked = true, tags = "#x"))
        repo.encryptPlaintextLockedNotes()
        val stored = repo.getAllActiveNotesOnce().single()
        assertTrue(cipher.isEncrypted(stored.content))
        assertEquals("", stored.tags)
    }

    @Test
    fun batchOperations_pinColorTrashAndUndoMany() = runBlocking {
        val id1 = repo.saveNote(0L, "Перша")
        val id2 = repo.saveNote(0L, "Друга")
        val future = System.currentTimeMillis() + 3_600_000L
        repo.setReminder(id2, future, Repeat.DAILY)

        repo.setPinnedMany(listOf(id1, id2), true)
        repo.setColorLabelMany(listOf(id1, id2), 3)
        val beforeTrash = listOf(repo.getNoteById(id1)!!, repo.getNoteById(id2)!!)
        assertTrue(beforeTrash.all { it.isPinned && it.colorLabel == 3 })

        repo.moveToTrashMany(listOf(id1, id2))
        assertEquals(0, repo.getAllActiveNotesOnce().size)

        val reminders = repo.undoTrashMany(beforeTrash)
        assertEquals(2, repo.getAllActiveNotesOnce().size)
        assertEquals(listOf(id2 to future), reminders)
        assertTrue(repo.getAllActiveNotesOnce().all { it.isPinned && it.colorLabel == 3 })
    }

    @Test
    fun unlockedNoteStartingWithCipherPrefix_opensBacksUpAndLocksCleanly() = runBlocking {
        val literal = "enc1:not-actually-encrypted #test"
        val id = repo.saveNote(0L, literal, isLocked = false)

        // Must open without trying to decrypt
        assertEquals(literal, repo.getNoteDecrypted(id)!!.content)
        val backup = repo.getActiveNotesForBackup()
        assertEquals(0, backup.skippedLocked)
        assertEquals(literal, backup.notes.single().content)

        // Locking and unlocking must round-trip the literal prefix cleanly
        repo.setLocked(id, true)
        val encrypted = repo.getNoteById(id)!!
        assertTrue(encrypted.isLocked)
        assertTrue(cipher.isEncrypted(encrypted.content))
        assertTrue(encrypted.content != literal)
        assertEquals(literal, repo.getNoteDecrypted(id)!!.content)

        repo.setLocked(id, false)
        assertEquals(literal, repo.getNoteById(id)!!.content)
    }

    @Test
    fun hasAnyLockedNotes_countsTrashedPrivateNotesSoPinCannotBeRemoved() = runBlocking {
        val id = repo.saveNote(0L, "Секрет у кошику", isLocked = true)
        assertTrue(repo.hasLockedNotes())
        assertTrue(repo.hasAnyLockedNotes())

        repo.moveToTrash(id)
        assertFalse("active locked count excludes trash", repo.hasLockedNotes())
        assertTrue("any-locked count still sees trashed private note", repo.hasAnyLockedNotes())
    }
}
