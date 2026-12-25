package com.w3ir.notepad

import android.app.Application
import com.w3ir.notepad.data.AppDatabase
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.data.NoteRepository
import com.w3ir.notepad.reminder.ReminderScheduler
import com.w3ir.notepad.security.AppLock
import com.w3ir.notepad.security.KeystoreNoteCipher
import com.w3ir.notepad.security.NoteCipher
import com.w3ir.notepad.util.AutoBackupManager
import com.w3ir.notepad.util.PrefsManager
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class W3irApp : Application() {

    /** Outlives activities: used for saves that must finish even when the screen is closing. */
    val applicationScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
            // Last line of defence: a failed background task must not kill the app
            Log.e("W3irApp", "Background task failed", e)
        }
    )

    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val cipher: NoteCipher by lazy { KeystoreNoteCipher() }
    val repository: NoteRepository by lazy { NoteRepository(database, cipher) }
    val prefs: PrefsManager by lazy { PrefsManager(this) }

    /** Hands a note trashed inside EditorActivity back to MainActivity's Undo banner. */
    @Volatile
    private var editorTrashedSnapshot: NoteEntity? = null

    fun stashEditorTrash(snapshot: NoteEntity) {
        editorTrashedSnapshot = snapshot
    }

    fun consumeEditorTrash(): NoteEntity? = editorTrashedSnapshot.also { editorTrashedSnapshot = null }
    val appLock = AppLock(
        graceMsProvider = { prefs.appLockTimeoutSec * 1000L },
        onBackgrounded = {
            applicationScope.launch { AutoBackupManager.runIfDue(this@W3irApp, force = false) }
        }
    )

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(appLock)
        // Housekeeping off the main thread to keep cold start fast
        applicationScope.launch {
            repository.purgeExpiredTrash()
            repository.encryptPlaintextLockedNotes()
            // Force-stop (or a "battery saver" app) deletes all alarms and, while stopped, the
            // app gets no BOOT/PACKAGE_REPLACED broadcasts: re-arm reminders on every start.
            ReminderScheduler.rescheduleAll(this@W3irApp)
            AutoBackupManager.runIfDue(this@W3irApp, force = false)
        }
    }
}
