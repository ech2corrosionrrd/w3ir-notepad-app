package com.w3ir.notepad.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.w3ir.notepad.R
import com.w3ir.notepad.util.AppFont
import com.w3ir.notepad.util.ThemeHelper

/**
 * The filter row above the note list: "All", "open tasks" (when a checklist has unticked items),
 * one dot per used color label, one chip per tag.
 * Rebuilds the views only when the data or the selection actually changed.
 */
class FilterChipsRenderer(
    private val context: Context,
    private val scrollView: HorizontalScrollView,
    private val container: LinearLayout,
    private val onAll: () -> Unit,
    private val onColor: (Int?) -> Unit,
    private val onTag: (String?) -> Unit,
    private val onOpenTasks: (Boolean) -> Unit
) {
    private var renderedTags: List<String>? = null
    private var renderedSelectedTag: String? = null
    private var renderedColors: List<Int>? = null
    private var renderedSelectedColor: Int? = null
    private var renderedTasks: Pair<Boolean, Boolean>? = null

    /** The next [render] rebuilds the chips (e.g. after a font change). */
    fun invalidate() {
        renderedTags = null
    }

    fun render(
        tags: List<String>, selectedTag: String?, colors: List<Int>, selectedColor: Int?,
        hasOpenTasks: Boolean, openTasksOnly: Boolean, font: AppFont
    ) {
        val tasks = hasOpenTasks to openTasksOnly
        if (tags == renderedTags && selectedTag == renderedSelectedTag &&
            colors == renderedColors && selectedColor == renderedSelectedColor && tasks == renderedTasks
        ) return
        renderedTasks = tasks
        renderedTags = tags
        renderedSelectedTag = selectedTag
        renderedColors = colors
        renderedSelectedColor = selectedColor

        if (tags.isEmpty() && colors.isEmpty() && !hasOpenTasks) {
            scrollView.visibility = View.GONE
            return
        }
        scrollView.visibility = View.VISIBLE
        container.removeAllViews()

        val style = ChipStyle(context)
        val colorNames = context.resources.getStringArray(R.array.color_labels)

        // "All" chip clears both tag and color filters
        val allChosen = selectedTag == null && selectedColor == null && !openTasksOnly
        container.addView(style.chip(context.getString(R.string.tag_all), allChosen, 12f) { onAll() })

        if (hasOpenTasks) {
            container.addView(style.chip(context.getString(R.string.filter_open_tasks), openTasksOnly, 12f) {
                onOpenTasks(!openTasksOnly)
            })
        }

        // Compact color filter chips (shown only for colors currently used by notes)
        colors.forEach { colorIndex ->
            val chosen = selectedColor == colorIndex
            container.addView(style.chip(if (chosen) "● ✓" else "●", chosen, 13f) {
                onColor(if (chosen) null else colorIndex)
            }.apply {
                minWidth = style.height
                gravity = Gravity.CENTER
                setTextColor(ThemeHelper.resolveLabelColor(context, colorIndex))
                contentDescription = colorNames.getOrNull(colorIndex) ?: context.getString(R.string.action_color)
            })
        }

        tags.forEach { tag ->
            val chosen = selectedTag == tag
            container.addView(style.chip(tag, chosen, 12f) { onTag(if (chosen) null else tag) })
        }
        ThemeHelper.applyFontToViewTree(container, font)
    }

    private class ChipStyle(private val context: Context) {
        val bg = ThemeHelper.resolveColor(context, R.attr.w3irChipBg)
        val text = ThemeHelper.resolveColor(context, R.attr.w3irTextPrimary)
        val selBg = ThemeHelper.resolveColor(context, R.attr.w3irChipSelectedBg)
        val selText = ThemeHelper.resolveColor(context, R.attr.w3irChipSelectedText)
        val padH = ThemeHelper.dp(context, 10)
        val padV = ThemeHelper.dp(context, 5)
        val gap = ThemeHelper.dp(context, 6)
        val height = ThemeHelper.dp(context, 32)

        fun chip(label: String, chosen: Boolean, sizeSp: Float, onClick: () -> Unit) = TextView(context).apply {
            text = label
            textSize = sizeSp
            minHeight = height
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, padV, padH, padV)
            setBackgroundColor(if (chosen) selBg else bg)
            setTextColor(if (chosen) selText else this@ChipStyle.text)
            isSelected = chosen // announced by TalkBack as "selected"
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = gap }
            setOnClickListener { onClick() }
        }
    }
}
