package com.w3ir.notepad.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "notes",
    indices = [
        Index(value = ["isDeleted", "isPinned", "updatedAt"], name = "index_notes_active_order"),
        Index(value = ["isDeleted", "reminderAt"], name = "index_notes_reminders")
    ]
)
data class NoteEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    /** Plain text, or an encrypted payload when [isLocked] (see NoteCipher). */
    val content: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false,
    val isLocked: Boolean = false,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    /** Space-separated normalized tags, e.g. "#робота #ідеї". Always empty for locked notes. */
    val tags: String = "",
    val colorLabel: Int = 0, // 0 = none, 1..5 = subtle color markers
    /** Next trigger time (epoch millis), or null when there is no reminder. */
    val reminderAt: Long? = null,
    /** [com.w3ir.notepad.reminder.Repeat.code]; 0 = one-off. */
    @ColumnInfo(defaultValue = "0")
    val reminderRepeat: Int = 0,
    /** First occurrence of a repeating reminder; later ones are counted from it (no drift). */
    val reminderAnchor: Long? = null
) {
    /**
     * Classic retro-phone style: no separate title field; the first non-empty line is displayed.
     */
    fun displayTitle(emptyFallback: String = ""): String {
        val firstLine = content
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
        return if (firstLine.isNullOrEmpty()) emptyFallback else firstLine
    }

    /**
     * Second line preview if available (for search hits or compact preview).
     */
    fun previewLine(): String {
        val lines = content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(2).toList()
        return if (lines.size > 1) lines[1] else ""
    }

    fun tagList(): List<String> = tags.split(' ').filter { it.isNotEmpty() }
}
