package com.w3ir.notepad.util

import com.w3ir.notepad.data.NoteEntity
import java.text.Collator
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * A search query that is a date, in the app's own day-first format: `3.12`, `03.12.26`,
 * `3.12.2026` (also ISO `2026-12-03`). Without a year it matches that day in any year.
 */
data class DateQuery(val day: Int, val month: Int, val year: Int?) {

    fun matches(date: LocalDate): Boolean =
        date.dayOfMonth == day && date.monthValue == month && (year == null || date.year == year)

    companion object {
        private val DAY_FIRST = Regex("""^(\d{1,2})\.(\d{1,2})(?:\.(\d{2}|\d{4}))?\.?$""")
        private val ISO = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""")

        fun parse(query: String): DateQuery? {
            val q = query.trim()
            val (d, m, y) = DAY_FIRST.matchEntire(q)?.destructured?.let { (d, m, y) -> Triple(d, m, y) }
                ?: ISO.matchEntire(q)?.destructured?.let { (y, m, d) -> Triple(d, m, y) }
                ?: return null
            val day = d.toInt()
            val month = m.toInt()
            val year = when (y.length) {
                0 -> null
                2 -> 2000 + y.toInt()
                else -> y.toInt()
            }
            if (month !in 1..12 || day !in 1..31) return null
            // 31.02 and similar never match a real date: not a date query
            val probeYear = year ?: 2024 // a leap year, so 29.02 without a year is valid
            if (day > LocalDate.of(probeYear, month, 1).lengthOfMonth()) return null
            return DateQuery(day, month, year)
        }
    }
}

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
        precomputedOpenTaskIds: Set<Long>? = null,
        zone: ZoneId = ZoneId.systemDefault()
    ): FilteredNotes {
        val allTags = precomputedTags ?: notes.flatMap { it.tagList() }.distinct().sorted()
        val tag = selectedTag?.takeIf { it in allTags }
        val allColors = precomputedColors ?: notes.map { it.colorLabel }.filter { it in 1..5 }.distinct().sorted()
        val color = selectedColor?.takeIf { it in allColors }
        val q = query.trim()
        val openIds = precomputedOpenTaskIds ?: openTaskIds(notes)
        val openOnly = openTasksOnly && openIds.isNotEmpty()
        val dateQuery = DateQuery.parse(q)
        fun onDay(millis: Long) = dateQuery != null && millis > 0L &&
            dateQuery.matches(Instant.ofEpochMilli(millis).atZone(zone).toLocalDate())

        val filtered = notes.filter { note ->
            val matchesTag = tag == null || tag in note.tagList()
            val matchesColor = color == null || note.colorLabel == color
            // Locked notes are stored encrypted: never searchable by content. Their dates are
            // shown in the list anyway, so a date query may find them.
            val matchesQuery = q.isEmpty() || onDay(note.createdAt) || onDay(note.updatedAt) || (!note.isLocked && (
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
