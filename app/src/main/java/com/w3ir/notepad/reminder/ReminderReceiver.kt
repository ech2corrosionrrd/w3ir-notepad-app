package com.w3ir.notepad.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.w3ir.notepad.W3irApp
import kotlinx.coroutines.launch

/** A reminder alarm fired, or a "snooze" button on its notification was tapped. */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val noteId = intent.getLongExtra(ReminderScheduler.EXTRA_NOTE_ID, -1L)
        if (noteId <= 0L) return
        val pendingResult = goAsync()
        (context.applicationContext as W3irApp).applicationScope.launch {
            try {
                if (intent.action == ReminderScheduler.ACTION_SNOOZE) {
                    val delay = intent.getLongExtra(ReminderScheduler.EXTRA_SNOOZE_MS, 0L)
                    if (delay > 0L) ReminderScheduler.snooze(context, noteId, delay)
                } else {
                    ReminderScheduler.onAlarm(context, noteId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
