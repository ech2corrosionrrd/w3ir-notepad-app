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
}
