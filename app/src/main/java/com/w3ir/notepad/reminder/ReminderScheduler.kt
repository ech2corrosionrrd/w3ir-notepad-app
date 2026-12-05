package com.w3ir.notepad.reminder

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import com.w3ir.notepad.R
import com.w3ir.notepad.W3irApp
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.forAppLocale
import com.w3ir.notepad.ui.MainActivity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

object ReminderScheduler {

    const val CHANNEL_ID = "w3ir_reminders"
    const val EXTRA_NOTE_ID = "reminder_note_id"

    /** Serializes onAlarm() and startup rescheduleAll() so an alarm can never fire or advance twice. */
    private val alarmMutex = Mutex()

    /** A reminder missed while the phone was off is still shown if it is at most this old. */
    private const val MISSED_GRACE_MS = 24 * 60 * 60 * 1000L

    // ---- Alarms ------------------------------------------------------------------------

    fun schedule(context: Context, noteId: Long, triggerAtMillis: Long) {
        if (noteId <= 0L || triggerAtMillis <= System.currentTimeMillis()) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = buildPendingIntent(context, noteId)
        try {
            if (canScheduleExact(context)) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            } else {
                // May fire some minutes late; the editor offers to grant exact alarms
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }
    }

    fun cancel(context: Context, noteId: Long) {
        if (noteId <= 0L) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = buildPendingIntent(context, noteId)
        alarmManager.cancel(pi)
        pi.cancel()
    }

    /** Android 12+ may deny exact alarms (denied by default for new installs on 14+). */
    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return alarmManager.canScheduleExactAlarms()
    }

    /** System screen where the user can allow exact alarms for this app (Android 12+). */
    fun exactAlarmSettingsIntent(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri())
        } else null

    // ---- Firing & rescheduling ---------------------------------------------------------------

    /**
     * An alarm fired: show the notification and, for repeating reminders, arm the next occurrence.
     */
    suspend fun onAlarm(context: Context, noteId: Long) = alarmMutex.withLock {
        val app = context.applicationContext as W3irApp
        val note = app.repository.getNoteById(noteId) ?: return@withLock
        val at = note.reminderAt ?: return@withLock
        if (note.isDeleted) return@withLock
        val now = System.currentTimeMillis()
        if (at > now + 60_000L) {
            // Stale alarm: the reminder was moved later in the meantime
            schedule(context, note.id, at)
            return@withLock
        }
        showNotification(context, note)
        // Use maxOf(now, at) so an alarm delivered slightly early still advances past `at`
        advanceOrClear(app, note, maxOf(now, at))
    }

    /**
     * Re-arms every reminder (after reboot, clock/time-zone change, app update or when exact
     * alarms get allowed). Reminders that passed while the phone was off are shown once if
     * recent, and repeating ones move on to their next occurrence.
     */
    suspend fun rescheduleAll(context: Context) = alarmMutex.withLock {
        val app = context.applicationContext as W3irApp
        val now = System.currentTimeMillis()
        app.repository.getNotesWithReminders().forEach { note ->
            val at = note.reminderAt ?: return@forEach
            if (at > now) {
                schedule(context, note.id, at)
            } else {
                if (now - at <= MISSED_GRACE_MS) showNotification(context, note)
                advanceOrClear(app, note, now)
            }
        }
    }

    private suspend fun advanceOrClear(app: W3irApp, note: NoteEntity, now: Long) {
        val repeat = Repeat.fromCode(note.reminderRepeat)
        val anchor = note.reminderAnchor ?: note.reminderAt ?: return
        val next = Recurrence.nextAfter(anchor, repeat, now)
        if (next == null) {
            app.repository.clearReminder(note.id)
        } else {
            app.repository.advanceReminder(note.id, next, repeat, anchor)
            schedule(app, note.id, next)
        }
    }

    // ---- Notification -------------------------------------------------------------------------

    private fun showNotification(context: Context, note: NoteEntity) {
        val res = context.forAppLocale()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        // Re-created every time so its name follows the app language
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, res.getString(R.string.reminder_channel_name), NotificationManager.IMPORTANCE_HIGH)
                .apply {
                    description = res.getString(R.string.reminder_channel_desc)
                    enableVibration(true)
                }
        )

        // Goes through MainActivity so the app lock / private-note prompt always applies
        val openIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(MainActivity.EXTRA_OPEN_NOTE_ID, note.id)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPi = PendingIntent.getActivity(
            context, note.id.toInt(), openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Same rule as the widget: with the app lock on, nothing readable leaves the app
        val hideText = note.isLocked || (context.applicationContext as W3irApp).prefs.appLockEnabled
        val title = if (hideText) res.getString(R.string.locked_note_preview)
        else note.displayTitle(res.getString(R.string.app_name))
        val repeat = Repeat.fromCode(note.reminderRepeat)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_note)
            .setContentTitle(res.getString(R.string.reminder_notification_title))
            .setContentText(title)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(contentPi)
        if (repeat != Repeat.NONE) {
            builder.setSubText(res.resources.getStringArray(R.array.reminder_repeat_labels)[repeat.code])
        }
        manager.notify(note.id.toInt(), builder.build())
    }

    private fun buildPendingIntent(context: Context, noteId: Long): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).putExtra(EXTRA_NOTE_ID, noteId)
        return PendingIntent.getBroadcast(
            context, noteId.toInt(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
