package com.w3ir.notepad.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.w3ir.notepad.R
import com.w3ir.notepad.databinding.ActivityEditorBinding
import com.w3ir.notepad.util.AppFont
import com.w3ir.notepad.util.TextUtils
import com.w3ir.notepad.util.ThemeHelper

/** Strip with existing `#tags` above the bottom bar while the cursor finishes typing `#...`. */
class TagSuggestionsController(
    private val context: Context,
    private val binding: ActivityEditorBinding,
    private val font: () -> AppFont,
    /** Tags to offer; empty when suggestions must stay hidden (reading mode, private note). */
    private val availableTags: () -> List<String>
) {
    private var rendered: List<String>? = null

    fun update() {
        val matches = findMatches()
        if (matches.isEmpty()) {
            hide()
            return
        }
        binding.editorTagScrollView.visibility = View.VISIBLE
        if (matches == rendered) return
        rendered = matches
        render(matches)
    }

    private fun findMatches(): List<String> {
        val tags = availableTags()
        if (tags.isEmpty()) return emptyList()
        val text = binding.etContent.text?.toString().orEmpty()
        val (_, prefix) = TextUtils.tagPrefixBeforeCursor(text, binding.etContent.selectionStart)
            ?: return emptyList()
        return tags.filter { it.startsWith(prefix) && it != prefix }.take(MAX_SUGGESTIONS)
    }

    private fun hide() {
        rendered = null
        binding.editorTagScrollView.visibility = View.GONE
    }

    private fun render(tags: List<String>) {
        binding.editorTagContainer.removeAllViews()
        val chipBg = ThemeHelper.resolveColor(context, R.attr.w3irChipBg)
        val chipText = ThemeHelper.resolveColor(context, R.attr.w3irTextPrimary)
        val padH = ThemeHelper.dp(context, 10)
        val padV = ThemeHelper.dp(context, 4)
        val gap = ThemeHelper.dp(context, 6)
        tags.forEach { tag ->
            val chip = TextView(context).apply {
                text = tag
                textSize = 12f
                gravity = Gravity.CENTER_VERTICAL
                setPadding(padH, padV, padH, padV)
                setBackgroundColor(chipBg)
                setTextColor(chipText)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = gap }
                setOnClickListener { insert(tag) }
            }
            binding.editorTagContainer.addView(chip)
        }
        ThemeHelper.applyFontToViewTree(binding.editorTagContainer, font())
    }

    private fun insert(tag: String) {
        val editable = binding.etContent.text ?: return
        val cursor = binding.etContent.selectionStart
        val (hashStart, _) = TextUtils.tagPrefixBeforeCursor(editable.toString(), cursor) ?: return
        val replacement = "$tag "
        editable.replace(hashStart, cursor, replacement)
        binding.etContent.setSelection((hashStart + replacement.length).coerceAtMost(editable.length))
        hide()
    }

    private companion object {
        const val MAX_SUGGESTIONS = 12
    }
}
