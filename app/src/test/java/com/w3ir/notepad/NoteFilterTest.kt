package com.w3ir.notepad

import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.util.NoteFilter
import com.w3ir.notepad.util.SortOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoteFilterTest {

    private fun note(id: Long, content: String, tags: String = "", pinned: Boolean = false,
                     locked: Boolean = false, updated: Long = id, color: Int = 0) =
        NoteEntity(id = id, content = content, tags = tags, isPinned = pinned, isLocked = locked,
            colorLabel = color, createdAt = id, updatedAt = updated)

    @Test
    fun tagFilter_matchesWholeTagOnly() {
        val notes = listOf(
            note(1, "a #робота", "#робота"),
            note(2, "b #роботадім", "#роботадім")
        )
        val r = NoteFilter.apply(notes, "", "#робота", SortOrder.UPDATED_DESC)
        assertEquals(listOf(1L), r.notes.map { it.id })
    }

    @Test
    fun search_neverMatchesLockedNotes() {
        val notes = listOf(
            note(1, "enc1:secret-payload", locked = true),
            note(2, "secret plan")
        )
        val r = NoteFilter.apply(notes, "secret", null, SortOrder.UPDATED_DESC)
        assertEquals(listOf(2L), r.notes.map { it.id })
    }

    @Test
    fun search_isCaseInsensitive_forCyrillic() {
        val notes = listOf(note(1, "Купити Хліб"), note(2, "інше"))
        assertEquals(listOf(1L), NoteFilter.apply(notes, "хліб", null, SortOrder.UPDATED_DESC).notes.map { it.id })
    }

    @Test
    fun pinnedNotesComeFirst_thenByUpdated() {
        val notes = listOf(note(1, "old", updated = 1), note(2, "new", updated = 9), note(3, "pinned", pinned = true, updated = 0))
        assertEquals(listOf(3L, 2L, 1L), NoteFilter.apply(notes, "", null, SortOrder.UPDATED_DESC).notes.map { it.id })
    }

    @Test
    fun titleSort_putsLockedNotesAfterReadableOnes() {
        val notes = listOf(note(1, "enc1:zzz", locked = true), note(2, "Яблуко"), note(3, "Абрикос"))
        assertEquals(listOf(3L, 2L, 1L), NoteFilter.apply(notes, "", null, SortOrder.TITLE_ASC).notes.map { it.id })
    }

    @Test
    fun titleSort_usesLocaleCollatorForUkrainianAndDiacritics() {
        val ukNotes = listOf(
            note(1, "Яблуко"),
            note(2, "Їжа"),
            note(3, "Ідеї"),
            note(4, "Європа"),
            note(5, "Дім"),
            note(6, "Ґанок"),
            note(7, "Абрикос")
        )
        val ukSorted = NoteFilter.apply(
            ukNotes, "", null, SortOrder.TITLE_ASC, locale = java.util.Locale.forLanguageTag("uk")
        ).notes.map { it.content }
        assertEquals(listOf("Абрикос", "Ґанок", "Дім", "Європа", "Ідеї", "Їжа", "Яблуко"), ukSorted)

        val plNotes = listOf(note(1, "Żaba"), note(2, "Zebra"), note(3, "Łódź"), note(4, "Lato"), note(5, "Ącki"), note(6, "Ala"))
        val plSorted = NoteFilter.apply(
            plNotes, "", null, SortOrder.TITLE_ASC, locale = java.util.Locale.forLanguageTag("pl")
        ).notes.map { it.content }
        assertEquals(listOf("Ala", "Ącki", "Lato", "Łódź", "Zebra", "Żaba"), plSorted)
    }

    @Test
    fun staleSelectedTag_isDropped() {
        val r = NoteFilter.apply(listOf(note(1, "x #a", "#a")), "", "#gone", SortOrder.UPDATED_DESC)
        assertNull(r.effectiveTag)
        assertEquals(1, r.notes.size)
        assertEquals(listOf("#a"), r.allTags)
    }

    @Test
    fun colorFilter_filtersNotesAndDropsStaleColor() {
        val notes = listOf(
            note(1, "blue", color = 1),
            note(2, "red", color = 4),
            note(3, "plain", color = 0)
        )
        val r1 = NoteFilter.apply(notes, "", null, SortOrder.UPDATED_DESC, selectedColor = 4)
        assertEquals(listOf(2L), r1.notes.map { it.id })
        assertEquals(listOf(1, 4), r1.allColors)
        assertEquals(4, r1.effectiveColor)

        val r2 = NoteFilter.apply(notes, "", null, SortOrder.UPDATED_DESC, selectedColor = 2)
        assertNull(r2.effectiveColor)
        assertEquals(3, r2.notes.size)
    }

    @Test
    fun openTasksFilter_keepsOnlyNotesWithUntickedItems() {
        val notes = listOf(
            note(1, "Shop\n[ ] milk\n[x] bread"),
            note(2, "Done\n[x] all"),
            note(3, "Plain text"),
            note(4, "enc1:[ ] hidden", locked = true)
        )
        val r = NoteFilter.apply(notes, "", null, SortOrder.UPDATED_DESC, openTasksOnly = true)
        assertEquals(listOf(1L), r.notes.map { it.id })
        assertEquals(true, r.hasOpenTasks)
        assertEquals(true, r.effectiveOpenTasks)
    }

    @Test
    fun openTasksFilter_switchesItselfOffWhenNothingIsOpen() {
        val notes = listOf(note(1, "[x] done"), note(2, "text"))
        val r = NoteFilter.apply(notes, "", null, SortOrder.UPDATED_DESC, openTasksOnly = true)
        assertEquals(2, r.notes.size)
        assertEquals(false, r.hasOpenTasks)
        assertEquals(false, r.effectiveOpenTasks)
    }

    private val kyiv = java.time.ZoneId.of("Europe/Kyiv")
    private fun at(s: String) = java.time.LocalDateTime.parse(s).atZone(kyiv).toInstant().toEpochMilli()

    @Test
    fun dateQuery_parsesDayFirstAndIso() {
        assertEquals(com.w3ir.notepad.util.DateQuery(3, 12, null), com.w3ir.notepad.util.DateQuery.parse("3.12"))
        assertEquals(com.w3ir.notepad.util.DateQuery(3, 12, 2026), com.w3ir.notepad.util.DateQuery.parse("03.12.26"))
        assertEquals(com.w3ir.notepad.util.DateQuery(3, 12, 2026), com.w3ir.notepad.util.DateQuery.parse(" 3.12.2026 "))
        assertEquals(com.w3ir.notepad.util.DateQuery(3, 12, 2026), com.w3ir.notepad.util.DateQuery.parse("2026-12-03"))
        assertEquals(com.w3ir.notepad.util.DateQuery(29, 2, null), com.w3ir.notepad.util.DateQuery.parse("29.02"))
        assertNull(com.w3ir.notepad.util.DateQuery.parse("31.02"))
        assertNull(com.w3ir.notepad.util.DateQuery.parse("12.13"))
        assertNull(com.w3ir.notepad.util.DateQuery.parse("1.5 kg"))
        assertNull(com.w3ir.notepad.util.DateQuery.parse("3.14159"))
    }

    @Test
    fun dateSearch_matchesCreatedOrUpdatedDayAndText() {
        val notes = listOf(
            NoteEntity(id = 1, content = "Written on the day", createdAt = at("2026-12-03T10:00"), updatedAt = at("2026-12-03T10:00")),
            NoteEntity(id = 2, content = "Old, edited later", createdAt = at("2026-11-01T09:00"), updatedAt = at("2026-12-03T23:30")),
            NoteEntity(id = 3, content = "Meeting 3.12 at noon", createdAt = at("2026-11-20T09:00"), updatedAt = at("2026-11-20T09:00")),
            NoteEntity(id = 4, content = "enc1:payload", isLocked = true, createdAt = at("2026-12-03T08:00"), updatedAt = at("2026-12-03T08:00")),
            NoteEntity(id = 5, content = "Other day", createdAt = at("2026-12-04T00:30"), updatedAt = at("2026-12-04T00:30"))
        )
        val r = NoteFilter.apply(notes, "3.12", null, SortOrder.CREATED_DESC, zone = kyiv)
        assertEquals(setOf(1L, 2L, 3L, 4L), r.notes.map { it.id }.toSet())
        val withYear = NoteFilter.apply(notes, "3.12.2025", null, SortOrder.CREATED_DESC, zone = kyiv)
        assertEquals(emptyList<Long>(), withYear.notes.map { it.id })
    }
}
