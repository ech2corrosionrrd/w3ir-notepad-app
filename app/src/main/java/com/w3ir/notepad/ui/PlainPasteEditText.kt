package com.w3ir.notepad.ui

import android.annotation.SuppressLint
import android.content.Context
import android.text.Spanned
import android.text.style.CharacterStyle
import android.text.style.ParagraphStyle
import android.text.style.SuggestionSpan
import android.util.AttributeSet
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText

/**
 * Notes are plain text: "Paste" always inserts plain text (both from the context menu and from
 * keyboard clipboard chips like Gboard/Samsung Keyboard), and CRLF line endings become LF, while
 * normal keyboard typing keeps its [SuggestionSpan]s for spellcheck/undo-autocorrect.
 *
 * A plain EditText on purpose: the field has no background to tint (android:background="@null"),
 * and AppCompatEditText would turn getText() nullable for every existing caller.
 */
@SuppressLint("AppCompatCustomView")
class PlainPasteEditText @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = android.R.attr.editTextStyle
) : EditText(context, attrs, defStyleAttr) {

    override fun onTextContextMenuItem(id: Int): Boolean =
        super.onTextContextMenuItem(if (id == android.R.id.paste) android.R.id.pasteAsPlainText else id)

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        return object : InputConnectionWrapper(base, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val cleaned = if (text != null && needsPlainStrip(text)) {
                    text.toString().replace("\r\n", "\n").replace('\r', '\n')
                } else {
                    text
                }
                return super.commitText(cleaned, newCursorPosition)
            }
        }
    }

    companion object {
        internal fun needsPlainStrip(text: CharSequence): Boolean {
            if ('\r' in text) return true
            if (text !is Spanned) return false
            return text.getSpans(0, text.length, Any::class.java).any { span ->
                (span is CharacterStyle && span !is SuggestionSpan) || span is ParagraphStyle
            }
        }
    }
}
