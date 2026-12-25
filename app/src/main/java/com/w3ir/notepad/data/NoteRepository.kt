package com.w3ir.notepad.data

import androidx.room.withTransaction
import com.w3ir.notepad.reminder.Recurrence
import com.w3ir.notepad.reminder.Repeat
import com.w3ir.notepad.security.NoteCipher
import com.w3ir.notepad.util.TextUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

/** Outcome of an import: notes added, skipped as duplicates and skipped as too large to store. */
data class ImportResult(val imported: Int, val duplicates: Int, val oversized: Int = 0)

/** The stored form would not fit Android's SQLite CursorWindow and could never be read back. */
class NoteTooLargeException : IllegalStateException("Note is too large to store")

/** Plaintext notes prepared for backup, plus how many private notes could not be decrypted. */
data class DecryptedNotes(val notes: List<NoteEntity>, val skippedLocked: Int)

/**
 * Single entry point to note storage.
 *
 * Locked notes are stored encrypted (see [NoteCipher]); the repository encrypts on write and
 * decrypts only in the explicit "...Decrypted"/"ForEditing" reads. Flows return the stored form,
 * so list UIs never hold the plaintext of private notes.
 */
class NoteRepository(
    private val db: AppDatabase,
    private val cipher: NoteCipher
) {
    private val dao = db.noteDao()
    /** Serializes editor writes & subsequent loads across ViewModel instances. */
    private val writeMutex = Mutex()

    suspend fun <T> withWriteLock(block: suspend () -> T): T = writeMutex.withLock { block() }

    fun observeActiveNotes(): Flow<List<NoteEntity>> = dao.observeActiveNotes()

    fun observeDeletedNotes(): Flow<List<NoteEntity>> = dao.observeDeletedNotes()

    /** Stored form (ciphertext for locked notes). Use for metadata only. */
    suspend fun getNoteById(id: Long): NoteEntity? = dao.getNoteById(id)

    /**
     * Plaintext note for the editor, export or sharing.
     * @throws Exception if a locked note cannot be decrypted (never hand ciphertext to an editor).
     */
    suspend fun getNoteDecrypted(id: Long): NoteEntity? = dao.getNoteById(id)?.let { decrypt(it) }

    /** Plaintext of all active notes, for backups, reporting how many locked notes failed to decrypt. */
    suspend fun getActiveNotesForBackup(): DecryptedNotes {
        val out = mutableListOf<NoteEntity>()
        var skipped = 0
        dao.getAllActiveNotesOnce().forEach { note ->
            val decrypted = runCatching { decrypt(note) }.getOrNull()
            if (decrypted != null) out.add(decrypted) else skipped++
        }
        return DecryptedNotes(out, skipped)
    }

    /** Plaintext of all active notes, for backups. Undecryptable notes are skipped. */
    suspend fun getActiveNotesDecrypted(): List<NoteEntity> = getActiveNotesForBackup().notes

    suspend fun getAllActiveNotesOnce(): List<NoteEntity> = dao.getAllActiveNotesOnce()

    suspend fun hasLockedNotes(): Boolean = dao.countActiveLocked() > 0

    /** Includes locked notes in the Trash, which can still be restored and require auth to purge. */
    suspend fun hasAnyLockedNotes(): Boolean = dao.countAllLocked() > 0

    suspend fun findActiveNoteIdByContent(content: String): Long? =
        dao.findActiveUnlockedIdByContent(content)

    /** Distinct tags of all active notes, sorted; reads no note text. */
    suspend fun getActiveTags(): List<String> =
        dao.getActiveTagStrings().flatMap { it.split(' ') }.filter { it.isNotEmpty() }.distinct().sorted()

    suspend fun findActiveNoteIdByCreatedAt(createdAt: Long): Long? =
        dao.findActiveIdByCreatedAt(createdAt)

    /**
     * Inserts (id <= 0) or updates a note's text. For an existing note the stored lock state wins,
     * so a concurrent lock toggle can never be undone by a stale save.
     */
    suspend fun saveNote(
        id: Long,
        content: String,
        isPinned: Boolean = false,
        isLocked: Boolean = false,
        colorLabel: Int = 0,
        createdAtOverride: Long? = null
    ): Long = db.withTransaction {
        val now = System.currentTimeMillis()
        val existing = if (id > 0L) dao.getNoteById(id) else null
        if (existing != null) {
            dao.update(
                existing.copy(
                    content = encode(content, existing.isLocked),
                    tags = tagsFor(content, existing.isLocked),
                    updatedAt = now
                )
            )
            existing.id
        } else {
            val created = createdAtOverride?.takeIf { it > 0L } ?: now
            dao.insert(
                NoteEntity(
                    content = encode(content, isLocked),
                    createdAt = created,
                    updatedAt = now,
                    isPinned = isPinned,
                    isLocked = isLocked,
                    tags = tagsFor(content, isLocked),
                    colorLabel = colorLabel
                )
            )
        }
    }

    /** Re-encodes the note so that its stored form always matches its lock state. */
    suspend fun setLocked(id: Long, locked: Boolean) = db.withTransaction {
        val note = dao.getNoteById(id) ?: return@withTransaction
        if (note.isLocked == locked && cipher.isEncrypted(note.content) == locked) return@withTransaction
        val plain = decrypt(note).content
        dao.update(note.copy(isLocked = locked, content = encode(plain, locked), tags = tagsFor(plain, locked)))
    }

    /**
     * Imports plaintext notes (from a backup), skipping exact duplicates of notes already present
     * and duplicates inside the backup itself.
     */
    suspend fun importNotes(notes: List<NoteEntity>): ImportResult = db.withTransaction {
        val known = HashSet<String>()
        dao.getAllActiveNotesOnce().forEach { n ->
            runCatching { known.add(decrypt(n).content) }
        }
        val fresh = notes.filter { known.add(it.content) }
        val now = System.currentTimeMillis()
        // One unreadably large row would break every query that returns the whole list
        val storable = fresh.map { n -> prepareImportedNote(n, cipher, now) }.filter { fitsStorage(it.content) }
        dao.insertAll(storable)
        ImportResult(
            imported = storable.size,
            duplicates = notes.size - fresh.size,
            oversized = fresh.size - storable.size
        )
    }

    /** One-off safety net: encrypt locked notes that are still stored as plaintext. */
    suspend fun encryptPlaintextLockedNotes() {
        dao.getLockedNotes()
            .filter { !cipher.isEncrypted(it.content) }
            .forEach { note ->
                runCatching { dao.update(note.copy(content = cipher.encrypt(note.content), tags = "")) }
            }
    }

    suspend fun setPinned(id: Long, pinned: Boolean) = dao.setPinned(id, pinned)

    suspend fun setColorLabel(id: Long, colorLabel: Int) = dao.setColorLabel(id, colorLabel)

    /** Atomically pins/unpins multiple notes under the shared write lock. */
    suspend fun setPinnedMany(ids: Collection<Long>, pinned: Boolean) = withWriteLock {
        if (ids.isEmpty()) return@withWriteLock
        db.withTransaction {
            ids.forEach { dao.setPinned(it, pinned) }
        }
    }

    /** Atomically updates the colour label of multiple notes under the shared write lock. */
    suspend fun setColorLabelMany(ids: Collection<Long>, colorLabel: Int) = withWriteLock {
        if (ids.isEmpty()) return@withWriteLock
        db.withTransaction {
            ids.forEach { dao.setColorLabel(it, colorLabel) }
        }
    }

    /** Atomically moves multiple notes to the trash under the shared write lock. */
    suspend fun moveToTrashMany(ids: Collection<Long>) = withWriteLock {
        if (ids.isEmpty()) return@withWriteLock
        val now = System.currentTimeMillis()
        db.withTransaction {
            ids.forEach { dao.moveToTrash(it, now) }
        }
    }

    /**
     * Atomically restores a batch of recently trashed notes together with their pins and reminders.
     * Returns `(noteId, reminderAt)` pairs for reminders that need to be re-armed.
     */
    suspend fun undoTrashMany(snapshots: List<NoteEntity>): List<Pair<Long, Long>> = withWriteLock {
        if (snapshots.isEmpty()) return@withWriteLock emptyList()
        val now = System.currentTimeMillis()
        db.withTransaction {
            val remindersToArm = mutableListOf<Pair<Long, Long>>()
            snapshots.forEach { snapshot ->
                dao.restoreFromTrash(snapshot.id)
                if (snapshot.isPinned) dao.setPinned(snapshot.id, true)
                val at = snapshot.reminderAt ?: return@forEach
                val repeat = Repeat.fromCode(snapshot.reminderRepeat)
                val anchor = snapshot.reminderAnchor ?: at
                val next = if (at > now) at else Recurrence.nextAfter(anchor, repeat, now)
                if (next != null) {
                    dao.setReminder(snapshot.id, next, repeat.code, if (repeat == Repeat.NONE) null else anchor)
                    remindersToArm.add(snapshot.id to next)
                }
            }
            remindersToArm
        }
    }

    /** Sets a reminder; for repeating ones [triggerAt] is also the anchor of the series. */
    suspend fun setReminder(id: Long, triggerAt: Long, repeat: Repeat) =
        dao.setReminder(id, triggerAt, repeat.code, if (repeat == Repeat.NONE) null else triggerAt)

    /** Moves a repeating reminder to its next occurrence, keeping rule and anchor. */
    suspend fun advanceReminder(id: Long, nextAt: Long, repeat: Repeat, anchor: Long) =
        dao.setReminder(id, nextAt, repeat.code, anchor)

    suspend fun clearReminder(id: Long) = dao.setReminder(id, null, Repeat.NONE.code, null)

    suspend fun getNotesWithReminders(): List<NoteEntity> = dao.getNotesWithReminders()

    suspend fun moveToTrash(id: Long) = dao.moveToTrash(id, System.currentTimeMillis())

    suspend fun restoreFromTrash(id: Long) = dao.restoreFromTrash(id)

    /**
     * "Undo" right after a delete: restores the note together with what moving it to the trash
     * cleared (pin, reminder). Returns the reminder time to re-arm, if any.
     */
    suspend fun undoTrash(snapshot: NoteEntity): Long? =
        undoTrashMany(listOf(snapshot)).firstOrNull()?.second

    suspend fun deletePermanently(id: Long) = dao.deletePermanently(id)

    suspend fun emptyTrash() = dao.emptyTrash()

    suspend fun purgeExpiredTrash(retentionDays: Long = TRASH_RETENTION_DAYS) {
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(retentionDays)
        dao.purgeExpiredTrash(cutoff)
    }

    private fun decrypt(note: NoteEntity): NoteEntity = decodeStored(note, cipher)

    private fun encode(plain: String, locked: Boolean): String =
        encodePlain(plain, locked, cipher).also { if (!fitsStorage(it)) throw NoteTooLargeException() }

    private fun tagsFor(plain: String, locked: Boolean): String = computeTags(plain, locked)

    companion object {
        const val TRASH_RETENTION_DAYS = 30L

        /** Largest stored text (UTF-8): a row must fit the 2 MB CursorWindow with its other columns. */
        const val MAX_STORED_BYTES = 2_000_000

        internal fun fitsStorage(stored: String): Boolean =
            stored.length <= MAX_STORED_BYTES / 3 || // at most 3 UTF-8 bytes per UTF-16 char
                stored.toByteArray(Charsets.UTF_8).size <= MAX_STORED_BYTES

        /** Decrypts only notes actually marked [NoteEntity.isLocked] (plain text starting with "enc1:" stays untouched). */
        internal fun decodeStored(note: NoteEntity, cipher: NoteCipher): NoteEntity =
            if (note.isLocked && cipher.isEncrypted(note.content)) note.copy(content = cipher.decrypt(note.content)) else note

        internal fun encodePlain(plain: String, locked: Boolean, cipher: NoteCipher): String =
            if (locked) cipher.encrypt(plain) else plain

        internal fun computeTags(plain: String, locked: Boolean): String =
            if (locked) "" else TextUtils.extractTags(plain).joinToString(" ")

        /** Pure import transformation (unit-tested on JVM without Room). */
        internal fun prepareImportedNote(
            n: NoteEntity,
            cipher: NoteCipher,
            nowMillis: Long = System.currentTimeMillis()
        ): NoteEntity {
            val nextReminder = importedReminderAt(n, nowMillis)
            val repeatCode = if (nextReminder == null) Repeat.NONE.code else n.reminderRepeat
            val anchor = if (nextReminder == null || repeatCode == Repeat.NONE.code) null else (n.reminderAnchor ?: nextReminder)
            return n.copy(
                id = 0L,
                isDeleted = false,
                deletedAt = null,
                content = encodePlain(n.content, n.isLocked, cipher),
                tags = computeTags(n.content, n.isLocked),
                reminderAt = nextReminder,
                reminderRepeat = repeatCode,
                reminderAnchor = anchor
            )
        }

        internal fun importedReminderAt(n: NoteEntity, nowMillis: Long): Long? {
            val at = n.reminderAt ?: return null
            val repeat = Repeat.fromCode(n.reminderRepeat)
            return when {
                at > nowMillis -> at
                repeat == Repeat.NONE -> null
                else -> Recurrence.nextAfter(n.reminderAnchor ?: at, repeat, nowMillis)
            }
        }
    }
}
