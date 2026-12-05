package com.w3ir.notepad

import android.content.Context
import androidx.core.content.ContextCompat

/**
 * A context whose strings use the app language rather than the system one.
 *
 * On Android 13+ the system LocaleManager holds the per-app language, so every context
 * (including the application context) already resolves strings correctly. On API 26–32
 * AppCompat emulates it only for *activity* contexts; the application context stays on the
 * system locale. Notifications, widgets and broadcast receivers get the application context,
 * so without this they would appear in the system language while the UI uses another one.
 *
 * Called on every use instead of cached: the language can change while the process lives.
 */
fun Context.forAppLocale(): Context = ContextCompat.getContextForLanguage(this)
