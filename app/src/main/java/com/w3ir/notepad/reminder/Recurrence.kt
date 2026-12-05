package com.w3ir.notepad.reminder

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** How a reminder repeats. [code] is what the database and backups store: never renumber. */
enum class Repeat(val code: Int) {
    NONE(0),
    DAILY(1),
    WEEKLY(2),
    MONTHLY(3),
    YEARLY(4);

    companion object {
        fun fromCode(code: Int?): Repeat = entries.firstOrNull { it.code == code } ?: NONE
    }
}

/**
 * Pure date arithmetic for repeating reminders (no Android types, unit-tested).
 *
 * Occurrences are always counted from the original [anchor], never from the previous trigger:
 * a monthly reminder set for 31 January fires on 28/29 February and then again on 31 March
 * (counting from the previous trigger would drift to the 28th for good). Same for 29 February
 * yearly reminders: 28 February in common years, 29 February again in leap years.
 *
 * Arithmetic runs in local time ([ZonedDateTime]), so a daily 09:00 reminder stays at 09:00
 * across daylight-saving changes.
 */
object Recurrence {

    /**
     * Where a reminder goes when its notification is snoozed until [snoozeAt].
     * A one-off reminder simply moves there. A repeating one keeps its rule and anchor, so the
     * series never drifts: it fires once at [snoozeAt] and then continues from the anchor, unless
     * its own next occurrence [currentAt] comes first (then the snooze is not needed).
     */
    fun snoozeTarget(snoozeAt: Long, repeat: Repeat, currentAt: Long?): Long =
        if (repeat != Repeat.NONE && currentAt != null && currentAt <= snoozeAt) currentAt else snoozeAt

    /**
     * The first occurrence strictly after [nowMillis], or null for [Repeat.NONE].
     */
    fun nextAfter(anchorMillis: Long, repeat: Repeat, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val unit = when (repeat) {
            Repeat.NONE -> return null
            Repeat.DAILY -> ChronoUnit.DAYS
            Repeat.WEEKLY -> ChronoUnit.WEEKS
            Repeat.MONTHLY -> ChronoUnit.MONTHS
            Repeat.YEARLY -> ChronoUnit.YEARS
        }
        val anchor = ZonedDateTime.ofInstant(Instant.ofEpochMilli(anchorMillis), zone)
        if (anchorMillis > nowMillis) return anchorMillis

        val now = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMillis), zone)
        // Jump close to "now" in one step (a daily reminder from years ago must not loop
        // thousands of times), then step forward until strictly in the future.
        var k = unit.between(anchor, now).coerceAtLeast(0L)
        var candidate = anchor.plus(k, unit)
        while (!candidate.toInstant().isAfter(now.toInstant())) {
            k++
            candidate = anchor.plus(k, unit)
        }
        return candidate.toInstant().toEpochMilli()
    }
}
