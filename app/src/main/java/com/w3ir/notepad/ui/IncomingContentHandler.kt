package com.w3ir.notepad.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.w3ir.notepad.R
import com.w3ir.notepad.W3irApp
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.util.BackupManager
import com.w3ir.notepad.util.TextUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Text and files that arrive from outside: "Share" (text or a .txt stream, with the page title or
 * mail subject), "To W3ir note" in the text-selection menu, opening a .txt with W3ir, pasting the
 * clipboard as a new note, and the Import .txt picker. Runs only after the lock gate.
 */
class IncomingContentHandler(
    private val activity: AppCompatActivity,
    private val app: W3irApp,
    private val openNewNote: (initialText: String) -> Unit,
    private val launchEditor: (noteId: Long) -> Unit
) {
    /** Returns true if [intent] carried content handled here. */
    fun handle(intent: Intent): Boolean {
        when {
            intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/plain", ignoreCase = true) == true -> {
                val sharedText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                if (!sharedText.isNullOrBlank()) {
                    val subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()
                    openOrCreateFromText(TextUtils.mergeSharedSubject(subject, sharedText))
                } else {
                    val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    if (streamUri != null) importTxt(streamUri, openAfterImport = true)
                }
            }
            intent.action == Intent.ACTION_VIEW -> intent.data?.let { importTxt(it, openAfterImport = true) }
            // Text selected in any app (an SMS, a web page…) -> "To W3ir note" in the selection menu
            intent.action == Intent.ACTION_PROCESS_TEXT -> {
                val selected = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                if (!selected.isNullOrBlank()) openOrCreateFromText(selected)
            }
            else -> return false
        }
        return true
    }

    /**
     * Shared or pasted text: if exactly this text is already a note, open that note instead of
     * creating a duplicate (sharing twice, or a double tap in the share sheet), like .txt import.
     * Otherwise offer a new note or adding it to the end of a recent one.
     */
    fun openOrCreateFromText(rawText: String) {
        val text = rawText.replace("\r\n", "\n").replace('\r', '\n')
        activity.lifecycleScope.launch {
            val existingId = withContext(Dispatchers.IO) { app.repository.findActiveNoteIdByContent(text) }
            if (existingId != null) {
                toast(R.string.import_txt_duplicate)
                launchEditor(existingId)
                return@launch
            }
            // Private notes are not offered: their titles are encrypted and never listed
            val targets = withContext(Dispatchers.IO) {
                app.repository.getAllActiveNotesOnce()
                    .filter { !it.isLocked }
                    .sortedWith(compareByDescending<NoteEntity> { it.isPinned }.thenByDescending { it.updatedAt })
                    .take(MAX_APPEND_TARGETS)
            }
            if (targets.isEmpty()) {
                openNewNote(text)
                return@launch
            }
            val empty = activity.getString(R.string.empty_note_title)
            val items = arrayOf(activity.getString(R.string.share_target_new)) +
                targets.map { activity.getString(R.string.share_target_append, it.displayTitle(empty)) }
            AlertDialog.Builder(activity)
                .setTitle(R.string.share_target_title)
                .setItems(items) { _, which ->
                    if (which == 0) openNewNote(text) else appendToNote(targets[which - 1].id, text)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    /** Imports one .txt file as a new note (or opens the identical note that already exists). */
    fun importTxt(uri: Uri, openAfterImport: Boolean = false) {
        activity.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { BackupManager.importSingleTxt(activity, uri) }
            res.onSuccess { text ->
                val existingId = withContext(Dispatchers.IO) { app.repository.findActiveNoteIdByContent(text) }
                if (existingId != null) {
                    toast(R.string.import_txt_duplicate)
                    if (openAfterImport) launchEditor(existingId)
                    return@onSuccess
                }
                val newId = withContext(Dispatchers.IO) { app.repository.saveNote(0L, text) }
                toast(R.string.import_txt_done)
                if (openAfterImport) launchEditor(newId)
            }.onFailure { e ->
                val msg = if (e is BackupManager.TooLargeException) activity.getString(R.string.import_too_large, e.limitMb)
                else activity.getString(R.string.import_txt_failed)
                Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Adds shared text to the end of an existing (non-private) note and opens it. */
    private fun appendToNote(noteId: Long, addition: String) {
        activity.lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    app.repository.withWriteLock {
                        val note = app.repository.getNoteById(noteId)
                        if (note == null || note.isDeleted || note.isLocked) return@withWriteLock false
                        app.repository.saveNote(noteId, TextUtils.appendSharedText(note.content, addition))
                        true
                    }
                }.getOrDefault(false)
            }
            if (ok) {
                toast(R.string.share_appended)
                launchEditor(noteId)
            } else {
                toast(R.string.note_open_failed)
            }
        }
    }

    private fun toast(resId: Int) = Toast.makeText(activity, resId, Toast.LENGTH_SHORT).show()

    private companion object {
        /** Notes offered for "add to note" when text is shared into W3ir. */
        const val MAX_APPEND_TARGETS = 30
    }
}
