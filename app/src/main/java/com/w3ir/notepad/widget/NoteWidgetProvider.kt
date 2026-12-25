package com.w3ir.notepad.widget

import com.w3ir.notepad.forAppLocale
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.w3ir.notepad.R
import com.w3ir.notepad.W3irApp
import com.w3ir.notepad.ui.MainActivity
import com.w3ir.notepad.util.AppTheme
import com.w3ir.notepad.util.TextUtils
import kotlinx.coroutines.launch

/**
 * Home-screen widget. All taps go through MainActivity so the app lock and private-note
 * prompts can never be bypassed from the home screen.
 */
class NoteWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pendingResult = goAsync()
        (context.applicationContext as W3irApp).applicationScope.launch {
            try {
                appWidgetIds.forEach { updateSingleWidget(context, appWidgetManager, it) }
            } finally {
                pendingResult.finish()
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val app = context.applicationContext as W3irApp
        appWidgetIds.forEach { app.prefs.removeWidgetNoteId(it) }
    }

    companion object {
        private const val MAX_PREVIEW_CHARS = 1_000
        private const val NEW_NOTE_REQUEST_OFFSET = 100_000

        suspend fun updateSingleWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
            val app = context.applicationContext as W3irApp
            val noteId = app.prefs.getWidgetNoteId(appWidgetId)
            val note = if (noteId > 0L) app.repository.getNoteById(noteId) else null
            val chosenTheme = app.prefs.theme
            val layoutId = if (chosenTheme == AppTheme.SYSTEM) R.layout.widget_note_system else R.layout.widget_note
            val views = RemoteViews(context.packageName, layoutId)
            if (chosenTheme != AppTheme.SYSTEM) {
                applyWidgetTheme(context, views, chosenTheme)
            }
            // With app lock on, nothing readable is shown outside the app
            val hideContent = note?.isLocked == true || app.prefs.appLockEnabled

            val openIntent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

            if (note != null && !note.isDeleted) {
                val title = if (hideContent) context.forAppLocale().getString(R.string.locked_note_preview)
                else note.displayTitle(context.forAppLocale().getString(R.string.app_name))
                val body = if (hideContent) context.forAppLocale().getString(R.string.widget_locked_body)
                else TextUtils.prettifyCheckboxes(note.content.take(MAX_PREVIEW_CHARS))
                views.setTextViewText(R.id.tvWidgetTitle, title)
                views.setTextViewText(R.id.tvWidgetContent, body)
                openIntent.putExtra(MainActivity.EXTRA_OPEN_NOTE_ID, note.id)
            } else {
                views.setTextViewText(R.id.tvWidgetTitle, context.forAppLocale().getString(R.string.app_name))
                views.setTextViewText(R.id.tvWidgetContent, context.forAppLocale().getString(R.string.widget_empty))
            }

            val openPi = PendingIntent.getActivity(
                context, appWidgetId, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.tvWidgetContent, openPi)
            views.setOnClickPendingIntent(R.id.tvWidgetTitle, openPi)

            val newNoteIntent = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_NEW_NOTE, true)
            val newNotePi = PendingIntent.getActivity(
                context, appWidgetId + NEW_NOTE_REQUEST_OFFSET, newNoteIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.btnWidgetNew, newNotePi)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        private fun applyWidgetTheme(context: Context, views: RemoteViews, theme: AppTheme) {
            val (bgRes, headerBgRes, headerTextRes, bodyTextRes) = when (theme) {
                AppTheme.CLASSIC, AppTheme.SYSTEM -> intArrayOf(
                    R.color.classic_bg,
                    R.color.classic_header_bg,
                    R.color.classic_header_text,
                    R.color.classic_text_primary
                )
                AppTheme.LCD -> intArrayOf(
                    R.color.lcd_bg,
                    R.color.lcd_header_bg,
                    R.color.lcd_header_text,
                    R.color.lcd_text_primary
                )
                AppTheme.AMOLED -> intArrayOf(
                    R.color.amoled_bg,
                    R.color.amoled_header_bg,
                    R.color.amoled_header_text,
                    R.color.amoled_text_primary
                )
            }
            views.setInt(R.id.widgetRoot, "setBackgroundColor", ContextCompat.getColor(context, bgRes))
            views.setInt(R.id.widgetHeader, "setBackgroundColor", ContextCompat.getColor(context, headerBgRes))
            val headerText = ContextCompat.getColor(context, headerTextRes)
            views.setTextColor(R.id.tvWidgetTitle, headerText)
            views.setTextColor(R.id.btnWidgetNew, headerText)
            views.setTextColor(R.id.tvWidgetContent, ContextCompat.getColor(context, bodyTextRes))
        }

        fun refreshAllWidgets(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, NoteWidgetProvider::class.java))
            if (ids.isEmpty()) return
            context.sendBroadcast(
                Intent(context, NoteWidgetProvider::class.java)
                    .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            )
        }
    }
}
