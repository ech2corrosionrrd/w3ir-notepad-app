package com.w3ir.notepad.ui

import android.content.Context
import android.text.Editable
import android.text.Spannable
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.Toast
import com.w3ir.notepad.R
import com.w3ir.notepad.databinding.ActivityEditorBinding
import com.w3ir.notepad.util.ThemeHelper

/**
 * The editor's Find & Replace bar: case-insensitive matches, highlight of the current one,
 * replace one / replace all. Text changes go through [applyEdit] so each forms an undo step.
 */
class FindReplaceController(
    private val context: Context,
    private val binding: ActivityEditorBinding,
    private val currentText: () -> String,
    private val applyEdit: (text: String, cursor: Int?) -> Unit,
    private val onOpenChanged: (Boolean) -> Unit = {}
) {
    private var matches: List<Int> = emptyList()
    private var currentIndex: Int = -1
    private val activeSpans = mutableListOf<Any>()

    val isOpen: Boolean get() = binding.findReplaceBar.visibility == View.VISIBLE

    fun setup() {
        binding.etFindQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refresh(jumpToFirst = true)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        binding.btnFindPrev.setOnClickListener { jumpToPrev() }
        binding.btnFindNext.setOnClickListener { jumpToNext() }
        binding.btnCloseFind.setOnClickListener { close() }
        binding.btnReplaceOne.setOnClickListener { replaceCurrent() }
        binding.btnReplaceAll.setOnClickListener { replaceAll() }
    }

    fun toggle() {
        if (!isOpen) {
            binding.findReplaceBar.visibility = View.VISIBLE
            onOpenChanged(true)
            binding.etFindQuery.requestFocus()
            refresh(jumpToFirst = false)
        } else {
            close()
        }
    }

    /** Keeps the matches current after the note text changed (no scrolling). */
    fun onTextChanged() {
        if (isOpen) refresh(jumpToFirst = false, scroll = false)
    }

    fun close() {
        if (!isOpen) return
        binding.findReplaceBar.visibility = View.GONE
        onOpenChanged(false)
        clearHighlights()
        binding.etContent.requestFocus()
    }

    private fun clearHighlights() {
        val editable = binding.etContent.text
        activeSpans.forEach { editable.removeSpan(it) }
        activeSpans.clear()
    }

    private fun refresh(jumpToFirst: Boolean, scroll: Boolean = true) {
        val q = binding.etFindQuery.text.toString()
        matches = EditorFeaturesHelper.findMatchIndices(currentText(), q)
        if (matches.isEmpty()) {
            currentIndex = -1
            clearHighlights()
            binding.tvFindCount.text = context.getString(R.string.find_count, 0, 0)
            return
        }
        currentIndex = if (jumpToFirst || currentIndex !in matches.indices) 0 else currentIndex
        highlightCurrent(q.length, scroll = scroll)
    }

    private fun jumpToNext() {
        if (matches.isEmpty()) {
            refresh(jumpToFirst = true)
            return
        }
        currentIndex = (currentIndex + 1) % matches.size
        highlightCurrent(binding.etFindQuery.text.length)
    }

    private fun jumpToPrev() {
        if (matches.isEmpty()) {
            refresh(jumpToFirst = true)
            return
        }
        currentIndex = (currentIndex - 1 + matches.size) % matches.size
        highlightCurrent(binding.etFindQuery.text.length)
    }

    private fun highlightCurrent(length: Int, scroll: Boolean = true) {
        if (currentIndex !in matches.indices) return
        clearHighlights()
        val editable = binding.etContent.text
        val start = matches[currentIndex].coerceIn(0, editable.length)
        val end = (start + length).coerceIn(start, editable.length)
        if (start < end) {
            val bgSpan = BackgroundColorSpan(ThemeHelper.resolveColor(context, R.attr.w3irHighlightBg))
            val fgSpan = ForegroundColorSpan(ThemeHelper.resolveColor(context, R.attr.w3irHighlightText))
            editable.setSpan(bgSpan, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            editable.setSpan(fgSpan, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            activeSpans.add(bgSpan)
            activeSpans.add(fgSpan)
            if (scroll) {
                // Scroll to the match without stealing focus from etFindQuery
                binding.etContent.layout?.let { layout ->
                    val line = layout.getLineForOffset(start)
                    val y = (layout.getLineTop(line) - binding.editorScrollView.height / 3).coerceAtLeast(0)
                    binding.editorScrollView.smoothScrollTo(0, y)
                }
            }
        }
        binding.tvFindCount.text = context.getString(R.string.find_count, currentIndex + 1, matches.size)
    }

    private fun replaceCurrent() {
        val q = binding.etFindQuery.text.toString()
        if (q.isEmpty()) return
        val text = currentText()
        matches = EditorFeaturesHelper.findMatchIndices(text, q)
        if (currentIndex !in matches.indices) return
        val start = matches[currentIndex]
        val end = start + q.length
        if (start < 0 || end > text.length || start >= end) return
        val replacement = binding.etReplaceQuery.text.toString()
        applyEdit(text.replaceRange(start, end, replacement), start + replacement.length)
        // Matches in the new text (applyEdit refreshes them too; do not rely on that side effect)
        matches = EditorFeaturesHelper.findMatchIndices(currentText(), q)
        // Advance to the first match after the inserted replacement (avoids infinite loop on "a" -> "aa")
        val nextAfter = start + replacement.length
        if (matches.isNotEmpty()) {
            val nextIdx = matches.indexOfFirst { it >= nextAfter }
            currentIndex = if (nextIdx >= 0) nextIdx else 0
            highlightCurrent(q.length)
        }
    }

    private fun replaceAll() {
        val q = binding.etFindQuery.text.toString()
        if (q.isEmpty()) return
        val count = EditorFeaturesHelper.findMatchIndices(currentText(), q).size
        if (count == 0) return
        applyEdit(currentText().replace(q, binding.etReplaceQuery.text.toString(), ignoreCase = true), null)
        refresh(jumpToFirst = false)
        Toast.makeText(context, context.getString(R.string.replaced_count, count), Toast.LENGTH_SHORT).show()
    }
}
