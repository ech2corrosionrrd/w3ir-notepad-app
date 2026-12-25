package com.w3ir.notepad

import android.content.Intent
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.w3ir.notepad.ui.EditorActivity
import com.w3ir.notepad.util.BackupManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** A note longer than the typing limit (an imported .txt) must open, stay whole and stay editable. */
@RunWith(AndroidJUnit4::class)
class EditorLargeNoteTest {

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as W3irApp
    private var noteId = 0L

    @After
    fun cleanUp() = runBlocking { if (noteId > 0L) app.repository.deletePermanently(noteId) }

    @Test
    fun noteOverTheTypingLimit_opensWhole_andKeepsItsTailAfterAnEdit() {
        val text = "word ".repeat(BackupManager.MAX_NOTE_CHARS / 5 + 10_000) + "TAIL"
        noteId = runBlocking { app.repository.saveNote(0L, text) }
        val intent = Intent(app, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_NOTE_ID, noteId)

        ActivityScenario.launch<EditorActivity>(intent).use { scenario ->
            var length = 0
            val deadline = System.currentTimeMillis() + 20_000
            while (length == 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(200)
                scenario.onActivity { length = it.findViewById<EditText>(R.id.etContent).text.length }
            }
            assertEquals("nothing is cut off on opening", text.length, length)

            // What a keyboard does when it corrects a word: replace a range with the same length
            scenario.onActivity { it.findViewById<EditText>(R.id.etContent).text.replace(0, 4, "WORD") }
        }

        val expected = "WORD" + text.substring(4)
        var stored = ""
        val deadline = System.currentTimeMillis() + 10_000
        while (stored != expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(200)
            stored = runBlocking { app.repository.getNoteDecrypted(noteId)!!.content }
        }
        assertEquals(expected.length, stored.length)
        assertEquals("WORD word", stored.take(9))
        assertEquals("TAIL", stored.takeLast(4))
    }
}
