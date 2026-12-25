package com.w3ir.notepad

import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.data.NoteRepository
import com.w3ir.notepad.util.BackupManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupFormatTest {

    private fun zipOf(vararg entries: Pair<String, ByteArray>) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
    }.toByteArray().inputStream()

    @Test
    fun zip_oversizedEntry_isSkipped_andTheRestImports() {
        val zip = zipOf(
            "a.txt" to "перша".toByteArray(),
            "huge.txt" to ByteArray(NoteRepository.MAX_STORED_BYTES + 1) { 'x'.code.toByte() },
            "over-1mb.txt" to ByteArray(1_500_000) { 'y'.code.toByte() },
            "b.txt" to "друга".toByteArray()
        )
        val res = BackupManager.readZipNotes(zip)
        assertEquals(1, res.oversized)
        assertEquals(listOf(5, 1_500_000, 5), res.notes.map { it.content.length })
        assertEquals("друга", res.notes.last().content)
    }

    @Test
    fun zip_skippedBytes_stillCountAgainstTheTotalLimit() {
        val bomb = zipOf("bomb.txt" to ByteArray(65 * 1024 * 1024))
        assertTrue(runCatching { BackupManager.readZipNotes(bomb) }.exceptionOrNull() is BackupManager.TooLargeException)
    }

    @Test
    fun json_roundTrip_keepsAllMetadata() {
        val original = listOf(
            NoteEntity(content = "Перша\n#тег", createdAt = 100, updatedAt = 200, isPinned = true,
                isLocked = true, colorLabel = 3, reminderAt = 5_000),
            NoteEntity(content = "Друга", createdAt = 300, updatedAt = 400),
            NoteEntity(content = "Мама 12.03.1965", reminderAt = 9_000, reminderRepeat = 4, reminderAnchor = 1_000)
        )
        val parsed = BackupManager.parseJsonBackup(BackupManager.toJsonBackup(original), now = 0)

        assertEquals(3, parsed.size)
        with(parsed[2]) {
            assertEquals(9_000L, reminderAt)
            assertEquals(4, reminderRepeat)
            assertEquals(1_000L, reminderAnchor)
        }
        with(parsed[0]) {
            assertEquals("Перша\n#тег", content)
            assertEquals(100L, createdAt)
            assertEquals(200L, updatedAt)
            assertEquals(true, isPinned)
            assertEquals(true, isLocked)
            assertEquals(3, colorLabel)
            assertEquals(5_000L, reminderAt)
        }
        assertNull(parsed[1].reminderAt)
        assertEquals(0, parsed[1].reminderRepeat)
        assertNull(parsed[1].reminderAnchor)
    }

    @Test
    fun json_v1_withoutReminder_isAccepted() {
        val v1 = """{"app":"NokiaNotepad","version":1,"notes":[{"content":"old","createdAt":1,"updatedAt":2,"colorLabel":9}]}"""
        val parsed = BackupManager.parseJsonBackup(v1, now = 0)
        assertEquals("old", parsed.single().content)
        assertEquals(5, parsed.single().colorLabel) // clamped to the valid range
        assertNull(parsed.single().reminderAt)
    }

    @Test
    fun decodeText_stripsUtf8Bom() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Привіт".toByteArray()
        assertEquals("Привіт", BackupManager.decodeText(bytes))
    }

    @Test
    fun decodeText_normalizesCrlfAndCrToLf() {
        val raw = "Рядок 1\r\n[ ] Завдання\r\nРядок 3\rКінець"
        assertEquals("Рядок 1\n[ ] Завдання\nРядок 3\nКінець", BackupManager.decodeText(raw.toByteArray()))
    }

    @Test
    fun datedFileName_isUniquePerMinuteAndSortsByTime() {
        val zone = java.time.ZoneId.of("UTC")
        val t = java.time.LocalDateTime.parse("2026-11-26T22:13:45").atZone(zone).toInstant().toEpochMilli()
        assertEquals("w3ir_notes_2026-11-26_2213.w3ir", BackupManager.datedFileName("w3ir_notes", "w3ir", t, zone))
        assertEquals("Shopping_2026-11-26_2213.txt", BackupManager.datedFileName("Shopping", "txt", t, zone))
    }

    @Test
    fun isZipHeader_detectsZipMagicBytes() {
        assertTrue(BackupManager.isZipHeader(byteArrayOf(0x50, 0x4B, 0x03, 0x04)))
        assertTrue(BackupManager.isZipHeader(byteArrayOf(0x50, 0x4B, 0x05, 0x06)))
        assertFalse(BackupManager.isZipHeader("{\"notes\":[]}".toByteArray()))
        assertFalse(BackupManager.isZipHeader(byteArrayOf(0x50, 0x4B)))
    }
}
