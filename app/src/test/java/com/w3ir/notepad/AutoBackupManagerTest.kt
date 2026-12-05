package com.w3ir.notepad

import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.util.AutoBackupManager
import com.w3ir.notepad.util.AutoBackupManager.Failure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class AutoBackupManagerTest {

    @Test
    fun formatFileName_isLexicographicallyChronological() {
        val zone = ZoneId.of("UTC")
        val t1 = LocalDateTime.parse("2026-11-26T08:05:09").atZone(zone).toInstant().toEpochMilli()
        val t2 = LocalDateTime.parse("2026-11-26T19:30:00").atZone(zone).toInstant().toEpochMilli()
        val name1 = AutoBackupManager.formatFileName(t1, zone)
        val name2 = AutoBackupManager.formatFileName(t2, zone)
        assertEquals("w3ir_auto_20261126_080509.w3ir", name1)
        assertEquals("w3ir_auto_20261126_193000.w3ir", name2)
        assertTrue(name2 > name1)
    }

    @Test
    fun shouldRun_respectsIntervalDirtyCheckAndForce() {
        val now = 100_000_000L
        val recent = now - 60_000L
        val old = now - AutoBackupManager.MIN_INTERVAL_MS - 1L

        // Disabled -> never runs
        assertFalse(AutoBackupManager.shouldRun(false, true, 0L, null, "d1", now))
        // Too soon -> skipped unless forced
        assertFalse(AutoBackupManager.shouldRun(true, true, recent, "d1", "d2", now))
        assertTrue(AutoBackupManager.shouldRun(true, true, recent, "d1", "d1", now, force = true))
        // Interval elapsed but nothing changed -> skipped
        assertFalse(AutoBackupManager.shouldRun(true, true, old, "d1", "d1", now))
        // Interval elapsed and notes changed -> runs
        assertTrue(AutoBackupManager.shouldRun(true, true, old, "d1", "d2", now))
        // First ever backup -> runs
        assertTrue(AutoBackupManager.shouldRun(true, true, 0L, null, "d1", now))
    }

    @Test
    fun selectFilesToPrune_keepsNewestN_andIgnoresUnrelatedFiles() {
        val files = listOf(
            "doc1" to "w3ir_auto_20261120_100000.w3ir",
            "doc2" to "w3ir_auto_20261122_100000.w3ir",
            "doc3" to "w3ir_auto_20261125_100000.w3ir",
            "doc4" to "w3ir_auto_20261126_100000.w3ir",
            "manual" to "w3ir_notes_backup.w3ir",
            "other" to "readme.txt"
        )
        val toDelete = AutoBackupManager.selectFilesToPrune(files, keepCount = 2)
        assertEquals(listOf("doc2", "doc1"), toDelete)
    }

    @Test
    fun notesFingerprint_detectsContentAndMetadataChanges() {
        val base = listOf(
            NoteEntity(id = 1, content = "abc", createdAt = 10L, updatedAt = 100L, isPinned = true, colorLabel = 1),
            NoteEntity(id = 2, content = "xyz", createdAt = 20L, updatedAt = 100L, isPinned = false, colorLabel = 0)
        )
        val colorChanged = listOf(
            base[0].copy(colorLabel = 4),
            base[1]
        )
        val pinSwapped = listOf(
            base[0].copy(isPinned = false),
            base[1].copy(isPinned = true)
        )
        val reminderAdded = listOf(
            base[0].copy(reminderAt = 5_000L),
            base[1]
        )
        val dBase = AutoBackupManager.notesFingerprint(base)
        assertEquals(64, dBase.length) // SHA-256 hex
        assertTrue(dBase != AutoBackupManager.notesFingerprint(colorChanged))
        assertTrue(dBase != AutoBackupManager.notesFingerprint(pinSwapped))
        assertTrue(dBase != AutoBackupManager.notesFingerprint(reminderAdded))
    }

    @Test
    fun notesFingerprint_ignoresAutoAdvanceOfRepeatingReminders_butNotOneOffChanges() {
        val daily = NoteEntity(id = 1, content = "a", reminderAt = 1_000L, reminderRepeat = 1, reminderAnchor = 1_000L)
        val advanced = daily.copy(reminderAt = 1_000L + 86_400_000L)
        assertEquals(
            AutoBackupManager.notesFingerprint(listOf(daily)),
            AutoBackupManager.notesFingerprint(listOf(advanced))
        )
        // Changing the rule or anchor of the series is a real change
        assertTrue(
            AutoBackupManager.notesFingerprint(listOf(daily)) !=
                AutoBackupManager.notesFingerprint(listOf(daily.copy(reminderRepeat = 2)))
        )
        // A one-off reminder has no anchor: its time is the only data, so moving it counts
        val oneOff = NoteEntity(id = 2, content = "b", reminderAt = 5_000L)
        assertTrue(
            AutoBackupManager.notesFingerprint(listOf(oneOff)) !=
                AutoBackupManager.notesFingerprint(listOf(oneOff.copy(reminderAt = 6_000L)))
        )
    }

    @Test
    fun classify_mapsExceptionsToActionableReasons() {
        assertEquals(Failure.NO_ACCESS, AutoBackupManager.classify(SecurityException("Permission Denial: content://x")))
        assertEquals(Failure.NO_ACCESS, AutoBackupManager.classify(java.io.FileNotFoundException("Missing file")))
        assertEquals(Failure.NO_SPACE, AutoBackupManager.classify(java.io.IOException("write failed: ENOSPC (No space left on device)")))
        assertEquals(Failure.PASSWORD_KEY, AutoBackupManager.classify(javax.crypto.AEADBadTagException()))
        assertEquals(Failure.PASSWORD_KEY, AutoBackupManager.classify(java.security.InvalidKeyException("Key permanently invalidated")))
        assertEquals(Failure.LOCKED_NOTES, AutoBackupManager.classify(AutoBackupManager.LockedNotesUnreadableException(2)))
        // Found through the cause chain
        assertEquals(Failure.NO_ACCESS, AutoBackupManager.classify(RuntimeException("wrapped", SecurityException())))
        assertEquals(Failure.OTHER, AutoBackupManager.classify(IllegalStateException("boom")))
    }

    @Test
    fun canPruneBackups_refusesRotationWheneverAnyLockedNoteWasSkipped() {
        assertTrue(AutoBackupManager.canPruneBackups(0))
        assertFalse(AutoBackupManager.canPruneBackups(1))
        assertFalse(AutoBackupManager.canPruneBackups(5))
    }

    @Test
    fun failureFromKey_handlesEmptyKnownAndLegacyValues() {
        assertEquals(null, AutoBackupManager.Failure.fromKey(null))
        assertEquals(null, AutoBackupManager.Failure.fromKey(""))
        assertEquals(AutoBackupManager.Failure.NO_SPACE, AutoBackupManager.Failure.fromKey("no_space"))
        assertEquals(AutoBackupManager.Failure.LOCKED_NOTES, AutoBackupManager.Failure.fromKey("locked_notes"))
        // v2.3.1 stored the raw exception message: still shown as an error, but translated
        assertEquals(AutoBackupManager.Failure.OTHER, AutoBackupManager.Failure.fromKey("Cannot open auto-backup output stream"))
    }

    @Test
    fun shouldRun_afterFailure_retriesSoonEvenWithoutChanges() {
        val now = 100_000_000L
        val recentSuccess = now - 2 * 60 * 60 * 1000L // 2 h ago: normally still inside the 12 h window
        // Failed 5 min ago: wait (no hammering on every app start / background)
        assertFalse(AutoBackupManager.shouldRun(true, true, recentSuccess, "d1", "d1", now,
            hasError = true, lastFailedAt = now - 5 * 60_000L))
        // Failed 31 min ago: retry although notes did not change and 12 h have not passed
        assertTrue(AutoBackupManager.shouldRun(true, true, recentSuccess, "d1", "d1", now,
            hasError = true, lastFailedAt = now - AutoBackupManager.ERROR_RETRY_MS - 60_000L))
        // Without an error the 12 h window still applies
        assertFalse(AutoBackupManager.shouldRun(true, true, recentSuccess, "d1", "d2", now))
        // Disabled never runs, error or not
        assertFalse(AutoBackupManager.shouldRun(false, true, recentSuccess, "d1", "d1", now,
            hasError = true, lastFailedAt = 0L))
    }

    @Test
    fun passwordsMatch_isExactAndCaseSensitive() {
        assertTrue(AutoBackupManager.passwordsMatch("Пароль-123", "Пароль-123"))
        assertFalse(AutoBackupManager.passwordsMatch("Пароль-123", "пароль-123"))
        assertFalse(AutoBackupManager.passwordsMatch("secret1", "secret1 "))
        assertFalse(AutoBackupManager.passwordsMatch("secret1", ""))
    }
}
