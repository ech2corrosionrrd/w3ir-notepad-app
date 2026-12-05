package com.w3ir.notepad.ui

import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatDelegate
import java.util.Locale
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.w3ir.notepad.R
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.databinding.ItemNoteBinding
import com.w3ir.notepad.util.AppFont
import com.w3ir.notepad.util.TextUtils
import com.w3ir.notepad.util.ThemeHelper

class NoteAdapter(
    private val onNoteClick: (NoteEntity) -> Unit,
    private val onNoteLongClick: (NoteEntity) -> Unit
) : ListAdapter<NoteRow, NoteAdapter.NoteViewHolder>(DIFF_CALLBACK) {

    private var highlightQuery: String = ""
    private var currentFont: AppFont = AppFont.MONOSPACE
    private var fontSizeSp: Float = 16f
    private var selectionMode: Boolean = false
    private var selectedIds: Set<Long> = emptySet()
    /** Bumped on appearance changes so holders know to re-apply the font. */
    private var appearanceVersion = 0

    fun setSelection(active: Boolean, ids: Set<Long>) {
        if (active == selectionMode && ids == selectedIds) return
        selectionMode = active
        selectedIds = ids.toSet()
        notifyItemRangeChanged(0, itemCount)
    }

    fun setAppearance(font: AppFont, sizeSp: Float) {
        if (font == currentFont && sizeSp == fontSizeSp && appearanceVersion > 0) return
        currentFont = font
        fontSizeSp = sizeSp
        appearanceVersion++
        notifyItemRangeChanged(0, itemCount)
    }

    /** Submits the list together with the search query used for highlighting. */
    fun submit(list: List<NoteRow>, query: String) {
        val queryChanged = query != highlightQuery
        highlightQuery = query
        submitList(list) {
            // Items whose data did not change still need their highlight refreshed
            if (queryChanged) notifyItemRangeChanged(0, itemCount)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): NoteViewHolder {
        val binding = ItemNoteBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return NoteViewHolder(binding)
    }

    override fun onBindViewHolder(holder: NoteViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class NoteViewHolder(private val binding: ItemNoteBinding) :
        RecyclerView.ViewHolder(binding.root) {

        private var boundAppearance = -1
        private var hlBg = 0
        private var hlText = 0

        fun bind(row: NoteRow) {
            val note = row.note
            val ctx = binding.root.context
            if (boundAppearance != appearanceVersion) {
                ThemeHelper.applyFontToViewTree(binding.root, currentFont)
                binding.tvNoteFirstLine.textSize = fontSizeSp
                hlBg = ThemeHelper.resolveColor(ctx, R.attr.w3irHighlightBg)
                hlText = ThemeHelper.resolveColor(ctx, R.attr.w3irHighlightText)
                boundAppearance = appearanceVersion
            }

            binding.viewColorStrip.setBackgroundColor(ThemeHelper.resolveLabelColor(ctx, note.colorLabel))
            if (selectionMode) {
                binding.tvSelectCheck.visibility = View.VISIBLE
                binding.tvSelectCheck.text = if (note.id in selectedIds) "☑" else "☐"
            } else {
                binding.tvSelectCheck.visibility = View.GONE
            }
            binding.tvPinBadge.visibility = if (note.isPinned) View.VISIBLE else View.GONE

            val is24h = DateFormat.is24HourFormat(ctx)
            val appLocale = AppCompatDelegate.getApplicationLocales()[0] ?: Locale.getDefault()

            if (note.isLocked) {
                // Stored encrypted: never render its content
                binding.tvNoteFirstLine.text = ctx.getString(R.string.locked_note_preview)
                binding.tvNoteSubLine.visibility = View.GONE
            } else {
                val title = row.title ?: ctx.getString(R.string.empty_note_title)
                binding.tvNoteFirstLine.text = TextUtils.highlightQuery(title, highlightQuery, hlBg, hlText)

                val metaParts = mutableListOf<String>()
                if (row.checklistTotal > 0) metaParts.add("☑ ${row.checklistDone}/${row.checklistTotal}")
                val rem = note.reminderAt
                if (rem != null) {
                    val repeatMark = if (note.reminderRepeat != 0) " ↻" else ""
                    metaParts.add("⏰ ${TextUtils.formatTimestamp(rem, is24Hour = is24h, locale = appLocale)}$repeatMark")
                }
                if (note.tags.isNotBlank()) metaParts.add(note.tags)

                val subText = when {
                    highlightQuery.isNotBlank() ->
                        TextUtils.searchSnippet(note.content, highlightQuery).ifEmpty { metaParts.joinToString(" · ") }
                    else -> metaParts.joinToString(" · ")
                }
                if (subText.isNotBlank()) {
                    binding.tvNoteSubLine.visibility = View.VISIBLE
                    binding.tvNoteSubLine.text = TextUtils.highlightQuery(subText, highlightQuery, hlBg, hlText)
                } else {
                    binding.tvNoteSubLine.visibility = View.GONE
                }
            }

            binding.tvTimestamp.text = TextUtils.formatTimestamp(note.updatedAt, is24Hour = is24h, locale = appLocale)
            binding.root.setOnClickListener { onNoteClick(note) }
            binding.root.setOnLongClickListener {
                onNoteLongClick(note)
                true
            }
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<NoteRow>() {
            override fun areItemsTheSame(oldItem: NoteRow, newItem: NoteRow) = oldItem.note.id == newItem.note.id
            override fun areContentsTheSame(oldItem: NoteRow, newItem: NoteRow) = oldItem == newItem
        }
    }
}
