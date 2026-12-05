package com.w3ir.notepad.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.w3ir.notepad.W3irApp
import com.w3ir.notepad.reminder.ReminderScheduler
import com.w3ir.notepad.reminder.Repeat
import com.w3ir.notepad.util.UndoRedoManager
import com.w3ir.notepad.widget.NoteWidgetProvider
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Editor state that survives rotation (ViewModel) and process death (note id in SavedStateHandle).
 *
 * Every write and initial load goes through [NoteRepository.withWriteLock] on the application scope, so:
 * - saves are never lost when the screen closes (no runBlocking on the main thread),
 * - a debounced save and a flush can never both insert the same new note (no duplicates),
 * - rapidly closing and reopening the same note waits for the previous flush before loading,
 * - lock/pin/colour toggles never interleave with a content save.
 */
class EditorViewModel(
    application: Application,
    private val state: SavedStateHandle
) : AndroidViewModel(application) {

    enum class SaveState { SAVING, SAVED, ERROR }
    enum class LoadResult { OK, NOT_FOUND, DECRYPT_FAILED }

    private val app = application as W3irApp
    private val repo = app.repository

    val undoRedo = UndoRedoManager(maxHistory = 200, coalesceWindowMs = 1_000L)

    var noteId: Long
        get() = state[KEY_NOTE_ID] ?: 0L
        private set(value) { state[KEY_NOTE_ID] = value }

    var isPinned = false; private set
    var isLocked = false; private set
    var colorLabel = 0; private set
    var reminderAt: Long? = null; private set
    var reminderRepeat: Repeat = Repeat.NONE; private set
    var isLoaded = false; private set

    @Volatile var currentText: String = ""; private set
    @Volatile private var lastSavedText: String = ""
    @Volatile private var discarded = false

    private var debounceJob: Job? = null
    private val _saveState = MutableStateFlow(SaveState.SAVED)
    val saveState: StateFlow<SaveState> = _saveState

    /** Loads the note once; later calls (after rotation) are no-ops. */
    suspend fun load(requestedId: Long, seedText: String?): LoadResult {
        if (isLoaded) return LoadResult.OK
        val id = if (noteId > 0L) noteId else requestedId // restored id wins after process death
        if (id > 0L) {
            val note = try {
                withContext(Dispatchers.IO) { repo.withWriteLock { repo.getNoteDecrypted(id) } }
            } catch (_: Exception) {
                return LoadResult.DECRYPT_FAILED
            } ?: return LoadResult.NOT_FOUND
            noteId = note.id
            isPinned = note.isPinned
            isLocked = note.isLocked
            colorLabel = note.colorLabel
            reminderAt = note.reminderAt
            reminderRepeat = Repeat.fromCode(note.reminderRepeat)
            currentText = note.content
            lastSavedText = note.content
        } else {
            currentText = seedText.orEmpty()
            lastSavedText = ""
        }
        undoRedo.reset(currentText)
        isLoaded = true
        if (noteId <= 0L && currentText.isNotBlank()) scheduleSave() // shared text: persist right away
        return LoadResult.OK
    }

    /**
     * The note may have changed while this editor was in the background (text shared into W3ir and
     * appended to it from another screen). Without unsaved local edits, take the stored text, so
     * the next autosave does not write the stale copy back. Returns the new text, or null.
     */
    suspend fun reloadIfChangedElsewhere(): String? {
        if (!isLoaded || discarded || noteId <= 0L) return null
        val fresh = withContext(Dispatchers.IO) {
            repo.withWriteLock {
                if (discarded || currentText != lastSavedText) return@withWriteLock null
                val stored = repo.getNoteDecrypted(noteId) ?: return@withWriteLock null
                if (stored.isDeleted || stored.content == lastSavedText) return@withWriteLock null
                lastSavedText = stored.content
                currentText = stored.content
                stored.content
            }
        } ?: return null
        undoRedo.reset(fresh)
        return fresh
    }

    /** User typed. */
    fun onTextEdited(text: String) {
        if (text == currentText) return
        currentText = text
        undoRedo.onTextChanged(text)
        scheduleSave()
    }

    /** Programmatic edit (checklist toggle, replace-all, insert): its own undo step. */
    fun applyProgrammaticEdit(text: String) {
        if (text == currentText) return
        currentText = text
        undoRedo.onTextChanged(text, isAtomic = true)
        scheduleSave()
    }

    fun undo(): String? = undoRedo.undo()?.also { currentText = it; scheduleSave() }

    fun redo(): String? = undoRedo.redo()?.also { currentText = it; scheduleSave() }

    private fun scheduleSave() {
        if (!isLoaded || discarded) return
        _saveState.value = SaveState.SAVING
        debounceJob?.cancel()
        debounceJob = viewModelScope.launch {
            delay(AUTOSAVE_DEBOUNCE_MS)
            persist(refreshWidgets = false).join()
        }
    }

    /** Saves immediately (screen closing / backgrounded). Never blocks the main thread. */
    fun flush(): Job {
        debounceJob?.cancel()
        return persist(refreshWidgets = true)
    }

    private fun persist(refreshWidgets: Boolean): Job = app.applicationScope.launch {
        var changed = false
        try {
            repo.withWriteLock {
                if (!isLoaded || discarded) return@withWriteLock
                val text = currentText
                val id = noteId
                if (id <= 0L && text.isBlank()) return@withWriteLock
                if (id > 0L && text == lastSavedText) return@withWriteLock
                val savedId = repo.saveNote(id, text, isPinned, isLocked, colorLabel)
                withContext(Dispatchers.Main.immediate) { noteId = savedId }
                lastSavedText = text
                changed = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Disk full, Keystore failure…: keep the text in memory, tell the user, retry on next edit
            Log.e(TAG, "Saving note failed", e)
            _saveState.value = SaveState.ERROR
            return@launch
        }
        if (currentText == lastSavedText || (noteId <= 0L && currentText.isBlank())) {
            _saveState.value = SaveState.SAVED
        }
        if (changed && refreshWidgets) NoteWidgetProvider.refreshAllWidgets(app)
    }

    private fun write(block: suspend () -> Unit) = app.applicationScope.launch {
        try {
            repo.withWriteLock { if (!discarded) block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Updating note failed", e)
            _saveState.value = SaveState.ERROR
        }
    }

    fun setPinned(pinned: Boolean) {
        isPinned = pinned
        write { if (noteId > 0L) repo.setPinned(noteId, pinned) }
    }

    fun setColorLabel(label: Int) {
        colorLabel = label
        write { if (noteId > 0L) repo.setColorLabel(noteId, label) }
    }

    fun setLocked(locked: Boolean) {
        isLocked = locked
        write {
            if (noteId > 0L) {
                repo.setLocked(noteId, locked)
                NoteWidgetProvider.refreshAllWidgets(app)
            }
        }
    }

    /** Persists the note if needed, then stores and schedules the reminder. */
    fun setReminder(triggerAt: Long, repeat: Repeat): Job = write {
        if (noteId <= 0L) {
            val savedId = repo.saveNote(0L, currentText, isPinned, isLocked, colorLabel)
            withContext(Dispatchers.Main.immediate) { noteId = savedId }
            lastSavedText = currentText
        }
        repo.setReminder(noteId, triggerAt, repeat)
        reminderAt = triggerAt
        reminderRepeat = repeat
        ReminderScheduler.schedule(app, noteId, triggerAt)
    }

    fun clearReminder() {
        reminderAt = null
        reminderRepeat = Repeat.NONE
        write {
            if (noteId > 0L) {
                ReminderScheduler.cancel(app, noteId)
                repo.clearReminder(noteId)
            }
        }
    }

    /**
     * Deletes the note: a saved note goes to the trash, an unsaved new note is simply dropped.
     * @return true if a saved note was moved to the trash.
     */
    fun discard(): Boolean {
        debounceJob?.cancel()
        val wasSaved = noteId > 0L
        discarded = true
        app.applicationScope.launch {
            repo.withWriteLock {
                val id = noteId
                if (id > 0L) {
                    ReminderScheduler.cancel(app, id)
                    repo.moveToTrash(id)
                }
            }
            NoteWidgetProvider.refreshAllWidgets(app)
        }
        return wasSaved
    }

    companion object {
        private const val TAG = "EditorViewModel"
        private const val KEY_NOTE_ID = "note_id"
        const val AUTOSAVE_DEBOUNCE_MS = 250L
    }
}
