package com.w3ir.notepad.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.text.format.DateFormat
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.w3ir.notepad.R
import com.w3ir.notepad.forAppLocale
import com.w3ir.notepad.databinding.ActivitySettingsBinding
import com.w3ir.notepad.reminder.ReminderScheduler
import com.w3ir.notepad.security.BackupCipher
import com.w3ir.notepad.security.KeystoreNoteCipher
import com.w3ir.notepad.util.AppFont
import com.w3ir.notepad.util.AppTheme
import com.w3ir.notepad.util.AuthHelper
import com.w3ir.notepad.util.AutoBackupManager
import com.w3ir.notepad.util.BackupManager
import com.w3ir.notepad.util.PrefsManager
import com.w3ir.notepad.util.TextUtils
import com.w3ir.notepad.util.ThemeHelper
import com.w3ir.notepad.widget.NoteWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class SettingsViewModel : ViewModel() {
    /** Holds the password across Activity rotation while the SAF file picker is open. */
    var pendingBackupPassword: String? = null
    /** ZIP/JSON export: include private notes as plain text (explicit choice, after auth). */
    var exportIncludePrivate: Boolean = false
    /** Non-null while a long backup encryption/decryption runs (survives rotation). */
    val busyMessageRes = MutableStateFlow<Int?>(null)
    val manualBackupRunning = MutableStateFlow(false)
    private val _toasts = Channel<String>(Channel.BUFFERED)
    val toasts = _toasts.receiveAsFlow()

    fun emitToast(message: String) {
        _toasts.trySend(message)
    }

    fun runBusy(messageRes: Int, block: suspend () -> Unit) {
        viewModelScope.launch {
            busyMessageRes.value = messageRes
            try {
                block()
            } finally {
                busyMessageRes.value = null
            }
        }
    }
}

class SettingsActivity : BaseActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var vm: SettingsViewModel
    private var busyDialog: AlertDialog? = null

    private val exportZipLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            val appRef = app
            val includePrivate = vm.exportIncludePrivate
            vm.runBusy(R.string.saving_status) {
                val backup = withContext(Dispatchers.IO) { appRef.repository.getActiveNotesForBackup() }
                val notes = if (includePrivate) backup.notes else backup.notes.filterNot { it.isLocked }
                val res = withContext(Dispatchers.IO) { BackupManager.exportAllToZip(appRef, uri, notes) }
                val ctx = appRef.forAppLocale()
                vm.emitToast(res.fold({ ctx.getString(R.string.export_zip_done, it) }, { ctx.getString(R.string.export_zip_failed) }))
                val leftOut = backup.notes.size - notes.size
                if (res.isSuccess && leftOut > 0) vm.emitToast(ctx.getString(R.string.export_private_excluded, leftOut))
                if (res.isSuccess && backup.skippedLocked > 0) {
                    vm.emitToast(ctx.resources.getQuantityString(R.plurals.export_skipped_locked, backup.skippedLocked, backup.skippedLocked))
                }
            }
        }

    private val exportJsonLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            val appRef = app
            val includePrivate = vm.exportIncludePrivate
            vm.runBusy(R.string.saving_status) {
                val backup = withContext(Dispatchers.IO) { appRef.repository.getActiveNotesForBackup() }
                val notes = if (includePrivate) backup.notes else backup.notes.filterNot { it.isLocked }
                val res = withContext(Dispatchers.IO) { BackupManager.exportAllToJson(appRef, uri, notes) }
                val ctx = appRef.forAppLocale()
                vm.emitToast(res.fold({ ctx.getString(R.string.export_json_done, it) }, { ctx.getString(R.string.export_json_failed) }))
                val leftOut = backup.notes.size - notes.size
                if (res.isSuccess && leftOut > 0) vm.emitToast(ctx.getString(R.string.export_private_excluded, leftOut))
                if (res.isSuccess && backup.skippedLocked > 0) {
                    vm.emitToast(ctx.resources.getQuantityString(R.plurals.export_skipped_locked, backup.skippedLocked, backup.skippedLocked))
                }
            }
        }

    private val exportEncryptedLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
            val password = vm.pendingBackupPassword
            vm.pendingBackupPassword = null
            if (uri == null) return@registerForActivityResult
            if (password.isNullOrEmpty()) {
                toast(getString(R.string.export_encrypted_failed))
                return@registerForActivityResult
            }
            val appRef = app
            vm.runBusy(R.string.busy_encrypting) {
                val backup = withContext(Dispatchers.IO) { appRef.repository.getActiveNotesForBackup() }
                val res = withContext(Dispatchers.IO) {
                    BackupManager.exportAllEncrypted(appRef, uri, backup.notes, password)
                }
                val ctx = appRef.forAppLocale()
                vm.emitToast(res.fold(
                    { ctx.resources.getQuantityString(R.plurals.export_encrypted_done, it, it) },
                    { ctx.getString(R.string.export_encrypted_failed) }
                ))
                if (res.isSuccess && backup.skippedLocked > 0) {
                    vm.emitToast(ctx.resources.getQuantityString(R.plurals.export_skipped_locked, backup.skippedLocked, backup.skippedLocked))
                }
            }
        }

    private val importBackupLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            uri ?: return@registerForActivityResult
            val appRef = app
            lifecycleScope.launch {
                val mime = contentResolver.getType(uri).orEmpty()
                val isZip = mime.contains("zip") ||
                    uri.toString().endsWith(".zip", ignoreCase = true) ||
                    withContext(Dispatchers.IO) { BackupManager.isZipFile(appRef, uri) }
                if (isZip) {
                    vm.runBusy(R.string.busy_importing) {
                        val res = withContext(Dispatchers.IO) {
                            BackupManager.importFromZip(appRef, uri)
                                .mapCatching { appRef.repository.importNotes(it) }
                                .onSuccess {
                                    ReminderScheduler.rescheduleAll(appRef)
                                    NoteWidgetProvider.refreshAllWidgets(appRef)
                                }
                        }
                        emitImportOutcome(appRef, res)
                    }
                } else {
                    val rawRes = withContext(Dispatchers.IO) { BackupManager.readBackupText(appRef, uri) }
                    rawRes.onFailure { emitImportOutcome(appRef, Result.failure(it)) }.onSuccess { raw ->
                        if (BackupCipher.isEncryptedBackup(raw)) {
                            showEnterBackupPasswordDialog { password ->
                                vm.runBusy(R.string.busy_decrypting) {
                                    val res = withContext(Dispatchers.Default) {
                                        runCatching {
                                            val plain = BackupCipher.decrypt(raw, password)
                                            val notes = BackupManager.parseJsonBackup(plain)
                                            val hasLocked = notes.any { it.isLocked }
                                            withContext(Dispatchers.IO) {
                                                appRef.repository.importNotes(notes).also {
                                                    ReminderScheduler.rescheduleAll(appRef)
                                                    NoteWidgetProvider.refreshAllWidgets(appRef)
                                                } to hasLocked
                                            }
                                        }
                                    }
                                    emitImportOutcome(appRef, res.map { it.first }, importedLocked = res.getOrNull()?.second == true)
                                }
                            }
                        } else {
                            vm.runBusy(R.string.busy_importing) {
                                val res = withContext(Dispatchers.IO) {
                                    runCatching { BackupManager.parseJsonBackup(raw) }
                                        .mapCatching { notes ->
                                            appRef.repository.importNotes(notes).also {
                                                ReminderScheduler.rescheduleAll(appRef)
                                                NoteWidgetProvider.refreshAllWidgets(appRef)
                                            } to notes.any { it.isLocked }
                                        }
                                }
                                emitImportOutcome(appRef, res.map { it.first }, importedLocked = res.getOrNull()?.second == true)
                            }
                        }
                    }
                }
            }
        }

    private val appLockListener = CompoundButton.OnCheckedChangeListener { _, isChecked ->
        onAppLockToggled(isChecked)
    }

    private val autoBackupListener = CompoundButton.OnCheckedChangeListener { _, isChecked ->
        onAutoBackupToggled(isChecked)
    }

    private val autoBackupFolderLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri == null) {
                bindAutoBackup()
                return@registerForActivityResult
            }
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            val granted = runCatching { contentResolver.takePersistableUriPermission(uri, flags) }.isSuccess
            if (!granted) {
                toast(getString(R.string.auto_backup_failed))
                bindAutoBackup()
                return@registerForActivityResult
            }
            showCreateBackupPasswordDialog(
                onCancelled = {
                    runCatching { contentResolver.releasePersistableUriPermission(uri, flags) }
                    bindAutoBackup()
                },
                onConfirmed = { password ->
                    lifecycleScope.launch {
                        val encryptedPw = withContext(Dispatchers.IO) {
                            runCatching { KeystoreNoteCipher().encrypt(password) }.getOrNull()
                        }
                        if (encryptedPw == null) {
                            runCatching { contentResolver.releasePersistableUriPermission(uri, flags) }
                            toast(getString(R.string.auto_backup_failed))
                            bindAutoBackup()
                            return@launch
                        }
                        val oldUri = app.prefs.autoBackupTreeUri
                        if (!oldUri.isNullOrBlank() && oldUri != uri.toString()) {
                            runCatching { contentResolver.releasePersistableUriPermission(oldUri.toUri(), flags) }
                        }
                        app.prefs.autoBackupTreeUri = uri.toString()
                        app.prefs.autoBackupPasswordEnc = encryptedPw
                        app.prefs.lastAutoBackupError = null
                        app.prefs.autoBackupEnabled = true
                        bindAutoBackup()
                        runAutoBackupNow()
                    }
                }
            )
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vm = ViewModelProvider(this)[SettingsViewModel::class.java]
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setScreenContent(binding.root, binding.headerBar)
        bindCurrentValues()
        bindListeners()
        observeAutoBackupStatus()
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_SCROLL_TO_BACKUP, false)) {
            binding.settingsScroll.post { binding.settingsScroll.smoothScrollTo(0, binding.tvBackupHeader.top) }
        }
    }

    override fun onDestroy() {
        runCatching { busyDialog?.dismiss() }
        busyDialog = null
        super.onDestroy()
    }

    private fun bindCurrentValues() {
        when (app.prefs.theme) {
            AppTheme.CLASSIC -> binding.rbThemeClassic.isChecked = true
            AppTheme.LCD -> binding.rbThemeLcd.isChecked = true
            AppTheme.AMOLED -> binding.rbThemeAmoled.isChecked = true
            AppTheme.SYSTEM -> binding.rbThemeSystem.isChecked = true
        }
        when (app.prefs.font) {
            AppFont.PIXEL -> binding.rbFontPixel.isChecked = true
            AppFont.MONOSPACE -> binding.rbFontMono.isChecked = true
            AppFont.SYSTEM -> binding.rbFontSystem.isChecked = true
        }
        val currentSize = app.prefs.fontSizeSp.toInt()
        binding.sbFontSize.progress = (currentSize - 12).coerceIn(0, 14)
        binding.tvFontSizeLabel.text = getString(R.string.settings_font_size_value, currentSize)
        binding.cbShowSoftKeys.isChecked = app.prefs.showSoftKeys
        updateSoftKeyVisibility()
        setAppLockChecked(app.prefs.appLockEnabled)
        bindAppLockTimeout()
        bindPreferAppPin()
        bindAutoBackup()
        binding.btnLanguage.text = currentLanguageLabel()
        bindAbout()
    }

    private fun bindListeners() {
        binding.rgTheme.setOnCheckedChangeListener { _, checkedId ->
            val newTheme = when (checkedId) {
                R.id.rbThemeLcd -> AppTheme.LCD
                R.id.rbThemeAmoled -> AppTheme.AMOLED
                R.id.rbThemeSystem -> AppTheme.SYSTEM
                else -> AppTheme.CLASSIC
            }
            if (newTheme != app.prefs.theme) {
                app.prefs.theme = newTheme
                NoteWidgetProvider.refreshAllWidgets(this)
                recreate()
            }
        }

        binding.rgFont.setOnCheckedChangeListener { _, checkedId ->
            val newFont = when (checkedId) {
                R.id.rbFontPixel -> AppFont.PIXEL
                R.id.rbFontMono -> AppFont.MONOSPACE
                else -> AppFont.SYSTEM
            }
            app.prefs.font = newFont
            ThemeHelper.applyFontToViewTree(binding.root, newFont)
        }

        binding.sbFontSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val size = 12 + progress
                app.prefs.fontSizeSp = size.toFloat()
                binding.tvFontSizeLabel.text = getString(R.string.settings_font_size_value, size)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        binding.cbShowSoftKeys.setOnCheckedChangeListener { _, isChecked ->
            app.prefs.showSoftKeys = isChecked
            updateSoftKeyVisibility()
        }

        binding.btnAppLockTimeout.setOnClickListener { showAppLockTimeoutDialog() }
        binding.btnSetPin.setOnClickListener { changePin() }
        binding.cbPreferAppPin.setOnCheckedChangeListener(preferPinListener)
        binding.btnLanguage.setOnClickListener { showLanguageDialog() }

        binding.btnAutoBackupKeep.setOnClickListener { showAutoBackupKeepDialog() }
        binding.btnAutoBackupNow.setOnClickListener { runAutoBackupNow() }
        binding.btnCheckBackupPassword.setOnClickListener { showCheckBackupPasswordDialog() }
        binding.btnExportZip.setOnClickListener {
            choosePlaintextExportScope {
                app.appLock.allowExternalPickerRoundTrip(this)
                exportZipLauncher.launch(BackupManager.datedFileName(BACKUP_BASE_NAME, "zip"))
            }
        }
        binding.btnExportJson.setOnClickListener {
            choosePlaintextExportScope {
                app.appLock.allowExternalPickerRoundTrip(this)
                exportJsonLauncher.launch(BackupManager.datedFileName(BACKUP_BASE_NAME, "json"))
            }
        }
        binding.btnExportEncrypted.setOnClickListener {
            runAfterPrivateNotesAuth {
                showCreateBackupPasswordDialog { password ->
                    vm.pendingBackupPassword = password
                    app.appLock.allowExternalPickerRoundTrip(this)
                    exportEncryptedLauncher.launch(BackupManager.datedFileName(BACKUP_BASE_NAME, "w3ir"))
                }
            }
        }
        binding.btnImportBackup.setOnClickListener {
            app.appLock.allowExternalPickerRoundTrip(this)
            importBackupLauncher.launch(arrayOf("application/json", "application/zip", "*/*"))
        }
        binding.btnHelp.setOnClickListener { showHelpDialog() }
        binding.btnSettingsBack.setOnClickListener { finish() }
        binding.btnHeaderSettingsBack.setOnClickListener { finish() }
    }

    private fun updateSoftKeyVisibility() {
        val softVis = if (app.prefs.showSoftKeys) View.VISIBLE else View.GONE
        binding.settingsSoftKeyDivider.visibility = softVis
        binding.settingsSoftKeyBar.visibility = softVis
        binding.btnHeaderSettingsBack.visibility = if (app.prefs.showSoftKeys) View.GONE else View.VISIBLE
    }

    // ---- Language ------------------------------------------------------------------------

    private val languageTags: Array<String> get() = resources.getStringArray(R.array.language_tags)

    /** Index into [languageTags] of the chosen app language, or -1 for "system default". */
    private fun selectedLanguageIndex(): Int {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (locales.isEmpty) return -1
        val chosen = locales[0] ?: return -1
        val tags = languageTags
        // Exact tag first (pt-BR), then language only (uk-UA -> uk)
        return tags.indexOfFirst { it.equals(chosen.toLanguageTag(), ignoreCase = true) }
            .takeIf { it >= 0 }
            ?: tags.indexOfFirst { it.substringBefore('-').equals(chosen.language, ignoreCase = true) }
    }

    private fun currentLanguageLabel(): String {
        val idx = selectedLanguageIndex()
        return if (idx < 0) getString(R.string.language_system) else resources.getStringArray(R.array.language_names)[idx]
    }

    private fun showLanguageDialog() {
        val labels = arrayOf(getString(R.string.language_system)) + resources.getStringArray(R.array.language_names)
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_language)
            .setSingleChoiceItems(labels, selectedLanguageIndex() + 1) { dialog, which ->
                dialog.dismiss()
                val locales = if (which == 0) LocaleListCompat.getEmptyLocaleList()
                else LocaleListCompat.forLanguageTags(languageTags[which - 1])
                // AppCompat stores the choice (API < 33 via AppLocalesMetadataHolderService,
                // API 33+ via LocaleManager) and recreates the activities in the new language.
                AppCompatDelegate.setApplicationLocales(locales)
                NoteWidgetProvider.refreshAllWidgets(this)
            }
            .show()
    }

    /** Turning the app lock on or off both require proving identity. */
    private fun onAppLockToggled(enable: Boolean) {
        if (enable && !AuthHelper.isAvailable(this, app.prefs)) {
            setAppLockChecked(false)
            Toast.makeText(this, R.string.lock_requires_auth, Toast.LENGTH_LONG).show()
            return
        }
        AuthHelper.authenticate(
            activity = this,
            prefs = app.prefs,
            onSuccess = {
                app.prefs.appLockEnabled = enable
                app.appLock.markUnlocked()
                bindAppLockTimeout()
                updateSecureFlag(requiresUnlock())
                // The widget hides note text while the app lock is on: redraw it right away
                NoteWidgetProvider.refreshAllWidgets(this)
            },
            onCancel = { setAppLockChecked(!enable) }
        )
    }

    private val preferPinListener = CompoundButton.OnCheckedChangeListener { _, isChecked ->
        // Switching the authentication method requires passing the current one
        AuthHelper.authenticate(
            activity = this,
            prefs = app.prefs,
            onSuccess = { app.prefs.preferAppPin = isChecked },
            onCancel = { bindPreferAppPin() }
        )
    }

    /** "Use the app PIN" makes sense only once a PIN exists. */
    private fun bindPreferAppPin() {
        binding.cbPreferAppPin.setOnCheckedChangeListener(null)
        binding.cbPreferAppPin.isEnabled = app.prefs.hasPin()
        binding.cbPreferAppPin.isChecked = app.prefs.preferAppPin
        binding.cbPreferAppPin.setOnCheckedChangeListener(preferPinListener)
    }

    private fun setAppLockChecked(checked: Boolean) {
        binding.cbAppLock.setOnCheckedChangeListener(null)
        binding.cbAppLock.isChecked = checked
        binding.cbAppLock.setOnCheckedChangeListener(appLockListener)
    }

    /** Changing or removing an existing PIN first requires authentication. */
    private fun changePin() {
        lifecycleScope.launch {
            val hasLocked = withContext(Dispatchers.IO) { app.repository.hasAnyLockedNotes() }
            val locksInUse = hasLocked || app.prefs.appLockEnabled
            val showDialog = {
                AuthHelper.showSetPinDialog(this@SettingsActivity, app.prefs, locksInUse) { bindPreferAppPin() }
            }
            if (app.prefs.hasPin()) {
                AuthHelper.authenticate(this@SettingsActivity, app.prefs, onSuccess = showDialog)
            } else {
                showDialog()
            }
        }
    }

    private fun bindAppLockTimeout() {
        val options = PrefsManager.LOCK_TIMEOUT_OPTIONS
        val labels = resources.getStringArray(R.array.app_lock_timeout_labels)
        val idx = options.indexOf(app.prefs.appLockTimeoutSec).coerceIn(0, labels.lastIndex)
        binding.btnAppLockTimeout.isEnabled = app.prefs.appLockEnabled
        binding.btnAppLockTimeout.text = getString(R.string.settings_app_lock_timeout_value, labels[idx])
    }

    private fun showAppLockTimeoutDialog() {
        val options = PrefsManager.LOCK_TIMEOUT_OPTIONS
        val labels = resources.getStringArray(R.array.app_lock_timeout_labels)
        val currentIdx = options.indexOf(app.prefs.appLockTimeoutSec).coerceIn(0, labels.lastIndex)
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_app_lock_timeout)
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                app.prefs.appLockTimeoutSec = options[which]
                bindAppLockTimeout()
                dialog.dismiss()
            }
            .show()
    }

    private fun emitImportOutcome(
        appRef: com.w3ir.notepad.W3irApp,
        res: Result<com.w3ir.notepad.data.ImportResult>,
        importedLocked: Boolean = false
    ) {
        val ctx = appRef.forAppLocale()
        res.onSuccess { r ->
            vm.emitToast(ctx.getString(R.string.import_backup_done, r.imported, r.duplicates))
            if (importedLocked && r.imported > 0 && !AuthHelper.isAvailable(appRef, appRef.prefs)) {
                vm.emitToast(ctx.getString(R.string.import_locked_no_auth))
            }
        }.onFailure { e ->
            vm.emitToast(
                when (e) {
                    is BackupManager.TooLargeException -> ctx.getString(R.string.import_too_large, e.limitMb)
                    is BackupCipher.WrongPasswordException -> ctx.getString(R.string.import_wrong_password)
                    else -> ctx.getString(R.string.import_backup_failed)
                }
            )
        }
    }

    /** Background auto-backups, rotation-surviving busy dialogs, and completion toasts. */
    private fun observeAutoBackupStatus() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { AutoBackupManager.runs.collect { bindAutoBackup() } }
                launch { vm.manualBackupRunning.collect { bindAutoBackup() } }
                launch { vm.toasts.collect { toast(it) } }
                launch {
                    vm.busyMessageRes.collect { msgRes ->
                        runCatching { busyDialog?.dismiss() }
                        busyDialog = if (msgRes != null) createBusyDialog(msgRes).also { it.show() } else null
                    }
                }
            }
        }
    }

    private fun bindAutoBackup() {
        val enabled = app.prefs.autoBackupEnabled
        binding.cbAutoBackup.setOnCheckedChangeListener(null)
        binding.cbAutoBackup.isChecked = enabled
        binding.cbAutoBackup.setOnCheckedChangeListener(autoBackupListener)

        binding.btnAutoBackupKeep.isEnabled = enabled
        binding.btnAutoBackupNow.isEnabled = enabled && !vm.manualBackupRunning.value
        binding.btnCheckBackupPassword.isEnabled = enabled
        // While auto-backup is off these three can do nothing: hide them instead of greying out
        val autoButtons = if (enabled) View.VISIBLE else View.GONE
        binding.btnAutoBackupKeep.visibility = autoButtons
        binding.btnAutoBackupNow.visibility = autoButtons
        binding.btnCheckBackupPassword.visibility = autoButtons
        binding.btnAutoBackupKeep.text = getString(R.string.settings_auto_backup_keep_value, app.prefs.autoBackupKeepCount)

        if (enabled) {
            val failure = AutoBackupManager.Failure.fromKey(app.prefs.lastAutoBackupError)
            binding.tvAutoBackupStatus.visibility = View.VISIBLE
            if (failure != null) {
                binding.tvAutoBackupStatus.setTextColor(ContextCompat.getColor(this, R.color.label_red))
                binding.tvAutoBackupStatus.text = getString(R.string.auto_backup_error_status, getString(failure.messageRes))
            } else {
                val folder = app.prefs.autoBackupTreeUri?.let { AutoBackupManager.folderDisplayName(it.toUri()) }.orEmpty()
                val lastAt = app.prefs.lastAutoBackupAt
                val appLocale = AppCompatDelegate.getApplicationLocales()[0] ?: Locale.getDefault()
                val timeStr = if (lastAt > 0L) {
                    TextUtils.formatTimestamp(lastAt, is24Hour = DateFormat.is24HourFormat(this), locale = appLocale)
                } else "—"
                binding.tvAutoBackupStatus.setTextColor(ThemeHelper.resolveColor(this, R.attr.w3irTextSecondary))
                binding.tvAutoBackupStatus.text = getString(R.string.auto_backup_status, folder, timeStr)
            }
        } else {
            binding.tvAutoBackupStatus.visibility = View.GONE
        }
    }

    private fun onAutoBackupToggled(enable: Boolean) {
        if (!enable) {
            val oldUri = app.prefs.autoBackupTreeUri
            if (!oldUri.isNullOrBlank()) {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                runCatching { contentResolver.releasePersistableUriPermission(oldUri.toUri(), flags) }
            }
            app.prefs.clearAutoBackup()
            bindAutoBackup()
            return
        }
        // Cancelling the prompt must un-tick the checkbox, or the next tap would mean "turn off"
        runAfterPrivateNotesAuth(onCancel = { bindAutoBackup() }) {
            app.appLock.allowExternalPickerRoundTrip(this)
            autoBackupFolderLauncher.launch(null)
        }
    }

    private fun showAutoBackupKeepDialog() {
        val options = PrefsManager.AUTO_BACKUP_KEEP_OPTIONS
        val labels = options.map { it.toString() }.toTypedArray()
        val currentIdx = options.indexOf(app.prefs.autoBackupKeepCount).coerceIn(0, options.lastIndex)
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_auto_backup_keep)
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                app.prefs.autoBackupKeepCount = options[which]
                bindAutoBackup()
                dialog.dismiss()
            }
            .show()
    }

    private fun runAutoBackupNow() {
        if (vm.manualBackupRunning.value) return
        vm.manualBackupRunning.value = true
        val appRef = app
        vm.runBusy(R.string.busy_encrypting) {
            val res = try {
                withContext(Dispatchers.IO) { AutoBackupManager.runIfDue(appRef, force = true) }
            } finally {
                vm.manualBackupRunning.value = false
            }
            val ctx = appRef.forAppLocale()
            res.fold(
                onSuccess = { outcome ->
                    vm.emitToast(ctx.resources.getQuantityString(R.plurals.export_encrypted_done, outcome.count, outcome.count))
                    if (outcome.skippedLocked > 0) {
                        vm.emitToast(ctx.resources.getQuantityString(R.plurals.export_skipped_locked, outcome.skippedLocked, outcome.skippedLocked))
                    }
                },
                onFailure = { e ->
                    val reason = ctx.getString(AutoBackupManager.classify(e).messageRes)
                    vm.emitToast(ctx.getString(R.string.auto_backup_error_status, reason))
                }
            )
        }
    }

    /**
     * Password + confirmation in one dialog. A too-short or mismatching password is shown under the
     * field and the dialog stays open, so nothing has to be typed again.
     */
    private fun showCreateBackupPasswordDialog(
        onCancelled: () -> Unit = {},
        onConfirmed: (String) -> Unit
    ) {
        val password = passwordInput(getString(R.string.backup_password_hint_new))
        val confirm = passwordInput(getString(R.string.backup_password_confirm_title))
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(password)
            addView(confirm)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.backup_password_title)
            .setMessage(R.string.backup_password_warning)
            .setView(fields)
            .setPositiveButton(android.R.string.ok, null) // set below: must not auto-dismiss
            .setNegativeButton(android.R.string.cancel) { _, _ -> onCancelled() }
            .setOnCancelListener { onCancelled() }
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val pw = password.text.toString()
                when {
                    pw.length < BackupCipher.MIN_PASSWORD_LENGTH -> {
                        password.error = getString(R.string.backup_password_too_short)
                        password.requestFocus()
                    }
                    confirm.text.toString() != pw -> {
                        confirm.error = getString(R.string.backup_password_mismatch)
                        confirm.requestFocus()
                    }
                    else -> {
                        dialog.dismiss()
                        onConfirmed(pw)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun showEnterBackupPasswordDialog(onEntered: (String) -> Unit) {
        val input = passwordInput(getString(R.string.backup_password_hint))
        AlertDialog.Builder(this)
            .setTitle(R.string.import_password_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val pw = input.text.toString()
                if (pw.isNotEmpty()) onEntered(pw)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun passwordInput(hintText: String) = EditText(this).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        hint = hintText
        val h = ThemeHelper.dp(this@SettingsActivity, 20)
        val v = ThemeHelper.dp(this@SettingsActivity, 12)
        setPadding(h, v, h, v)
    }

    /**
     * ZIP and JSON are plain text. Private notes are left out unless the user explicitly includes
     * them (and then confirms identity); the encrypted .w3ir backup is the way to move them.
     */
    private fun choosePlaintextExportScope(launch: () -> Unit) {
        lifecycleScope.launch {
            val hasPrivate = withContext(Dispatchers.IO) { app.repository.hasLockedNotes() }
            if (!hasPrivate) {
                vm.exportIncludePrivate = false
                launch()
                return@launch
            }
            AlertDialog.Builder(this@SettingsActivity)
                .setTitle(R.string.export_private_title)
                .setMessage(R.string.export_private_message)
                .setPositiveButton(R.string.export_private_skip) { _, _ ->
                    vm.exportIncludePrivate = false
                    launch()
                }
                .setNeutralButton(R.string.export_private_include) { _, _ ->
                    runAfterPrivateNotesAuth {
                        vm.exportIncludePrivate = true
                        launch()
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun showCheckBackupPasswordDialog() {
        val input = passwordInput(getString(R.string.backup_password_hint))
        AlertDialog.Builder(this)
            .setTitle(R.string.action_check_backup_password)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val typed = input.text.toString()
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { AutoBackupManager.checkPassword(app, typed) }
                    val message = when (result) {
                        AutoBackupManager.PasswordCheck.MATCH -> getString(R.string.backup_password_check_ok)
                        AutoBackupManager.PasswordCheck.MISMATCH -> getString(R.string.backup_password_check_wrong)
                        AutoBackupManager.PasswordCheck.UNREADABLE ->
                            getString(R.string.auto_backup_err_password).replaceFirstChar { it.titlecase(Locale.getDefault()) }
                    }
                    Toast.makeText(this@SettingsActivity, message, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---- About -----------------------------------------------------------------------------

    private fun bindAbout() {
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        binding.tvAboutVersion.text = getString(R.string.about_version, version)
        binding.btnFontLicense.setOnClickListener { showFontLicense() }
        binding.btnAppBookVoices.setOnClickListener { openStorePage(BOOKVOICES_PACKAGE) }
    }

    private fun showFontLicense() {
        val text = resources.openRawResource(R.raw.pixelify_sans_ofl).bufferedReader().use { it.readText() }
        AlertDialog.Builder(this)
            .setTitle(R.string.about_font_license)
            .setMessage(text)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /**
     * Opens the app's Google Play page (or the web page when there is no Play Store). Nothing is
     * loaded in advance: the list is static and W3ir has no internet permission.
     */
    private fun openStorePage(packageId: String) {
        val market = Intent(Intent.ACTION_VIEW, "market://details?id=$packageId".toUri())
        val web = Intent(Intent.ACTION_VIEW, "https://play.google.com/store/apps/details?id=$packageId".toUri())
        if (runCatching { startActivity(market) }.isFailure) {
            runCatching { startActivity(web) }.onFailure { toast(getString(R.string.open_link_failed)) }
        }
    }

    /** Each "Heading: text" paragraph gets its heading in bold on its own line. */
    private fun showHelpDialog() {
        val help = SpannableStringBuilder()
        TextUtils.helpSections(getString(R.string.help_content)).forEachIndexed { index, (heading, body) ->
            if (index > 0) help.append("\n\n")
            if (heading.isNotEmpty()) {
                val start = help.length
                help.append(heading)
                help.setSpan(StyleSpan(Typeface.BOLD), start, help.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                help.setSpan(RelativeSizeSpan(1.08f), start, help.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                help.append("\n")
            }
            // The text used to follow "Heading:" in lower case; on its own line it starts a sentence
            help.append(if (heading.isNotEmpty()) body.replaceFirstChar { it.titlecase(Locale.getDefault()) } else body)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.action_help)
            .setMessage(help)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_SCROLL_TO_BACKUP = "scroll_to_backup"

        private const val BACKUP_BASE_NAME = "w3ir_notes"
        /** Other apps by the author shown in About (offline, no ads; add SoundFlow once it is public). */
        private const val BOOKVOICES_PACKAGE = "app.bookvoices"
    }
}
