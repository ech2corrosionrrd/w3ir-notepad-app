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
import android.text.InputFilter
import android.text.TextWatcher
import android.view.KeyEvent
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
import com.w3ir.notepad.reminder.Repeat
import com.w3ir.notepad.util.AuthHelper
import com.w3ir.notepad.util.BackupManager
import com.w3ir.notepad.util.ChecklistUtils
import com.w3ir.notepad.util.TextUtils
import com.w3ir.notepad.util.ThemeHelper
import com.w3ir.notepad.util.ClipboardHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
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

    private lateinit var finder: FindReplaceController
    private lateinit var tagSuggestions: TagSuggestionsController

    private val findBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = finder.close()
    }

    private val notifPermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            when {
                granted -> openReminderPicker()
                // Denied for good (or twice): Android will not ask again, so point to system settings,
                // otherwise the reminder button silently does nothing forever.
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) ->
                    ReminderPrompts.offerNotificationSettings(this)
                else -> Toast.makeText(this, R.string.notif_permission_denied, Toast.LENGTH_SHORT).show()
            }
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

        finder = FindReplaceController(
            context = this,
            binding = binding,
            currentText = { vm.currentText },
            applyEdit = ::applyEdit,
            onOpenChanged = { findBackCallback.isEnabled = it }
        )
        tagSuggestions = TagSuggestionsController(
            context = this,
            binding = binding,
            font = { app.prefs.font },
            availableTags = { if (isViewMode || vm.isLocked) emptyList() else vm.knownTags }
        )
        applyPreferences()
        setupListeners()
        observeSaveState()

        isRestoring = savedInstanceState != null
        val restoredViewMode = savedInstanceState?.getBoolean(STATE_VIEW_MODE) ?: false
        pendingStartVoice = savedInstanceState?.getBoolean(STATE_PENDING_VOICE)
            ?: intent.getBooleanExtra(EXTRA_START_VOICE, false)
        if (vm.isDiscarded) {
            finish() // rotated while the note was being moved to the trash
        } else if (vm.isLoaded) {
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

        // Only intercept Back while Find & Replace is open; otherwise Android's native Predictive
        // Back runs and onPause() flushes any pending edit immediately.
        onBackPressedDispatcher.addCallback(this, findBackCallback)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_VIEW_MODE, isViewMode)
        outState.putBoolean(STATE_PENDING_VOICE, pendingStartVoice)
    }

    override fun onResume() {
        super.onResume()
        if (!vm.isLoaded) return
        lifecycleScope.launch {
            runCatching { vm.reloadIfChangedElsewhere() }.getOrNull()?.let { fresh ->
                applyHistoryText(fresh)
                updateHeaderTitle()
            }
        }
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
                        vm.onTextEdited(s.toString()) // what the field holds after its length limit
                        updateCounterAndUndoUi()
                        finder.onTextChanged()
                        return
                    }
                }
                vm.onTextEdited(s.toString())
                updateCounterAndUndoUi()
                tagSuggestions.update()
                finder.onTextChanged()
            }
        })
        binding.etContent.setOnClickListener { tagSuggestions.update() }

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
        binding.btnQuickFind.setOnClickListener {
            if (isViewMode) toggleViewEditMode()
            finder.toggle()
        }

        finder.setup()
    }

    private fun saveAndFinish() {
        if (vm.isLoaded) vm.flush()
        finish()
    }

    private fun setTextSilently(text: String, cursorAtEnd: Boolean = false) {
        suppressWatcher = true
        val cursor = binding.etContent.selectionStart
        // setText() runs the filters too: a note already over the typing limit must never be cut
        val limit = maxOf(BackupManager.MAX_NOTE_CHARS, text.length)
        binding.etContent.filters = arrayOf(InputFilter.LengthFilter(limit))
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
        finder.onTextChanged()
        if (isViewMode) renderViewMode()
    }

    private fun applyHistoryText(text: String) {
        setTextSilently(text, cursorAtEnd = true)
        updateCounterAndUndoUi()
        finder.onTextChanged()
        if (isViewMode) renderViewMode()
    }

    private fun toggleLock() {
        val newLocked = !vm.isLocked
        if (newLocked && !AuthHelper.isAvailable(this, app.prefs)) {
            Toast.makeText(this, R.string.lock_requires_auth, Toast.LENGTH_LONG).show()
            return
        }
        lifecycleScope.launch {
            val stored = vm.setLocked(newLocked)
            if (stored && newLocked) app.appLock.markUnlocked() // the user is looking at it right now
            updateToggleIcons()
            updateSecureFlag(requiresUnlock())
            tagSuggestions.update()
            val message = when {
                !stored -> R.string.save_failed_toast
                newLocked -> R.string.note_locked_toast
                else -> R.string.note_unlocked_toast
            }
            Toast.makeText(this@EditorActivity, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleViewEditMode() {
        val scrollChild = binding.editorScrollView.getChildAt(0)
        val oldRange = ((scrollChild?.height ?: 0) - binding.editorScrollView.height).coerceAtLeast(0)
        val scrollFraction = if (oldRange > 0) binding.editorScrollView.scrollY.toFloat() / oldRange else 0f

        isViewMode = !isViewMode
        if (isViewMode) {
            renderViewMode()
            tagSuggestions.update()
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
            tagSuggestions.update()
            binding.btnEditorSoftCenter.setText(R.string.soft_view)
            binding.tvModeBadge.setText(R.string.mode_view_badge)
            binding.tvModeBadge.contentDescription = getString(R.string.soft_view)
        }
        if (scrollFraction > 0f) {
            binding.editorScrollView.post {
                val newRange = ((binding.editorScrollView.getChildAt(0)?.height ?: 0) - binding.editorScrollView.height)
                    .coerceAtLeast(0)
                binding.editorScrollView.scrollTo(0, (scrollFraction * newRange).toInt())
            }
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
            // EditorFeaturesHelper already updated the tapped checkbox row in place
            val updated = ChecklistUtils.toggleLineAt(vm.currentText, lineIdx)
            setTextSilently(updated)
            vm.applyProgrammaticEdit(updated)
            updateCounterAndUndoUi()
            finder.onTextChanged()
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
                    if (!ReminderPrompts.offerExactAlarmsIfNeeded(this@EditorActivity)) {
                        ReminderPrompts.offerMiuiAutostartOnce(this@EditorActivity, app.prefs)
                    }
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
        val text = vm.currentText
        val progress = ChecklistUtils.getProgress(text)
        val entries = buildList<Pair<String, () -> Unit>> {
            if (progress.done > 0) {
                add(getString(R.string.action_uncheck_all) to {
                    applyEdit(ChecklistUtils.uncheckAll(vm.currentText))
                })
            }
            if (ChecklistUtils.canMoveCheckedToBottom(text)) {
                add(getString(R.string.action_checked_to_bottom) to {
                    applyEdit(ChecklistUtils.moveCheckedToBottom(vm.currentText))
                })
            }
            add(getString(R.string.action_share) to {
                NoteDialogs.shareText(this@EditorActivity, vm.currentText, includesPrivate = vm.isLocked)
            })
            add(getString(R.string.action_copy_text) to {
                ClipboardHelper.copy(this@EditorActivity, vm.currentText, sensitive = vm.isLocked)
            })
            if (text.isNotBlank()) {
                add(getString(R.string.action_duplicate) to ::duplicateCurrentNote)
            }
            add(getString(R.string.action_export_txt) to {
                app.appLock.allowExternalPickerRoundTrip(this@EditorActivity)
                exportTxtLauncher.launch(BackupManager.datedFileName(NoteDialogs.exportTitle(vm.currentText), "txt"))
            })
            add(getString(R.string.action_stats) to {
                NoteDialogs.showStats(this@EditorActivity, vm.currentText)
            })
            add(getString(R.string.action_color) to {
                NoteDialogs.showColorPicker(this@EditorActivity, vm.colorLabel) { vm.setColorLabel(it) }
            })
            add(getString(if (vm.isPinned) R.string.action_unpin else R.string.action_pin) to {
                vm.setPinned(!vm.isPinned)
                updateToggleIcons()
            })
            add(getString(if (vm.isLocked) R.string.action_unlock else R.string.action_lock) to ::toggleLock)
            add(getString(R.string.action_delete) to ::deleteCurrentNote)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.soft_options)
            .setItems(entries.map { it.first }.toTypedArray()) { _, which -> entries[which].second() }
            .show()
    }

    private fun duplicateCurrentNote() {
        lifecycleScope.launch {
            val copyId = try {
                vm.createDuplicate()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (copyId == null || copyId <= 0L) {
                Toast.makeText(this@EditorActivity, R.string.save_failed_toast, Toast.LENGTH_SHORT).show()
                return@launch
            }
            Toast.makeText(this@EditorActivity, R.string.note_duplicated_toast, Toast.LENGTH_SHORT).show()
            // Forward the result, so deleting the copy still shows the Undo banner in the list
            startActivity(
                Intent(this@EditorActivity, EditorActivity::class.java)
                    .putExtra(EXTRA_NOTE_ID, copyId)
                    .addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT)
            )
            finish()
        }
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

    private fun deleteCurrentNote() {
        lifecycleScope.launch {
            val snapshot = try {
                vm.discardWithSnapshot()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(this@EditorActivity, R.string.save_failed_toast, Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (snapshot != null) {
                app.stashEditorTrash(snapshot)
                setResult(RESULT_NOTE_TRASHED)
            } else {
                Toast.makeText(this@EditorActivity, R.string.draft_discarded, Toast.LENGTH_SHORT).show()
            }
            finish()
        }
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        if (event.isCtrlPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_Z -> {
                    val text = if (event.isShiftPressed) vm.redo() else vm.undo()
                    text?.let(::applyHistoryText)
                    return true
                }
                KeyEvent.KEYCODE_Y -> {
                    vm.redo()?.let(::applyHistoryText)
                    return true
                }
                KeyEvent.KEYCODE_F -> {
                    if (isViewMode) toggleViewEditMode()
                    finder.toggle()
                    return true
                }
                KeyEvent.KEYCODE_E -> {
                    toggleViewEditMode()
                    return true
                }
                KeyEvent.KEYCODE_S -> {
                    if (vm.isLoaded) {
                        vm.flush()
                        Toast.makeText(this, R.string.saved_status, Toast.LENGTH_SHORT).show()
                    }
                    return true
                }
            }
        }
        return super.onKeyShortcut(keyCode, event)
    }

    companion object {
        const val EXTRA_NOTE_ID = "extra_note_id"
        const val EXTRA_INITIAL_TEXT = "extra_initial_text"
        const val EXTRA_START_VOICE = "extra_start_voice"
        const val RESULT_NOTE_TRASHED = Activity.RESULT_FIRST_USER + 1
        private const val STATE_VIEW_MODE = "state_view_mode"
        private const val STATE_PENDING_VOICE = "state_pending_voice"
    }
}
