package com.w3ir.notepad.ui

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.AndroidViewModel
import java.util.Locale
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.w3ir.notepad.W3irApp
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.util.NoteFilter
import com.w3ir.notepad.util.SortOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class MainViewModel(
    application: Application,
    private val state: SavedStateHandle
) : AndroidViewModel(application) {

    /** Plaintext / note id for an in-flight SAF .txt export (survives rotation). */
    var pendingExportText: String? = null
    var pendingExportNoteId: Long
        get() = state[KEY_PENDING_EXPORT_NOTE_ID] ?: 0L
        set(value) { state[KEY_PENDING_EXPORT_NOTE_ID] = value }

    /** Multi-select and Undo-delete state (survives Activity rotation). */
    var selectionMode: Boolean = false
    val selectedNoteIds: LinkedHashSet<Long> = linkedSetOf()
    var lastTrashed: List<NoteEntity> = emptyList()
    var lastTrashJob: Job? = null

    data class UiState(
        val notes: List<NoteRow>,
        val tags: List<String>,
        val selectedTag: String?,
        val colors: List<Int>,
        val selectedColor: Int?,
        val query: String,
        val hasOpenTasks: Boolean = false,
        val openTasksOnly: Boolean = false
    ) {
        val isFiltered: Boolean get() = query.isNotBlank() || selectedTag != null || selectedColor != null || openTasksOnly
    }

    private val app = application as W3irApp

    private data class SortSpec(val order: SortOrder, val locale: Locale)

    val query = MutableStateFlow("")
    val selectedTag = MutableStateFlow<String?>(null)
    val selectedColor = MutableStateFlow<Int?>(null)
    /** Only notes with unticked checklist items. */
    val openTasksOnly = MutableStateFlow(false)
    private val sortSpec = MutableStateFlow(SortSpec(app.prefs.sortOrder, currentAppLocale()))
    val sortOrder: SortOrder get() = sortSpec.value.order

    private data class ActiveSnapshot(
        val notes: List<NoteEntity>,
        val rowById: Map<Long, NoteRow>,
        val allTags: List<String>,
        val allColors: List<Int>,
        val openTaskIds: Set<Long>
    )

    /**
     * Row metadata (title, preview, checklist counts), tags and colour labels are computed once
     * per DB emission, so typing in the search bar or toggling chips never rescans every note.
     */
    private val activeSnapshot = app.repository.observeActiveNotes()
        .map { notes ->
            val rows = notes.associateBy({ it.id }, NoteRow::of)
            ActiveSnapshot(
                notes = notes,
                rowById = rows,
                allTags = notes.flatMap { it.tagList() }.distinct().sorted(),
                allColors = notes.map { it.colorLabel }.filter { it in 1..5 }.distinct().sorted(),
                // Rows already hold the checklist counts (private notes have none)
                openTaskIds = rows.values.filter { it.checklistDone < it.checklistTotal }.mapTo(HashSet()) { it.note.id }
            )
        }
        .flowOn(Dispatchers.Default)

    /** Filtering/sorting runs on a background dispatcher, never on the UI thread. */
    private val colorAndTasks = combine(selectedColor, openTasksOnly) { color, open -> color to open }

    val uiState: StateFlow<UiState?> = combine(
        activeSnapshot, query, selectedTag, colorAndTasks, sortSpec
    ) { snapshot, q, tag, (color, openOnly), spec ->
        val result = NoteFilter.apply(
            notes = snapshot.notes,
            query = q,
            selectedTag = tag,
            sortOrder = spec.order,
            selectedColor = color,
            precomputedTags = snapshot.allTags,
            precomputedColors = snapshot.allColors,
            locale = spec.locale,
            openTasksOnly = openOnly,
            precomputedOpenTaskIds = snapshot.openTaskIds
        )
        UiState(
            notes = result.notes.map { snapshot.rowById[it.id] ?: NoteRow.of(it) },
            tags = result.allTags,
            selectedTag = result.effectiveTag,
            colors = result.allColors,
            selectedColor = result.effectiveColor,
            query = q.trim(),
            hasOpenTasks = result.hasOpenTasks,
            openTasksOnly = result.effectiveOpenTasks
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setSortOrder(order: SortOrder) {
        app.prefs.sortOrder = order
        sortSpec.value = SortSpec(order, currentAppLocale())
    }

    fun syncLocale() {
        val loc = currentAppLocale()
        if (sortSpec.value.locale != loc) {
            sortSpec.value = sortSpec.value.copy(locale = loc)
        }
    }

    private fun currentAppLocale(): Locale =
        AppCompatDelegate.getApplicationLocales()[0] ?: Locale.getDefault()

    companion object {
        private const val KEY_PENDING_EXPORT_NOTE_ID = "pending_export_note_id"
    }
}
