package com.w3ir.notepad

import com.w3ir.notepad.util.ChecklistUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChecklistUtilsTest {

    @Test
    fun parseAndProgress_countsChecklistItems() {
        val text = "Покупки\n[ ] Молоко\n[x] Хліб\n- [X] Кава\nЗвичайний рядок"
        val progress = ChecklistUtils.getProgress(text)
        assertEquals(2, progress.done)
        assertEquals(3, progress.total)

        val lines = ChecklistUtils.parseLines(text)
        assertEquals(5, lines.size)
        assertFalse(lines[0].isChecklist)
        assertTrue(lines[1].isChecklist && !lines[1].isChecked)
        assertTrue(lines[2].isChecklist && lines[2].isChecked)
        assertTrue(lines[3].isChecklist && lines[3].isChecked)
    }

    @Test
    fun toggleLineAt_flipsCheckboxState() {
        val text = "[ ] Завдання 1\n[x] Завдання 2"
        val toggled1 = ChecklistUtils.toggleLineAt(text, 0)
        assertEquals("[x] Завдання 1\n[x] Завдання 2", toggled1)
        val toggled2 = ChecklistUtils.toggleLineAt(toggled1, 1)
        assertEquals("[x] Завдання 1\n[ ] Завдання 2", toggled2)
    }

    @Test
    fun toggleChecklistPrefixAtCursor_insertsAndToggles() {
        val (inserted, pos) = ChecklistUtils.toggleChecklistPrefixAtCursor("Купити хліб", 0)
        assertEquals("[ ] Купити хліб", inserted)
        assertEquals(4, pos)

        val (checked, checkedPos) = ChecklistUtils.toggleChecklistPrefixAtCursor(inserted, 6)
        assertEquals("[x] Купити хліб", checked)
        assertEquals(6, checkedPos) // cursor stays in place rather than jumping to line end

        val (crlfChecked, _) = ChecklistUtils.toggleChecklistPrefixAtCursor("[ ] Молоко\r\nДругий", 4)
        assertEquals("[x] Молоко\r\nДругий", crlfChecked)
    }

    @Test
    fun crlfLines_parseAndToggleCleanly() {
        val text = "[ ] Молоко\r\n[x] Хліб\r\n"
        val lines = ChecklistUtils.parseLines(text)
        assertTrue(lines[0].isChecklist && !lines[0].isChecked)
        assertEquals("Молоко", lines[0].displayText)
        assertTrue(lines[1].isChecklist && lines[1].isChecked)
        assertEquals("Хліб", lines[1].displayText)

        val toggled = ChecklistUtils.toggleLineAt(text, 0)
        assertEquals("[x] Молоко", toggled.lines()[0])
    }

    @Test
    fun continueChecklistOnNewline_addsNextItemAndExitsOnEmpty() {
        // User just pressed Enter after "[ ] Молоко" -> text is "[ ] Молоко\n"
        val continued = ChecklistUtils.continueChecklistOnNewline("[ ] Молоко\n", 10)
        assertEquals("[ ] Молоко\n[ ] " to 15, continued)

        // Preserves "- " prefix and starts unchecked even after a checked item
        val dashed = ChecklistUtils.continueChecklistOnNewline("  - [x] Хліб\n", 12)
        assertEquals("  - [x] Хліб\n  - [ ] " to 21, dashed)

        // Pressing Enter on an empty checklist item exits checklist mode
        val exited = ChecklistUtils.continueChecklistOnNewline("[ ] Молоко\n[ ] \n", 15)
        assertEquals("[ ] Молоко\n" to 11, exited)

        // Pressing Enter right after "[ ] " before item text splits into two checklist items, not exit
        val splitAtStart = ChecklistUtils.continueChecklistOnNewline("[ ] \nМолоко", 4)
        assertEquals("[ ] \n[ ] Молоко" to 9, splitAtStart)

        // Plain line does not trigger auto-checklist
        assertEquals(null, ChecklistUtils.continueChecklistOnNewline("Звичайний рядок\n", 15))
    }

    @Test
    fun uncheckAll_resetsCheckedItemsAndPreservesFormatting() {
        val text = "Покупки\n[x] Молоко\n  - [X] Хліб\r\n[✓] Сир\n[ ] Вода\nЗвичайний текст"
        val expected = "Покупки\n[ ] Молоко\n  - [ ] Хліб\r\n[ ] Сир\n[ ] Вода\nЗвичайний текст"
        assertEquals(expected, ChecklistUtils.uncheckAll(text))
    }

    @Test
    fun moveCheckedToBottom_sortsEachContiguousSectionIndependently() {
        val text = "АТБ:\n[x] Хліб\n[ ] Молоко\n[x] Кава\n[ ] Сир\n\nАптека:\n[x] Бинт\n[ ] Пластир"
        assertTrue(ChecklistUtils.canMoveCheckedToBottom(text))
        val moved = ChecklistUtils.moveCheckedToBottom(text)
        assertEquals(
            "АТБ:\n[ ] Молоко\n[ ] Сир\n[x] Хліб\n[x] Кава\n\nАптека:\n[ ] Пластир\n[x] Бинт",
            moved
        )
        // Idempotent: once checked items are already at the bottom, nothing left to move
        assertFalse(ChecklistUtils.canMoveCheckedToBottom(moved))
    }
}
