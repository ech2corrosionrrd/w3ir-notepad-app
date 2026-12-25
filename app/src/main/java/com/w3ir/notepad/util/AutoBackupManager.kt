package com.w3ir.notepad.util

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.net.toUri
import com.w3ir.notepad.R
import com.w3ir.notepad.W3irApp
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.security.BackupCipher
import com.w3ir.notepad.security.NoteCipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.FileNotFoundException
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Encrypted periodic auto-backup (.w3ir) into a user-selected SAF folder (ACTION_OPEN_DOCUMENT_TREE).
 *
 * Uses only Android's built-in DocumentsContract (zero extra libraries, zero network permissions).
 * The user's auto-backup password is stored encrypted with Android Keystore so backups can run
 * automatically when the app starts or goes to background, throttled to [MIN_INTERVAL_MS].
 */
object AutoBackupManager {

    private const val TAG = "AutoBackupManager"
    const val AUTO_PREFIX = "w3ir_auto_"
    const val AUTO_SUFFIX = ".w3ir"
    /** Automatic backups run at most once per 12 hours when notes actually changed. */
    const val MIN_INTERVAL_MS = 12 * 60 * 60 * 1000L
    /** After a failure, retry this often (not every 12 h), so a fixed problem clears the banner soon. */
    const val ERROR_RETRY_MS = 30 * 60 * 1000L

    private val FILE_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    private val backupMutex = Mutex()

    private val _runs = MutableStateFlow(0)
    /** Bumped after every attempt that ran (success or failure): screens re-read the status from prefs. */
    val runs: StateFlow<Int> = _runs

    data class Outcome(val count: Int, val skippedLocked: Int, val ran: Boolean)

    enum class PasswordCheck { MATCH, MISMATCH, UNREADABLE }

    /** Thrown when one or more private notes could not be decrypted during auto-backup. */
    class LockedNotesUnreadableException(val skippedCount: Int) :
        Exception("Could not decrypt $skippedCount private notes")

    /** Constant-time comparison of the typed password with the stored one. */
    fun passwordsMatch(stored: String, typed: String): Boolean =
        MessageDigest.isEqual(stored.toByteArray(StandardCharsets.UTF_8), typed.toByteArray(StandardCharsets.UTF_8))

    /**
     * Lets the user confirm they wrote the auto-backup password down correctly. Compares with the
     * Keystore-encrypted copy the app keeps for automatic runs, so no backup file is read.
     */
    fun checkPassword(app: W3irApp, typed: String, cipher: NoteCipher = app.cipher): PasswordCheck {
        val enc = app.prefs.autoBackupPasswordEnc ?: return PasswordCheck.UNREADABLE
        val stored = runCatching { cipher.decrypt(enc) }.getOrNull()
            ?: return PasswordCheck.UNREADABLE
        return if (passwordsMatch(stored, typed)) PasswordCheck.MATCH else PasswordCheck.MISMATCH
    }

    /**
     * Why the last auto-backup failed. Only [key] is stored in prefs, so the UI can show a
     * translated, actionable message instead of a raw (English, URI-leaking) exception text.
     */
    enum class Failure(val key: String) {
        /** Folder deleted, SD card removed or access revoked: the user must pick the folder again. */
        NO_ACCESS("no_access"),
        NO_SPACE("no_space"),
        /** The stored password can't be decrypted (Keystore key invalidated): re-enable auto-backup. */
        PASSWORD_KEY("password_key"),
        /** Private notes could not be decrypted: older full backups are kept untouched. */
        LOCKED_NOTES("locked_notes"),
        OTHER("other");

        /** Translated, actionable explanation for the Settings status and the main-list banner. */
        val messageRes: Int
            get() = when (this) {
                NO_ACCESS -> R.string.auto_backup_err_no_access
                NO_SPACE -> R.string.auto_backup_err_no_space
                PASSWORD_KEY -> R.string.auto_backup_err_password
                LOCKED_NOTES -> R.string.auto_backup_err_locked_notes
                OTHER -> R.string.auto_backup_err_other
            }

        companion object {
            /** Null when there is no error; unknown values (e.g. free text from v2.3.1) map to [OTHER]. */
            fun fromKey(key: String?): Failure? =
                if (key.isNullOrBlank()) null else entries.firstOrNull { it.key == key } ?: OTHER
        }
    }

    // ---- Pure (unit-tested) ----------------------------------------------------------------

    fun formatFileName(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val stamp = FILE_TIME_FORMAT.format(Instant.ofEpochMilli(nowMillis).atZone(zone))
        return "$AUTO_PREFIX$stamp$AUTO_SUFFIX"
    }

    /** Maps an exception (or anything in its cause chain) to a user-facing [Failure]. */
    fun classify(error: Throwable): Failure {
        var t: Throwable? = error
        var depth = 0
        while (t != null && depth++ < 8) {
            when (t) {
                is LockedNotesUnreadableException -> return Failure.LOCKED_NOTES
                is SecurityException, is FileNotFoundException -> return Failure.NO_ACCESS
                is GeneralSecurityException -> return Failure.PASSWORD_KEY
            }
            val msg = t.message.orEmpty()
            if ("ENOSPC" in msg || msg.contains("No space left", ignoreCase = true)) return Failure.NO_SPACE
            t = t.cause
        }
        return Failure.OTHER
    }

    /**
     * Deterministic SHA-256 digest of the canonical backup JSON (exportedAt = 0), so any change
     * to note content, pin, lock, colour label, or reminder triggers a new auto-backup.
     *
     * For repeating reminders the next trigger time is left out: it moves forward on its own
     * every day/week, while rule + anchor (which define the series) are still included.
     */
    fun notesFingerprint(notes: List<NoteEntity>): String {
        val canonical = notes.map { if (it.reminderRepeat != 0) it.copy(reminderAt = null) else it }
        val canonicalJson = BackupManager.toJsonBackup(canonical, exportedAt = 0L)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonicalJson.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun shouldRun(
        enabled: Boolean,
        hasTargetAndPassword: Boolean,
        lastAt: Long,
        lastDigest: String?,
        currentDigest: String,
        nowMillis: Long,
        force: Boolean = false,
        hasError: Boolean = false,
        lastFailedAt: Long = 0L
    ): Boolean {
        if (!enabled || !hasTargetAndPassword) return false
        if (force) return true
        // The last attempt failed: the newest backup may be missing (folder gone), so retry even
        // if notes did not change, but at most every ERROR_RETRY_MS.
        if (hasError) return nowMillis - lastFailedAt >= ERROR_RETRY_MS
        if (lastAt > 0L && nowMillis - lastAt < MIN_INTERVAL_MS) return false
        return lastDigest != currentDigest
    }

    /**
     * Given `(documentId, displayName)` pairs in the backup folder, returns the document IDs of
     * oldest auto-backup files to delete so at most [keepCount] remain.
     */
    fun selectFilesToPrune(files: List<Pair<String, String>>, keepCount: Int): List<String> {
        val limit = keepCount.coerceAtLeast(1)
        val backups = files
            .filter { (_, name) -> name.startsWith(AUTO_PREFIX) && name.endsWith(AUTO_SUFFIX) }
            .sortedByDescending { (_, name) -> name }
        return if (backups.size <= limit) emptyList() else backups.drop(limit).map { it.first }
    }

    /** Never rotate out older backups when some private notes could not be decrypted. */
    fun canPruneBackups(skippedLocked: Int): Boolean = skippedLocked == 0

    /** Extracts a readable folder path from a SAF tree URI, e.g. "Documents/W3irBackups". */
    fun folderDisplayName(treeUri: Uri): String {
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: treeUri.lastPathSegment.orEmpty()
        return docId.substringAfter(':', docId).ifBlank { docId }
    }

    // ---- Execution -------------------------------------------------------------------------

    suspend fun runIfDue(app: W3irApp, force: Boolean = false): Result<Outcome> = backupMutex.withLock {
        val prefs = app.prefs
        runCatching {
            val treeUriStr = prefs.autoBackupTreeUri
            val encPw = prefs.autoBackupPasswordEnc
            if (!prefs.autoBackupEnabled || treeUriStr.isNullOrBlank() || encPw.isNullOrBlank()) {
                return@runCatching Outcome(0, 0, ran = false)
            }

            // Wait for any in-flight editor flush() before reading notes for backup
            val backup = app.repository.withWriteLock { app.repository.getActiveNotesForBackup() }
            // Never let automatic runs overwrite/evict full backups with incomplete ones when
            // private notes fail to decrypt; manual forced runs may still save readable notes,
            // unless nothing at all could be decrypted.
            if (backup.skippedLocked > 0 && (!force || backup.notes.isEmpty())) {
                throw LockedNotesUnreadableException(backup.skippedLocked)
            }
            if (backup.notes.isEmpty() && !force) {
                return@runCatching Outcome(0, 0, ran = false)
            }

            val now = System.currentTimeMillis()
            val digest = notesFingerprint(backup.notes)
            val shouldBackUp = shouldRun(
                enabled = prefs.autoBackupEnabled,
                hasTargetAndPassword = true,
                lastAt = prefs.lastAutoBackupAt,
                lastDigest = prefs.lastAutoBackupDigest,
                currentDigest = digest,
                nowMillis = now,
                force = force,
                hasError = prefs.lastAutoBackupError != null,
                lastFailedAt = prefs.lastAutoBackupFailedAt
            )
            if (!shouldBackUp) {
                return@runCatching Outcome(0, backup.skippedLocked, ran = false)
            }

            val password = app.cipher.decrypt(encPw)
            val encrypted = BackupCipher.encrypt(BackupManager.toJsonBackup(backup.notes, exportedAt = now), password)

            val treeUri = treeUriStr.toUri()
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri)
            )
            val cr = app.contentResolver
            val fileName = formatFileName(now)
            val createdUri = DocumentsContract.createDocument(cr, parentDocUri, "application/octet-stream", fileName)
                // API 26–28 return null instead of throwing when the folder is gone
                ?: throw FileNotFoundException("Cannot create auto-backup file in selected folder")

            try {
                cr.openOutputStream(createdUri)?.use { out ->
                    out.write(encrypted.toByteArray(StandardCharsets.UTF_8))
                } ?: error("Cannot open auto-backup output stream")
            } catch (e: Exception) {
                // Remove partial/empty file so it can never evict a valid backup during rotation
                runCatching { DocumentsContract.deleteDocument(cr, createdUri) }
                throw e
            }

            prefs.lastAutoBackupAt = now
            if (canPruneBackups(backup.skippedLocked)) {
                prefs.lastAutoBackupDigest = digest
                prefs.lastAutoBackupError = null
                pruneOldBackups(app, treeUri, prefs.autoBackupKeepCount)
            } else {
                // Keep older full backups untouched and keep the warning banner active
                prefs.lastAutoBackupError = Failure.LOCKED_NOTES.key
                prefs.lastAutoBackupFailedAt = now
            }
            Outcome(backup.notes.size, backup.skippedLocked, ran = true)
        }.onFailure { e ->
            // Screen closed mid-run etc.: not a backup problem, must not raise the red banner
            if (e is CancellationException) throw e
            Log.e(TAG, "Auto-backup failed", e)
            prefs.lastAutoBackupError = classify(e).key
            prefs.lastAutoBackupFailedAt = System.currentTimeMillis()
        }.also { result ->
            if (result.isFailure || result.getOrNull()?.ran == true) _runs.update { it + 1 }
        }
    }

    private fun pruneOldBackups(context: Context, treeUri: Uri, keepCount: Int) {
        runCatching {
            val cr = context.contentResolver
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri,
                DocumentsContract.getTreeDocumentId(treeUri)
            )
            val found = mutableListOf<Pair<String, String>>()
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            )
            cr.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    if (idCol >= 0 && nameCol >= 0) {
                        val id = cursor.getString(idCol) ?: continue
                        val name = cursor.getString(nameCol) ?: continue
                        found.add(id to name)
                    }
                }
            }
            selectFilesToPrune(found, keepCount).forEach { docId ->
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                runCatching { DocumentsContract.deleteDocument(cr, docUri) }
            }
        }
    }
}
