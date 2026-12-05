package com.w3ir.notepad.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import com.w3ir.notepad.R
import com.w3ir.notepad.security.BackupCipher
import com.w3ir.notepad.util.TextUtils
import com.w3ir.notepad.util.ThemeHelper
import java.util.Locale

/** Settings dialogs that need only a Context: backup passwords, Help and About. */
object SettingsDialogs {

    /**
     * Password + confirmation in one dialog. A too-short or mismatching password is shown under the
     * field and the dialog stays open, so nothing has to be typed again.
     */
    fun showCreateBackupPassword(
        context: Context,
        onCancelled: () -> Unit = {},
        onConfirmed: (String) -> Unit
    ) {
        val password = passwordInput(context, context.getString(R.string.backup_password_hint_new))
        val confirm = passwordInput(context, context.getString(R.string.backup_password_confirm_title))
        val fields = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(password)
            addView(confirm)
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.backup_password_title)
            .setMessage(R.string.backup_password_warning)
            .setView(fields)
            .setPositiveButton(android.R.string.ok, null) // set below: must not auto-dismiss
            .setNegativeButton(android.R.string.cancel) { _, _ -> onCancelled() }
            .setOnCancelListener { onCancelled() }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pw = password.text.toString()
                when {
                    pw.length < BackupCipher.MIN_PASSWORD_LENGTH -> {
                        password.error = context.getString(R.string.backup_password_too_short)
                        password.requestFocus()
                    }
                    confirm.text.toString() != pw -> {
                        confirm.error = context.getString(R.string.backup_password_mismatch)
                        confirm.requestFocus()
                    }
                    else -> {
                        dialog.dismiss()
                        onConfirmed(pw)
                    }
                }
            }
        }
        dialog.show()
    }

    /** One password field; [onEntered] gets the password after OK (an empty one only if [allowEmpty]). */
    fun showEnterPassword(context: Context, titleRes: Int, allowEmpty: Boolean = false, onEntered: (String) -> Unit) {
        val input = passwordInput(context, context.getString(R.string.backup_password_hint))
        AlertDialog.Builder(context)
            .setTitle(titleRes)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val pw = input.text.toString()
                if (pw.isNotEmpty() || allowEmpty) onEntered(pw)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun passwordInput(context: Context, hintText: String) = EditText(context).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        hint = hintText
        val h = ThemeHelper.dp(context, 20)
        val v = ThemeHelper.dp(context, 12)
        setPadding(h, v, h, v)
    }

    /** Each "Heading: text" paragraph gets its heading in bold on its own line. */
    fun showHelp(context: Context) {
        val help = SpannableStringBuilder()
        TextUtils.helpSections(context.getString(R.string.help_content)).forEachIndexed { index, (heading, body) ->
            if (index > 0) help.append("\n\n")
            if (heading.isNotEmpty()) {
                val start = help.length
                help.append(heading)
                help.setSpan(StyleSpan(Typeface.BOLD), start, help.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                help.setSpan(RelativeSizeSpan(1.08f), start, help.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                help.append("\n")
            }
            // The text used to follow "Heading:" in lower case; on its own line it starts a sentence
            help.append(if (heading.isNotEmpty()) body.replaceFirstChar { it.titlecase(Locale.getDefault()) } else body)
        }
        AlertDialog.Builder(context)
            .setTitle(R.string.action_help)
            .setMessage(help)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    fun showFontLicense(context: Context) {
        val text = context.resources.openRawResource(R.raw.pixelify_sans_ofl).bufferedReader().use { it.readText() }
        AlertDialog.Builder(context)
            .setTitle(R.string.about_font_license)
            .setMessage(text)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /**
     * Opens the app's Google Play page (or the web page when there is no Play Store). Nothing is
     * loaded in advance: the list is static and W3ir has no internet permission.
     */
    fun openStorePage(context: Context, packageId: String) {
        val market = Intent(Intent.ACTION_VIEW, "market://details?id=$packageId".toUri())
        val web = Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$packageId".toUri())
        if (runCatching { context.startActivity(market) }.isFailure) {
            runCatching { context.startActivity(web) }.onFailure {
                Toast.makeText(context, R.string.open_link_failed, Toast.LENGTH_LONG).show()
            }
        }
    }
}
