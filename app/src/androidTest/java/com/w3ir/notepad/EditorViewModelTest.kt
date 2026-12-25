package com.w3ir.notepad

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.w3ir.notepad.ui.EditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * The editor's save pipeline against the real app database: the bugs it exists to prevent
 * (duplicate inserts of a new note, "delete" that actually saves) only show up with the real
 * debounce + mutex + application scope.
 */
@RunWith(AndroidJUnit4::class)
class EditorViewModelTest {

    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as W3irApp
    private val marker = "test-" + UUID.randomUUID()

    private suspend fun notesWithMarker() =
        app.repository.getAllActiveNotesOnce().filter { it.content.contains(marker) }

    @After
    fun cleanUp() = runBlocking {
        app.database.noteDao().getAllActiveNotesOnce().filter { it.content.contains(marker) }
            .forEach { app.repository.deletePermanently(it.id) }
    }

    private fun newViewModel() = EditorViewModel(app, SavedStateHandle())

    @Test
    fun rapidFlushesOfANewNote_insertExactlyOnce() = runBlocking {
        val vm = newViewModel()
        vm.load(0L, null)
        withContext(Dispatchers.Main) { vm.onTextEdited("$marker first") }
        // Debounced save + several immediate flushes racing for the first insert
        val jobs = List(5) { withContext(Dispatchers.Main) { vm.flush() } }
        jobs.forEach { it.join() }
        withContext(Dispatchers.Main) { vm.onTextEdited("$marker second") }
        withContext(Dispatchers.Main) { vm.flush() }.join()

        val saved = notesWithMarker()
        assertEquals("one note, not duplicates", 1, saved.size)
        assertEquals("$marker second", saved.single().content)
        assertTrue(vm.noteId > 0L)
    }

    @Test
    fun lockingANoteTooLargeToEncrypt_reportsFailure_andStaysUnlocked() = runBlocking {
        // Fits as plain text, not as Base64 ciphertext
        val id = app.repository.saveNote(0L, marker + "x".repeat(1_900_000))
        val vm = newViewModel()
        vm.load(id, null)
        assertFalse(vm.setLocked(true))
        assertFalse(vm.isLocked)
        assertFalse(app.repository.getNoteById(id)!!.isLocked)
    }

    @Test
    fun lockingANote_encryptsItBeforeReportingSuccess() = runBlocking {
        val id = app.repository.saveNote(0L, "$marker secret")
        val vm = newViewModel()
        vm.load(id, null)
        assertTrue(vm.setLocked(true))
        assertTrue(vm.isLocked)
        assertFalse(app.repository.getNoteById(id)!!.content.contains(marker))
        app.repository.deletePermanently(id)
    }

    @Test
    fun deletingAnUnsavedNote_discardsIt() = runBlocking {
        val vm = newViewModel()
        vm.load(0L, null)
        withContext(Dispatchers.Main) {
            vm.onTextEdited("$marker draft")
            vm.discardWithSnapshot()
            vm.flush() // what onPause does right after finish()
        }.join()
        Thread.sleep(500) // let the debounce window pass
        assertEquals(0, notesWithMarker().size)
    }
}
