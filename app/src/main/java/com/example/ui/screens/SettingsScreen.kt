package com.example.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.example.R
import com.example.domain.models.CustomField
import com.example.domain.models.VaultEntry
import com.example.ui.VaultViewModel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

fun getFileName(context: Context, uri: Uri): String {
    var result: String? = null
    if (uri.scheme == "content") {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index != -1) result = cursor.getString(index)
            }
        }
    }
    if (result == null) {
        result = uri.path
        val cut = result?.lastIndexOf('/') ?: -1
        if (cut != -1) result = result?.substring(cut + 1)
    }
    return result ?: "Unknown file"
}

/**
 * The export format the user picked. Saved with the screen state: the file picker's result can
 * arrive after the screen was recreated (rotation, or the process was killed meanwhile).
 */
@Composable
fun rememberExportFormat(): MutableState<String> = rememberSaveable { mutableStateOf("vpex") }

/** A TXT export is a readable copy, not a backup: its default name says so. */
private const val TXT_EXPORT_FILE_NAME = "vaultpass_export.txt"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: VaultViewModel, navController: NavController) {
    val isBiometricEnabled by viewModel.settingsRepository.isBiometricEnabled.collectAsStateWithLifecycle(initialValue = false)
    val hidePasswords by viewModel.settingsRepository.hidePasswordsByDefault.collectAsStateWithLifecycle(initialValue = true)
    val disableScreenshots by viewModel.settingsRepository.disableScreenshots.collectAsStateWithLifecycle(initialValue = true)
    
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    
    val isImporting by viewModel.isImporting.collectAsStateWithLifecycle()
    val themeMode by viewModel.settingsRepository.themeMode.collectAsStateWithLifecycle(initialValue = 0)
    val accentColorName by viewModel.settingsRepository.accentColor.collectAsStateWithLifecycle(initialValue = "BLUE")
    val fontSizeName by viewModel.settingsRepository.fontSize.collectAsStateWithLifecycle(initialValue = "DEFAULT")
    val currentAccent = try { com.example.ui.theme.AccentColor.valueOf(accentColorName) } catch (e: Exception) { com.example.ui.theme.AccentColor.BLUE }
    val currentFontSize = com.example.ui.theme.FontSize.fromName(fontSizeName)
    // Saveable: stays open when the phone rotates.
    var showAppearanceDialog by rememberSaveable { mutableStateOf(false) }
    var isBiometricEnabling by remember { mutableStateOf(false) }

    var autoLockExpanded by remember { mutableStateOf(false) }
    val autoLockTimer by viewModel.settingsRepository.autoLockTimer.collectAsStateWithLifecycle(initialValue = 60000L)
    val autoLockOptions = mapOf(
        0L to stringResource(R.string.settings_auto_lock_immediately),
        30000L to stringResource(R.string.settings_auto_lock_30s),
        60000L to stringResource(R.string.settings_auto_lock_1m),
        300000L to stringResource(R.string.settings_auto_lock_5m),
        900000L to stringResource(R.string.settings_auto_lock_15m),
        -1L to stringResource(R.string.settings_auto_lock_never)
    )
    
    var previewEntries by remember { mutableStateOf<List<VaultEntry>?>(null) }
    var invalidCount by remember { mutableStateOf(0) }
    
    var showExportPasswordDialog by remember { mutableStateOf(false) }
    // The password lives in the view model (never in saved state) and is cleared after each attempt.
    val exportPassword by viewModel.exportPassword.collectAsStateWithLifecycle()
    var showExportFormatDialog by remember { mutableStateOf(false) }
    // Entries a TXT export can't hold exactly; non-null while the warning is shown.
    var txtInexactCount by remember { mutableStateOf<Int?>(null) }
    // An export result with something to add (entries left out, file not checked): a toast shows two lines at most.
    var exportNotice by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingExportFormat by rememberExportFormat()
    
    var showImportPasswordDialog by remember { mutableStateOf(false) }
    var importPassword by remember { mutableStateOf("") }
    var pendingImportBytes by remember { mutableStateOf<ByteArray?>(null) }
    var isDecryptingBackup by remember { mutableStateOf(false) }

    // Appearance choices apply on tap: one write each. A failed write (storage full) keeps the old value
    // instead of crashing the app.
    fun saveAppearance(write: suspend () -> Unit) {
        scope.launch {
            try {
                write()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (com.example.BuildConfig.DEBUG) Log.e("VaultPass", "Saving an appearance setting failed", e)
                Toast.makeText(context, R.string.appearance_save_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Parsed off the main thread: a large export took long enough to freeze the screen.
    suspend fun processDecodedImport(jsonString: String) {
        try {
            val (validEntries, localInvalidCount) = withContext(Dispatchers.Default) { viewModel.decodeImportPayload(jsonString) }
            previewEntries = validEntries
            invalidCount = localInvalidCount
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            // A backup within the size limit can still unpack to more than the phone can parse at once.
            Toast.makeText(context, R.string.import_file_too_large, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(context, "Import parsing failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }
    
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri: Uri? ->
        viewModel.setPerformingSystemOperation(false)
        if (uri != null && !viewModel.isUnlocked.value) {
            // The picker stayed open past its grace period and the vault locked (F27).
            viewModel.clearExportPassword()
            Toast.makeText(context, R.string.picker_vault_locked, Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        if (com.example.BuildConfig.DEBUG) Log.d("VaultPass", "Export launcher returned URI: $uri")
        if (uri == null) {
            // The picker was cancelled: that attempt is over too.
            viewModel.clearExportPassword()
        }
        uri?.let {
            scope.launch {
                // Never deletes a file the user picked to overwrite, nor a finished export (see
                // ExportWriter). The password is cleared whatever happens.
                val report = viewModel.exportTo(com.example.ui.SafExportDocument(context.contentResolver, it), pendingExportFormat)
                when (val outcome = report.outcome) {
                    is com.example.ui.ExportOutcome.Written -> {
                        val fileName = outcome.fileName
                            ?: try { getFileName(context, uri) } catch (e: Exception) { "Unknown file" }
                        if (com.example.BuildConfig.DEBUG) Log.d("VaultPass", "Secure export successful to file: $fileName")
                        val skipped = report.skippedEntries
                        val notes = listOfNotNull(
                            if (skipped > 0) "$skipped unreadable ${if (skipped == 1) "entry was" else "entries were"} left out." else null,
                            if (outcome.checked) null else context.getString(R.string.export_not_checked)
                        )
                        // Only the .vpex file is encrypted; TXT and JSON are readable copies.
                        val done = if (pendingExportFormat == "vpex") "Secure export completed" else "Export completed"
                        if (notes.isEmpty()) {
                            Toast.makeText(context, "$done\nSaved to: $fileName", Toast.LENGTH_LONG).show()
                        } else {
                            exportNotice = done to "Saved to: $fileName\n\n" + notes.joinToString("\n")
                        }
                    }
                    is com.example.ui.ExportOutcome.Failed -> {
                        if (com.example.BuildConfig.DEBUG) Log.e("VaultPass", "Exception during export data generation/write", outcome.error)
                        val message = if (outcome.mayBeIncomplete) {
                            "Export failed: ${outcome.error.message}\nThe file may be incomplete."
                        } else {
                            "Export failed: ${outcome.error.message}"
                        }
                        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }
    
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        viewModel.setPerformingSystemOperation(false)
        if (uri != null && !viewModel.isUnlocked.value) {
            Toast.makeText(context, R.string.picker_vault_locked, Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        if (com.example.BuildConfig.DEBUG) Log.d("VaultPass", "Import launcher returned URI: $uri")
        uri?.let {
            scope.launch {
                try {
                    // Read up to a limit and sorted out before anything is asked: a file that is no export
                    // (empty, a photo) used to get a backup-password prompt, and a huge one ran out of memory.
                    val importFile = withContext(Dispatchers.IO) {
                        // A file that can't be opened is reported as such (below), not as too large.
                        val stream = context.contentResolver.openInputStream(it) ?: throw java.io.IOException("the file could not be opened")
                        val text = stream.use { input -> com.example.domain.exportimport.ImportFile.readText(input) }
                        text?.let { content -> com.example.domain.exportimport.ImportFile.classify(content) }
                    }
                    when (importFile) {
                        null -> Toast.makeText(context, R.string.import_file_too_large, Toast.LENGTH_LONG).show()
                        is com.example.domain.exportimport.ImportFile.Plain -> processDecodedImport(importFile.text)
                        is com.example.domain.exportimport.ImportFile.Encrypted -> {
                            pendingImportBytes = importFile.bytes
                            showImportPasswordDialog = true
                        }
                        com.example.domain.exportimport.ImportFile.Unrecognized ->
                            Toast.makeText(context, "Invalid backup file format", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: OutOfMemoryError) {
                    Toast.makeText(context, R.string.import_file_too_large, Toast.LENGTH_LONG).show()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (com.example.BuildConfig.DEBUG) Log.e("VaultPass", "Exception during import parsing", e)
                    Toast.makeText(context, "Import failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    
    // Opens the system file picker for an export; if it can't open, the attempt is over.
    fun launchExportPicker(fileName: String) {
        try {
            viewModel.setPerformingSystemOperation(true)
            exportLauncher.launch(fileName)
        } catch (e: Exception) {
            viewModel.setPerformingSystemOperation(false)
        }
    }

    // The one path for a format chosen in the export dialog (its row or its radio button).
    fun chooseExportFormat(formatKey: String) {
        pendingExportFormat = formatKey
        showExportFormatDialog = false
        when (formatKey) {
            "vpex" -> showExportPasswordDialog = true
            // F9: warn before the file exists if some entries won't come back exactly.
            "txt" -> scope.launch {
                val inexact = try {
                    viewModel.txtExportInexactCount()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    0
                }
                if (inexact > 0) txtInexactCount = inexact else launchExportPicker(TXT_EXPORT_FILE_NAME)
            }
            else -> launchExportPicker("vaultpass_backup.$formatKey")
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        txtInexactCount?.let { count ->
            AlertDialog(
                onDismissRequest = { txtInexactCount = null },
                title = { Text(stringResource(R.string.txt_export_inexact_title)) },
                text = { Text(pluralStringResource(R.plurals.txt_export_inexact_message, count, count)) },
                confirmButton = {
                    TextButton(onClick = {
                        txtInexactCount = null
                        launchExportPicker(TXT_EXPORT_FILE_NAME)
                    }) { Text(stringResource(R.string.txt_export_inexact_confirm)) }
                },
                dismissButton = {
                    TextButton(onClick = { txtInexactCount = null }) { Text(stringResource(R.string.common_cancel)) }
                }
            )
        }
        if (showExportFormatDialog) {
            AlertDialog(
                onDismissRequest = { showExportFormatDialog = false },
                title = { Text(stringResource(R.string.settings_choose_export_format)) },
                text = {
                    val formats = listOf(
                        "txt" to stringResource(R.string.settings_export_txt),
                        "json" to stringResource(R.string.settings_export_json),
                        "vpex" to stringResource(R.string.settings_export_vpex)
                    )
                    Column {
                        formats.forEach { (formatKey, label) ->
                            val isSelected = (pendingExportFormat == formatKey)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp)
                                    .background(
                                        color = if (isSelected) MaterialTheme.colorScheme.surfaceVariant else androidx.compose.ui.graphics.Color.Transparent,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .clickable { chooseExportFormat(formatKey) }
                                    .padding(vertical = 12.dp, horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { chooseExportFormat(formatKey) }
                                )
                                Spacer(modifier = Modifier.width(16.dp))
                                Text(label, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { showExportFormatDialog = false }) { Text(stringResource(R.string.common_cancel)) }
                }
            )
        }

        if (showExportPasswordDialog) {
            // However the dialog goes (closed, navigation, the screen recreated on rotation), the
            // password goes with it, unless the file picker was opened for it.
            DisposableEffect(Unit) {
                onDispose { viewModel.onExportPasswordDialogGone() }
            }
            ExportPasswordDialog(
                password = exportPassword,
                onPasswordChange = { viewModel.setExportPassword(it) },
                onExport = { confirmation ->
                    // The live values: the dialog's may be a frame old, and Done and a tap can both arrive.
                    val password = viewModel.exportPassword.value
                    if (showExportPasswordDialog && password.length >= com.example.ui.EXPORT_PASSWORD_MIN_LENGTH && password == confirmation) {
                        // Before the dialog goes: the password must wait for the picker.
                        viewModel.onExportPickerLaunched()
                        showExportPasswordDialog = false
                        try {
                            viewModel.setPerformingSystemOperation(true)
                            exportLauncher.launch("vaultpass_backup.vpex")
                        } catch (e: Exception) {
                            viewModel.setPerformingSystemOperation(false)
                            viewModel.clearExportPassword()
                            Toast.makeText(context, "Launch failed: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                },
                onDismiss = { showExportPasswordDialog = false; viewModel.clearExportPassword() }
            )
        }

        if (showImportPasswordDialog) {
            // F26: however the dialog closes, the password and the file go with it.
            val closeImportDialog = { showImportPasswordDialog = false; importPassword = ""; pendingImportBytes = null }
            ImportPasswordDialog(
                password = importPassword,
                onPasswordChange = { importPassword = it },
                isDecrypting = isDecryptingBackup,
                onUnlock = {
                    val bytes = pendingImportBytes
                    // Also checked here: a second click can arrive before the button shows as disabled.
                    if (!isDecryptingBackup && importPassword.isNotEmpty() && bytes != null) {
                        // F13: decrypted off the main thread (a v2 backup takes a moment).
                        isDecryptingBackup = true
                        scope.launch {
                            val jsonString = try {
                                viewModel.decryptBackup(bytes, importPassword)
                            } finally {
                                isDecryptingBackup = false
                            }
                            if (jsonString != null) {
                                closeImportDialog()
                                processDecodedImport(jsonString)
                            } else {
                                Toast.makeText(context, "Incorrect password or corrupted backup", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                },
                // The live flag: a back press can come in the same frame as Unlock.
                onDismiss = { if (!isDecryptingBackup) closeImportDialog() }
            )
        }

        // A lock closes both password dialogs, with what was typed in them (F26).
        LaunchedEffect(Unit) {
            viewModel.lockEpochs.drop(1).collect {
                showExportPasswordDialog = false
                showImportPasswordDialog = false
                importPassword = ""
                pendingImportBytes = null
            }
        }

        exportNotice?.let { (title, text) ->
            AlertDialog(
                onDismissRequest = { exportNotice = null },
                title = { Text(title) },
                text = { Text(text) },
                confirmButton = {
                    TextButton(onClick = { exportNotice = null }) { Text(stringResource(R.string.common_close)) }
                }
            )
        }
        
        if (isImporting) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.settings_importing)) },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.width(16.dp))
                        Text("Importing entries safely in the background...")
                    }
                },
                confirmButton = {}
            )
        }
        
        if (previewEntries != null) {
            AlertDialog(
                onDismissRequest = { previewEntries = null },
                title = { Text("Import Preview") },
                text = {
                    val total = previewEntries!!.size + invalidCount
                    Text("Found $total entries.\nValid entries: ${previewEntries!!.size}\nInvalid entries: $invalidCount\n\nProceed with import?")
                },
                confirmButton = {
                    TextButton(onClick = {
                        val toImport = previewEntries!!
                        previewEntries = null
                        scope.launch {
                            try {
                                viewModel.setImporting(true)
                                viewModel.addEntries(toImport)
                                if (com.example.BuildConfig.DEBUG) Log.d("VaultPass", "Successfully imported ${toImport.size} entries")
                                Toast.makeText(context, "Successfully imported ${toImport.size} entries", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                if (com.example.BuildConfig.DEBUG) Log.e("VaultPass", "Exception during database import", e)
                                Toast.makeText(context, "Failed to import entries: ${e.message}", Toast.LENGTH_SHORT).show()
                            } finally {
                                viewModel.setImporting(false)
                            }
                        }
                    }) {
                        Text("Confirm")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { previewEntries = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            )
        }
        

        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = androidx.lifecycle.compose.dropUnlessResumed { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(Icons.Default.Settings, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                // Intro Text
                Column {
                    Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Manage your vault preferences and security configurations.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                // Appearance
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_appearance), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha=0.1f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            SettingsRow(
                                title = stringResource(R.string.settings_appearance),
                                subtitle = stringResource(
                                    R.string.settings_appearance_summary,
                                    themeModeLabel(themeMode),
                                    currentAccent.title,
                                    currentFontSize.title
                                ),
                                icon = Icons.Default.Palette,
                                iconColor = MaterialTheme.colorScheme.primary,
                                iconBgColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f),
                                trailingContent = { Icon(Icons.Default.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = null) },
                                onClick = { showAppearanceDialog = true }
                            )
                            if (showAppearanceDialog) {
                                AppearanceDialog(
                                    themeMode = themeMode,
                                    accentColor = currentAccent,
                                    fontSize = currentFontSize,
                                    onThemeModeChange = { mode -> saveAppearance { viewModel.settingsRepository.setThemeMode(mode) } },
                                    onAccentColorChange = { accent -> saveAppearance { viewModel.settingsRepository.setAccentColor(accent.name) } },
                                    onFontSizeChange = { size -> saveAppearance { viewModel.settingsRepository.setFontSize(size.name) } },
                                    onDismiss = { showAppearanceDialog = false }
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                            SettingsRow(
                                title = stringResource(R.string.settings_hide_passwords),
                                subtitle = stringResource(R.string.settings_hide_passwords_subtitle),
                                icon = Icons.Default.VisibilityOff,
                                iconColor = MaterialTheme.colorScheme.secondary,
                                iconBgColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.2f),
                                trailingContent = { 
                                    Switch(checked = hidePasswords, onCheckedChange = { scope.launch { viewModel.settingsRepository.setHidePasswordsByDefault(it) } }) 
                                }
                            )
                        }
                    }
                }

                // Security
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_security), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha=0.1f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            SettingsRow(
                                title = stringResource(R.string.settings_biometric_unlock),
                                subtitle = stringResource(R.string.settings_biometric_subtitle),
                                icon = Icons.Default.Fingerprint,
                                iconColor = MaterialTheme.colorScheme.primary,
                                iconBgColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f),
                                trailingContent = { 
                                    Switch(
                                        checked = isBiometricEnabled || isBiometricEnabling, 
                                        onCheckedChange = { isEnabled -> 
                                            if (isEnabled) {
                                                val biometricManager = androidx.biometric.BiometricManager.from(context)
                                                val canAuth = biometricManager.canAuthenticate(
                                                    androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
                                                )
                                                when (canAuth) {
                                                    androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS -> { /* proceed */ }
                                                    androidx.biometric.BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> {
                                                        android.widget.Toast.makeText(context, "This device does not have biometric hardware", android.widget.Toast.LENGTH_LONG).show()
                                                        return@Switch
                                                    }
                                                    androidx.biometric.BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> {
                                                        android.widget.Toast.makeText(context, "No biometrics enrolled. Please add a fingerprint or face in device Settings", android.widget.Toast.LENGTH_LONG).show()
                                                        return@Switch
                                                    }
                                                    else -> {
                                                        android.widget.Toast.makeText(context, "Biometric authentication is not available", android.widget.Toast.LENGTH_LONG).show()
                                                        return@Switch
                                                    }
                                                }

                                                isBiometricEnabling = true

                                                val fragmentActivity = context as? androidx.fragment.app.FragmentActivity
                                                if (fragmentActivity == null) {
                                                    isBiometricEnabling = false
                                                    android.widget.Toast.makeText(context, "Cannot show biometric prompt on this device", android.widget.Toast.LENGTH_SHORT).show()
                                                    return@Switch
                                                }
                                                try {
                                                    val cipher = viewModel.prepareBiometricEnrollment()
                                                    if (cipher == null) {
                                                        isBiometricEnabling = false
                                                        android.widget.Toast.makeText(context, "Failed to initialize biometric encryption", android.widget.Toast.LENGTH_SHORT).show()
                                                        return@Switch
                                                    }
                                                    
                                                    val executor = androidx.core.content.ContextCompat.getMainExecutor(context)
                                                    val promptInfo = androidx.biometric.BiometricPrompt.PromptInfo.Builder()
                                                        .setTitle("Enable Biometric Unlock")
                                                        .setSubtitle("Authenticate to secure your vault")
                                                        .setNegativeButtonText("Cancel")
                                                        .build()
                                                        
                                                    val biometricPrompt = androidx.biometric.BiometricPrompt(fragmentActivity, executor,
                                                        object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                                                            override fun onAuthenticationSucceeded(result: androidx.biometric.BiometricPrompt.AuthenticationResult) {
                                                                super.onAuthenticationSucceeded(result)
                                                                scope.launch(kotlinx.coroutines.Dispatchers.Default) {
                                                                    try {
                                                                        val authCipher = result.cryptoObject?.cipher ?: throw IllegalStateException("Cipher null")
                                                                        if (!viewModel.completeBiometricEnrollment(authCipher)) throw IllegalStateException("Vault is locked")
                                                                        withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                                            isBiometricEnabling = false
                                                                        }
                                                                    } catch (e: Exception) {
                                                                        if (com.example.BuildConfig.DEBUG) e.printStackTrace()
                                                                        withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                                            isBiometricEnabling = false
                                                                            android.widget.Toast.makeText(context, "Encryption failed: ${e.message ?: e.toString()}", android.widget.Toast.LENGTH_LONG).show()
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                            
                                                            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                                                                isBiometricEnabling = false
                                                                android.widget.Toast.makeText(context, "Auth error: $errString", android.widget.Toast.LENGTH_SHORT).show()
                                                            }
                                                        })
                                                        
                                                    biometricPrompt.authenticate(promptInfo, androidx.biometric.BiometricPrompt.CryptoObject(cipher))
                                                    
                                                } catch (e: Exception) {
                                                    isBiometricEnabling = false
                                                    if (com.example.BuildConfig.DEBUG) e.printStackTrace()
                                                    android.widget.Toast.makeText(context, "Biometric setup failed: ${e.message ?: e.toString()}", android.widget.Toast.LENGTH_LONG).show()
                                                }
                                            } else {
                                                // F14: also deletes the wrapped vault key and the Keystore key.
                                                scope.launch { viewModel.disableBiometricUnlock() }
                                            }
                                        }
                                    ) 
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                            SettingsRow(
                                title = stringResource(R.string.settings_disable_screenshots),
                                subtitle = stringResource(R.string.settings_disable_screenshots_subtitle),
                                icon = Icons.Default.Security,
                                iconColor = MaterialTheme.colorScheme.error,
                                iconBgColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.2f),
                                trailingContent = { 
                                    Switch(checked = disableScreenshots, onCheckedChange = { scope.launch { viewModel.settingsRepository.setDisableScreenshots(it) } }) 
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                            SettingsRow(
                                title = stringResource(R.string.settings_auto_lock),
                                subtitle = autoLockOptions[autoLockTimer] ?: "Unknown",
                                icon = Icons.Default.Timer,
                                iconColor = MaterialTheme.colorScheme.tertiary,
                                iconBgColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.2f),
                                trailingContent = {},
                                onClick = { autoLockExpanded = true }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                            AutofillSetupSection(viewModel.settingsRepository)
                            if (autoLockExpanded) {
                                AlertDialog(
                                    onDismissRequest = { autoLockExpanded = false },
                                    title = { Text(stringResource(R.string.settings_choose_auto_lock)) },
                                    text = {
                                        Column {
                                            autoLockOptions.forEach { (time, label) ->
                                                val isSelected = (time == autoLockTimer)
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 4.dp)
                                                        .background(
                                                            color = if (isSelected) MaterialTheme.colorScheme.surfaceVariant else androidx.compose.ui.graphics.Color.Transparent,
                                                            shape = RoundedCornerShape(8.dp)
                                                        )
                                                        .clickable(
                                                            onClick = {
                                                                scope.launch { viewModel.settingsRepository.setAutoLockTimer(time) }
                                                                autoLockExpanded = false
                                                            }
                                                        )
                                                        .padding(vertical = 12.dp, horizontal = 12.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    RadioButton(
                                                        selected = isSelected,
                                                        onClick = {
                                                            scope.launch { viewModel.settingsRepository.setAutoLockTimer(time) }
                                                            autoLockExpanded = false
                                                        }
                                                    )
                                                    Spacer(modifier = Modifier.width(16.dp))
                                                    Text(label, style = MaterialTheme.typography.bodyLarge)
                                                }
                                            }
                                        }
                                    },
                                    confirmButton = {},
                                    dismissButton = {
                                        TextButton(onClick = { autoLockExpanded = false }) { Text(stringResource(R.string.common_cancel)) }
                                    }
                                )
                            }
                        }
                    }
                }

                // Advanced Data
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_data_backup), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha=0.1f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            SettingsRow(
                                title = stringResource(R.string.settings_recycle_bin),
                                subtitle = stringResource(R.string.settings_recycle_bin_subtitle),
                                icon = Icons.Default.DeleteOutline,
                                iconColor = MaterialTheme.colorScheme.error,
                                iconBgColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.2f),
                                trailingContent = { Icon(Icons.Default.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = null) },
                                onClick = { navController.navigate("recycle_bin") }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                            SettingsRow(
                                title = stringResource(R.string.settings_export),
                                subtitle = stringResource(R.string.settings_export_subtitle),
                                icon = Icons.Default.Upload,
                                iconColor = MaterialTheme.colorScheme.secondary,
                                iconBgColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.2f),
                                trailingContent = { Icon(Icons.Default.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = null) },
                                onClick = { 
                                    showExportFormatDialog = true
                                }
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
                            SettingsRow(
                                title = stringResource(R.string.settings_import),
                                subtitle = stringResource(R.string.settings_import_subtitle),
                                icon = Icons.Default.Download,
                                iconColor = MaterialTheme.colorScheme.secondary,
                                iconBgColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.2f),
                                trailingContent = { Icon(Icons.Default.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = null) },
                                onClick = { 
                                    try {
                                        viewModel.setPerformingSystemOperation(true)
                                        importLauncher.launch(arrayOf("*/*"))
                                    } catch (e: Exception) {
                                        viewModel.setPerformingSystemOperation(false)
                                        Toast.makeText(context, "Launch failed: ${e.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            )
                        }
                    }
                }

                // Sync & Devices
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_sync), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp))
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha=0.1f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SettingsRow(
                            title = stringResource(R.string.settings_device_sync),
                            subtitle = stringResource(R.string.settings_device_sync_subtitle),
                            icon = Icons.Default.Sync,
                            iconColor = MaterialTheme.colorScheme.primary,
                            iconBgColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f),
                            trailingContent = { Icon(Icons.Default.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = null) },
                            onClick = { navController.navigate("lan_sync") }
                        )
                    }
                }

                // Updates (hidden in builds without an update feed)
                rememberUpdateController()?.let { updateController ->
                    UpdateSettingsSection(updateController, viewModel.settingsRepository)
                }

                Spacer(modifier = Modifier.height(40.dp))

                Text(
                    text = stringResource(R.string.common_privacy_policy),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            try {
                                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(com.example.util.Constants.PRIVACY_POLICY_URL))
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                if (com.example.BuildConfig.DEBUG) e.printStackTrace()
                            }
                        }
                        .padding(16.dp)
                )
                
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SettingsRow(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconColor: Color = MaterialTheme.colorScheme.primary,
    iconBgColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f),
    trailingContent: @Composable () -> Unit,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null || onLongClick != null) {
                    Modifier.combinedClickable(
                        onClick = { onClick?.invoke() },
                        onLongClick = { onLongClick?.invoke() },
                        role = Role.Button
                    )
                } else Modifier
            )
            .padding(16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.weight(1f)) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(iconBgColor, RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(24.dp))
            }
            Column {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        trailingContent()
    }
}

