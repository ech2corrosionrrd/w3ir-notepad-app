package com.w3ir.notepad.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {

    @Query("SELECT * FROM notes WHERE isDeleted = 0 ORDER BY isPinned DESC, updatedAt DESC")
    fun observeActiveNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE isDeleted = 1 ORDER BY deletedAt DESC")
    fun observeDeletedNotes(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE isDeleted = 0 ORDER BY isPinned DESC, updatedAt DESC")
    suspend fun getAllActiveNotesOnce(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE id = :id LIMIT 1")
    suspend fun getNoteById(id: Long): NoteEntity?

    @Query("SELECT * FROM notes WHERE isLocked = 1")
    suspend fun getLockedNotes(): List<NoteEntity>

    @Query("SELECT COUNT(*) FROM notes WHERE isDeleted = 0 AND isLocked = 1")
    suspend fun countActiveLocked(): Int

    @Query("SELECT COUNT(*) FROM notes WHERE isLocked = 1")
    suspend fun countAllLocked(): Int

    @Query("SELECT id FROM notes WHERE isDeleted = 0 AND isLocked = 0 AND content = :content LIMIT 1")
    suspend fun findActiveUnlockedIdByContent(content: String): Long?

    @Query("SELECT id FROM notes WHERE isDeleted = 0 AND createdAt = :createdAt LIMIT 1")
    suspend fun findActiveIdByCreatedAt(createdAt: Long): Long?

    @Query("SELECT DISTINCT tags FROM notes WHERE isDeleted = 0 AND tags != ''")
    suspend fun getActiveTagStrings(): List<String>

    @Insert
    suspend fun insert(note: NoteEntity): Long

    @Insert
    suspend fun insertAll(notes: List<NoteEntity>)

    @Update
    suspend fun update(note: NoteEntity)

    @Query("UPDATE notes SET isPinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("UPDATE notes SET colorLabel = :colorLabel WHERE id = :id")
    suspend fun setColorLabel(id: Long, colorLabel: Int)

    @Query("UPDATE notes SET reminderAt = :reminderAt, reminderRepeat = :repeat, reminderAnchor = :anchor WHERE id = :id")
    suspend fun setReminder(id: Long, reminderAt: Long?, repeat: Int, anchor: Long?)

    @Query("SELECT * FROM notes WHERE isDeleted = 0 AND reminderAt IS NOT NULL")
    suspend fun getNotesWithReminders(): List<NoteEntity>

    @Query("UPDATE notes SET isDeleted = 1, deletedAt = :deletedAt, isPinned = 0, reminderAt = NULL, reminderRepeat = 0, reminderAnchor = NULL WHERE id = :id")
    suspend fun moveToTrash(id: Long, deletedAt: Long)

    @Query("UPDATE notes SET isDeleted = 0, deletedAt = NULL WHERE id = :id")
    suspend fun restoreFromTrash(id: Long)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun deletePermanently(id: Long)

    @Query("DELETE FROM notes WHERE isDeleted = 1")
    suspend fun emptyTrash()

    @Query("DELETE FROM notes WHERE isDeleted = 1 AND deletedAt IS NOT NULL AND deletedAt < :cutoffMillis")
    suspend fun purgeExpiredTrash(cutoffMillis: Long)
}
