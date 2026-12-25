package com.w3ir.notepad.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.w3ir.notepad.R
import com.w3ir.notepad.data.NoteEntity
import com.w3ir.notepad.databinding.ActivityMainBinding
import com.w3ir.notepad.reminder.ReminderScheduler
import com.w3ir.notepad.util.AppFont
import com.w3ir.notepad.util.AuthHelper
import com.w3ir.notepad.util.AutoBackupManager
import com.w3ir.notepad.util.ClipboardHelper
import com.w3ir.notepad.util.BackupManager
import com.w3ir.notepad.util.SortOrder
import com.w3ir.notepad.util.ThemeHelper
import com.w3ir.notepad.widget.NoteWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : BaseActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var vm: MainViewModel
    private lateinit var adapter: NoteAdapter
    private lateinit var swipeHelper: ItemTouchHelper

    private var appliedFont: AppFont = AppFont.MONOSPACE
    private var appliedFontSize: Float = 16f

    private lateinit var chips: FilterChipsRenderer
    private lateinit var selection: SelectionController
    private lateinit var incoming: IncomingContentHandler
    private var undoBannerJob: Job? = null

    private val selectionBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = selection.exit()
    }

    private val editorLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == EditorActivity.RESULT_NOTE_TRASHED) {
                app.consumeEditorTrash()?.let { snapshot ->
                    vm.lastTrashed = listOf(snapshot)
                    vm.lastTrashJob = null
                    showUndoBanner()
                }
            }
        }

    /** Intent waiting for the lock gate (shared text, opened file, widget/notification target). */
    private var pendingIntent: Intent? = null
    private var pendingIntentHandled: Boolean = false

    private val importTxtLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            incoming.importTxt(uri)
        }

    private val exportTxtLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
            val cachedText = vm.pendingExportText
            val noteId = vm.pendingExportNoteId
            vm.pendingExportText = null
            vm.pendingExportNoteId = 0L
            if (uri == null) return@registerForActivityResult
            lifecycleScope.launch {
                val text = cachedText ?: if (noteId > 0L) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val note = app.repository.getNoteById(noteId)
                            if (note != null && (!note.isLocked || app.appLock.isUnlocked)) {
                                app.repository.getNoteDecrypted(noteId)?.content
                            } else null
                        }.getOrNull()
                    }
                } else null
                if (text == null) {
                    toast(R.string.export_failed)
                    return@launch
                }
                val res = withContext(Dispatchers.IO) { BackupManager.exportSingleTxt(this@MainActivity, uri, text) }
                toast(if (res.isSuccess) R.string.export_txt_done else R.string.export_failed)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm = ViewModelProvider(this)[MainViewModel::class.java]
        appliedFont = app.prefs.font
        appliedFontSize = app.prefs.fontSizeSp

        binding = ActivityMainBinding.inflate(layoutInflater)
        setScreenContent(binding.root, binding.headerBar)

        chips = FilterChipsRenderer(
            context = this,
            scrollView = binding.tagScrollView,
            container = binding.tagContainer,
            onAll = {
                vm.selectedTag.value = null
                vm.selectedColor.value = null
                vm.openTasksOnly.value = false
            },
            onColor = { vm.selectedColor.value = it },
            onTag = { vm.selectedTag.value = it },
            onOpenTasks = { vm.openTasksOnly.value = it }
        )
        incoming = IncomingContentHandler(
            activity = this,
            app = app,
            openNewNote = { openNewNote(it) },
            launchEditor = ::launchEditor
        )
        setupRecyclerView()
        selection = SelectionController(
            activity = this,
            app = app,
            binding = binding,
            vm = vm,
            adapter = adapter,
            onTrashed = ::showUndoBanner,
            onModeChanged = { selectionBackCallback.isEnabled = it }
        )
        selection.setup()
        setupSearch()
        setupButtons()
        applyVisualPreferences()
        if (vm.lastTrashed.isNotEmpty()) showUndoBanner()
        observeState()

        pendingIntentHandled = savedInstanceState?.getBoolean(STATE_INTENT_HANDLED, false) ?: false
        if (!pendingIntentHandled) pendingIntent = intent

        // Only intercept Back while multi-select is active; otherwise Android's Predictive Back runs
        onBackPressedDispatcher.addCallback(this, selectionBackCallback)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_INTENT_HANDLED, pendingIntentHandled)
    }

    override fun onResume() {
        super.onResume()
        if (app.prefs.theme.resolve(this) != appliedTheme) {
            recreate()
            return
        }
        if (app.prefs.font != appliedFont || app.prefs.fontSizeSp != appliedFontSize) {
            appliedFont = app.prefs.font
            appliedFontSize = app.prefs.fontSizeSp
            ThemeHelper.applyFontToViewTree(binding.root, appliedFont)
            applyVisualPreferences()
            chips.invalidate() // rebuild with the new font
            vm.uiState.value?.let { render(it) }
        }
        updateSoftKeyVisibility()
        vm.syncLocale()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Re-entering via Launcher / shortcut / widget / notification (e.g. after pressing Home
        // inside a SAF picker) is not a picker return: honour the configured lock timeout.
        app.appLock.cancelExternalPickerRoundTrip()
        pendingIntentHandled = false
        pendingIntent = intent
        // Already started & unlocked: handle now; otherwise onStart's gate will call onUnlocked()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) ensureUnlocked()
    }

    override fun onUnlocked() {
        val pending = pendingIntent ?: return
        pendingIntent = null
        pendingIntentHandled = true
        handleIncomingIntent(pending)
    }

    // ---- List -------------------------------------------------------------------------

    private fun setupRecyclerView() {
        adapter = NoteAdapter(
            onNoteClick = { note ->
                if (selection.isActive) selection.toggle(note.id) else openNote(note)
            },
            onNoteLongClick = { note ->
                if (selection.isActive) selection.toggle(note.id) else showNoteContextMenu(note)
            }
        )
        binding.rvNotes.layoutManager = LinearLayoutManager(this)
        binding.rvNotes.adapter = adapter

        val swipeCallback = object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT) {
            override fun getSwipeDirs(rv: RecyclerView, vh: RecyclerView.ViewHolder): Int =
                if (selection.isActive) 0 else super.getSwipeDirs(rv, vh)

            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder) = false

            override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {
                val pos = vh.bindingAdapterPosition
                if (pos == RecyclerView.NO_POSITION) return
                val note = adapter.currentList.getOrNull(pos)?.note ?: return
                if (direction == ItemTouchHelper.RIGHT) {
                    snapBackSwipedRow(pos) // the Flow then re-sorts the pinned row
                    lifecycleScope.launch { app.repository.setPinned(note.id, !note.isPinned) }
                    toast(if (note.isPinned) R.string.unpinned_toast else R.string.pinned_toast)
                } else if (note.isLocked) {
                    snapBackSwipedRow(pos) // stays until the owner confirms
                    withNoteAccess(note) { trashNoteWithUndo(note) }
                } else {
                    trashNoteWithUndo(note)
                }
            }
        }
        swipeHelper = ItemTouchHelper(swipeCallback).also { it.attachToRecyclerView(binding.rvNotes) }
    }

    /**
     * Puts a swiped row back in place when it is not removed (pin, private note awaiting auth).
     *
     * ItemTouchHelper keeps the finished swipe animation and re-applies its off-screen translation
     * on every frame until the view is detached. When the pin makes DiffUtil move the row, it is
     * never detached, so the row stayed invisible (only an app restart showed it again).
     * Re-attaching the helper ends those animations and resets the view.
     */
    private fun snapBackSwipedRow(pos: Int) {
        adapter.notifyItemChanged(pos)
        binding.rvNotes.post {
            swipeHelper.attachToRecyclerView(null)
            swipeHelper.attachToRecyclerView(binding.rvNotes)
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.uiState.collect { state -> state?.let { render(it) } }
            }
        }
        // Emits on every start, so returning from Settings also refreshes the banner
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AutoBackupManager.runs.collect { updateAutoBackupBanner() }
            }
        }
    }

    /** A failing auto-backup must be visible where the user actually is, not only in Settings. */
    private fun updateAutoBackupBanner() {
        val failure = if (app.prefs.autoBackupEnabled) {
            AutoBackupManager.Failure.fromKey(app.prefs.lastAutoBackupError)
        } else null
        binding.autoBackupBanner.visibility = if (failure != null) View.VISIBLE else View.GONE
        if (failure != null) {
            binding.autoBackupBanner.text = getString(
                R.string.auto_backup_banner,
                getString(R.string.auto_backup_error_status, getString(failure.messageRes))
            )
        }
    }

    private fun render(state: MainViewModel.UiState) {
        if (vm.selectedTag.value != null && state.selectedTag == null) vm.selectedTag.value = null
        if (vm.selectedColor.value != null && state.selectedColor == null) vm.selectedColor.value = null
        if (vm.openTasksOnly.value && !state.openTasksOnly) vm.openTasksOnly.value = false
        adapter.submit(state.notes, state.query)
        binding.tvNoteCount.text = state.notes.size.toString()
        chips.render(
            state.tags, state.selectedTag, state.colors, state.selectedColor,
            state.hasOpenTasks, state.openTasksOnly, appliedFont
        )
        selection.onListRendered(state.notes)

        if (state.notes.isEmpty()) {
            binding.tvEmptyState.visibility = View.VISIBLE
            binding.tvEmptyState.setText(if (state.isFiltered) R.string.empty_search else R.string.empty_notes)
        } else {
            binding.tvEmptyState.visibility = View.GONE
        }
    }

    private fun setupSearch() {
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString().orEmpty()
                binding.btnClearSearch.visibility = if (q.isBlank()) View.GONE else View.VISIBLE
                vm.query.value = q
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        binding.etSearch.setOnEditorActionListener { v, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                WindowCompat.getInsetsController(window, v).hide(WindowInsetsCompat.Type.ime())
                v.clearFocus()
                true
            } else {
                false
            }
        }
        binding.btnClearSearch.setOnClickListener { binding.etSearch.setText("") }
    }

    private fun setupButtons() {
        binding.btnHeaderSort.setOnClickListener { showSortDialog() }
        binding.btnHeaderTrash.setOnClickListener { startActivity(Intent(this, TrashActivity::class.java)) }
        binding.btnHeaderSettings.setOnClickListener { startActivity(Intent(this, SettingsActivity::class.java)) }
        binding.autoBackupBanner.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        binding.btnUndoDelete.setOnClickListener {
            val snapshots = vm.lastTrashed
            if (snapshots.isEmpty()) return@setOnClickListener
            val pendingTrash = vm.lastTrashJob
            vm.lastTrashed = emptyList()
            vm.lastTrashJob = null
            undoBannerJob?.cancel()
            binding.undoDeleteBanner.visibility = View.GONE
            val appCtx = applicationContext
            app.applicationScope.launch {
                pendingTrash?.join()
                val reminders = app.repository.undoTrashMany(snapshots)
                reminders.forEach { (id, at) -> ReminderScheduler.schedule(appCtx, id, at) }
                NoteWidgetProvider.refreshAllWidgets(appCtx)
            }
        }
        // Header fallbacks for the soft-key functions (visible when the soft-key bar is off)
        binding.btnHeaderNew.setOnClickListener { openNewNote() }
        binding.btnHeaderMenu.setOnClickListener { showMainOptionsDialog() }

        // Classic retro soft-keys
        binding.btnSoftLeft.setOnClickListener { showMainOptionsDialog() }
        binding.btnSoftCenter.setOnClickListener { openNewNote() }
        binding.btnSoftRight.setOnClickListener { if (selection.isActive) selection.exit() else finish() }
    }

    private fun applyVisualPreferences() {
        adapter.setAppearance(appliedFont, appliedFontSize)
        updateSoftKeyVisibility()
        vm.syncLocale()
    }

    private fun updateSoftKeyVisibility() {
        val visible = if (app.prefs.showSoftKeys) View.VISIBLE else View.GONE
        binding.softKeyBar.visibility = visible
        binding.softKeyDivider.visibility = visible
        val fallback = if (app.prefs.showSoftKeys) View.GONE else View.VISIBLE
        binding.btnHeaderNew.visibility = fallback
        binding.btnHeaderMenu.visibility = fallback
    }

    // ---- Navigation ---------------------------------------------------------------------

    private fun openNewNote(initialText: String? = null, startVoice: Boolean = false) {
        editorLauncher.launch(Intent(this, EditorActivity::class.java).apply {
            if (!initialText.isNullOrEmpty()) putExtra(EditorActivity.EXTRA_INITIAL_TEXT, initialText)
            if (startVoice) putExtra(EditorActivity.EXTRA_START_VOICE, true)
        })
    }

    /** Opens a note, asking for authentication first when it is private. */
    private fun openNote(note: NoteEntity) {
        if (!note.isLocked) {
            launchEditor(note.id)
            return
        }
        // With app lock on, the current session was already authenticated by the gate
        if (app.prefs.appLockEnabled && app.appLock.isUnlocked) {
            launchEditor(note.id)
            return
        }
        AuthHelper.authenticate(
            activity = this,
            prefs = app.prefs,
            onSuccess = {
                app.appLock.markUnlocked()
                launchEditor(note.id)
            }
        )
    }

    private fun openNoteById(noteId: Long) {
        lifecycleScope.launch {
            val note = withContext(Dispatchers.IO) { app.repository.getNoteById(noteId) }
            if (note != null && !note.isDeleted) openNote(note)
        }
    }

    private fun launchEditor(noteId: Long) {
        editorLauncher.launch(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_NOTE_ID, noteId))
    }

    /** Runs [action] immediately for normal notes, after authentication for private ones. */
    private fun withNoteAccess(note: NoteEntity, action: () -> Unit) {
        if (!note.isLocked) action()
        else AuthHelper.authenticate(this, app.prefs, onSuccess = {
            app.appLock.markUnlocked()
            action()
        })
    }

    private fun withDecrypted(note: NoteEntity, action: (String) -> Unit) = withNoteAccess(note) {
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { app.repository.getNoteDecrypted(note.id)?.content }.getOrNull()
            }
            if (text == null) toast(R.string.note_open_failed) else action(text)
        }
    }

    // ---- Menus ----------------------------------------------------------------------------

    private fun showMainOptionsDialog() {
        val showLockNow = app.prefs.appLockEnabled
        val items = buildList {
            add(getString(R.string.action_new_note))
            add(getString(R.string.action_paste_new))
            add(getString(R.string.action_import_txt))
            // Opens the backup section (encrypted .w3ir first) instead of a plaintext ZIP export
            add(getString(R.string.settings_backup))
            add(getString(R.string.action_trash))
            add(getString(R.string.action_settings))
            if (showLockNow) add(getString(R.string.action_lock_now))
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.soft_options)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openNewNote()
                    1 -> {
                        val clip = ClipboardHelper.readText(this)
                        if (clip == null) toast(R.string.clipboard_empty) else incoming.openOrCreateFromText(clip)
                    }
                    2 -> {
                        app.appLock.allowExternalPickerRoundTrip(this)
                        importTxtLauncher.launch(arrayOf("text/plain"))
                    }
                    3 -> startActivity(
                        Intent(this, SettingsActivity::class.java)
                            .putExtra(SettingsActivity.EXTRA_SCROLL_TO_BACKUP, true)
                    )
                    4 -> startActivity(Intent(this, TrashActivity::class.java))
                    5 -> startActivity(Intent(this, SettingsActivity::class.java))
                    6 -> {
                        app.appLock.lockNow()
                        ensureUnlocked()
                    }
                }
            }
            .show()
    }

    private fun showNoteContextMenu(note: NoteEntity) {
        val entries = listOf<Pair<String, () -> Unit>>(
            getString(if (note.isPinned) R.string.action_unpin else R.string.action_pin) to {
                lifecycleScope.launch { app.repository.setPinned(note.id, !note.isPinned) }
            },
            getString(if (note.isLocked) R.string.action_unlock else R.string.action_lock) to {
                toggleLock(note)
            },
            getString(R.string.action_color) to {
                NoteDialogs.showColorPicker(this, note.colorLabel) { index ->
                    lifecycleScope.launch { app.repository.setColorLabel(note.id, index) }
                }
            },
            getString(R.string.action_share) to {
                withDecrypted(note) { NoteDialogs.shareText(this, it, includesPrivate = note.isLocked) }
            },
            getString(R.string.action_copy_text) to {
                withDecrypted(note) { ClipboardHelper.copy(this, it, sensitive = note.isLocked) }
            },
            getString(R.string.action_duplicate) to {
                duplicateNote(note)
            },
            getString(R.string.action_export_txt) to {
                withDecrypted(note) { text ->
                    vm.pendingExportText = text
                    vm.pendingExportNoteId = note.id
                    app.appLock.allowExternalPickerRoundTrip(this)
                    exportTxtLauncher.launch(BackupManager.datedFileName(NoteDialogs.exportTitle(text), "txt"))
                }
            },
            getString(R.string.action_select) to {
                selection.enter(note.id)
            },
            getString(R.string.action_delete) to {
                withNoteAccess(note) { trashNoteWithUndo(note) }
            }
        )
        AlertDialog.Builder(this)
            .setTitle(if (note.isLocked) getString(R.string.locked_note_preview) else note.displayTitle(getString(R.string.empty_note_title)))
            .setItems(entries.map { it.first }.toTypedArray()) { _, which -> entries[which].second() }
            .show()
    }

    private fun duplicateNote(note: NoteEntity) = withDecrypted(note) { text ->
        lifecycleScope.launch {
            val copyId = withContext(Dispatchers.IO) {
                runCatching {
                    app.repository.withWriteLock {
                        app.repository.saveNote(
                            id = 0L,
                            content = text,
                            isPinned = false,
                            isLocked = note.isLocked,
                            colorLabel = note.colorLabel
                        )
                    }
                }.getOrNull()
            }
            if (copyId != null && copyId > 0L) {
                toast(R.string.note_duplicated_toast)
                launchEditor(copyId)
            } else {
                toast(R.string.save_failed_toast)
            }
        }
    }

    private fun toggleLock(note: NoteEntity) {
        if (note.isLocked) {
            withNoteAccess(note) {
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) { runCatching { app.repository.setLocked(note.id, false) } }
                    if (res.isSuccess) {
                        NoteWidgetProvider.refreshAllWidgets(this@MainActivity)
                        toast(R.string.note_unlocked_toast)
                    } else {
                        toast(R.string.note_open_failed)
                    }
                }
            }
        } else if (!AuthHelper.isAvailable(this, app.prefs)) {
            Toast.makeText(this, R.string.lock_requires_auth, Toast.LENGTH_LONG).show()
        } else {
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) { runCatching { app.repository.setLocked(note.id, true) } }
                if (res.isSuccess) {
                    NoteWidgetProvider.refreshAllWidgets(this@MainActivity)
                    val appCtx = applicationContext
                    app.applicationScope.launch { ReminderScheduler.refreshActiveNotifications(appCtx, note.id) }
                    toast(R.string.note_locked_toast)
                } else {
                    Toast.makeText(this@MainActivity, R.string.save_failed_toast, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun trashNoteWithUndo(note: NoteEntity) {
        val appCtx = applicationContext
        ReminderScheduler.cancel(appCtx, note.id)
        vm.lastTrashed = listOf(note)
        vm.lastTrashJob = app.applicationScope.launch {
            app.repository.moveToTrashMany(listOf(note.id))
            NoteWidgetProvider.refreshAllWidgets(appCtx)
        }
        showUndoBanner()
    }

    private fun showUndoBanner() {
        binding.undoDeleteBanner.visibility = View.VISIBLE
        undoBannerJob?.cancel()
        undoBannerJob = lifecycleScope.launch {
            delay(UNDO_BANNER_MS)
            binding.undoDeleteBanner.visibility = View.GONE
            vm.lastTrashed = emptyList()
        }
    }

    private fun showSortDialog() {
        val labels = arrayOf(
            getString(R.string.sort_updated),
            getString(R.string.sort_created),
            getString(R.string.sort_title),
            getString(R.string.sort_length)
        )
        val orders = arrayOf(SortOrder.UPDATED_DESC, SortOrder.CREATED_DESC, SortOrder.TITLE_ASC, SortOrder.LENGTH_DESC)
        val currentIdx = orders.indexOf(vm.sortOrder).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.action_sort)
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                vm.setSortOrder(orders[which])
                dialog.dismiss()
            }
            .show()
    }

    // ---- Incoming intents -------------------------------------------------------------------

    private fun handleIncomingIntent(intent: Intent) {
        when {
            intent.getBooleanExtra(EXTRA_VOICE_NOTE, false) -> openNewNote(startVoice = true)
            intent.getBooleanExtra(EXTRA_NEW_NOTE, false) -> openNewNote()
            intent.hasExtra(EXTRA_OPEN_NOTE_ID) -> openNoteById(intent.getLongExtra(EXTRA_OPEN_NOTE_ID, 0L))
            else -> incoming.handle(intent)
        }
    }

    override fun onKeyShortcut(keyCode: Int, event: KeyEvent): Boolean {
        if (event.isCtrlPressed) {
            when (keyCode) {
                KeyEvent.KEYCODE_N -> {
                    openNewNote()
                    return true
                }
                KeyEvent.KEYCODE_F -> {
                    binding.etSearch.requestFocus()
                    WindowCompat.getInsetsController(window, binding.etSearch).show(WindowInsetsCompat.Type.ime())
                    return true
                }
            }
        }
        return super.onKeyShortcut(keyCode, event)
    }

    private fun toast(resId: Int) = Toast.makeText(this, resId, Toast.LENGTH_SHORT).show()
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    companion object {
        /** Open a specific note (from a widget or reminder) after the lock gate. */
        const val EXTRA_OPEN_NOTE_ID = "extra_open_note_id"
        /** Start a new note (from the widget "+") after the lock gate. */
        const val EXTRA_NEW_NOTE = "extra_new_note"
        /** Start a new note and immediately launch voice dictation after the lock gate. */
        const val EXTRA_VOICE_NOTE = "extra_voice_note"
        /** Long enough to read the banner and react, also after a batch delete. */
        private const val UNDO_BANNER_MS = 7_000L
        private const val STATE_INTENT_HANDLED = "state_intent_handled"
    }
}
