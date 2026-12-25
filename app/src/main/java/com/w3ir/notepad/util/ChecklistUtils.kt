package com.w3ir.notepad.util

data class ChecklistProgress(
    val done: Int,
    val total: Int
)

data class ChecklistLine(
    val lineIndex: Int,
    val isChecklist: Boolean,
    val isChecked: Boolean,
    val displayText: String,
    val rawLine: String
)

/**
 * Plain-text compatible interactive checklists using Markdown-style "[ ] " / "[x] " markers.
 * Fully portable to .txt files on any computer or phone.
 */
object ChecklistUtils {

    private val CHECKLIST_REGEX = Regex("""^(\s*(?:[-*]\s+)?)\[([ xX✓])]\s?(.*)$""")

    fun parseLines(content: String): List<ChecklistLine> {
        if (content.isEmpty()) return emptyList()
        return content.split("\n").mapIndexed { index, rawLine ->
            val raw = rawLine.removeSuffix("\r")
            val match = CHECKLIST_REGEX.matchEntire(raw)
            if (match != null) {
                val mark = match.groupValues[2]
                val checked = mark.equals("x", ignoreCase = true) || mark == "✓"
                ChecklistLine(
                    lineIndex = index,
                    isChecklist = true,
                    isChecked = checked,
                    displayText = match.groupValues[3],
                    rawLine = raw
                )
            } else {
                ChecklistLine(
                    lineIndex = index,
                    isChecklist = false,
                    isChecked = false,
                    displayText = raw,
                    rawLine = raw
                )
            }
        }
    }

    fun getProgress(content: String): ChecklistProgress {
        var done = 0
        var total = 0
        content.lineSequence().forEach { line ->
            val match = CHECKLIST_REGEX.matchEntire(line)
            if (match != null) {
                total++
                val mark = match.groupValues[2]
                if (mark.equals("x", ignoreCase = true) || mark == "✓") {
                    done++
                }
            }
        }
        return ChecklistProgress(done, total)
    }

    fun toggleLineAt(content: String, lineIndex: Int): String {
        val lines = content.split("\n").toMutableList()
        if (lineIndex !in lines.indices) return content
        val match = CHECKLIST_REGEX.matchEntire(lines[lineIndex].removeSuffix("\r")) ?: return content
        val prefix = match.groupValues[1]
        val mark = match.groupValues[2]
        val body = match.groupValues[3]
        val nowChecked = !(mark.equals("x", ignoreCase = true) || mark == "✓")
        val newMark = if (nowChecked) "x" else " "
        lines[lineIndex] = "$prefix[$newMark] $body"
        return lines.joinToString("\n")
    }

    /**
     * Toggles or inserts a "- [ ] " prefix on the line where the cursor currently sits.
     * Returns Pair(newText, newCursorPosition).
     */
    fun toggleChecklistPrefixAtCursor(text: String, cursorPos: Int): Pair<String, Int> {
        val safeCursor = cursorPos.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', (safeCursor - 1).coerceAtLeast(0))
            .let { if (safeCursor == 0 || it == -1) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', safeCursor).let { if (it == -1) text.length else it }
        val rawLine = text.substring(lineStart, lineEnd)
        val crSuffix = if (rawLine.endsWith('\r')) "\r" else ""
        val currentLine = rawLine.removeSuffix("\r")

        val match = CHECKLIST_REGEX.matchEntire(currentLine)
        return if (match != null) {
            val prefix = match.groupValues[1]
            val mark = match.groupValues[2]
            val body = match.groupValues[3]
            val nowChecked = !(mark.equals("x", ignoreCase = true) || mark == "✓")
            val replaced = "$prefix[${if (nowChecked) "x" else " "}] $body"
            val newText = text.substring(0, lineStart) + replaced + crSuffix + text.substring(lineEnd)
            val delta = replaced.length - currentLine.length
            val newCursor = (safeCursor + delta).coerceIn(lineStart, lineStart + replaced.length)
            newText to newCursor
        } else {
            val inserted = "[ ] $currentLine"
            val newText = text.substring(0, lineStart) + inserted + crSuffix + text.substring(lineEnd)
            val newCursor = (safeCursor + 4).coerceAtMost(newText.length)
            newText to newCursor
        }
    }

    /**
     * Auto-continues a checklist when the user presses Enter at [newlineIndex] (where `text[newlineIndex] == '\n'`).
     * - If the previous line had a non-empty checklist item (or Enter split an item with text after the cursor),
     *   inserts `"<prefix>[ ] "` on the new line.
     * - If the line was an empty checklist item (`[ ] `) with nothing after the cursor, clears the empty prefix instead.
     * Returns null if the previous line is not a checklist item.
     */
    fun continueChecklistOnNewline(text: String, newlineIndex: Int): Pair<String, Int>? {
        if (newlineIndex !in text.indices || text[newlineIndex] != '\n') return null
        val prevLineStart = text.lastIndexOf('\n', (newlineIndex - 1).coerceAtLeast(0))
            .let { if (newlineIndex == 0 || it == -1) 0 else it + 1 }
        val prevLine = text.substring(prevLineStart, newlineIndex).removeSuffix("\r")
        val match = CHECKLIST_REGEX.matchEntire(prevLine) ?: return null
        val prefix = match.groupValues[1]
        val body = match.groupValues[3]
        val nextLineEnd = text.indexOf('\n', newlineIndex + 1).let { if (it == -1) text.length else it }
        val remainderOnSplitLine = text.substring(newlineIndex + 1, nextLineEnd).removeSuffix("\r")
        return if (body.isBlank() && remainderOnSplitLine.isBlank()) {
            // Exit checklist mode: remove the empty "[ ] " marker and the newline just typed
            val newText = text.substring(0, prevLineStart) + text.substring(newlineIndex + 1)
            newText to prevLineStart
        } else {
            val insert = "$prefix[ ] "
            val insertAt = newlineIndex + 1
            val newText = text.substring(0, insertAt) + insert + text.substring(insertAt)
            newText to (insertAt + insert.length)
        }
    }

    /** Resets every ticked item (`[x]` / `[✓]`) back to `[ ]` for reusable shopping/packing lists. */
    fun uncheckAll(content: String): String {
        if (content.isEmpty()) return content
        return content.split("\n").joinToString("\n") { rawLine ->
            val cr = if (rawLine.endsWith('\r')) "\r" else ""
            val line = rawLine.removeSuffix("\r")
            val match = CHECKLIST_REGEX.matchEntire(line)
            if (match != null && (match.groupValues[2].equals("x", ignoreCase = true) || match.groupValues[2] == "✓")) {
                "${match.groupValues[1]}[ ] ${match.groupValues[3]}$cr"
            } else {
                rawLine
            }
        }
    }

    /**
     * Moves ticked `[x]` items below unticked `[ ]` items within each contiguous checklist block,
     * keeping headings/paragraphs and relative item order intact.
     */
    fun moveCheckedToBottom(content: String): String {
        if (content.isEmpty()) return content
        val lines = content.split("\n")
        val out = ArrayList<String>(lines.size)
        val unchecked = mutableListOf<String>()
        val checked = mutableListOf<String>()
        fun flushBlock() {
            if (unchecked.isNotEmpty() || checked.isNotEmpty()) {
                out.addAll(unchecked)
                out.addAll(checked)
                unchecked.clear()
                checked.clear()
            }
        }
        for (rawLine in lines) {
            val match = CHECKLIST_REGEX.matchEntire(rawLine.removeSuffix("\r"))
            if (match == null) {
                flushBlock()
                out.add(rawLine)
            } else {
                val mark = match.groupValues[2]
                val isDone = mark.equals("x", ignoreCase = true) || mark == "✓"
                if (isDone) checked.add(rawLine) else unchecked.add(rawLine)
            }
        }
        flushBlock()
        return out.joinToString("\n")
    }

    fun canMoveCheckedToBottom(content: String): Boolean =
        content.isNotEmpty() && moveCheckedToBottom(content) != content
}
