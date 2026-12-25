package com.w3ir.notepad.ui

import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.w3ir.notepad.R
import com.w3ir.notepad.W3irApp
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.databinding.ActivityMainBinding
import com.w3ir.notepad.reminder.ReminderScheduler
import com.w3ir.notepad.util.AuthHelper
import com.w3ir.notepad.util.TextUtils
import com.w3ir.notepad.widget.NoteWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Multi-select in the note list and its batch bar: pin, color, share, move to trash.
 * The selection itself lives in [MainViewModel], so it survives rotation; batch actions that touch
 * private notes ask for authentication first.
 */
class SelectionController(
    private val activity: AppCompatActivity,
    private val app: W3irApp,
    private val binding: ActivityMainBinding,
    private val vm: MainViewModel,
    private val adapter: NoteAdapter,
    /** A batch was moved to the trash: show the Undo banner. */
    private val onTrashed: () -> Unit,
    private val onModeChanged: (Boolean) -> Unit = {}
) {
    val isActive: Boolean get() = vm.selectionMode

    fun setup() {
        binding.btnSelectAll.setOnClickListener { toggleSelectAll() }
        binding.btnBatchPin.setOnClickListener { togglePin() }
        binding.btnBatchColor.setOnClickListener { showColorDialog() }
        binding.btnBatchShare.setOnClickListener { share() }
        binding.btnBatchDelete.setOnClickListener { trash() }
        binding.btnCancelSelection.setOnClickListener { exit() }
        updateUi()
    }

    fun enter(initialId: Long) {
        vm.selectionMode = true
        vm.selectedNoteIds.clear()
        vm.selectedNoteIds.add(initialId)
        updateUi()
    }

    fun exit() {
        vm.selectionMode = false
        vm.selectedNoteIds.clear()
        updateUi()
    }

    fun toggle(noteId: Long) {
        if (!vm.selectedNoteIds.add(noteId)) vm.selectedNoteIds.remove(noteId)
        if (vm.selectedNoteIds.isEmpty()) exit() else updateUi()
    }

    /** After the list changed: the count shows only the selected notes that are still visible. */
    fun onListRendered(rows: List<NoteRow>) {
        if (!vm.selectionMode) return
        val visibleCount = rows.count { it.note.id in vm.selectedNoteIds }
        binding.tvSelectionCount.text = activity.getString(R.string.selection_count, visibleCount)
    }

    private fun toggleSelectAll() {
        val visibleIds = adapter.currentList.map { it.note.id }
        if (visibleIds.isEmpty()) return
        if (vm.selectedNoteIds.size == visibleIds.size && visibleIds.all { it in vm.selectedNoteIds }) {
            exit()
        } else {
            vm.selectedNoteIds.clear()
            vm.selectedNoteIds.addAll(visibleIds)
            updateUi()
        }
    }

    private fun updateUi() {
        binding.selectionBar.visibility = if (vm.selectionMode) View.VISIBLE else View.GONE
        binding.tvSelectionCount.text = activity.getString(R.string.selection_count, selectedNotes().size)
        adapter.setSelection(vm.selectionMode, vm.selectedNoteIds)
        // In selection mode the right soft key only ends the selection; do not label it "Exit"
        binding.btnSoftRight.setText(if (vm.selectionMode) android.R.string.cancel else R.string.soft_exit)
        onModeChanged(vm.selectionMode)
    }

    private fun selectedNotes(): List<NoteEntity> =
        adapter.currentList.map { it.note }.filter { it.id in vm.selectedNoteIds }

    private fun togglePin() {
        val chosen = selectedNotes()
        if (chosen.isEmpty()) return
        val targetPinned = chosen.any { !it.isPinned }
        val ids = chosen.map { it.id }
        app.applicationScope.launch { app.repository.setPinnedMany(ids, targetPinned) }
        toast(if (targetPinned) R.string.pinned_toast else R.string.unpinned_toast)
        exit()
    }

    private fun showColorDialog() {
        val chosen = selectedNotes()
        if (chosen.isEmpty()) return
        val ids = chosen.map { it.id }
        AlertDialog.Builder(activity)
            .setTitle(R.string.action_color)
            .setItems(activity.resources.getStringArray(R.array.color_labels)) { d, index ->
                app.applicationScope.launch { app.repository.setColorLabelMany(ids, index) }
                exit()
                d.dismiss()
            }
            .show()
    }

    /** The chosen notes in list order as one text; private ones are decrypted after authentication. */
    private fun share() {
        val chosen = selectedNotes()
        if (chosen.isEmpty()) return
        val anyPrivate = chosen.any { it.isLocked }
        afterAuthIf(anyPrivate) {
            activity.lifecycleScope.launch {
                val texts = withContext(Dispatchers.IO) {
                    runCatching {
                        chosen.map { note ->
                            if (note.isLocked) app.repository.getNoteDecrypted(note.id)?.content.orEmpty() else note.content
                        }
                    }.getOrNull()
                }
                val joined = texts?.let { TextUtils.joinNotesForShare(it) }
                when {
                    joined == null -> toast(R.string.note_open_failed)
                    joined.isEmpty() -> toast(R.string.share_nothing)
                    // The selection stays if the warning is cancelled or the text is too long
                    else -> NoteDialogs.shareText(activity, joined, includesPrivate = anyPrivate) { exit() }
                }
            }
        }
    }

    private fun trash() {
        val chosen = selectedNotes()
        if (chosen.isEmpty()) return
        afterAuthIf(chosen.any { it.isLocked }) {
            val appCtx = activity.applicationContext
            val ids = chosen.map { it.id }
            chosen.forEach { ReminderScheduler.cancel(appCtx, it.id) }
            vm.lastTrashed = chosen
            vm.lastTrashJob = app.applicationScope.launch {
                app.repository.moveToTrashMany(ids)
                NoteWidgetProvider.refreshAllWidgets(appCtx)
            }
            onTrashed()
            Toast.makeText(activity, activity.getString(R.string.batch_deleted_toast, chosen.size), Toast.LENGTH_SHORT).show()
            exit()
        }
    }

    private fun afterAuthIf(required: Boolean, action: () -> Unit) {
        if (!required) {
            action()
            return
        }
        AuthHelper.authenticate(activity, app.prefs, onSuccess = {
            app.appLock.markUnlocked()
            action()
        })
    }

    private fun toast(resId: Int) = Toast.makeText(activity, resId, Toast.LENGTH_SHORT).show()
}
