package com.w3ir.notepad.ui

import android.os.Bundle
import android.view.View
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AlertDialog
import androidx.annotation.StringRes
import androidx.lifecycle.lifecycleScope
import com.w3ir.notepad.R
import com.w3ir.notepad.W3irApp
import com.w3ir.notepad.util.AppTheme
import com.w3ir.notepad.util.AuthHelper
import com.w3ir.notepad.util.ClipboardHelper
import com.w3ir.notepad.util.ThemeHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Common base for every screen:
 * - applies the selected theme and edge-to-edge insets,
 * - gates content behind authentication while the session is locked (app lock or a private note),
 * - hides content from screenshots/recents (FLAG_SECURE) whenever protection is active.
 */
abstract class BaseActivity : AppCompatActivity() {

    protected val app: W3irApp get() = application as W3irApp

    protected var appliedTheme: AppTheme = AppTheme.CLASSIC
        private set

    private var authInProgress = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // Resolved (SYSTEM -> CLASSIC/AMOLED); a system dark-mode switch recreates the activity
        appliedTheme = (application as W3irApp).prefs.theme.resolve(this)
        ThemeHelper.applyTheme(this, appliedTheme)
        super.onCreate(savedInstanceState)
    }

    /** setContentView + edge-to-edge handling. Pass [header] explicitly when it is not child 0. */
    protected fun setScreenContent(root: View, header: View? = (root as? android.view.ViewGroup)?.getChildAt(0)) {
        setContentView(root)
        ThemeHelper.applyEdgeToEdge(this, root, header)
        ThemeHelper.applyFontToViewTree(root, app.prefs.font)
    }

    /** Whether this screen currently shows protected content. */
    protected open fun requiresUnlock(): Boolean = app.prefs.appLockEnabled

    /**
     * False while the screen does not yet know whether its content is protected (e.g. a note
     * still loading after process death). Until then the content stays hidden and FLAG_SECURE
     * is on, so nothing can flash on screen or into a screenshot before the gate decides.
     */
    protected open fun isContentReady(): Boolean = true

    /** Called every time the gate is passed (immediately when no protection is required). */
    protected open fun onUnlocked() = Unit

    /** Called when the user dismisses the lock prompt. Default: leave the app. */
    protected open fun onAuthCancelled() = finishAffinity()

    override fun onStart() {
        super.onStart()
        ClipboardHelper.clearExpiredSensitiveClip(this)
        ensureUnlocked()
    }

    protected fun ensureUnlocked() {
        if (!isContentReady()) {
            updateSecureFlag(true)
            setContentHidden(true)
            return
        }
        val needsGate = requiresUnlock()
        updateSecureFlag(needsGate)
        if (!needsGate || app.appLock.isUnlocked) {
            setContentHidden(false)
            onUnlocked()
            return
        }
        if (authInProgress) return
        authInProgress = true
        setContentHidden(true)
        AuthHelper.authenticate(
            activity = this,
            prefs = app.prefs,
            onSuccess = {
                authInProgress = false
                app.appLock.markUnlocked()
                setContentHidden(false)
                onUnlocked()
            },
            onCancel = {
                authInProgress = false
                onAuthCancelled()
            }
        )
    }

    protected fun createBusyDialog(@StringRes message: Int): AlertDialog {
        val builder = AlertDialog.Builder(this)
        val ctx = builder.context
        val pad = ThemeHelper.dp(ctx, 24)
        val content = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(ProgressBar(ctx))
            addView(TextView(ctx).apply {
                setText(message)
                textSize = 16f
                setPadding(ThemeHelper.dp(ctx, 16), 0, 0, 0)
            })
        }
        return builder.setView(content).setCancelable(false).create()
    }

    /**
     * Non-cancelable "Encrypting…" style dialog around a slow step (PBKDF2 with 600 000 rounds takes
     * about 1.5 s on a mid-range phone), so the screen does not look frozen and is not tapped twice.
     */
    protected suspend fun <T> withBusy(@StringRes message: Int, block: suspend () -> T): T {
        val dialog = createBusyDialog(message).also { it.show() }
        try {
            return block()
        } finally {
            runCatching { if (dialog.isShowing) dialog.dismiss() }
        }
    }

    protected fun updateSecureFlag(secure: Boolean) {
        if (secure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun setContentHidden(hidden: Boolean) {
        findViewById<View>(android.R.id.content)?.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
    }

    /**
     * Runs [action] after authentication if any private note exists, because exports and
     * backups contain private notes in plain text.
     */
    protected fun runAfterPrivateNotesAuth(onCancel: () -> Unit = {}, action: () -> Unit) {
        lifecycleScope.launch {
            val hasLocked = withContext(Dispatchers.IO) { app.repository.hasLockedNotes() }
            if (!hasLocked) {
                action()
            } else {
                AuthHelper.authenticate(
                    activity = this@BaseActivity,
                    prefs = app.prefs,
                    subtitle = getString(R.string.auth_subtitle_export),
                    onSuccess = {
                        app.appLock.markUnlocked()
                        action()
                    },
                    onCancel = onCancel
                )
            }
        }
    }
}
