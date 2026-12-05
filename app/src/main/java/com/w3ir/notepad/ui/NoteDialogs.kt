package com.w3ir.notepad.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import com.w3ir.notepad.R
import com.w3ir.notepad.util.TextUtils

/** Small note actions shared by the list and the editor. */
object NoteDialogs {

    /**
     * Opens the system share sheet (SMS, messengers, mail…). W3ir sends nothing itself and needs no
     * SMS permission. Text of private notes leaves the app unencrypted, so [includesPrivate] asks
     * first. Very long text would overflow the Binder limit of an Intent: Export to .txt instead.
     */
    fun shareText(context: Context, text: String, includesPrivate: Boolean = false, onSent: () -> Unit = {}) {
        if (text.length > MAX_SHARE_CHARS) {
            Toast.makeText(context, R.string.share_too_long, Toast.LENGTH_LONG).show()
            return
        }
        val send = {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(sendIntent, context.getString(R.string.action_share)))
            onSent()
        }
        if (!includesPrivate) {
            send()
            return
        }
        AlertDialog.Builder(context)
            .setTitle(R.string.share_private_title)
            .setMessage(R.string.share_private_message)
            .setPositiveButton(R.string.action_share) { _, _ -> send() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** About 200 KB of UTF-16: well under the ~1 MB Binder transaction shared by the whole Intent. */
    private const val MAX_SHARE_CHARS = 100_000

    /** Single-choice color label list; [onChosen] gets the label index. */
    fun showColorPicker(context: Context, current: Int, onChosen: (Int) -> Unit) {
        AlertDialog.Builder(context)
            .setTitle(R.string.action_color)
            .setSingleChoiceItems(context.resources.getStringArray(R.array.color_labels), current) { d, index ->
                onChosen(index)
                d.dismiss()
            }
            .show()
    }

    fun showStats(context: Context, text: String) {
        val s = TextUtils.computeStats(text)
        val tags = TextUtils.extractTags(text)
        val msg = buildString {
            appendLine(context.getString(R.string.stats_chars, s.chars))
            appendLine(context.getString(R.string.stats_chars_no_spaces, s.charsNoSpaces))
            appendLine(context.getString(R.string.stats_words, s.words))
            appendLine(context.getString(R.string.stats_lines, s.lines))
            if (tags.isNotEmpty()) appendLine(context.getString(R.string.stats_tags, tags.joinToString(" ")))
        }
        AlertDialog.Builder(context)
            .setTitle(R.string.action_stats)
            .setMessage(msg.trim())
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** Title for a dated export file name: the first non-blank line, or "note". */
    fun exportTitle(text: String): String =
        TextUtils.sanitizeFileName(text.lineSequence().firstOrNull { it.isNotBlank() } ?: "note")
}
