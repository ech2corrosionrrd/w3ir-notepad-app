package com.w3ir.notepad.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import com.w3ir.notepad.R
import com.w3ir.notepad.reminder.ReminderScheduler
import com.w3ir.notepad.util.PrefsManager

/** System settings a reminder may depend on: notifications, exact alarms, Xiaomi Autostart. */
object ReminderPrompts {

    /** Notifications were denied for good: Android will not ask again, so point to the settings. */
    fun offerNotificationSettings(context: Context) {
        AlertDialog.Builder(context)
            .setTitle(R.string.notif_permission_denied)
            .setMessage(R.string.notif_permission_settings_message)
            .setPositiveButton(R.string.exact_alarm_open) { _, _ ->
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                runCatching { context.startActivity(intent) }
            }
            .setNegativeButton(R.string.exact_alarm_later, null)
            .show()
    }

    /**
     * Android 12+ can deny exact alarms (by default on 14+): reminders would then arrive
     * minutes late. Explain and offer the system switch once per reminder set.
     *
     * @return true if the dialog was shown.
     */
    fun offerExactAlarmsIfNeeded(context: Context): Boolean {
        if (ReminderScheduler.canScheduleExact(context)) return false
        val intent = ReminderScheduler.exactAlarmSettingsIntent(context) ?: return false
        AlertDialog.Builder(context)
            .setTitle(R.string.exact_alarm_title)
            .setMessage(R.string.exact_alarm_message)
            .setPositiveButton(R.string.exact_alarm_open) { _, _ ->
                runCatching { context.startActivity(intent) }
            }
            .setNegativeButton(R.string.exact_alarm_later, null)
            .show()
        return true
    }

    /**
     * Xiaomi / Redmi / POCO (MIUI, HyperOS) block "Autostart" for new apps, so after a reboot the
     * system never delivers BOOT_COMPLETED and reminders come back only when the app is opened.
     * The state cannot be read, so explain it once and open the right screen.
     */
    fun offerMiuiAutostartOnce(context: Context, prefs: PrefsManager) {
        if (!isXiaomiFamily() || prefs.miuiAutostartHintShown) return
        prefs.miuiAutostartHintShown = true
        AlertDialog.Builder(context)
            .setTitle(R.string.miui_autostart_title)
            .setMessage(R.string.miui_autostart_message)
            .setPositiveButton(R.string.exact_alarm_open) { _, _ -> openAutostartSettings(context) }
            .setNegativeButton(R.string.exact_alarm_later, null)
            .show()
    }

    private fun isXiaomiFamily(): Boolean =
        listOf(Build.MANUFACTURER, Build.BRAND).any { it.equals("Xiaomi", true) || it.equals("Redmi", true) || it.equals("POCO", true) }

    private fun openAutostartSettings(context: Context) {
        val autostart = Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        )
        val appDetails = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null)
        )
        if (runCatching { context.startActivity(autostart) }.isFailure) runCatching { context.startActivity(appDetails) }
    }
}
