package com.w3ir.notepad.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.w3ir.notepad.R
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.data.NoteRepository
import com.w3ir.notepad.databinding.ActivityTrashBinding
import com.w3ir.notepad.databinding.ItemTrashNoteBinding
import com.w3ir.notepad.util.AuthHelper
import com.w3ir.notepad.util.ThemeHelper
import com.w3ir.notepad.widget.NoteWidgetProvider
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class TrashActivity : BaseActivity() {

    private lateinit var binding: ActivityTrashBinding
    private val trashAdapter = TrashAdapter()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTrashBinding.inflate(layoutInflater)
        setScreenContent(binding.root, binding.headerBar)

        binding.rvTrash.layoutManager = LinearLayoutManager(this)
        binding.rvTrash.adapter = trashAdapter

        val showSoft = app.prefs.showSoftKeys
        binding.trashSoftKeyDivider.visibility = if (showSoft) View.VISIBLE else View.GONE
        binding.trashSoftKeyBar.visibility = if (showSoft) View.VISIBLE else View.GONE
        binding.btnHeaderTrashBack.visibility = if (showSoft) View.GONE else View.VISIBLE
        binding.btnHeaderTrashEmpty.visibility = if (showSoft) View.GONE else View.VISIBLE

        val confirmEmpty = View.OnClickListener {
            AlertDialog.Builder(this)
                .setMessage(R.string.trash_confirm_empty)
                .setPositiveButton(R.string.soft_empty_trash) { _, _ ->
                    val hasPrivate = trashAdapter.currentList.any { it.isLocked }
                    withAuthIf(hasPrivate) {
                        lifecycleScope.launch {
                            app.repository.emptyTrash()
                            Toast.makeText(this@TrashActivity, R.string.trash_emptied, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        binding.btnTrashBack.setOnClickListener { finish() }
        binding.btnHeaderTrashBack.setOnClickListener { finish() }
        binding.btnTrashEmptyAll.setOnClickListener(confirmEmpty)
        binding.btnHeaderTrashEmpty.setOnClickListener(confirmEmpty)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.repository.observeDeletedNotes().collect { notes ->
                    trashAdapter.submitList(notes)
                    binding.tvTrashEmpty.visibility = if (notes.isEmpty()) View.VISIBLE else View.GONE
                }
            }
        }
    }

    /** Destroying a private note for good requires its owner, even with the app lock off. */
    private fun withAuthIf(required: Boolean, action: () -> Unit) {
        if (!required) action()
        else AuthHelper.authenticate(this, app.prefs, onSuccess = {
            app.appLock.markUnlocked()
            action()
        })
    }

    private fun restore(note: NoteEntity) {
        lifecycleScope.launch {
            app.repository.restoreFromTrash(note.id)
            NoteWidgetProvider.refreshAllWidgets(this@TrashActivity)
            Toast.makeText(this@TrashActivity, R.string.trash_restored, Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmDeleteForever(note: NoteEntity, title: CharSequence) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(R.string.trash_confirm_delete_one)
            .setPositiveButton(R.string.trash_delete_forever) { _, _ ->
                withAuthIf(note.isLocked) {
                    lifecycleScope.launch { app.repository.deletePermanently(note.id) }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private inner class TrashAdapter : ListAdapter<NoteEntity, TrashAdapter.TrashViewHolder>(TRASH_DIFF) {

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TrashViewHolder {
            val b = ItemTrashNoteBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            ThemeHelper.applyFontToViewTree(b.root, app.prefs.font)
            b.tvTrashNoteTitle.textSize = app.prefs.fontSizeSp
            return TrashViewHolder(b)
        }

        override fun onBindViewHolder(holder: TrashViewHolder, position: Int) = holder.bind(getItem(position))

        inner class TrashViewHolder(private val b: ItemTrashNoteBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(note: NoteEntity) {
                b.tvTrashNoteTitle.text =
                    if (note.isLocked) getString(R.string.locked_note_preview)
                    else note.displayTitle(getString(R.string.empty_note_title))

                val elapsedDays = note.deletedAt?.let {
                    TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - it)
                } ?: 0L
                val daysLeft = (NoteRepository.TRASH_RETENTION_DAYS - elapsedDays).coerceAtLeast(0L)
                b.tvTrashRemaining.text = getString(R.string.trash_days_left, daysLeft.toInt())

                b.btnRestoreItem.setOnClickListener { restore(note) }
                b.root.setOnLongClickListener {
                    AlertDialog.Builder(this@TrashActivity)
                        .setTitle(b.tvTrashNoteTitle.text)
                        .setItems(arrayOf(getString(R.string.soft_restore), getString(R.string.trash_delete_forever))) { _, which ->
                            if (which == 0) restore(note) else confirmDeleteForever(note, b.tvTrashNoteTitle.text)
                        }
                        .show()
                    true
                }
            }
        }
    }

    companion object {
        private val TRASH_DIFF = object : DiffUtil.ItemCallback<NoteEntity>() {
            override fun areItemsTheSame(oldItem: NoteEntity, newItem: NoteEntity) = oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: NoteEntity, newItem: NoteEntity) = oldItem == newItem
        }
    }
}
