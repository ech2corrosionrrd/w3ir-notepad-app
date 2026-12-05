package com.w3ir.notepad.reminder

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.w3ir.notepad.W3irApp
import kotlinx.coroutines.launch

/**
 * Re-arms reminders whenever scheduled alarms may have been lost or become wrong:
 * reboot, app update, manual clock / time-zone change, and exact-alarm permission granted.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in HANDLED_ACTIONS) return
        val pendingResult = goAsync()
        (context.applicationContext as W3irApp).applicationScope.launch {
            try {
                ReminderScheduler.rescheduleAll(context)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        // The exact-alarm action exists only on API 31+; on older devices it is simply never
        // broadcast, so referencing the (inlined) string constant is harmless.
        @SuppressLint("InlinedApi")
        val HANDLED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        )
    }
}
