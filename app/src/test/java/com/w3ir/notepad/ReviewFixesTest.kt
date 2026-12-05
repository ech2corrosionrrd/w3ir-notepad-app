package com.w3ir.notepad

import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.data.NoteRepository
import com.w3ir.notepad.reminder.Repeat
import com.w3ir.notepad.security.AppLock
import com.w3ir.notepad.security.NoteCipher
import com.w3ir.notepad.ui.NoteRow
import com.w3ir.notepad.util.NoteFilter
import com.w3ir.notepad.util.PrefsManager
import com.w3ir.notepad.util.SortOrder
import com.w3ir.notepad.util.TextUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ReviewFixesTest {

    // ---- PIN lockout on the monotonic clock -------------------------------------------------

    @Test
    fun lockout_countsDownOnTheMonotonicClock() {
        // Lockout of 60 s started at elapsed=1_000_000 during boot #7
        val until = 1_060_000L
        assertEquals(60_000L, PrefsManager.lockoutRemaining(until, 60_000L, 7, nowElapsed = 1_000_000L, bootNow = 7))
        assertEquals(20_000L, PrefsManager.lockoutRemaining(until, 60_000L, 7, nowElapsed = 1_040_000L, bootNow = 7))
        assertEquals(0L, PrefsManager.lockoutRemaining(until, 60_000L, 7, nowElapsed = 2_000_000L, bootNow = 7))
    }

    @Test
    fun lockout_restartsAfterReboot_soItCannotBeSkipped() {
        val until = 1_060_000L
        // Different boot count
        assertNull(PrefsManager.lockoutRemaining(until, 60_000L, 7, nowElapsed = 5_000L, bootNow = 8))
        // Boot count unknown, but the monotonic clock went backwards: also a reboot
        assertNull(PrefsManager.lockoutRemaining(until, 60_000L, -1, nowElapsed = 5_000L, bootNow = -1))
    }

    // ---- List rows precomputed off the UI thread ------------------------------------------------

    @Test
    fun noteRow_derivesTitlePreviewAndChecklist() {
        val row = NoteRow.of(NoteEntity(content = "\n  Покупки \n[x] хліб\n[ ] молоко"))
        assertEquals("Покупки", row.title)
        assertEquals("[x] хліб", row.preview)
        assertEquals(1, row.checklistDone)
        assertEquals(2, row.checklistTotal)
    }

    @Test
    fun noteRow_neverDerivesAnythingFromPrivateNotes() {
        val row = NoteRow.of(NoteEntity(content = "enc1:abc:def\n[x] a", isLocked = true))
        assertNull(row.title)
        assertEquals("", row.preview)
        assertEquals(0, row.checklistTotal)
    }

    @Test
    fun noteRow_emptyNoteHasNoTitle() {
        assertNull(NoteRow.of(NoteEntity(content = "   \n ")).title)
    }

    // ---- Timestamp formatting -----------------------------------------------------------------

    @Test
    fun timestamp_todayYearOlder() {
        val zone = ZoneId.of("Europe/Kyiv")
        fun t(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
        val now = t("2026-11-25T20:00")
        assertEquals("09:05", TextUtils.formatTimestamp(t("2026-11-25T09:05"), zone, now))
        assertEquals("03.02 18:30", TextUtils.formatTimestamp(t("2026-02-03T18:30"), zone, now))
        assertEquals("31.12.25", TextUtils.formatTimestamp(t("2025-12-31T23:59"), zone, now))
        // 12-hour format follows the passed app locale (not a cached startup locale)
        assertEquals("6:30 PM", TextUtils.formatTimestamp(t("2026-11-25T18:30"), zone, now, is24Hour = false, locale = java.util.Locale.US))
        val uk12 = TextUtils.formatTimestamp(t("2026-11-25T18:30"), zone, now, is24Hour = false, locale = java.util.Locale.forLanguageTag("uk"))
        assertEquals(true, uk12.startsWith("6:30") && uk12 != "6:30 PM")
        assertEquals("31.12.25", TextUtils.formatTimestamp(t("2025-12-31T23:59"), zone, now, is24Hour = false))
    }

    // ---- AppLock timeout ----------------------------------------------------------------------

    @Test
    fun appLock_timeoutZeroLocksImmediately_positiveUsesGrace() {
        assertEquals(true, AppLock.shouldExpire(elapsedMs = 0L, graceMs = 0L))
        assertEquals(true, AppLock.shouldExpire(elapsedMs = 500L, graceMs = 0L))
        assertEquals(false, AppLock.shouldExpire(elapsedMs = 30_000L, graceMs = 60_000L))
        assertEquals(false, AppLock.shouldExpire(elapsedMs = 60_000L, graceMs = 60_000L))
        assertEquals(true, AppLock.shouldExpire(elapsedMs = 60_001L, graceMs = 60_000L))
    }

    @Test
    fun appLock_pickerRoundTrip_survivesZeroTimeout_andTranslucentSheetDoesNotStick() {
        var now = 1_000L
        var backgroundCount = 0
        val lock = AppLock(graceMsProvider = { 0L }, onBackgrounded = { backgroundCount++ }, clock = { now })

        lock.onStarted()
        lock.onResumed()
        lock.markUnlocked()

        // 1. Opaque SAF picker: stops the activity for 5 s -> still unlocked despite 0 s timeout
        lock.allowExternalPickerRoundTrip()
        lock.onStopped()
        assertEquals("SAF round-trip does not trigger background callback", 0, backgroundCount)
        now += 5_000L
        lock.onStarted()
        lock.onResumed()
        assertEquals(true, lock.isUnlocked)

        // 2. Translucent Share/Voice sheet: pauses without stopping, then resumes -> flag cleared
        lock.allowExternalPickerRoundTrip()
        lock.onResumed()

        // 3. Real Home press right afterwards with 0 s timeout -> backs up and locks immediately
        lock.onStopped()
        assertEquals(1, backgroundCount)
        now += 100L
        lock.onStarted()
        assertEquals(false, lock.isUnlocked)

        // 4. Picker opened from screen #10, but user returns via a different screen #20 -> locks
        lock.markUnlocked()
        lock.onResumed()
        lock.allowPickerForId(ownerId = 10)
        lock.onStopped()
        now += 1_000L
        lock.onStarted(startingOwnerId = 20)
        assertEquals(false, lock.isUnlocked)
    }

    // ---- NoteRepository pure logic on JVM (runs in -Fast and GitHub CI) -----------------------

    private val fakeCipher = object : NoteCipher {
        override fun isEncrypted(stored: String): Boolean = stored.startsWith("enc1:")
        override fun encrypt(plain: String): String = "enc1:[${plain.reversed()}]"
        override fun decrypt(stored: String): String {
            require(stored.startsWith("enc1:[") && stored.endsWith("]")) { "Corrupt ciphertext" }
            return stored.removePrefix("enc1:[").removeSuffix("]").reversed()
        }
    }

    @Test
    fun repository_decodeStored_neverDecryptsUnlockedNoteStartingWithPrefix() {
        val unlockedWithPrefix = NoteEntity(id = 1, content = "enc1:not-really-encrypted", isLocked = false)
        assertEquals("enc1:not-really-encrypted", NoteRepository.decodeStored(unlockedWithPrefix, fakeCipher).content)

        val locked = NoteEntity(id = 2, content = fakeCipher.encrypt("secret"), isLocked = true)
        assertEquals("secret", NoteRepository.decodeStored(locked, fakeCipher).content)
    }

    @Test
    fun repository_prepareImportedNote_encryptsLocked_clearsExpiredOneOff_andAdvancesRepeating() {
        val zone = ZoneId.of("UTC")
        fun t(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
        val now = t("2026-11-27T12:00")

        // 1. Expired one-off reminder clears reminderAt, reminderRepeat, and stale reminderAnchor
        val expiredOneOff = NoteRepository.prepareImportedNote(
            NoteEntity(content = "One-off #tag", reminderAt = t("2026-11-01T09:00"), reminderRepeat = 0, reminderAnchor = 123L),
            fakeCipher,
            now
        )
        assertNull(expiredOneOff.reminderAt)
        assertEquals(0, expiredOneOff.reminderRepeat)
        assertNull(expiredOneOff.reminderAnchor)
        assertEquals("#tag", expiredOneOff.tags)

        // 2. Past daily reminder advances to the next future occurrence, keeping anchor
        val anchor = t("2026-11-20T09:00")
        val repeating = NoteRepository.prepareImportedNote(
            NoteEntity(content = "Standup", reminderAt = anchor, reminderRepeat = Repeat.DAILY.code, reminderAnchor = anchor),
            fakeCipher,
            now
        )
        assertEquals(Repeat.DAILY.code, repeating.reminderRepeat)
        assertEquals(anchor, repeating.reminderAnchor)
        assertEquals(true, repeating.reminderAt!! > now)

        // 3. Locked imported note gets encrypted and has its tags stripped
        val lockedImport = NoteRepository.prepareImportedNote(
            NoteEntity(content = "Secret #hidden", isLocked = true),
            fakeCipher,
            now
        )
        assertEquals(true, fakeCipher.isEncrypted(lockedImport.content))
        assertEquals("", lockedImport.tags)
        assertEquals("Secret #hidden", NoteRepository.decodeStored(lockedImport, fakeCipher).content)
    }

    // ---- NoteFilter with precomputed tags & colors --------------------------------------------

    @Test
    fun noteFilter_usesPrecomputedTagsAndColors() {
        val notes = listOf(
            NoteEntity(id = 1, content = "Робота #dev", tags = "#dev", colorLabel = 2),
            NoteEntity(id = 2, content = "Ідеї #home", tags = "#home", colorLabel = 4)
        )
        val res = NoteFilter.apply(
            notes = notes,
            query = "роб",
            selectedTag = "#dev",
            sortOrder = SortOrder.UPDATED_DESC,
            selectedColor = 2,
            precomputedTags = listOf("#dev", "#home"),
            precomputedColors = listOf(2, 4)
        )
        assertEquals(listOf(1L), res.notes.map { it.id })
        assertEquals(listOf("#dev", "#home"), res.allTags)
        assertEquals(listOf(2, 4), res.allColors)
    }

    @Test
    fun appTheme_systemKeyRoundTripsAndPicksByNightMode() {
        assertEquals(com.w3ir.notepad.util.AppTheme.SYSTEM, com.w3ir.notepad.util.AppTheme.fromKey("system"))
        assertEquals(com.w3ir.notepad.util.AppTheme.AMOLED, com.w3ir.notepad.util.AppTheme.forNightMode(true))
        assertEquals(com.w3ir.notepad.util.AppTheme.CLASSIC, com.w3ir.notepad.util.AppTheme.forNightMode(false))
        // Unknown / missing values keep the old default
        assertEquals(com.w3ir.notepad.util.AppTheme.CLASSIC, com.w3ir.notepad.util.AppTheme.fromKey(null))
    }
}
