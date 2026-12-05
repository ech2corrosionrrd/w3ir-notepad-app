package com.w3ir.notepad.util

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit
import com.w3ir.notepad.security.PinHasher

enum class AppTheme(val key: String) {
    CLASSIC("classic"),
    LCD("lcd"),
    AMOLED("amoled"),
    /** Classic in light mode, AMOLED in dark mode (follows the system setting). */
    SYSTEM("system");

    /** The concrete theme to draw with: [SYSTEM] becomes CLASSIC or AMOLED. */
    fun resolve(context: Context): AppTheme = if (this != SYSTEM) this else forNightMode(isNight(context))

    companion object {
        fun forNightMode(night: Boolean): AppTheme = if (night) AMOLED else CLASSIC

        fun isNight(context: Context): Boolean =
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES

        fun fromKey(key: String?): AppTheme =
            entries.firstOrNull { it.key == key } ?: CLASSIC
    }
}

enum class AppFont(val key: String) {
    PIXEL("pixel"),
    MONOSPACE("monospace"),
    SYSTEM("system");

    companion object {
        fun fromKey(key: String?): AppFont =
            entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class SortOrder(val key: String) {
    UPDATED_DESC("updated_desc"),
    CREATED_DESC("created_desc"),
    TITLE_ASC("title_asc"),
    LENGTH_DESC("length_desc");

    companion object {
        fun fromKey(key: String?): SortOrder =
            entries.firstOrNull { it.key == key } ?: UPDATED_DESC
    }
}

class PrefsManager(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences =
        context.getSharedPreferences("w3ir_prefs", Context.MODE_PRIVATE)

    var theme: AppTheme
        get() = AppTheme.fromKey(prefs.getString(KEY_THEME, AppTheme.CLASSIC.key))
        set(value) = prefs.edit { putString(KEY_THEME, value.key) }

    var font: AppFont
        get() = AppFont.fromKey(prefs.getString(KEY_FONT, AppFont.MONOSPACE.key))
        set(value) = prefs.edit { putString(KEY_FONT, value.key) }

    var fontSizeSp: Float
        get() = prefs.getFloat(KEY_FONT_SIZE, 16f)
        set(value) = prefs.edit { putFloat(KEY_FONT_SIZE, value.coerceIn(12f, 26f)) }

    var showSoftKeys: Boolean
        get() = prefs.getBoolean(KEY_SOFT_KEYS, true)
        set(value) = prefs.edit { putBoolean(KEY_SOFT_KEYS, value) }

    var appLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_LOCK, false)
        set(value) = prefs.edit { putBoolean(KEY_APP_LOCK, value) }

    /** Seconds in background before the app lock re-arms (0 = immediately). */
    var appLockTimeoutSec: Int
        get() = prefs.getInt(KEY_APP_LOCK_TIMEOUT_SEC, DEFAULT_LOCK_TIMEOUT_SEC)
            .takeIf { it in LOCK_TIMEOUT_OPTIONS } ?: DEFAULT_LOCK_TIMEOUT_SEC
        set(value) = prefs.edit { putInt(KEY_APP_LOCK_TIMEOUT_SEC, value) }

    /**
     * Ask for the app's own PIN instead of the device biometrics/screen lock. Without it the
     * app PIN is only a fallback for devices without a screen lock (or when biometrics fail).
     */
    var preferAppPin: Boolean
        get() = prefs.getBoolean(KEY_PREFER_APP_PIN, false) && hasPin()
        set(value) = prefs.edit { putBoolean(KEY_PREFER_APP_PIN, value) }

    /** The one-time Xiaomi "Autostart" explanation was shown. */
    var miuiAutostartHintShown: Boolean
        get() = prefs.getBoolean(KEY_MIUI_AUTOSTART_HINT, false)
        set(value) = prefs.edit { putBoolean(KEY_MIUI_AUTOSTART_HINT, value) }

    var sortOrder: SortOrder
        get() = SortOrder.fromKey(prefs.getString(KEY_SORT_ORDER, SortOrder.UPDATED_DESC.key))
        set(value) = prefs.edit { putString(KEY_SORT_ORDER, value.key) }

    // ---- Auto-Backup (SAF folder, encrypted .w3ir) -------------------------------------

    var autoBackupEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_BACKUP_ENABLED, false) &&
            !autoBackupTreeUri.isNullOrBlank() && !autoBackupPasswordEnc.isNullOrBlank()
        set(value) = prefs.edit { putBoolean(KEY_AUTO_BACKUP_ENABLED, value) }

    var autoBackupTreeUri: String?
        get() = prefs.getString(KEY_AUTO_BACKUP_URI, null)
        set(value) = prefs.edit {
            if (value.isNullOrBlank()) remove(KEY_AUTO_BACKUP_URI) else putString(KEY_AUTO_BACKUP_URI, value)
        }

    var autoBackupPasswordEnc: String?
        get() = prefs.getString(KEY_AUTO_BACKUP_PW_ENC, null)
        set(value) = prefs.edit {
            if (value.isNullOrBlank()) remove(KEY_AUTO_BACKUP_PW_ENC) else putString(KEY_AUTO_BACKUP_PW_ENC, value)
        }

    var autoBackupKeepCount: Int
        get() = prefs.getInt(KEY_AUTO_BACKUP_KEEP, DEFAULT_AUTO_BACKUP_KEEP)
            .takeIf { it in AUTO_BACKUP_KEEP_OPTIONS } ?: DEFAULT_AUTO_BACKUP_KEEP
        set(value) = prefs.edit { putInt(KEY_AUTO_BACKUP_KEEP, value) }

    var lastAutoBackupAt: Long
        get() = prefs.getLong(KEY_AUTO_BACKUP_LAST_AT, 0L)
        set(value) = prefs.edit { putLong(KEY_AUTO_BACKUP_LAST_AT, value) }

    var lastAutoBackupDigest: String?
        get() = prefs.getString(KEY_AUTO_BACKUP_DIGEST, null)
        set(value) = prefs.edit {
            if (value.isNullOrBlank()) remove(KEY_AUTO_BACKUP_DIGEST) else putString(KEY_AUTO_BACKUP_DIGEST, value)
        }

    /** Wall-clock time of the last failed auto-backup (for the short retry interval). */
    var lastAutoBackupFailedAt: Long
        get() = prefs.getLong(KEY_AUTO_BACKUP_FAILED_AT, 0L)
        set(value) = prefs.edit { putLong(KEY_AUTO_BACKUP_FAILED_AT, value) }

    var lastAutoBackupError: String?
        get() = prefs.getString(KEY_AUTO_BACKUP_ERROR, null)
        set(value) = prefs.edit {
            if (value.isNullOrBlank()) remove(KEY_AUTO_BACKUP_ERROR) else putString(KEY_AUTO_BACKUP_ERROR, value)
        }

    fun clearAutoBackup() {
        prefs.edit {
            putBoolean(KEY_AUTO_BACKUP_ENABLED, false)
            remove(KEY_AUTO_BACKUP_URI)
            remove(KEY_AUTO_BACKUP_PW_ENC)
            remove(KEY_AUTO_BACKUP_LAST_AT)
            remove(KEY_AUTO_BACKUP_DIGEST)
            remove(KEY_AUTO_BACKUP_ERROR)
            remove(KEY_AUTO_BACKUP_FAILED_AT)
        }
    }

    // ---- PIN ---------------------------------------------------------------------------

    /** Hashing is slow on purpose (PBKDF2): call from a background thread. */
    fun setPin(pin: String?) {
        val editor = clearLockout(prefs.edit())
        if (pin.isNullOrEmpty()) editor.remove(KEY_PIN_HASH).remove(KEY_PREFER_APP_PIN)
        else editor.putString(KEY_PIN_HASH, PinHasher.hash(pin))
        editor.apply()
    }

    fun hasPin(): Boolean = !prefs.getString(KEY_PIN_HASH, null).isNullOrEmpty()

    /** Slow (PBKDF2): call from a background thread. Updates the attempt counter. */
    fun verifyPin(pin: String): Boolean {
        val ok = PinHasher.verify(pin, prefs.getString(KEY_PIN_HASH, null))
        if (ok) {
            clearLockout(prefs.edit()).apply()
        } else {
            val failures = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
            val editor = prefs.edit().putInt(KEY_FAILED_ATTEMPTS, failures)
            if (failures >= FREE_ATTEMPTS) {
                val duration = lockoutDurationMs(failures)
                editor.putLong(KEY_LOCKOUT_UNTIL_ELAPSED, SystemClock.elapsedRealtime() + duration)
                    .putLong(KEY_LOCKOUT_DURATION, duration)
                    .putInt(KEY_LOCKOUT_BOOT, bootCount())
            }
            editor.apply()
        }
        return ok
    }

    /**
     * Remaining lockout, measured on the monotonic clock: changing the system time does not
     * shorten it. After a reboot the elapsed time is unknown, so the lockout starts over.
     */
    fun pinLockoutRemainingMs(): Long {
        val duration = prefs.getLong(KEY_LOCKOUT_DURATION, 0L)
        if (duration <= 0L) return 0L
        val now = SystemClock.elapsedRealtime()
        val boot = bootCount()
        val remaining = lockoutRemaining(
            untilElapsed = prefs.getLong(KEY_LOCKOUT_UNTIL_ELAPSED, 0L),
            durationMs = duration,
            storedBoot = prefs.getInt(KEY_LOCKOUT_BOOT, -1),
            nowElapsed = now,
            bootNow = boot
        )
        if (remaining == null) {
            // Rebooted during a lockout: restart it from now
            prefs.edit().putLong(KEY_LOCKOUT_UNTIL_ELAPSED, now + duration).putInt(KEY_LOCKOUT_BOOT, boot).apply()
            return duration
        }
        if (remaining == 0L) {
            // Lockout has expired: clear its metadata so a later reboot does not restart it
            // (keep KEY_FAILED_ATTEMPTS so another wrong PIN still escalates the delay).
            prefs.edit()
                .remove(KEY_LOCKOUT_UNTIL_ELAPSED)
                .remove(KEY_LOCKOUT_DURATION)
                .remove(KEY_LOCKOUT_BOOT)
                .apply()
        }
        return remaining
    }

    private fun bootCount(): Int =
        Settings.Global.getInt(appContext.contentResolver, Settings.Global.BOOT_COUNT, -1)

    private fun clearLockout(editor: SharedPreferences.Editor): SharedPreferences.Editor =
        editor.remove(KEY_FAILED_ATTEMPTS).remove(KEY_LOCKOUT_UNTIL_ELAPSED)
            .remove(KEY_LOCKOUT_DURATION).remove(KEY_LOCKOUT_BOOT)

    fun remainingFreeAttempts(): Int =
        (FREE_ATTEMPTS - prefs.getInt(KEY_FAILED_ATTEMPTS, 0)).coerceAtLeast(0)

    // ---- Widgets -----------------------------------------------------------------------

    fun setWidgetNoteId(appWidgetId: Int, noteId: Long) {
        prefs.edit { putLong("$KEY_WIDGET_PREFIX$appWidgetId", noteId) }
    }

    fun getWidgetNoteId(appWidgetId: Int): Long =
        prefs.getLong("$KEY_WIDGET_PREFIX$appWidgetId", -1L)

    fun removeWidgetNoteId(appWidgetId: Int) {
        prefs.edit { remove("$KEY_WIDGET_PREFIX$appWidgetId") }
    }

    companion object {
        private const val KEY_THEME = "app_theme"
        private const val KEY_FONT = "app_font"
        private const val KEY_FONT_SIZE = "font_size_sp"
        private const val KEY_SOFT_KEYS = "show_soft_keys"
        private const val KEY_APP_LOCK = "app_lock_enabled"
        private const val KEY_APP_LOCK_TIMEOUT_SEC = "app_lock_timeout_sec"
        private const val KEY_SORT_ORDER = "sort_order"
        private const val KEY_PIN_HASH = "pin_hash_v2"
        private const val KEY_FAILED_ATTEMPTS = "pin_failed_attempts"
        private const val KEY_LOCKOUT_UNTIL_ELAPSED = "pin_lockout_until_elapsed"
        private const val KEY_LOCKOUT_DURATION = "pin_lockout_duration"
        private const val KEY_LOCKOUT_BOOT = "pin_lockout_boot"
        private const val KEY_PREFER_APP_PIN = "prefer_app_pin"
        private const val KEY_WIDGET_PREFIX = "widget_note_"
        private const val KEY_MIUI_AUTOSTART_HINT = "miui_autostart_hint_shown"
        private const val KEY_AUTO_BACKUP_ENABLED = "auto_backup_enabled"
        private const val KEY_AUTO_BACKUP_URI = "auto_backup_tree_uri"
        private const val KEY_AUTO_BACKUP_PW_ENC = "auto_backup_pw_enc"
        private const val KEY_AUTO_BACKUP_KEEP = "auto_backup_keep"
        private const val KEY_AUTO_BACKUP_LAST_AT = "auto_backup_last_at"
        private const val KEY_AUTO_BACKUP_DIGEST = "auto_backup_digest"
        private const val KEY_AUTO_BACKUP_ERROR = "auto_backup_error"
        private const val KEY_AUTO_BACKUP_FAILED_AT = "auto_backup_failed_at"

        const val FREE_ATTEMPTS = 5
        const val DEFAULT_LOCK_TIMEOUT_SEC = 60
        val LOCK_TIMEOUT_OPTIONS = intArrayOf(0, 30, 60, 300)
        const val DEFAULT_AUTO_BACKUP_KEEP = 5
        val AUTO_BACKUP_KEEP_OPTIONS = intArrayOf(3, 5, 10, 20)

        /**
         * Pure part of [pinLockoutRemainingMs]. Returns the remaining lockout, or null when the
         * device rebooted since it started (different boot count, or the monotonic clock is
         * behind the moment the lockout began) and it must restart.
         */
        fun lockoutRemaining(untilElapsed: Long, durationMs: Long, storedBoot: Int, nowElapsed: Long, bootNow: Int): Long? {
            val startedAt = untilElapsed - durationMs
            val rebooted = (storedBoot != -1 && bootNow != -1 && storedBoot != bootNow) || nowElapsed < startedAt
            if (rebooted) return null
            return (untilElapsed - nowElapsed).coerceIn(0L, durationMs)
        }

        /** 30 s after the 5th failure, doubling each further failure, capped at 30 min. */
        fun lockoutDurationMs(failures: Int): Long {
            if (failures < FREE_ATTEMPTS) return 0L
            val exp = (failures - FREE_ATTEMPTS).coerceAtMost(6)
            return (30_000L shl exp).coerceAtMost(30 * 60_000L)
        }
    }
}
