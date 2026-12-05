package com.w3ir.notepad.util

import com.w3ir.notepad.data.NoteEntity
import java.text.Collator
import java.util.Locale

/** Result of filtering the note list for display. */
data class FilteredNotes(
    val notes: List<NoteEntity>,
    val allTags: List<String>,
    /** The selected tag, or null if none / it no longer exists. */
    val effectiveTag: String?,
    /** Distinct non-zero color labels (1..5) present across active notes, sorted. */
    val allColors: List<Int> = emptyList(),
    /** The selected color label (1..5), or null if none / no note uses it anymore. */
    val effectiveColor: Int? = null,
    /** Some readable note still has unticked checklist items: the "open tasks" chip is shown. */
    val hasOpenTasks: Boolean = false,
    /** The "open tasks" filter is on and still meaningful. */
    val effectiveOpenTasks: Boolean = false
)

/** Pure list logic (search, tag/color filter, sorting), kept free of Android types for unit tests. */
object NoteFilter {

    fun apply(
        notes: List<NoteEntity>,
        query: String,
        selectedTag: String?,
        sortOrder: SortOrder,
        selectedColor: Int? = null,
        precomputedTags: List<String>? = null,
        precomputedColors: List<Int>? = null,
        locale: Locale = Locale.getDefault(),
        openTasksOnly: Boolean = false,
        /** Ids of notes with unticked checklist items (private notes never count). */
        precomputedOpenTaskIds: Set<Long>? = null
    ): FilteredNotes {
        val allTags = precomputedTags ?: notes.flatMap { it.tagList() }.distinct().sorted()
        val tag = selectedTag?.takeIf { it in allTags }
        val allColors = precomputedColors ?: notes.map { it.colorLabel }.filter { it in 1..5 }.distinct().sorted()
        val color = selectedColor?.takeIf { it in allColors }
        val q = query.trim()
        val openIds = precomputedOpenTaskIds ?: openTaskIds(notes)
        val openOnly = openTasksOnly && openIds.isNotEmpty()

        val filtered = notes.filter { note ->
            val matchesTag = tag == null || tag in note.tagList()
            val matchesColor = color == null || note.colorLabel == color
            // Locked notes are stored encrypted: never searchable by content
            val matchesQuery = q.isEmpty() || (!note.isLocked && (
                note.content.contains(q, ignoreCase = true) || note.tags.contains(q, ignoreCase = true)
                ))
            val matchesOpen = !openOnly || note.id in openIds
            matchesTag && matchesColor && matchesQuery && matchesOpen
        }

        val pinnedFirst = compareByDescending<NoteEntity> { it.isPinned }
        val comparator = when (sortOrder) {
            SortOrder.UPDATED_DESC -> pinnedFirst.thenByDescending { it.updatedAt }
            SortOrder.CREATED_DESC -> pinnedFirst.thenByDescending { it.createdAt }
            // Locale-aware alphabetical sort (so Ukrainian Ґ/Є/І/Ї and Polish/German/Romance
            // diacritics sort in dictionary order rather than after Я/Z); locked notes go last.
            SortOrder.TITLE_ASC -> {
                val collator = Collator.getInstance(locale).apply { strength = Collator.PRIMARY }
                val keys = filtered.associate { n ->
                    n.id to if (n.isLocked) null else collator.getCollationKey(n.displayTitle(""))
                }
                pinnedFirst.thenBy { it.isLocked }.thenComparator { a, b ->
                    val ka = keys[a.id]
                    val kb = keys[b.id]
                    when {
                        ka == null && kb == null -> 0
                        ka == null -> 1
                        kb == null -> -1
                        else -> ka.compareTo(kb)
                    }
                }
            }
            SortOrder.LENGTH_DESC -> pinnedFirst.thenByDescending { if (it.isLocked) -1 else it.content.length }
        }
        return FilteredNotes(filtered.sortedWith(comparator), allTags, tag, allColors, color, openIds.isNotEmpty(), openOnly)
    }

    /** Readable notes with at least one unticked [ ] item. */
    fun openTaskIds(notes: List<NoteEntity>): Set<Long> =
        notes.filter { !it.isLocked && ChecklistUtils.getProgress(it.content).let { p -> p.done < p.total } }
            .mapTo(HashSet()) { it.id }
}
