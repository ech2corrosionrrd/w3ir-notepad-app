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
    private val coalesceWindowMs: Long = 0L,
    /** Caps total UTF-16 chars held across the undo/redo stacks so large notes never OOM. */
    private val maxTotalChars: Int = 2_000_000
) {

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var undoChars = 0
    private var redoChars = 0
    private var currentText: String = ""
    private var lastEditAt: Long = Long.MIN_VALUE
    private var lastWasTyping = false

    fun reset(initialText: String) {
        undoStack.clear()
        redoStack.clear()
        undoChars = 0
        redoChars = 0
        currentText = initialText
        lastWasTyping = false
    }

    fun onTextChanged(newText: String, nowMs: Long = System.currentTimeMillis(), isAtomic: Boolean = false) {
        if (newText == currentText) return
        val typing = !isAtomic && isSmallWordEdit(currentText, newText)
        val coalesce = typing && lastWasTyping && coalesceWindowMs > 0 &&
            undoStack.isNotEmpty() && nowMs - lastEditAt in 0 until coalesceWindowMs

        if (!coalesce) {
            pushUndo(currentText)
        }
        redoStack.clear()
        redoChars = 0
        currentText = newText
        lastEditAt = nowMs
        lastWasTyping = typing
    }

    fun canUndo(): Boolean = undoStack.isNotEmpty()

    fun canRedo(): Boolean = redoStack.isNotEmpty()

    fun undo(): String? {
        if (undoStack.isEmpty()) return null
        pushRedo(currentText)
        currentText = popUndo()
        lastWasTyping = false
        return currentText
    }

    fun redo(): String? {
        if (redoStack.isEmpty()) return null
        pushUndo(currentText)
        currentText = popRedo()
        lastWasTyping = false
        return currentText
    }

    private fun pushUndo(text: String) {
        undoStack.addLast(text)
        undoChars += text.length
        while (undoStack.size > maxHistory || (undoStack.size > 1 && undoChars > maxTotalChars)) {
            undoChars -= undoStack.removeFirst().length
        }
    }

    private fun popUndo(): String = undoStack.removeLast().also { undoChars -= it.length }

    private fun pushRedo(text: String) {
        redoStack.addLast(text)
        redoChars += text.length
        while (redoStack.size > maxHistory || (redoStack.size > 1 && redoChars > maxTotalChars)) {
            redoChars -= redoStack.removeFirst().length
        }
    }

    private fun popRedo(): String = redoStack.removeLast().also { redoChars -= it.length }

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
