package com.w3ir.notepad.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.w3ir.notepad.R
import com.w3ir.notepad.W3irApp
import com.w3ir.notepad.data.ImportResult
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.forAppLocale
import com.w3ir.notepad.reminder.ReminderScheduler
import com.w3ir.notepad.security.BackupCipher
import com.w3ir.notepad.util.AuthHelper
import com.w3ir.notepad.util.AutoBackupManager
import com.w3ir.notepad.util.BackupManager
import com.w3ir.notepad.widget.NoteWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings state that must survive rotation, and the backup work itself (export, import,
 * manual auto-backup run). Results come back as toasts in the app language via [toasts].
 */
class SettingsViewModel : ViewModel() {
    /** ZIP/JSON export: include private notes as plain text (explicit choice, after auth). */
    var exportIncludePrivate: Boolean = false
    /** Non-null while a long backup encryption/decryption runs (survives rotation). */
    val busyMessageRes = MutableStateFlow<Int?>(null)
    val manualBackupRunning = MutableStateFlow(false)
    private val _toasts = Channel<String>(Channel.BUFFERED)
    val toasts = _toasts.receiveAsFlow()

    fun emitToast(message: String) {
        _toasts.trySend(message)
    }

    fun runBusy(messageRes: Int, block: suspend () -> Unit) {
        viewModelScope.launch {
            busyMessageRes.value = messageRes
            try {
                block()
            } finally {
                busyMessageRes.value = null
            }
        }
    }

    /** Plain-text export formats (private notes only when [exportIncludePrivate]). */
    enum class PlainFormat(val doneRes: Int, val failedRes: Int) {
        ZIP(R.string.export_zip_done, R.string.export_zip_failed),
        JSON(R.string.export_json_done, R.string.export_json_failed)
    }

    fun exportPlaintext(app: W3irApp, uri: Uri, format: PlainFormat) {
        val includePrivate = exportIncludePrivate
        runBusy(R.string.saving_status) {
            val backup = withContext(Dispatchers.IO) { app.repository.getActiveNotesForBackup() }
            val notes = if (includePrivate) backup.notes else backup.notes.filterNot { it.isLocked }
            val res = withContext(Dispatchers.IO) {
                when (format) {
                    PlainFormat.ZIP -> BackupManager.exportAllToZip(app, uri, notes)
                    PlainFormat.JSON -> BackupManager.exportAllToJson(app, uri, notes)
                }
            }
            val ctx = app.forAppLocale()
            emitToast(res.fold({ ctx.getString(format.doneRes, it) }, { ctx.getString(format.failedRes) }))
            val leftOut = backup.notes.size - notes.size
            if (res.isSuccess && leftOut > 0) emitToast(ctx.getString(R.string.export_private_excluded, leftOut))
            if (res.isSuccess) emitSkippedLocked(app, backup.skippedLocked)
        }
    }

    fun exportEncrypted(app: W3irApp, uri: Uri, password: String) {
        runBusy(R.string.busy_encrypting) {
            val backup = withContext(Dispatchers.IO) { app.repository.getActiveNotesForBackup() }
            val res = withContext(Dispatchers.IO) {
                BackupManager.exportAllEncrypted(app, uri, backup.notes, password)
            }
            val ctx = app.forAppLocale()
            emitToast(res.fold(
                { ctx.resources.getQuantityString(R.plurals.export_encrypted_done, it, it) },
                { ctx.getString(R.string.export_encrypted_failed) }
            ))
            if (res.isSuccess) emitSkippedLocked(app, backup.skippedLocked)
        }
    }

    fun importZip(app: W3irApp, uri: Uri) {
        runBusy(R.string.busy_importing) {
            val res = withContext(Dispatchers.IO) {
                BackupManager.importFromZip(app, uri)
                    .mapCatching { zip ->
                        val result = app.repository.importNotes(zip.notes)
                        result.copy(oversized = result.oversized + zip.oversized)
                    }
                    .onSuccess { afterImport(app) }
            }
            emitImportOutcome(app, res)
        }
    }

    /** [raw] is a `.w3ir` file already recognised by [BackupCipher.isEncryptedBackup]. */
    fun importEncrypted(app: W3irApp, raw: String, password: String) {
        runBusy(R.string.busy_decrypting) {
            val res = withContext(Dispatchers.Default) {
                runCatching {
                    val notes = BackupManager.parseJsonBackup(BackupCipher.decrypt(raw, password))
                    withContext(Dispatchers.IO) { importParsed(app, notes) }
                }
            }
            emitImportOutcome(app, res.map { it.first }, importedLocked = res.getOrNull()?.second == true)
        }
    }

    fun importJson(app: W3irApp, raw: String) {
        runBusy(R.string.busy_importing) {
            val res = withContext(Dispatchers.IO) {
                runCatching { BackupManager.parseJsonBackup(raw) }.mapCatching { importParsed(app, it) }
            }
            emitImportOutcome(app, res.map { it.first }, importedLocked = res.getOrNull()?.second == true)
        }
    }

    /** Reading the backup file failed before anything was parsed. */
    fun reportImportFailure(app: W3irApp, error: Throwable) = emitImportOutcome(app, Result.failure(error))

    /** "Back up now": one run at a time; the button is disabled through [manualBackupRunning]. */
    fun runAutoBackupNow(app: W3irApp) {
        if (manualBackupRunning.value) return
        manualBackupRunning.value = true
        runBusy(R.string.busy_encrypting) {
            val res = try {
                withContext(Dispatchers.IO) { AutoBackupManager.runIfDue(app, force = true) }
            } finally {
                manualBackupRunning.value = false
            }
            val ctx = app.forAppLocale()
            res.fold(
                onSuccess = { outcome ->
                    emitToast(ctx.resources.getQuantityString(R.plurals.export_encrypted_done, outcome.count, outcome.count))
                    emitSkippedLocked(app, outcome.skippedLocked)
                },
                onFailure = { e ->
                    val reason = ctx.getString(AutoBackupManager.classify(e).messageRes)
                    emitToast(ctx.getString(R.string.auto_backup_error_status, reason))
                }
            )
        }
    }

    /** @return the import result and whether any imported note is private. */
    private suspend fun importParsed(app: W3irApp, notes: List<NoteEntity>): Pair<ImportResult, Boolean> {
        val result = app.repository.importNotes(notes)
        afterImport(app)
        return result to notes.any { it.isLocked }
    }

    private suspend fun afterImport(app: W3irApp) {
        ReminderScheduler.rescheduleAll(app)
        NoteWidgetProvider.refreshAllWidgets(app)
    }

    private fun emitSkippedLocked(app: W3irApp, skipped: Int) {
        if (skipped <= 0) return
        emitToast(app.forAppLocale().resources.getQuantityString(R.plurals.export_skipped_locked, skipped, skipped))
    }

    private fun emitImportOutcome(app: W3irApp, res: Result<ImportResult>, importedLocked: Boolean = false) {
        val ctx = app.forAppLocale()
        res.onSuccess { r ->
            emitToast(ctx.getString(R.string.import_backup_done, r.imported, r.duplicates))
            if (r.oversized > 0) emitToast(ctx.getString(R.string.import_oversized_skipped, r.oversized))
            if (importedLocked && r.imported > 0 && !AuthHelper.isAvailable(app, app.prefs)) {
                emitToast(ctx.getString(R.string.import_locked_no_auth))
            }
        }.onFailure { e ->
            emitToast(
                when (e) {
                    is BackupManager.TooLargeException -> ctx.getString(R.string.import_too_large, e.limitMb)
                    is BackupCipher.WrongPasswordException -> ctx.getString(R.string.import_wrong_password)
                    else -> ctx.getString(R.string.import_backup_failed)
                }
            )
        }
    }
}
