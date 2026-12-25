package com.w3ir.notepad

import com.w3ir.notepad.util.UndoRedoManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UndoRedoManagerTest {

    @Test
    fun undoAndRedo_workCorrectly() {
        val mgr = UndoRedoManager()
        mgr.reset("Hello")
        assertFalse(mgr.canUndo())
        assertFalse(mgr.canRedo())

        mgr.onTextChanged("Hello retro")
        mgr.onTextChanged("Hello retro world")
        assertTrue(mgr.canUndo())

        assertEquals("Hello retro", mgr.undo())
        assertEquals("Hello", mgr.undo())
        assertNull(mgr.undo())

        assertTrue(mgr.canRedo())
        assertEquals("Hello retro", mgr.redo())

        // New edit clears redo stack
        mgr.onTextChanged("Hello Symbian")
        assertFalse(mgr.canRedo())
        assertEquals("Hello retro", mgr.undo())
    }

    @Test
    fun typingWithinAWord_isOneUndoStep() {
        val mgr = UndoRedoManager(coalesceWindowMs = 1_000)
        mgr.reset("")
        mgr.onTextChanged("п", nowMs = 0)
        mgr.onTextChanged("пр", nowMs = 100)
        mgr.onTextChanged("при", nowMs = 200)
        mgr.onTextChanged("при ", nowMs = 300) // space starts a new step
        mgr.onTextChanged("при в", nowMs = 400)
        assertEquals("при ", mgr.undo())
        assertEquals("при", mgr.undo())
        assertEquals("", mgr.undo())
        assertNull(mgr.undo())
    }

    @Test
    fun pauseOrAtomicEdit_breaksCoalescing() {
        val mgr = UndoRedoManager(coalesceWindowMs = 1_000)
        mgr.reset("a")
        mgr.onTextChanged("ab", nowMs = 0)
        mgr.onTextChanged("abc", nowMs = 5_000) // long pause
        mgr.onTextChanged("abcd", nowMs = 5_100, isAtomic = true)
        assertEquals("abc", mgr.undo())
        assertEquals("ab", mgr.undo())
        assertEquals("a", mgr.undo())
    }

    @Test
    fun maxTotalChars_evictsOldestSnapshotsButKeepsAtLeastOneStep() {
        val mgr = UndoRedoManager(maxHistory = 100, maxTotalChars = 1_000)
        val chunk = "x".repeat(400)
        mgr.reset(chunk)
        mgr.onTextChanged("$chunk-1", isAtomic = true)
        mgr.onTextChanged("$chunk-2", isAtomic = true)
        mgr.onTextChanged("$chunk-3", isAtomic = true)
        // 3 snapshots (~1200 chars) exceed 1000-char cap: oldest snapshot was evicted, recent ones remain
        assertEquals("$chunk-2", mgr.undo())
        assertEquals("$chunk-1", mgr.undo())
        assertNull(mgr.undo())
    }
}
