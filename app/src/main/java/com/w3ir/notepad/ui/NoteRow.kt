package com.w3ir.notepad.ui

import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.util.ChecklistUtils

/**
 * A list row with everything derived from the note text computed up front, off the UI thread
 * (title, second line, checklist progress), so binding a row while scrolling is just assignment.
 * Private notes are stored encrypted: nothing is derived from their content.
 */
data class NoteRow(
    val note: NoteEntity,
    /** First non-empty line, or null for an empty note (the UI shows a localized placeholder). */
    val title: String?,
    val preview: String,
    val checklistDone: Int,
    val checklistTotal: Int
) {
    companion object {
        fun of(note: NoteEntity): NoteRow {
            if (note.isLocked) return NoteRow(note, null, "", 0, 0)
            val progress = ChecklistUtils.getProgress(note.content)
            return NoteRow(
                note = note,
                title = note.displayTitle("").ifEmpty { null },
                preview = note.previewLine(),
                checklistDone = progress.done,
                checklistTotal = progress.total
            )
        }
    }
}
