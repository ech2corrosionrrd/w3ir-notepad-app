package com.w3ir.notepad.ui

import android.content.Context
import android.content.Intent
import androidx.appcompat.app.AlertDialog
import com.w3ir.notepad.R
import com.w3ir.notepad.util.TextUtils

/** Small note actions shared by the list and the editor. */
object NoteDialogs {

    fun shareText(context: Context, text: String) {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(sendIntent, context.getString(R.string.action_share)))
    }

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
