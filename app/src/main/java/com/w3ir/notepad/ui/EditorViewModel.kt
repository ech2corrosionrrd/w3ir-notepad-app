package com.w3ir.notepad.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.w3ir.notepad.W3irApp
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.reminder.ReminderScheduler
import com.w3ir.notepad.reminder.Repeat
import com.w3ir.notepad.util.UndoRedoManager
import com.w3ir.notepad.widget.NoteWidgetProvider
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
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

    private var draftCreatedAt: Long
        get() = state[KEY_DRAFT_CREATED_AT] ?: 0L
        set(value) { state[KEY_DRAFT_CREATED_AT] = value }

    var isPinned = false; private set
    @Volatile var isLocked = false; private set
    var colorLabel = 0; private set
    var reminderAt: Long? = null; private set
    var reminderRepeat: Repeat = Repeat.NONE; private set
    var isLoaded = false; private set
    var knownTags: List<String> = emptyList(); private set

    @Volatile var currentText: String = ""; private set
    @Volatile private var lastSavedText: String = ""
    @Volatile private var discarded = false
    val isDiscarded: Boolean get() = discarded

    private var debounceJob: Job? = null
    private val _saveState = MutableStateFlow(SaveState.SAVED)
    val saveState: StateFlow<SaveState> = _saveState

    /** Loads the note once; later calls (after rotation) are no-ops. */
    suspend fun load(requestedId: Long, seedText: String?): LoadResult {
        if (isLoaded) return LoadResult.OK
        var id = if (noteId > 0L) noteId else requestedId // restored id wins after process death
        if (id <= 0L && draftCreatedAt > 0L) {
            // Reconnect if process died right after onPause's async flush() inserted the new note
            id = withContext(Dispatchers.IO) {
                repo.withWriteLock { repo.findActiveNoteIdByCreatedAt(draftCreatedAt) }
            } ?: 0L
        }
        if (id > 0L) {
            val note = try {
                withContext(Dispatchers.IO) { repo.withWriteLock { repo.getNoteDecrypted(id) } }
            } catch (_: Exception) {
                return LoadResult.DECRYPT_FAILED
            } ?: return LoadResult.NOT_FOUND
            noteId = note.id
            draftCreatedAt = 0L
            isPinned = note.isPinned
            isLocked = note.isLocked
            colorLabel = note.colorLabel
            reminderAt = note.reminderAt
            reminderRepeat = Repeat.fromCode(note.reminderRepeat)
            currentText = note.content
            lastSavedText = note.content
        } else {
            if (draftCreatedAt <= 0L) draftCreatedAt = System.currentTimeMillis()
            currentText = seedText.orEmpty()
            lastSavedText = ""
        }
        undoRedo.reset(currentText)
        isLoaded = true
        if (noteId <= 0L && currentText.isNotBlank()) scheduleSave() // shared text: persist right away
        // Only a typing aid: never delays opening the note
        viewModelScope.launch {
            knownTags = runCatching { withContext(Dispatchers.IO) { repo.getActiveTags() } }.getOrDefault(emptyList())
        }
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
                val createdOverride = if (id <= 0L) draftCreatedAt else null
                val savedId = repo.saveNote(id, text, isPinned, isLocked, colorLabel, createdOverride)
                withContext(Dispatchers.Main.immediate) {
                    noteId = savedId
                    draftCreatedAt = 0L
                }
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

    /**
     * Changes the lock state only once it is really stored, so the screen never claims a note is
     * encrypted when it is not (Keystore failure, encrypted form too large). False on failure.
     */
    suspend fun setLocked(locked: Boolean): Boolean = app.applicationScope.async {
        try {
            repo.withWriteLock {
                if (discarded) return@withWriteLock false
                val id = noteId
                if (id > 0L) repo.setLocked(id, locked)
                isLocked = locked // a new note takes it on its first save
                if (id > 0L) {
                    NoteWidgetProvider.refreshAllWidgets(app)
                    if (locked) ReminderScheduler.refreshActiveNotifications(app, id)
                }
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Changing the lock state failed", e)
            false
        }
    }.await()

    /** Persists the note if needed, then stores and schedules the reminder. */
    fun setReminder(triggerAt: Long, repeat: Repeat): Job = write {
        if (noteId <= 0L) {
            val savedId = repo.saveNote(0L, currentText, isPinned, isLocked, colorLabel, draftCreatedAt)
            withContext(Dispatchers.Main.immediate) {
                noteId = savedId
                draftCreatedAt = 0L
            }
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
     * Flushes any unsaved edits of the current note and creates a fresh copy (keeping lock state
     * and colour label, without duplicating reminders or pin).
     */
    suspend fun createDuplicate(): Long? = withContext(Dispatchers.IO) {
        repo.withWriteLock {
            val text = currentText
            if (text.isBlank() && noteId <= 0L) return@withWriteLock null
            if (noteId > 0L && text != lastSavedText && !discarded) {
                repo.saveNote(noteId, text, isPinned, isLocked, colorLabel)
                lastSavedText = text
            }
            repo.saveNote(0L, text, isPinned = false, isLocked = isLocked, colorLabel = colorLabel)
        }
    }

    /**
     * Moves a saved note to the trash and returns its pre-trash snapshot so MainActivity can offer
     * the 7-second Undo banner (restoring pin and reminders). Returns null for an unsaved draft.
     */
    suspend fun discardWithSnapshot(): NoteEntity? {
        debounceJob?.cancel()
        discarded = true
        // In the application scope: closing or rotating the screen must not stop the move half-way
        return app.applicationScope.async(Dispatchers.IO) {
            try {
                repo.withWriteLock {
                    val id = noteId
                    if (id <= 0L) return@withWriteLock null
                    val existing = repo.getNoteById(id)
                    repo.moveToTrash(id)
                    ReminderScheduler.cancel(app, id)
                    existing?.takeIf { !it.isDeleted }
                }.also { NoteWidgetProvider.refreshAllWidgets(app) }
            } catch (e: Exception) {
                discarded = false // still an ordinary note: keep saving its edits
                throw e
            }
        }.await()
    }

    companion object {
        private const val TAG = "EditorViewModel"
        private const val KEY_NOTE_ID = "note_id"
        private const val KEY_DRAFT_CREATED_AT = "draft_created_at"
        const val AUTOSAVE_DEBOUNCE_MS = 250L
    }
}
