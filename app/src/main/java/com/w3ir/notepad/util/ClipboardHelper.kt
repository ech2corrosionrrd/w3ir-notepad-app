package com.w3ir.notepad.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.os.SystemClock
import android.widget.Toast
import androidx.core.os.HandlerCompat
import com.w3ir.notepad.R
import java.security.MessageDigest
import java.util.UUID

/** Copy / paste through the system clipboard. Plain text only: notes are plain text. */
object ClipboardHelper {

    /** Same value as ClipDescription.EXTRA_IS_SENSITIVE (API 33); older systems ignore it. */
    private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    private const val LABEL = "W3ir"
    /** Marks clips copied from private notes, so only those are ever cleared. */
    private const val SENSITIVE_LABEL = "W3ir private"
    const val SENSITIVE_CLEAR_AFTER_MS = 60_000L
    private val CLEAR_TOKEN = Any()

    private val mainHandler = Handler(Looper.getMainLooper())

    /** Random id stored in the extras of our last sensitive clip, null = nothing pending. */
    private const val EXTRA_CLIP_ID = "com.w3ir.notepad.CLIP_ID"
    @Volatile private var sensitiveClipId: String? = null
    @Volatile private var sensitiveTextHash: String? = null
    @Volatile private var sensitiveCopiedAtElapsed = 0L

    /**
     * Copies [text]. [sensitive] (private notes) hides the clipboard preview on Android 13+ and
     * clears the clip after [SENSITIVE_CLEAR_AFTER_MS] if it is still ours.
     * Android 13+ shows its own "Copied" confirmation, so the toast is only for older systems.
     */
    fun copy(context: Context, text: String, sensitive: Boolean = false) {
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(if (sensitive) SENSITIVE_LABEL else LABEL, text)
        // Our own id in the clip, so a later check can tell "still our private text" from
        // anything copied afterwards (the description timestamp is not reliable right after set)
        val clipId = if (sensitive) UUID.randomUUID().toString() else null
        if (clipId != null) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(EXTRA_IS_SENSITIVE, true)
                putString(EXTRA_CLIP_ID, clipId)
            }
        }
        manager.setPrimaryClip(clip)
        if (clipId != null) {
            sensitiveClipId = clipId
            sensitiveTextHash = sha256(text)
            sensitiveCopiedAtElapsed = SystemClock.elapsedRealtime()
            val appContext = context.applicationContext
            mainHandler.removeCallbacksAndMessages(CLEAR_TOKEN)
            HandlerCompat.postDelayed(mainHandler, { clearSensitiveIfStillOurs(appContext) }, CLEAR_TOKEN, SENSITIVE_CLEAR_AFTER_MS)
        } else {
            // A newer copy from W3ir replaces the private one: nothing of ours left to clear
            sensitiveClipId = null
            sensitiveTextHash = null
            mainHandler.removeCallbacksAndMessages(CLEAR_TOKEN)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, R.string.clipboard_copied, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Called when the app comes to the foreground: Android hides the clipboard from background
     * apps (Android 10+), so a clear that was due while W3ir was in the background happens now.
     */
    fun clearExpiredSensitiveClip(context: Context) {
        if (sensitiveClipId == null) return
        if (SystemClock.elapsedRealtime() - sensitiveCopiedAtElapsed < SENSITIVE_CLEAR_AFTER_MS) return
        clearSensitiveIfStillOurs(context)
    }

    /** Clears only our own private clip (same label and id), never something copied later. */
    private fun clearSensitiveIfStillOurs(context: Context) {
        val clipId = sensitiveClipId ?: return
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return
        // null while the app is in the background: retried from clearExpiredSensitiveClip()
        val description = runCatching { manager.primaryClipDescription }.getOrNull() ?: return
        val sameClip = description.label?.toString() == SENSITIVE_LABEL &&
            description.extras?.getString(EXTRA_CLIP_ID) == clipId
        // Some clipboard sync/managers (and the emulator's host sync) re-set the same text under
        // their own label: then compare the text by hash (only the hash is kept in memory)
        val stillOurs = sameClip || runCatching {
            manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)
                ?.toString()?.let { sha256(it) } == sensitiveTextHash
        }.getOrDefault(false)
        if (stillOurs) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) manager.clearPrimaryClip()
                else manager.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
        sensitiveClipId = null
        sensitiveTextHash = null
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** The clipboard as plain text, or null when it is empty or holds no text. */
    fun readText(context: Context): String? {
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return null
        val clip = manager.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }
    }
}
