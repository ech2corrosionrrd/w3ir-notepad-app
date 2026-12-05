package com.w3ir.notepad

import com.w3ir.notepad.reminder.Recurrence
import com.w3ir.notepad.reminder.Repeat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class RecurrenceTest {

    private val kyiv = ZoneId.of("Europe/Kyiv")

    private fun t(s: String): Long = LocalDateTime.parse(s).atZone(kyiv).toInstant().toEpochMilli()
    private fun next(anchor: String, repeat: Repeat, now: String): String? =
        Recurrence.nextAfter(t(anchor), repeat, t(now), kyiv)?.let {
            java.time.Instant.ofEpochMilli(it).atZone(kyiv).toLocalDateTime().toString()
        }

    @Test
    fun noneNeverRepeats() {
        assertNull(next("2026-01-01T09:00", Repeat.NONE, "2026-06-01T00:00"))
    }

    @Test
    fun futureAnchorIsItsOwnNextOccurrence() {
        assertEquals("2027-03-12T09:00", next("2027-03-12T09:00", Repeat.YEARLY, "2026-11-25T12:00"))
    }

    @Test
    fun firingMomentMovesToTheNextPeriod() {
        // At exactly the trigger time the next occurrence must be the following one
        assertEquals("2026-11-26T09:00", next("2026-11-25T09:00", Repeat.DAILY, "2026-11-25T09:00"))
        // If an alarm fires 2 s early, using maxOf(now, at) must still advance to tomorrow
        val at = t("2026-11-25T09:00")
        val earlyNow = at - 2_000L
        val nextMillis = Recurrence.nextAfter(at, Repeat.DAILY, maxOf(earlyNow, at), kyiv)
        assertEquals(t("2026-11-26T09:00"), nextMillis)
    }

    @Test
    fun weekly_keepsWeekday() {
        assertEquals("2026-12-01T18:30", next("2026-11-03T18:30", Repeat.WEEKLY, "2026-11-25T12:00"))
    }

    @Test
    fun monthly_from31st_doesNotDriftAfterShortMonths() {
        val anchor = "2026-01-31T10:00"
        assertEquals("2026-02-28T10:00", next(anchor, Repeat.MONTHLY, "2026-02-01T00:00"))
        assertEquals("2026-03-31T10:00", next(anchor, Repeat.MONTHLY, "2026-02-28T10:00"))
        assertEquals("2026-04-30T10:00", next(anchor, Repeat.MONTHLY, "2026-04-01T00:00"))
    }

    @Test
    fun yearly_29February_usesFeb28InCommonYears_andFeb29InLeapYears() {
        val anchor = "2024-02-29T08:00"
        assertEquals("2025-02-28T08:00", next(anchor, Repeat.YEARLY, "2024-03-01T00:00"))
        assertEquals("2027-02-28T08:00", next(anchor, Repeat.YEARLY, "2026-11-25T00:00"))
        assertEquals("2028-02-29T08:00", next(anchor, Repeat.YEARLY, "2027-03-01T00:00"))
    }

    @Test
    fun birthday_fromDecadesAgo() {
        assertEquals("2027-03-12T09:00", next("1965-03-12T09:00", Repeat.YEARLY, "2026-11-25T12:00"))
    }

    @Test
    fun daily_keepsLocalTimeAcrossDaylightSaving() {
        // Ukraine switches to summer time on 29 March 2026: 09:00 must stay 09:00
        assertEquals("2026-03-29T09:00", next("2026-03-20T09:00", Repeat.DAILY, "2026-03-28T10:00"))
        assertEquals("2026-03-30T09:00", next("2026-03-20T09:00", Repeat.DAILY, "2026-03-29T09:30"))
    }

    @Test
    fun daily_fromYearsAgo_isFast_andCorrect() {
        assertEquals("2026-11-26T07:15", next("2000-01-01T07:15", Repeat.DAILY, "2026-11-25T20:00"))
    }

    @Test
    fun repeatCodesAreStableAndMatchTheLabelArray() {
        // Codes are stored in the database and in backups; labels are looked up by code
        assertEquals(listOf(0, 1, 2, 3, 4), Repeat.entries.map { it.code })
        val labels = Regex("""<string-array name="reminder_repeat_labels">(.*?)</string-array>""", RegexOption.DOT_MATCHES_ALL)
            .find(java.io.File("src/main/res/values/strings.xml").readText())!!.groupValues[1]
        assertEquals(Repeat.entries.size, Regex("<item>").findAll(labels).count())
        assertEquals(Repeat.NONE, Repeat.fromCode(99))
    }

    @Test
    fun snoozeTarget_oneOffMovesToSnoozeTime() {
        assertEquals(t("2026-03-01T09:15"), Recurrence.snoozeTarget(t("2026-03-01T09:15"), Repeat.NONE, null))
    }

    @Test
    fun snoozeTarget_repeatingFiresAtSnoozeThenContinuesFromAnchor() {
        // Monthly on the 31st: after the January alarm the series already points at 28 February
        val feb = t("2026-02-28T09:00")
        val snooze = t("2026-01-31T10:00")
        assertEquals(snooze, Recurrence.snoozeTarget(snooze, Repeat.MONTHLY, feb))
        // When the snoozed alarm fires, the next occurrence is again counted from the anchor
        assertEquals("2026-02-28T09:00", next("2026-01-31T09:00", Repeat.MONTHLY, "2026-01-31T10:00"))
    }

    @Test
    fun snoozeTarget_keepsNextOccurrenceWhenItComesFirst() {
        val nextDaily = t("2026-03-02T09:00")
        assertEquals(nextDaily, Recurrence.snoozeTarget(t("2026-03-02T09:05"), Repeat.DAILY, nextDaily))
    }
}
