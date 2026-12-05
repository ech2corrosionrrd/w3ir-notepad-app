package com.w3ir.notepad.util

/**
 * Undo/Redo history for plain-text editing.
 *
 * With [coalesceWindowMs] > 0, consecutive small edits (typing or deleting within one word,
 * less than the window apart) collapse into a single undo step, so Undo removes a word
 * rather than a single character. Whitespace/newlines and programmatic edits
 * (`isAtomic = true`) always start a new step.
 */
class UndoRedoManager(
    private val maxHistory: Int = 100,
    private val coalesceWindowMs: Long = 0L
) {

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var currentText: String = ""
    private var lastEditAt: Long = Long.MIN_VALUE
    private var lastWasTyping = false

    fun reset(initialText: String) {
        undoStack.clear()
        redoStack.clear()
        currentText = initialText
        lastWasTyping = false
    }

    fun onTextChanged(newText: String, nowMs: Long = System.currentTimeMillis(), isAtomic: Boolean = false) {
        if (newText == currentText) return
        val typing = !isAtomic && isSmallWordEdit(currentText, newText)
        val coalesce = typing && lastWasTyping && coalesceWindowMs > 0 &&
            undoStack.isNotEmpty() && nowMs - lastEditAt in 0 until coalesceWindowMs

        if (!coalesce) {
            undoStack.addLast(currentText)
            if (undoStack.size > maxHistory) undoStack.removeFirst()
        }
        redoStack.clear()
        currentText = newText
        lastEditAt = nowMs
        lastWasTyping = typing
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()

    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun undo(): String? {
        if (undoStack.isEmpty()) return null
        redoStack.addLast(currentText)
        currentText = undoStack.removeLast()
        lastWasTyping = false
        return currentText
    }

    fun redo(): String? {
        if (redoStack.isEmpty()) return null
        undoStack.addLast(currentText)
        currentText = redoStack.removeLast()
        lastWasTyping = false
        return currentText
    }

    /** True when old -> new inserts or removes at most 2 non-whitespace chars at one spot. */
    private fun isSmallWordEdit(old: String, new: String): Boolean {
        if (kotlin.math.abs(old.length - new.length) > 2) return false
        var prefix = 0
        val minLen = minOf(old.length, new.length)
        while (prefix < minLen && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (suffix < minLen - prefix &&
            old[old.length - 1 - suffix] == new[new.length - 1 - suffix]
        ) suffix++
        val removed = old.substring(prefix, old.length - suffix)
        val inserted = new.substring(prefix, new.length - suffix)
        if (removed.isNotEmpty() && inserted.isNotEmpty()) return false // replacement, not typing
        val changed = removed + inserted
        return changed.isNotEmpty() && changed.length <= 2 && changed.none { it.isWhitespace() }
    }
}
