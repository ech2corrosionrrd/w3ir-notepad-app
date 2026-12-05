package com.w3ir.notepad.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.w3ir.notepad.databinding.ActivityWidgetConfigBinding
import com.w3ir.notepad.ui.BaseActivity
import com.w3ir.notepad.ui.NoteAdapter
import com.w3ir.notepad.ui.NoteRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WidgetConfigActivity : BaseActivity() {

    private lateinit var binding: ActivityWidgetConfigBinding
    private lateinit var adapter: NoteAdapter
    private var appWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private var notesLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)

        appWidgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        binding = ActivityWidgetConfigBinding.inflate(layoutInflater)
        setScreenContent(binding.root, binding.headerBar)

        binding.btnWidgetQuickCreate.setOnClickListener { selectNoteForWidget(-1L) }

        adapter = NoteAdapter(
            onNoteClick = { note -> selectNoteForWidget(note.id) },
            onNoteLongClick = { note -> selectNoteForWidget(note.id) }
        )
        adapter.setAppearance(app.prefs.font, app.prefs.fontSizeSp)
        binding.rvWidgetNotes.layoutManager = LinearLayoutManager(this)
        binding.rvWidgetNotes.adapter = adapter
    }

    override fun onUnlocked() {
        if (notesLoaded) return
        notesLoaded = true
        lifecycleScope.launch {
            val notes = withContext(Dispatchers.IO) { app.repository.getAllActiveNotesOnce() }
            if (notes.isEmpty()) {
                // No notes yet: the widget acts as a quick-create widget
                selectNoteForWidget(-1L)
            } else {
                adapter.submit(notes.map(NoteRow::of), "")
            }
        }
    }

    override fun onAuthCancelled() = finish()

    private fun selectNoteForWidget(noteId: Long) {
        app.prefs.setWidgetNoteId(appWidgetId, noteId)
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                NoteWidgetProvider.updateSingleWidget(
                    this@WidgetConfigActivity,
                    AppWidgetManager.getInstance(this@WidgetConfigActivity),
                    appWidgetId
                )
            }
            setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
            finish()
        }
    }
}
