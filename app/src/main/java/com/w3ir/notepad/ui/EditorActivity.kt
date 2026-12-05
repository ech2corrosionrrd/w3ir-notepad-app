package com.w3ir.notepad.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.Spannable
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.net.toUri
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.w3ir.notepad.R
import com.w3ir.notepad.databinding.ActivityEditorBinding
import com.w3ir.notepad.reminder.ReminderScheduler
import com.w3ir.notepad.reminder.Repeat
import com.w3ir.notepad.util.AuthHelper
import com.w3ir.notepad.util.BackupManager
import com.w3ir.notepad.util.ChecklistUtils
import com.w3ir.notepad.util.TextUtils
import com.w3ir.notepad.util.ThemeHelper
import com.w3ir.notepad.util.ClipboardHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class EditorActivity : BaseActivity() {

    private lateinit var binding: ActivityEditorBinding
    private lateinit var vm: EditorViewModel

    private var suppressWatcher = false
    private var isViewMode = false
    private var pendingStartVoice = false
    private var isRestoring = false

    private var findMatches: List<Int> = emptyList()
    private var currentFindIndex: Int = -1
    private val activeFindSpans = mutableListOf<Any>()

    private val notifPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            when {
                granted -> openReminderPicker()
                // Denied for good (or twice): Android will not ask again, so point to system settings,
                // otherwise the reminder button silently does nothing forever.
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) ->
                    offerNotificationSettings()
                else -> Toast.makeText(this, R.string.notif_permission_denied, Toast.LENGTH_SHORT).show()
            }
        }

    private fun offerNotificationSettings() {
        AlertDialog.Builder(this)
            .setTitle(R.string.notif_permission_denied)
            .setMessage(R.string.notif_permission_settings_message)
            .setPositiveButton(R.string.exact_alarm_open) { _, _ ->
                val intent = Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
                runCatching { startActivity(intent) }
            }
            .setNegativeButton(R.string.exact_alarm_later, null)
            .show()
    }

    private val voiceInputLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()?.trim().orEmpty()
                if (spoken.isNotEmpty()) {
                    insertAtCursor(if (binding.etContent.text.isNullOrEmpty()) spoken else " $spoken")
                }
            }
        }

    private val exportTxtLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            val text = vm.currentText
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    BackupManager.exportSingleTxt(this@EditorActivity, uri, text)
                }
                Toast.makeText(
                    this@EditorActivity,
                    if (res.isSuccess) R.string.export_txt_done else R.string.export_failed,
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm = ViewModelProvider(this)[EditorViewModel::class.java]
        binding = ActivityEditorBinding.inflate(layoutInflater)
        setScreenContent(binding.root, binding.headerBar)
        // The ViewModel is the source of truth; don't let EditText restore stale text on its own
        binding.etContent.isSaveEnabled = false

        applyPreferences()
        setupListeners()
        observeSaveState()

        isRestoring = savedInstanceState != null
        val restoredViewMode = savedInstanceState?.getBoolean(STATE_VIEW_MODE) ?: false
        pendingStartVoice = savedInstanceState?.getBoolean(STATE_PENDING_VOICE)
            ?: intent.getBooleanExtra(EXTRA_START_VOICE, false)
        if (vm.isLoaded) {
            bindLoadedNote(restoredViewMode)
        } else {
            lifecycleScope.launch {
                val result = vm.load(
                    requestedId = intent.getLongExtra(EXTRA_NOTE_ID, 0L),
                    seedText = intent.getStringExtra(EXTRA_INITIAL_TEXT)
                )
                when (result) {
                    EditorViewModel.LoadResult.OK -> bindLoadedNote(restoredViewMode)
                    EditorViewModel.LoadResult.NOT_FOUND -> finish()
                    EditorViewModel.LoadResult.DECRYPT_FAILED -> {
                        Toast.makeText(this@EditorActivity, R.string.note_open_failed, Toast.LENGTH_LONG).show()
                        finish()
                    }
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = saveAndFinish()
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_VIEW_MODE, isViewMode)
        outState.putBoolean(STATE_PENDING_VOICE, pendingStartVoice)
    }

    override fun onPause() {
        super.onPause()
        // Persist immediately when the user switches apps or receives a call (non-blocking)
        if (vm.isLoaded) vm.flush()
    }

    override fun requiresUnlock(): Boolean =
        app.prefs.appLockEnabled || (::vm.isInitialized && vm.isLoaded && vm.isLocked)

    override fun isContentReady(): Boolean = ::vm.isInitialized && vm.isLoaded

    override fun onAuthCancelled() {
        if (app.prefs.appLockEnabled) finishAffinity() else finish()
    }

    private fun bindLoadedNote(viewMode: Boolean) {
        // Gate first: a private note's text must not reach the screen before authentication
        ensureUnlocked()
        setTextSilently(vm.currentText, cursorAtEnd = true)
        updateToggleIcons()
        updateReminderBanner()
        updateCounterAndUndoUi()
        if (viewMode != isViewMode) toggleViewEditMode()
        // An existing note is usually opened to read it: no keyboard until the text is tapped.
        // New notes, dictation and a restored screen (rotation) keep focusing the text field.
        val openedExisting = intent.getLongExtra(EXTRA_NOTE_ID, 0L) > 0L
        if (!isViewMode) {
            if (isRestoring || !openedExisting || pendingStartVoice) {
                // Post: after a configuration change the window restores its own focus state after onCreate
                binding.etContent.post { binding.etContent.requestFocus() }
            } else {
                @Suppress("DEPRECATION")
                window.setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                )
            }
        }
        updateHeaderTitle()
        if (pendingStartVoice) {
            pendingStartVoice = false
            binding.etContent.post { launchVoiceInput() }
        }
    }

    private fun applyPreferences() {
        binding.etContent.textSize = app.prefs.fontSizeSp
        val softKeyVis = if (app.prefs.showSoftKeys) View.VISIBLE else View.GONE
        binding.editorSoftKeyBar.visibility = softKeyVis
        binding.editorSoftKeyDivider.visibility = softKeyVis
        // Without the soft-key bar its functions move to the header ("⋮"); the mode badge
        // always toggles view/edit, so nothing becomes unreachable.
        binding.btnEditorMenu.visibility = if (app.prefs.showSoftKeys) View.GONE else View.VISIBLE
    }

    private fun observeSaveState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.saveState.collect { state ->
                    updateHeaderTitle()
                    binding.tvSaveStatus.setText(
                        when (state) {
                            EditorViewModel.SaveState.SAVING -> R.string.saving_status
                            EditorViewModel.SaveState.SAVED -> R.string.saved_status
                            EditorViewModel.SaveState.ERROR -> R.string.save_failed_status
                        }
                    )
                    if (state == EditorViewModel.SaveState.ERROR) {
                        Toast.makeText(this@EditorActivity, R.string.save_failed_toast, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun setupListeners() {
        binding.etContent.addTextChangedListener(object : TextWatcher {
            private var pendingNewlineStart = -1

            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (suppressWatcher || !vm.isLoaded) return
                pendingNewlineStart =
                    if (count == 1 && before == 0 && s != null && start in s.indices && s[start] == '\n') start else -1
            }

            override fun afterTextChanged(s: Editable?) {
                if (suppressWatcher || !vm.isLoaded || s == null) return
                val newlineStart = pendingNewlineStart
                pendingNewlineStart = -1
                if (newlineStart >= 0) {
                    val auto = ChecklistUtils.continueChecklistOnNewline(s.toString(), newlineStart)
                    if (auto != null) {
                        val (updated, newCursor) = auto
                        suppressWatcher = true
                        s.replace(0, s.length, updated)
                        binding.etContent.setSelection(newCursor.coerceIn(0, s.length))
                        suppressWatcher = false
                        vm.onTextEdited(updated)
                        updateCounterAndUndoUi()
                        if (binding.findReplaceBar.visibility == View.VISIBLE) {
                            refreshFindMatches(jumpToFirst = false, scroll = false)
                        }
                        return
                    }
                }
                vm.onTextEdited(s.toString())
                updateCounterAndUndoUi()
                if (binding.findReplaceBar.visibility == View.VISIBLE) {
                    refreshFindMatches(jumpToFirst = false, scroll = false)
                }
            }
        })

        binding.btnUndo.setOnClickListener { vm.undo()?.let { applyHistoryText(it) } }
        binding.btnRedo.setOnClickListener { vm.redo()?.let { applyHistoryText(it) } }

        binding.btnLockToggle.setOnClickListener { toggleLock() }

        // Classic retro bottom soft-keys
        binding.btnEditorSoftLeft.setOnClickListener { showEditorOptionsDialog() }
        binding.btnEditorSoftCenter.setOnClickListener { toggleViewEditMode() }
        binding.btnEditorSoftRight.setOnClickListener { saveAndFinish() }
        binding.btnEditorMenu.setOnClickListener { showEditorOptionsDialog() }
        binding.tvModeBadge.setOnClickListener { toggleViewEditMode() }

        // Modern quick-action strip
        binding.btnReminderToggle.setOnClickListener { requestReminderPicker() }
        binding.btnClearReminder.setOnClickListener { clearReminder() }
        binding.btnQuickChecklist.setOnClickListener { toggleChecklistAtCursor() }
        binding.btnQuickVoice.setOnClickListener { launchVoiceInput() }
        binding.btnQuickTimestamp.setOnClickListener {
            insertAtCursor(EditorFeaturesHelper.formatCurrentTimestamp(this))
        }
        binding.btnQuickFind.setOnClickListener { toggleFindReplaceBar() }

        // Find & Replace controls
        binding.etFindQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshFindMatches(jumpToFirst = true)
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        binding.btnFindPrev.setOnClickListener { jumpToPrevMatch() }
        binding.btnFindNext.setOnClickListener { jumpToNextMatch() }
        binding.btnCloseFind.setOnClickListener { closeFindReplaceBar() }
        binding.btnReplaceOne.setOnClickListener { replaceCurrentMatch() }
        binding.btnReplaceAll.setOnClickListener { replaceAllMatches() }
    }

    private fun saveAndFinish() {
        if (vm.isLoaded) vm.flush()
        finish()
    }

    private fun setTextSilently(text: String, cursorAtEnd: Boolean = false) {
        suppressWatcher = true
        val cursor = binding.etContent.selectionStart
        binding.etContent.setText(text)
        val pos = if (cursorAtEnd || cursor < 0) text.length else cursor.coerceAtMost(text.length)
        binding.etContent.setSelection(pos)
        suppressWatcher = false
    }

    /** Programmatic edit that forms its own undo step. */
    private fun applyEdit(text: String, cursor: Int? = null) {
        setTextSilently(text)
        cursor?.let { binding.etContent.setSelection(it.coerceIn(0, text.length)) }
        vm.applyProgrammaticEdit(text)
        updateCounterAndUndoUi()
        if (binding.findReplaceBar.visibility == View.VISIBLE) {
            refreshFindMatches(jumpToFirst = false, scroll = false)
        }
        if (isViewMode) renderViewMode()
    }

    private fun applyHistoryText(text: String) {
        setTextSilently(text, cursorAtEnd = true)
        updateCounterAndUndoUi()
        if (binding.findReplaceBar.visibility == View.VISIBLE) {
            refreshFindMatches(jumpToFirst = false, scroll = false)
        }
        if (isViewMode) renderViewMode()
    }

    private fun toggleLock() {
        val newLocked = !vm.isLocked
        if (newLocked && !AuthHelper.isAvailable(this, app.prefs)) {
            Toast.makeText(this, R.string.lock_requires_auth, Toast.LENGTH_LONG).show()
            return
        }
        vm.setLocked(newLocked)
        if (newLocked) app.appLock.markUnlocked() // the user is looking at it right now
        updateToggleIcons()
        updateSecureFlag(requiresUnlock())
        Toast.makeText(
            this,
            if (newLocked) R.string.note_locked_toast else R.string.note_unlocked_toast,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun toggleViewEditMode() {
        isViewMode = !isViewMode
        if (isViewMode) {
            renderViewMode()
            // Reading mode: no text field, so no keyboard
            WindowCompat.getInsetsController(window, binding.etContent).hide(WindowInsetsCompat.Type.ime())
            binding.etContent.visibility = View.GONE
            binding.viewModeContainer.visibility = View.VISIBLE
            binding.btnEditorSoftCenter.setText(R.string.soft_edit)
            // Badge = the action it performs (same as the soft key), not the current state
            binding.tvModeBadge.setText(R.string.mode_edit_badge)
            binding.tvModeBadge.contentDescription = getString(R.string.soft_edit)
        } else {
            binding.viewModeContainer.visibility = View.GONE
            binding.etContent.visibility = View.VISIBLE
            binding.etContent.requestFocus()
            binding.btnEditorSoftCenter.setText(R.string.soft_view)
            binding.tvModeBadge.setText(R.string.mode_view_badge)
            binding.tvModeBadge.contentDescription = getString(R.string.soft_view)
        }
    }

    private fun renderViewMode() {
        EditorFeaturesHelper.renderInteractiveViewMode(
            container = binding.viewModeContainer,
            content = vm.currentText,
            font = app.prefs.font,
            fontSizeSp = app.prefs.fontSizeSp,
            onLinkLongPress = { showLinkMenu(it) }
        ) { lineIdx ->
            applyEdit(ChecklistUtils.toggleLineAt(vm.currentText, lineIdx))
        }
    }

    /** The note's first line in the header (the save state is shown under it). */
    private fun updateHeaderTitle() {
        val title = if (vm.isLoaded) vm.currentText.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } else null
        // Pin lives in Options now (more room for the title); its state shows as 📌 here
        val shown = title ?: getString(R.string.empty_note_title)
        binding.tvNoteTitle.text = if (vm.isLoaded && vm.isPinned) "📌 $shown" else shown
    }

    /** Long-press on a link / phone number / email in View mode. */
    private fun showLinkMenu(url: String) {
        val shown = TextUtils.linkDisplayText(url)
        AlertDialog.Builder(this)
            .setTitle(shown)
            .setItems(arrayOf(getString(R.string.action_open_link), getString(R.string.action_copy_link))) { _, which ->
                when (which) {
                    0 -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) }
                        .onFailure { Toast.makeText(this, R.string.open_link_failed, Toast.LENGTH_SHORT).show() }
                    1 -> ClipboardHelper.copy(this, shown, sensitive = vm.isLocked)
                }
            }
            .show()
    }

    private fun updateToggleIcons() {
        markToggle(binding.btnLockToggle, vm.isLocked)
        markToggle(binding.btnReminderToggle, vm.reminderAt != null)
        updateHeaderTitle()
        binding.btnLockToggle.contentDescription =
            getString(if (vm.isLocked) R.string.action_unlock else R.string.action_lock)
    }

    /**
     * "On" = full opacity on a translucent pill in the header text color (the accent equals the
     * header background in the Classic theme, so a tint would vanish); "off" = slightly dimmed,
     * but no longer so faint that it looks disabled.
     */
    private fun markToggle(button: View, active: Boolean) {
        button.alpha = if (active) 1.0f else 0.75f
        button.foreground = if (active) {
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = ThemeHelper.dp(this@EditorActivity, 12).toFloat()
                setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(
                    ThemeHelper.resolveColor(this@EditorActivity, R.attr.w3irHeaderText), 0x38
                ))
            }
        } else null
    }

    private fun updateReminderBanner() {
        val at = vm.reminderAt
        if (at != null) {
            binding.reminderBanner.visibility = View.VISIBLE
            val time = EditorFeaturesHelper.formatReminderTime(this, at)
            binding.tvReminderInfo.text = if (vm.reminderRepeat == Repeat.NONE) {
                getString(R.string.reminder_banner, time)
            } else {
                getString(R.string.reminder_banner_repeat, time, repeatLabel(vm.reminderRepeat))
            }
        } else {
            binding.reminderBanner.visibility = View.GONE
        }
    }

    private fun requestReminderPicker() {
        if (vm.currentText.isBlank()) {
            Toast.makeText(this, R.string.reminder_needs_text, Toast.LENGTH_SHORT).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        openReminderPicker()
    }

    private fun openReminderPicker() {
        EditorFeaturesHelper.showDateTimePicker(this, vm.reminderAt) { pickedMillis ->
            if (pickedMillis <= System.currentTimeMillis()) {
                Toast.makeText(this, R.string.reminder_past_error, Toast.LENGTH_SHORT).show()
                return@showDateTimePicker
            }
            showRepeatDialog { repeat ->
                lifecycleScope.launch {
                    vm.setReminder(pickedMillis, repeat).join()
                    updateToggleIcons()
                    updateReminderBanner()
                    Toast.makeText(this@EditorActivity, R.string.reminder_set, Toast.LENGTH_SHORT).show()
                    if (!offerExactAlarmsIfNeeded()) offerMiuiAutostartOnce()
                }
            }
        }
    }

    private fun repeatLabel(repeat: Repeat): String =
        resources.getStringArray(R.array.reminder_repeat_labels)[repeat.code]

    private fun showRepeatDialog(onChosen: (Repeat) -> Unit) {
        val current = vm.reminderRepeat.code
        AlertDialog.Builder(this)
            .setTitle(R.string.reminder_repeat_title)
            .setSingleChoiceItems(resources.getStringArray(R.array.reminder_repeat_labels), current) { d, which ->
                d.dismiss()
                onChosen(Repeat.fromCode(which))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Android 12+ can deny exact alarms (by default on 14+): reminders would then arrive
     * minutes late. Explain and offer the system switch once per reminder set.
     */
    /** @return true if the dialog was shown. */
    private fun offerExactAlarmsIfNeeded(): Boolean {
        if (ReminderScheduler.canScheduleExact(this)) return false
        val intent = ReminderScheduler.exactAlarmSettingsIntent(this) ?: return false
        AlertDialog.Builder(this)
            .setTitle(R.string.exact_alarm_title)
            .setMessage(R.string.exact_alarm_message)
            .setPositiveButton(R.string.exact_alarm_open) { _, _ ->
                runCatching { startActivity(intent) }
            }
            .setNegativeButton(R.string.exact_alarm_later, null)
            .show()
        return true
    }

    /**
     * Xiaomi / Redmi / POCO (MIUI, HyperOS) block "Autostart" for new apps, so after a reboot the
     * system never delivers BOOT_COMPLETED and reminders come back only when the app is opened.
     * The state cannot be read, so explain it once and open the right screen.
     */
    private fun offerMiuiAutostartOnce() {
        if (!isXiaomiFamily() || app.prefs.miuiAutostartHintShown) return
        app.prefs.miuiAutostartHintShown = true
        AlertDialog.Builder(this)
            .setTitle(R.string.miui_autostart_title)
            .setMessage(R.string.miui_autostart_message)
            .setPositiveButton(R.string.exact_alarm_open) { _, _ -> openAutostartSettings() }
            .setNegativeButton(R.string.exact_alarm_later, null)
            .show()
    }

    private fun isXiaomiFamily(): Boolean =
        listOf(Build.MANUFACTURER, Build.BRAND).any { it.equals("Xiaomi", true) || it.equals("Redmi", true) || it.equals("POCO", true) }

    private fun openAutostartSettings() {
        val autostart = Intent().setComponent(
            android.content.ComponentName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity"
            )
        )
        val appDetails = Intent(
            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        )
        if (runCatching { startActivity(autostart) }.isFailure) runCatching { startActivity(appDetails) }
    }

    private fun clearReminder() {
        vm.clearReminder()
        updateToggleIcons()
        updateReminderBanner()
        Toast.makeText(this, R.string.reminder_cleared, Toast.LENGTH_SHORT).show()
    }

    private fun updateCounterAndUndoUi() {
        val stats = TextUtils.computeStats(vm.currentText)
        // Non-breaking spaces inside each part: on narrow screens the counter wraps to two lines
        // between "N chars" and "N words", never in the middle of either.
        val nbsp = 0x00A0.toChar()
        binding.tvCharWordCounter.text = getString(
            R.string.counter_format,
            resources.getQuantityString(R.plurals.chars_count, stats.chars, stats.chars).replace(' ', nbsp),
            resources.getQuantityString(R.plurals.words_count, stats.words, stats.words).replace(' ', nbsp)
        )
        binding.btnUndo.alpha = if (vm.undoRedo.canUndo()) 1.0f else 0.35f
        binding.btnRedo.alpha = if (vm.undoRedo.canRedo()) 1.0f else 0.35f
    }

    private fun showEditorOptionsDialog() {
        val items = arrayOf(
            getString(R.string.action_share),
            getString(R.string.action_copy_text),
            getString(R.string.action_export_txt),
            getString(R.string.action_stats),
            getString(R.string.action_color),
            getString(if (vm.isPinned) R.string.action_unpin else R.string.action_pin),
            getString(if (vm.isLocked) R.string.action_unlock else R.string.action_lock),
            getString(R.string.action_delete)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.soft_options)
            .setItems(items) { _, which ->
                val text = vm.currentText
                when (which) {
                    0 -> {
                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, text)
                        }
                        startActivity(Intent.createChooser(sendIntent, getString(R.string.action_share)))
                    }
                    1 -> ClipboardHelper.copy(this, text, sensitive = vm.isLocked)
                    2 -> {
                        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() } ?: "note"
                        app.appLock.allowExternalPickerRoundTrip(this)
                        exportTxtLauncher.launch(BackupManager.datedFileName(TextUtils.sanitizeFileName(firstLine), "txt"))
                    }
                    3 -> showStatsDialog(text)
                    4 -> showColorDialog()
                    5 -> {
                        vm.setPinned(!vm.isPinned)
                        updateToggleIcons()
                    }
                    6 -> toggleLock()
                    7 -> deleteCurrentNote()
                }
            }
            .show()
    }

    private fun showStatsDialog(text: String) {
        val s = TextUtils.computeStats(text)
        val tags = TextUtils.extractTags(text)
        val msg = buildString {
            appendLine(getString(R.string.stats_chars, s.chars))
            appendLine(getString(R.string.stats_chars_no_spaces, s.charsNoSpaces))
            appendLine(getString(R.string.stats_words, s.words))
            appendLine(getString(R.string.stats_lines, s.lines))
            if (tags.isNotEmpty()) appendLine(getString(R.string.stats_tags, tags.joinToString(" ")))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.action_stats)
            .setMessage(msg.trim())
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showColorDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.action_color)
            .setSingleChoiceItems(resources.getStringArray(R.array.color_labels), vm.colorLabel) { d, index ->
                vm.setColorLabel(index)
                d.dismiss()
            }
            .show()
    }

    private fun toggleChecklistAtCursor() {
        if (isViewMode) toggleViewEditMode()
        val pos = binding.etContent.selectionStart.coerceAtLeast(0)
        val (updated, newPos) = ChecklistUtils.toggleChecklistPrefixAtCursor(vm.currentText, pos)
        applyEdit(updated, newPos)
    }

    private fun launchVoiceInput() {
        if (isViewMode) toggleViewEditMode()
        val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            val language = AppCompatDelegate.getApplicationLocales()[0] ?: Locale.getDefault()
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_prompt))
        }
        try {
            app.appLock.allowExternalPickerRoundTrip(this)
            voiceInputLauncher.launch(speechIntent)
        } catch (_: ActivityNotFoundException) {
            app.appLock.cancelExternalPickerRoundTrip()
            Toast.makeText(this, R.string.voice_not_available, Toast.LENGTH_SHORT).show()
        }
    }

    private fun insertAtCursor(snippet: String) {
        if (isViewMode) toggleViewEditMode()
        val editable = binding.etContent.text
        val start = binding.etContent.selectionStart.coerceAtLeast(0)
        val end = binding.etContent.selectionEnd.coerceAtLeast(0)
        val lo = minOf(start, end)
        editable.replace(lo, maxOf(start, end), snippet) // TextWatcher records it
        binding.etContent.setSelection((lo + snippet.length).coerceAtMost(editable.length))
    }

    private fun toggleFindReplaceBar() {
        if (isViewMode) toggleViewEditMode()
        val show = binding.findReplaceBar.visibility != View.VISIBLE
        if (show) {
            binding.findReplaceBar.visibility = View.VISIBLE
            binding.etFindQuery.requestFocus()
            refreshFindMatches(jumpToFirst = false)
        } else {
            closeFindReplaceBar()
        }
    }

    private fun closeFindReplaceBar() {
        binding.findReplaceBar.visibility = View.GONE
        clearFindHighlights()
        binding.etContent.requestFocus()
    }

    private fun clearFindHighlights() {
        val editable = binding.etContent.text
        activeFindSpans.forEach { editable.removeSpan(it) }
        activeFindSpans.clear()
    }

    private fun refreshFindMatches(jumpToFirst: Boolean, scroll: Boolean = true) {
        val q = binding.etFindQuery.text.toString()
        findMatches = EditorFeaturesHelper.findMatchIndices(vm.currentText, q)
        if (findMatches.isEmpty()) {
            currentFindIndex = -1
            clearFindHighlights()
            binding.tvFindCount.text = getString(R.string.find_count, 0, 0)
            return
        }
        currentFindIndex = if (jumpToFirst || currentFindIndex !in findMatches.indices) 0 else currentFindIndex
        highlightCurrentMatch(q.length, scroll = scroll)
    }

    private fun jumpToNextMatch() {
        if (findMatches.isEmpty()) {
            refreshFindMatches(jumpToFirst = true)
            return
        }
        currentFindIndex = (currentFindIndex + 1) % findMatches.size
        highlightCurrentMatch(binding.etFindQuery.text.length)
    }

    private fun jumpToPrevMatch() {
        if (findMatches.isEmpty()) {
            refreshFindMatches(jumpToFirst = true)
            return
        }
        currentFindIndex = (currentFindIndex - 1 + findMatches.size) % findMatches.size
        highlightCurrentMatch(binding.etFindQuery.text.length)
    }

    private fun highlightCurrentMatch(length: Int, scroll: Boolean = true) {
        if (currentFindIndex !in findMatches.indices) return
        clearFindHighlights()
        val editable = binding.etContent.text
        val start = findMatches[currentFindIndex].coerceIn(0, editable.length)
        val end = (start + length).coerceIn(start, editable.length)
        if (start < end) {
            val bgSpan = BackgroundColorSpan(ThemeHelper.resolveColor(this, R.attr.w3irHighlightBg))
            val fgSpan = ForegroundColorSpan(ThemeHelper.resolveColor(this, R.attr.w3irHighlightText))
            editable.setSpan(bgSpan, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            editable.setSpan(fgSpan, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            activeFindSpans.add(bgSpan)
            activeFindSpans.add(fgSpan)
            if (scroll) {
                // Scroll to the match without stealing focus from etFindQuery
                binding.etContent.layout?.let { layout ->
                    val line = layout.getLineForOffset(start)
                    val y = (layout.getLineTop(line) - binding.editorScrollView.height / 3).coerceAtLeast(0)
                    binding.editorScrollView.smoothScrollTo(0, y)
                }
            }
        }
        binding.tvFindCount.text = getString(R.string.find_count, currentFindIndex + 1, findMatches.size)
    }

    private fun replaceCurrentMatch() {
        val q = binding.etFindQuery.text.toString()
        if (q.isEmpty()) return
        findMatches = EditorFeaturesHelper.findMatchIndices(vm.currentText, q)
        if (currentFindIndex !in findMatches.indices) return
        val start = findMatches[currentFindIndex]
        val end = start + q.length
        if (start < 0 || end > vm.currentText.length || start >= end) return
        val replacement = binding.etReplaceQuery.text.toString()
        val updated = vm.currentText.replaceRange(start, end, replacement)
        applyEdit(updated, start + replacement.length)
        // Advance to the first match after the inserted replacement (avoids infinite loop on "a" -> "aa")
        val nextAfter = start + replacement.length
        if (findMatches.isNotEmpty()) {
            val nextIdx = findMatches.indexOfFirst { it >= nextAfter }
            currentFindIndex = if (nextIdx >= 0) nextIdx else 0
            highlightCurrentMatch(q.length)
        }
    }

    private fun replaceAllMatches() {
        val q = binding.etFindQuery.text.toString()
        if (q.isEmpty()) return
        val count = EditorFeaturesHelper.findMatchIndices(vm.currentText, q).size
        if (count == 0) return
        applyEdit(vm.currentText.replace(q, binding.etReplaceQuery.text.toString(), ignoreCase = true))
        refreshFindMatches(jumpToFirst = false)
        Toast.makeText(this, getString(R.string.replaced_count, count), Toast.LENGTH_SHORT).show()
    }

    private fun deleteCurrentNote() {
        val trashed = vm.discard()
        Toast.makeText(
            this,
            if (trashed) R.string.undo_delete_banner else R.string.draft_discarded,
            Toast.LENGTH_SHORT
        ).show()
        finish()
    }

    companion object {
        const val EXTRA_NOTE_ID = "extra_note_id"
        const val EXTRA_INITIAL_TEXT = "extra_initial_text"
        const val EXTRA_START_VOICE = "extra_start_voice"
        private const val STATE_VIEW_MODE = "state_view_mode"
        private const val STATE_PENDING_VOICE = "state_pending_voice"
    }
}
