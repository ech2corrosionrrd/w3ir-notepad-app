package com.w3ir.notepad.ui

import android.view.MotionEvent
import android.text.style.URLSpan
import android.text.Spanned
import android.annotation.SuppressLint
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Paint
import android.text.format.DateFormat
import android.text.util.Linkify
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import com.w3ir.notepad.R
import com.w3ir.notepad.util.AppFont
import com.w3ir.notepad.util.ChecklistUtils
import com.w3ir.notepad.util.ThemeHelper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object EditorFeaturesHelper {

    private const val LINE_BREAK = 10.toChar()

    private fun activeLocale(): Locale =
        AppCompatDelegate.getApplicationLocales()[0] ?: Locale.getDefault()

    fun formatCurrentTimestamp(context: Context): String {
        val pattern = if (DateFormat.is24HourFormat(context)) "dd.MM.yyyy HH:mm" else "dd.MM.yyyy h:mm a"
        return SimpleDateFormat(pattern, activeLocale()).format(Date())
    }

    fun formatReminderTime(context: Context, epochMillis: Long): String {
        val pattern = if (DateFormat.is24HourFormat(context)) "dd.MM.yyyy HH:mm" else "dd.MM.yyyy h:mm a"
        return SimpleDateFormat(pattern, activeLocale()).format(Date(epochMillis))
    }

    fun findMatchIndices(text: String, query: String): List<Int> {
        if (query.isEmpty() || text.isEmpty()) return emptyList()
        val result = mutableListOf<Int>()
        var idx = text.indexOf(query, 0, ignoreCase = true)
        while (idx >= 0) {
            result.add(idx)
            idx = text.indexOf(query, idx + query.length, ignoreCase = true)
        }
        return result
    }

    fun showDateTimePicker(
        context: Context,
        initialMillis: Long?,
        onPicked: (Long) -> Unit
    ) {
        val cal = Calendar.getInstance().apply {
            if (initialMillis != null && initialMillis > System.currentTimeMillis()) {
                timeInMillis = initialMillis
            } else {
                add(Calendar.HOUR_OF_DAY, 1)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
            }
        }
        DatePickerDialog(
            context,
            { _, year, month, day ->
                cal.set(Calendar.YEAR, year)
                cal.set(Calendar.MONTH, month)
                cal.set(Calendar.DAY_OF_MONTH, day)
                TimePickerDialog(
                    context,
                    { _, hour, minute ->
                        cal.set(Calendar.HOUR_OF_DAY, hour)
                        cal.set(Calendar.MINUTE, minute)
                        cal.set(Calendar.SECOND, 0)
                        cal.set(Calendar.MILLISECOND, 0)
                        onPicked(cal.timeInMillis)
                    },
                    cal.get(Calendar.HOUR_OF_DAY),
                    cal.get(Calendar.MINUTE),
                    DateFormat.is24HourFormat(context)
                ).show()
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    fun renderInteractiveViewMode(
        container: LinearLayout,
        content: String,
        font: AppFont,
        fontSizeSp: Float,
        onLinkLongPress: (String) -> Unit = {},
        onChecklistToggled: (Int) -> Unit
    ) {
        val ctx = container.context
        fun dp(v: Int) = ThemeHelper.dp(ctx, v)
        container.removeAllViews()

        val primaryColor = ThemeHelper.resolveColor(ctx, R.attr.w3irTextPrimary)
        val secondaryColor = ThemeHelper.resolveColor(ctx, R.attr.w3irTextSecondary)
        val accentColor = ThemeHelper.resolveColor(ctx, R.attr.w3irAccent)

        // Consecutive plain lines become ONE TextView (one Linkify pass); only checklist items
        // need their own tappable rows. A 1000-line note without checkboxes is a single view
        // instead of 1000, which used to freeze the UI thread.
        val plainBlock = StringBuilder()
        var hasPlainLine = false
        fun flushPlainBlock() {
            if (!hasPlainLine) return
            val tv = TextView(ctx).apply {
                text = plainBlock.toString()
                textSize = fontSizeSp
                setTextColor(primaryColor)
                setLinkTextColor(accentColor)
                setLineSpacing(0f, 1.2f)
                setTextIsSelectable(true)
                setPadding(0, dp(2), 0, dp(2))
                // Long-press on a link: Open / Copy; anywhere else: normal text selection
                if (Linkify.addLinks(this, Linkify.WEB_URLS or Linkify.PHONE_NUMBERS or Linkify.EMAIL_ADDRESSES)) {
                    enableLinkLongPress(onLinkLongPress)
                }
            }
            container.addView(tv)
            plainBlock.setLength(0)
            hasPlainLine = false
        }

        ChecklistUtils.parseLines(content).forEach { line ->
            if (!line.isChecklist) {
                if (hasPlainLine) plainBlock.append(LINE_BREAK)
                plainBlock.append(line.rawLine)
                hasPlainLine = true
                return@forEach
            }
            flushPlainBlock()
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                minimumHeight = dp(40)
                setPadding(0, dp(4), 0, dp(4))
            }
            var checked = line.isChecked
            val box = TextView(ctx).apply {
                text = if (checked) "☑" else "☐"
                textSize = fontSizeSp + 2f
                setTextColor(accentColor)
                setPadding(0, 0, dp(8), 0)
            }
            val label = TextView(ctx).apply {
                text = line.displayText
                textSize = fontSizeSp
                setTextColor(if (checked) secondaryColor else primaryColor)
                setLinkTextColor(accentColor)
                setLineSpacing(0f, 1.2f)
                if (checked) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(box)
            row.addView(label)
            row.setOnClickListener {
                // Update this row in place so a 200-item checklist never tears down the view tree
                checked = !checked
                box.text = if (checked) "☑" else "☐"
                label.setTextColor(if (checked) secondaryColor else primaryColor)
                label.paintFlags = if (checked) {
                    label.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                } else {
                    label.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
                }
                onChecklistToggled(line.lineIndex)
            }
            if (Linkify.addLinks(label, Linkify.WEB_URLS or Linkify.PHONE_NUMBERS or Linkify.EMAIL_ADDRESSES)) {
                label.enableLinkLongPress(onLinkLongPress)
                // The label now takes touches: a tap on its link opens the link (LinkMovementMethod),
                // a tap elsewhere on the label still ticks the item.
                label.setOnClickListener { if (label.urlAtLastTouch() == null) row.performClick() }
            }
            container.addView(row)
        }
        flushPlainBlock()
        ThemeHelper.applyFontToViewTree(container, font)
    }

    // ---- Links ------------------------------------------------------------------------------

    private class TouchPoint(var x: Float = 0f, var y: Float = 0f, var linkMenuShown: Boolean = false)

    /** Remembers where the finger went down, so a long-press can tell whether it hit a link. */
    @SuppressLint("ClickableViewAccessibility")
    private fun TextView.enableLinkLongPress(onLinkLongPress: (String) -> Unit) {
        val point = TouchPoint()
        setTag(R.id.tag_last_touch, point)
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    point.x = e.x
                    point.y = e.y
                    point.linkMenuShown = false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (point.linkMenuShown) {
                    // The long-press already showed the menu: swallow the release, otherwise
                    // LinkMovementMethod treats it as a tap and opens the link (e.g. the dialer)
                    point.linkMenuShown = false
                    v.isPressed = false
                    return@setOnTouchListener true
                }
            }
            false
        }
        // true = handled (no text selection starts); false = default behaviour (select text)
        setOnLongClickListener {
            val url = urlAtLastTouch() ?: return@setOnLongClickListener false
            point.linkMenuShown = true
            onLinkLongPress(url)
            true
        }
    }

    private fun TextView.urlAtLastTouch(): String? {
        val point = getTag(R.id.tag_last_touch) as? TouchPoint ?: return null
        val spanned = text as? Spanned ?: return null
        val layout = layout ?: return null
        val line = layout.getLineForVertical((point.y - totalPaddingTop + scrollY).toInt())
        val x = point.x - totalPaddingLeft + scrollX
        if (x < layout.getLineLeft(line) || x > layout.getLineRight(line)) return null
        val offset = layout.getOffsetForHorizontal(line, x)
        return spanned.getSpans(offset, offset, URLSpan::class.java).firstOrNull()?.url
    }
}
