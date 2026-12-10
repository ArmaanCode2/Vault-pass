package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.InputChip
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.security.PasswordGenerator
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.example.domain.models.CustomField
import com.example.domain.models.EntryTotp
import com.example.domain.models.EntryWebsites
import com.example.domain.models.ReservedFields
import com.example.domain.security.Totp
import com.example.domain.models.VaultEntry
import com.example.ui.VaultViewModel
import com.example.ui.theme.largeCard
import com.example.ui.theme.secret
import com.vaultpass.synccore.EntryLimits
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordEntryScreen(
    viewModel: VaultViewModel,
    navController: NavController,
    entryId: Int?
) {
    // What the user typed is held in memory only (see EntryEditorDraft): it survives a rotation and a lock, and
    // nothing of the entry reaches the saved instance state. Shown on its own (no navigation entry), the draft is
    // the activity's, so its key keeps a new entry and each edited entry apart.
    val draft: com.example.ui.EntryEditorDraft =
        androidx.lifecycle.viewmodel.compose.viewModel(key = "entry-editor-${entryId ?: "new"}")
    // The entry whose values the fields below hold. Reloading the entry after a rotation must not overwrite
    // what the user typed, nor hide the form behind a spinner (F24).
    var loadedEntryId by draft::loadedEntryId
    val fieldsLoaded = entryId != null && loadedEntryId == entryId
    var existingEntry by remember { mutableStateOf<VaultEntry?>(null) }
    var isLoading by remember { mutableStateOf(entryId != null && !fieldsLoaded) }

    var title by draft::title
    var username by draft::username
    var password by draft::password
    var website by draft::website
    var notes by draft::notes
    var category by draft::category
    var isFavorite by draft::isFavorite
    var customFields by draft::customFields
    // Extra websites (autofill matches on all of them), kept apart from the other custom fields while editing.
    var extraWebsites by draft::extraWebsites
    // The 2FA (TOTP) setup link, empty for none; other "vp:" fields are kept untouched.
    var totpUri by draft::totpUri
    var keptReserved by draft::keptReserved
    var showTotpScanner by rememberSaveable { mutableStateOf(false) }
    var confirmTotpRemove by rememberSaveable { mutableStateOf(false) }
    var showTotpKeyDialog by rememberSaveable { mutableStateOf(false) }
    var tags by draft::tags
    var newTagText by draft::newTagText
    /** Why the last "add tag" did nothing; a silent no-op looks like a broken button. */
    var tagMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var customFieldMessage by rememberSaveable { mutableStateOf<String?>(null) }

    // The stored setting (the view model reads it ahead); a flow collected here would still hold its initial value.
    var passwordVisible by rememberSaveable { mutableStateOf(!viewModel.hidePasswordsByDefault.value) }
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var showDiscardConfirm by rememberSaveable { mutableStateOf(false) }
    // Identifies this editor's save in the view model; kept across a rotation.
    val saveToken = draft.saveToken
    val editorSave by viewModel.editorSave.collectAsStateWithLifecycle()
    val isSaving = editorSave?.let { it.token == saveToken && !it.done } == true
    var showSaveError by rememberSaveable { mutableStateOf(false) }

    // Not saved: after the app was closed in the background the typed entry is gone, and the sheet with it.
    var showGeneratorPopover by remember { mutableStateOf(false) }
    var genLength by rememberSaveable { mutableFloatStateOf(16f) }
    var genIncludeUpper by rememberSaveable { mutableStateOf(true) }
    var genIncludeLower by rememberSaveable { mutableStateOf(true) }
    var genIncludeNumbers by rememberSaveable { mutableStateOf(true) }
    var genIncludeSymbols by rememberSaveable { mutableStateOf(true) }

    val keyboardController = LocalSoftwareKeyboardController.current

    fun generatePassword(
        length: Int = genLength.toInt(),
        upper: Boolean = genIncludeUpper,
        lower: Boolean = genIncludeLower,
        nums: Boolean = genIncludeNumbers,
        syms: Boolean = genIncludeSymbols
    ): String {
        return PasswordGenerator.generatePassword(length, upper, lower, nums, syms)
    }

    fun generateAndApply() {
        password = generatePassword(
            genLength.toInt(),
            genIncludeUpper,
            genIncludeLower,
            genIncludeNumbers,
            genIncludeSymbols
        )
        passwordVisible = true
    }

    val context = LocalContext.current
    val showMessage = com.example.ui.rememberShowMessage()

    LaunchedEffect(entryId) {
        if (entryId != null) {
            val loaded = viewModel.getEntryById(entryId)
            if (loaded == null) {
                // Gone or in the recycle bin: a blank form saved here would overwrite the stored entry.
                // On the main thread: both need it, and the load may resume elsewhere in tests.
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    showMessage(context.getString(R.string.entry_no_longer_available))
                    navController.popBackStack()
                }
                return@LaunchedEffect
            }
            if (loaded.isDecryptionFailed) {
                // A placeholder, not the entry (the vault locked during the load, or the row can't be read). It
                // never goes into the form: Save would write it over the stored entry. Locked: the editor loads
                // again after the unlock. Unreadable: there is nothing to edit.
                if (viewModel.isUnlocked.value) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        showMessage(context.getString(R.string.entry_no_longer_available))
                        navController.popBackStack()
                    }
                }
                return@LaunchedEffect
            }
            // Loaded every time: unsaved-changes checks compare the fields with it.
            existingEntry = loaded
            if (loadedEntryId != entryId) {
                title = loaded.title
                username = loaded.username
                password = loaded.password
                website = loaded.website
                notes = loaded.notes
                category = loaded.category
                isFavorite = loaded.isFavorite
                customFields = ReservedFields.visible(loaded.customFields)
                extraWebsites = loaded.customFields.filter { EntryWebsites.isExtraWebsite(it) }.map { it.value }
                totpUri = loaded.customFields.firstOrNull { EntryTotp.isTotpField(it) }?.value.orEmpty()
                keptReserved = loaded.customFields.filter {
                    ReservedFields.isReserved(it) && !EntryWebsites.isExtraWebsite(it) && !EntryTotp.isTotpField(it)
                }
                tags = loaded.tags
                loadedEntryId = entryId
            }
        }
        isLoading = false
    }

    val coroutineScope = rememberCoroutineScope()

    if (isLoading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val copyToClipboard: (String, String) -> Unit = { label, text ->
        viewModel.copyToClipboard(context, label, text)
    }

    val isEditing = entryId != null

    LaunchedEffect(editorSave) {
        val save = editorSave
        if (save == null || save.token != saveToken || !save.done) return@LaunchedEffect
        viewModel.clearEditorSave(saveToken)
        if (save.success) navController.popBackStack() else showSaveError = true
    }

    val hasUnsavedChanges = if (isEditing) {
        existingEntry?.let { orig ->
            title != orig.title || username != orig.username ||
            password != orig.password || website != orig.website ||
            notes != orig.notes || category != orig.category ||
            isFavorite != orig.isFavorite ||
            customFields != ReservedFields.visible(orig.customFields) ||
            extraWebsites != orig.customFields.filter { EntryWebsites.isExtraWebsite(it) }.map { it.value } ||
            totpUri != orig.customFields.firstOrNull { EntryTotp.isTotpField(it) }?.value.orEmpty() ||
            tags != orig.tags
        } ?: fieldsLoaded // Restored edits, before the reload: guard them
    } else {
        title.isNotBlank() || username.isNotBlank() || password.isNotBlank() ||
        website.isNotBlank() || notes.isNotBlank() || customFields.isNotEmpty() || extraWebsites.any { it.isNotBlank() } ||
        totpUri.isNotEmpty()
    }

    // Under a locked vault the draft keeps only unsaved changes (see EntryEditorDraft).
    androidx.compose.runtime.SideEffect { draft.hasUnsavedChanges = hasUnsavedChanges }
    LaunchedEffect(draft) { draft.clearOnLockWhenUnchanged(viewModel.sessionManager.lockEpochs) }

    if (showTotpScanner) {
        TotpQrScanner(
            onScanned = { config ->
                totpUri = config.toUri()
                showTotpScanner = false
            },
            onCancel = { showTotpScanner = false }
        )
    }
    if (confirmTotpRemove) {
        AlertDialog(
            onDismissRequest = { confirmTotpRemove = false },
            title = { Text(stringResource(R.string.totp_remove_title)) },
            text = { Text(stringResource(R.string.totp_remove_message)) },
            confirmButton = {
                TextButton(onClick = {
                    totpUri = ""
                    confirmTotpRemove = false
                }) { Text(stringResource(R.string.totp_remove)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmTotpRemove = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
    if (showTotpKeyDialog) {
        var keyText by remember { mutableStateOf("") }
        val parsed = Totp.parse(keyText)
        AlertDialog(
            onDismissRequest = { showTotpKeyDialog = false },
            title = { Text(stringResource(R.string.totp_enter_key)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.totp_key_help), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = keyText,
                        onValueChange = { keyText = it },
                        singleLine = true,
                        isError = keyText.isNotBlank() && parsed == null,
                        supportingText = { if (keyText.isNotBlank() && parsed == null) Text(stringResource(R.string.totp_key_invalid)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = parsed != null, onClick = {
                    parsed?.let { config ->
                        // A bare key carries no name: the entry's title stands in for the issuer.
                        totpUri = (if (config.issuer == null && title.isNotBlank()) config.copy(issuer = title.trim()) else config).toUri()
                    }
                    showTotpKeyDialog = false
                }) { Text(stringResource(R.string.common_save)) }
            },
            dismissButton = {
                TextButton(onClick = { showTotpKeyDialog = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }

    BackHandler(enabled = hasUnsavedChanges) {
        showDiscardConfirm = true
    }
    
    // Every limit comes from the shared core, so an entry made here also fits on the desktop.
    val titleError = if (title.length > EntryLimits.TITLE) EntryLimits.tooLong(EntryLimits.TITLE)
        else if (title.isBlank()) "Title is required" else null
    val usernameError = if (username.length > EntryLimits.USERNAME) EntryLimits.tooLong(EntryLimits.USERNAME) else null
    val passwordError = if (password.length > EntryLimits.PASSWORD) EntryLimits.tooLong(EntryLimits.PASSWORD) else null
    val websiteError = if (website.length > EntryLimits.WEBSITE) EntryLimits.tooLong(EntryLimits.WEBSITE) else null
    val notesError = if (notes.length > EntryLimits.NOTES) EntryLimits.tooLong(EntryLimits.NOTES) else null

    val customFieldsErrors = customFields.map {
        if (it.key.length > EntryLimits.CUSTOM_FIELD_KEY) "Key: ${EntryLimits.tooLong(EntryLimits.CUSTOM_FIELD_KEY)}"
        else if (it.value.length > EntryLimits.CUSTOM_FIELD_VALUE) "Value: ${EntryLimits.tooLong(EntryLimits.CUSTOM_FIELD_VALUE)}"
        else null
    }
    // Extra websites are stored as custom fields, so they count towards the same limit.
    val reservedCount = extraWebsites.size + keptReserved.size + (if (totpUri.isNotEmpty()) 1 else 0)
    val customFieldsFull = customFields.size + reservedCount >= EntryLimits.MAX_CUSTOM_FIELDS
    val hasCustomFieldsError = customFieldsErrors.any { it != null } || customFields.size + reservedCount > EntryLimits.MAX_CUSTOM_FIELDS
    val extraWebsiteErrors = extraWebsites.map { if (it.length > EntryLimits.WEBSITE) EntryLimits.tooLong(EntryLimits.WEBSITE) else null }

    val tagsFull = tags.size >= EntryLimits.MAX_TAGS
    val tagError = if (tags.any { it.length > EntryLimits.TAG }) EntryLimits.tooLong(EntryLimits.TAG) else null

    val hasErrors = titleError != null || usernameError != null || passwordError != null || websiteError != null ||
        notesError != null || hasCustomFieldsError || tagError != null || extraWebsiteErrors.any { it != null }

    val saveEntry = {
        if (!hasErrors && !isSaving) {
            val newEntry = VaultEntry(
                id = entryId ?: 0,
                syncId = existingEntry?.syncId ?: "",
                title = title.trim().takeIf { it.isNotBlank() } ?: "Untitled",
                username = username.trim(),
                password = password,
                website = website.trim(),
                notes = notes,
                category = category.takeIf { it.isNotBlank() } ?: "Personal",
                // The setup text goes back exactly as loaded (or as newly set), also when VaultPass can't read it.
                customFields = EntryTotp.withRaw(
                    EntryWebsites.combine(customFields + keptReserved, extraWebsites),
                    totpUri
                ),
                tags = tags,
                isFavorite = isFavorite
            )
            viewModel.saveFromEditor(saveToken, newEntry, isEditing)
        }
        Unit
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                // The form ends above the keyboard, so the field being typed in can scroll into view.
                .imePadding()
        ) {
            // Top App Bar
            AppTopBar(
                title = stringResource(if (isEditing) R.string.entry_edit_title else R.string.entry_new_title),
                navigationIcon = {
                    // Only while this screen is the settled top one: a second tap on the way out popped the next screen too.
                    IconButton(onClick = androidx.lifecycle.compose.dropUnlessResumed {
                        if (hasUnsavedChanges) showDiscardConfirm = true
                        else navController.popBackStack()
                        Unit
                    }) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_close))
                    }
                },
                actions = {
                    TextButton(onClick = saveEntry, enabled = !hasErrors) {
                        Icon(Icons.Default.Check, contentDescription = null)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.common_save), style = MaterialTheme.typography.titleMedium)
                    }
                }
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                // Category Selector
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val categories = listOf(
                        stringResource(R.string.entry_category_login) to Icons.Default.Login,
                        stringResource(R.string.entry_category_card) to Icons.Default.CreditCard,
                        stringResource(R.string.entry_category_note) to Icons.Default.Notes
                    )
                    categories.forEach { (catName, icon) ->
                        val isSelected = category == catName
                        Surface(
                            shape = MaterialTheme.shapes.largeCard,
                            color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            border = if (!isSelected) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant) else null,
                            modifier = Modifier.clickable { category = catName }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(icon, contentDescription = null, tint = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(catName, color = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }

                // Core Details Card
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha=0.5f)),
                    shape = MaterialTheme.shapes.large,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha=0.1f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        EntryTextField(
                            label = stringResource(R.string.common_title),
                            value = title,
                            onValueChange = { title = it },
                            icon = Icons.Default.Title,
                            placeholder = stringResource(R.string.entry_title_placeholder),
                            isError = titleError != null,
                            errorMessage = titleError,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                        )
                        EntryTextField(
                            label = stringResource(R.string.common_website),
                            value = website,
                            onValueChange = { website = it },
                            icon = Icons.Default.Language,
                            placeholder = stringResource(R.string.entry_website_placeholder),
                            isError = websiteError != null,
                            errorMessage = websiteError,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                        )
                        extraWebsites.forEachIndexed { index, extra ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(modifier = Modifier.weight(1f)) {
                                    EntryTextField(
                                        label = stringResource(R.string.entry_extra_website),
                                        value = extra,
                                        onValueChange = { value ->
                                            extraWebsites = extraWebsites.toMutableList().also { it[index] = value }
                                        },
                                        icon = Icons.Default.Language,
                                        placeholder = stringResource(R.string.entry_website_placeholder),
                                        isError = extraWebsiteErrors.getOrNull(index) != null,
                                        errorMessage = extraWebsiteErrors.getOrNull(index),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                                    )
                                }
                                IconButton(onClick = {
                                    extraWebsites = extraWebsites.toMutableList().also { it.removeAt(index) }
                                }) {
                                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.entry_remove_website))
                                }
                            }
                        }
                        TextButton(
                            onClick = { extraWebsites = extraWebsites + "" },
                            enabled = !customFieldsFull
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.entry_add_website))
                        }
                    }
                }

                // Credentials Card
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha=0.5f)),
                    shape = MaterialTheme.shapes.large,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha=0.1f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        EntryTextField(
                            label = stringResource(R.string.entry_username_label),
                            value = username,
                            onValueChange = { username = it },
                            icon = Icons.Default.Person,
                            placeholder = stringResource(R.string.common_username),
                            isError = usernameError != null,
                            errorMessage = usernameError,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            trailingIcon = {
                                IconButton(onClick = { copyToClipboard("Username", username) }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.common_copy), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        )
                        Box(modifier = Modifier.fillMaxWidth()) {
                            EntryTextField(
                                label = stringResource(R.string.common_password),
                                value = password,
                                onValueChange = { password = it },
                                icon = Icons.Default.VpnKey,
                                placeholder = stringResource(R.string.common_password),
                                isPassword = true,
                                passwordVisible = passwordVisible,
                                isError = passwordError != null,
                                errorMessage = passwordError,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { if (!hasErrors) saveEntry() }
                                ),
                                trailingIcon = {
                                    Row {
                                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                            Icon(
                                                if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                contentDescription = stringResource(R.string.lock_toggle_password_visibility),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(onClick = {
                                            keyboardController?.hide()
                                            val willOpen = !showGeneratorPopover
                                            showGeneratorPopover = willOpen
                                            if (willOpen && password.isEmpty()) {
                                                generateAndApply()
                                            }
                                        }) {
                                            Icon(
                                                Icons.Default.Password,
                                                contentDescription = stringResource(R.string.entry_generate_password),
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                            )

                            if (showGeneratorPopover) {
                                // A bottom sheet: the small floating box sat over the fields below the password
                                // and could end up under the keyboard.
                                ModalBottomSheet(
                                    onDismissRequest = { showGeneratorPopover = false },
                                    // Always whole: half-open (a short window, landscape) cut off the last controls.
                                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                                ) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 16.dp),
                                        contentAlignment = Alignment.TopCenter
                                    ) {
                                        Column(
                                            modifier = Modifier.widthIn(max = 420.dp).padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            // The password the controls below change: the field itself is behind
                                            // the sheet (and its shade), so it is shown here.
                                            // Hidden while the field is hidden: opening the generator on an
                                            // existing entry must not show its stored password. (A newly
                                            // generated one is shown, in the field too.)
                                            Text(
                                                text = if (passwordVisible) password else "•".repeat(password.length.coerceAtMost(24)),
                                                maxLines = 3,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                                style = MaterialTheme.typography.secret,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small)
                                                    .padding(12.dp)
                                            )
                                            // Header / Length Row
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "Length: ${genLength.toInt()}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                IconButton(
                                                    onClick = { generateAndApply() },
                                                    modifier = Modifier.size(28.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Default.Refresh,
                                                        contentDescription = stringResource(R.string.entry_regenerate_password),
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }

                                            // Compact Slider
                                            Slider(
                                                value = genLength,
                                                onValueChange = {
                                                    genLength = it
                                                    generateAndApply()
                                                },
                                                valueRange = 8f..32f,
                                                steps = 24,
                                                modifier = Modifier.fillMaxWidth()
                                            )

                                            // Character Set Toggle Chips Row
                                            val activeSetsCount = listOf(genIncludeUpper, genIncludeLower, genIncludeNumbers, genIncludeSymbols).count { it }

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                GeneratorToggleChip(
                                                    label = "A",
                                                    selected = genIncludeUpper,
                                                    contentDescription = stringResource(R.string.entry_include_uppercase_letters),
                                                    onClick = {
                                                        if (!genIncludeUpper || activeSetsCount > 1) {
                                                            genIncludeUpper = !genIncludeUpper
                                                            generateAndApply()
                                                        }
                                                    }
                                                )
                                                GeneratorToggleChip(
                                                    label = "a",
                                                    selected = genIncludeLower,
                                                    contentDescription = stringResource(R.string.entry_include_lowercase_letters),
                                                    onClick = {
                                                        if (!genIncludeLower || activeSetsCount > 1) {
                                                            genIncludeLower = !genIncludeLower
                                                            generateAndApply()
                                                        }
                                                    }
                                                )
                                                GeneratorToggleChip(
                                                    label = "1",
                                                    selected = genIncludeNumbers,
                                                    contentDescription = stringResource(R.string.entry_include_numbers),
                                                    onClick = {
                                                        if (!genIncludeNumbers || activeSetsCount > 1) {
                                                            genIncludeNumbers = !genIncludeNumbers
                                                            generateAndApply()
                                                        }
                                                    }
                                                )
                                                GeneratorToggleChip(
                                                    label = "@",
                                                    selected = genIncludeSymbols,
                                                    contentDescription = stringResource(R.string.entry_include_symbols),
                                                    onClick = {
                                                        if (!genIncludeSymbols || activeSetsCount > 1) {
                                                            genIncludeSymbols = !genIncludeSymbols
                                                            generateAndApply()
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Two-factor (TOTP) Card
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha=0.5f)),
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.totp_section_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        val totpConfig = Totp.parse(totpUri)
                        if (totpUri.isNotEmpty() && totpConfig == null) {
                            // Kept as it is (it may come from VaultPass Desktop); only removed on purpose.
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    stringResource(R.string.totp_unreadable),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { confirmTotpRemove = true }) { Text(stringResource(R.string.totp_remove)) }
                            }
                        } else if (totpConfig != null) {
                            var now by remember { mutableStateOf(System.currentTimeMillis()) }
                            LaunchedEffect(totpConfig) {
                                while (true) {
                                    now = System.currentTimeMillis()
                                    kotlinx.coroutines.delay(1000 - now % 1000)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        Totp.formatForDisplay(Totp.code(totpConfig, now)),
                                        style = MaterialTheme.typography.titleLarge.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                                    )
                                    val label = listOfNotNull(totpConfig.issuer, totpConfig.account).joinToString(" · ")
                                    Text(
                                        if (label.isEmpty()) stringResource(R.string.totp_seconds_left, Totp.secondsRemaining(totpConfig, now))
                                        else "$label · " + stringResource(R.string.totp_seconds_left, Totp.secondsRemaining(totpConfig, now)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = { confirmTotpRemove = true }) { Text(stringResource(R.string.totp_remove)) }
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { showTotpScanner = true }, enabled = !customFieldsFull) {
                                    Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(R.string.totp_scan_qr))
                                }
                                OutlinedButton(onClick = { showTotpKeyDialog = true }, enabled = !customFieldsFull) {
                                    Text(stringResource(R.string.totp_enter_key))
                                }
                            }
                        }
                        if (totpUri.isNotEmpty()) {
                            Text(
                                stringResource(R.string.totp_warning),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Meta & Notes Card
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha=0.5f)),
                    shape = MaterialTheme.shapes.large,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha=0.1f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(stringResource(R.string.common_favorite), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                            }
                            Switch(
                                checked = isFavorite,
                                onCheckedChange = { isFavorite = it },
                            )
                        }
                        
                        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha=0.05f))

                        Column {
                            Text(stringResource(R.string.common_notes), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(modifier = Modifier.height(4.dp))
                            TextField(
                                value = notes,
                                onValueChange = { notes = it },
                                placeholder = { Text(stringResource(R.string.entry_notes_placeholder), style = MaterialTheme.typography.bodyMedium) },
                                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 100.dp),
                                isError = notesError != null,
                                supportingText = notesError?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                                    unfocusedIndicatorColor = Color.Transparent
                                ),
                                shape = MaterialTheme.shapes.small
                            )
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))

                        Column {
                            Text(
                                stringResource(R.string.common_tags),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))

                            if (tags.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    tags.forEach { tag ->
                                        InputChip(
                                            selected = false,
                                            onClick = {
                                                tags = tags.filter { it != tag }
                                            },
                                            label = { Text(tag) },
                                            trailingIcon = {
                                                Icon(
                                                    Icons.Default.Close,
                                                    contentDescription = stringResource(R.string.entry_remove_tag),
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TextField(
                                    value = newTagText,
                                    onValueChange = { newTagText = it },
                                    placeholder = { Text(stringResource(R.string.entry_add_tag)) },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    colors = TextFieldDefaults.colors(
                                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                        focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                                        unfocusedIndicatorColor = Color.Transparent
                                    ),
                                    shape = MaterialTheme.shapes.small,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            val trimmed = newTagText.trim()
                                            when {
                                                trimmed.isEmpty() -> {}
                                                trimmed.length > EntryLimits.TAG -> tagMessage = EntryLimits.tooLong(EntryLimits.TAG)
                                                tags.contains(trimmed) -> tagMessage = "That tag is already added"
                                                tagsFull -> tagMessage = "Max ${EntryLimits.MAX_TAGS} tags"
                                                else -> {
                                                    tags = tags + trimmed
                                                    newTagText = ""
                                                    tagMessage = null
                                                }
                                            }
                                        }
                                    )
                                )
                                IconButton(onClick = {
                                    val trimmed = newTagText.trim()
                                    when {
                                        trimmed.isEmpty() -> {}
                                        trimmed.length > EntryLimits.TAG -> tagMessage = EntryLimits.tooLong(EntryLimits.TAG)
                                        tags.contains(trimmed) -> tagMessage = "That tag is already added"
                                        tagsFull -> tagMessage = "Max ${EntryLimits.MAX_TAGS} tags"
                                        else -> {
                                            tags = tags + trimmed
                                            newTagText = ""
                                            tagMessage = null
                                        }
                                    }
                                }) {
                                    Icon(Icons.Default.Add, contentDescription = stringResource(R.string.entry_add_tag), tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            tagMessage?.let { message ->
                                Text(
                                    text = message,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 2.dp, start = 8.dp)
                                )
                            }
                        }

                        if (customFields.isNotEmpty()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha=0.05f))
                            customFields.forEachIndexed { index, field ->
                                val rowError = customFieldsErrors.getOrNull(index)
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        TextField(
                                            value = field.key,
                                            onValueChange = { 
                                                val mut = customFields.toMutableList()
                                                mut[index] = field.copy(key = it)
                                                customFields = mut
                                            },
                                            placeholder = { Text(stringResource(R.string.entry_key)) },
                                            modifier = Modifier.weight(0.4f),
                                            isError = field.key.length > EntryLimits.CUSTOM_FIELD_KEY,
                                            colors = TextFieldDefaults.colors(
                                                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                                focusedIndicatorColor = MaterialTheme.colorScheme.primary, unfocusedIndicatorColor = Color.Transparent
                                            ),
                                            shape = MaterialTheme.shapes.small,
                                            singleLine = true
                                        )
                                        TextField(
                                            value = field.value,
                                            onValueChange = { 
                                                val mut = customFields.toMutableList()
                                                mut[index] = field.copy(value = it)
                                                customFields = mut
                                            },
                                            placeholder = { Text(stringResource(R.string.entry_value)) },
                                            modifier = Modifier.weight(0.6f),
                                            isError = field.value.length > EntryLimits.CUSTOM_FIELD_VALUE,
                                            colors = TextFieldDefaults.colors(
                                                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant, unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                                                focusedIndicatorColor = MaterialTheme.colorScheme.primary, unfocusedIndicatorColor = Color.Transparent
                                            ),
                                            shape = MaterialTheme.shapes.small,
                                            singleLine = true
                                        )
                                        IconButton(onClick = {
                                            val mut = customFields.toMutableList()
                                            mut.removeAt(index)
                                            customFields = mut
                                        }) {
                                            Icon(Icons.Default.RemoveCircleOutline, contentDescription = stringResource(R.string.common_remove), tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                    if (rowError != null) {
                                        Text(rowError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp, start = 8.dp))
                                    }
                                }
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                if (customFieldsFull) {
                                    customFieldMessage = "Max ${EntryLimits.MAX_CUSTOM_FIELDS} custom fields"
                                } else {
                                    val mut = customFields.toMutableList()
                                    mut.add(CustomField("", ""))
                                    customFields = mut
                                    customFieldMessage = null
                                }
                            },
                            enabled = !customFieldsFull,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            shape = MaterialTheme.shapes.small
                        ) {
                            Icon(Icons.Default.AddCircleOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.entry_add_custom_field), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (customFieldsFull) {
                            Text(
                                text = customFieldMessage ?: "Max ${EntryLimits.MAX_CUSTOM_FIELDS} custom fields",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 2.dp, start = 8.dp)
                            )
                        }
                    }
                }

                if (isEditing) {
                    TextButton(
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.entry_delete_title))
                    }
                }

                Spacer(modifier = Modifier.height(40.dp))
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.entry_delete_title)) },
            text = { Text(stringResource(R.string.entry_delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    entryId?.let { viewModel.deleteEntry(it) }
                    showDeleteConfirm = false
                    popAfterEntryDelete(navController)
                    Unit
                }) {
                    Text(stringResource(R.string.common_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (showDiscardConfirm) {
        AlertDialog(
            onDismissRequest = { showDiscardConfirm = false },
            title = { Text(stringResource(R.string.common_discard_changes_title)) },
            text = { Text(stringResource(R.string.common_discard_changes_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardConfirm = false
                    navController.popBackStack()
                }) {
                    Text(stringResource(R.string.common_discard), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    if (showSaveError) {
        AlertDialog(
            onDismissRequest = { showSaveError = false },
            title = { Text(stringResource(R.string.entry_save_failed)) },
            text = { Text(stringResource(R.string.entry_could_not_save_this_entry_the)) },
            confirmButton = {
                TextButton(onClick = { showSaveError = false }) {
                    Text(stringResource(R.string.common_ok))
                }
            }
        )
    }
}

/** Route of the entry details page in the NavHost (VaultApp). */
internal const val ENTRY_DETAILS_ROUTE = "entry_details/{entryId}"

/**
 * Leaves the editor after it deleted its entry. When it was opened from that entry's details page,
 * that page goes too: it would show the entry just moved to the recycle bin (the delete is still
 * running, so its reload can't be relied on to notice).
 */
internal fun popAfterEntryDelete(navController: NavController) {
    if (navController.previousBackStackEntry?.destination?.route == ENTRY_DETAILS_ROUTE) {
        navController.popBackStack(ENTRY_DETAILS_ROUTE, inclusive = true)
    } else {
        navController.popBackStack()
    }
}

@Composable
fun EntryTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    placeholder: String,
    isPassword: Boolean = false,
    passwordVisible: Boolean = false,
    isError: Boolean = false,
    errorMessage: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    trailingIcon: @Composable (() -> Unit)? = null
) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(modifier = Modifier.height(4.dp))
        TextField(
            value = value,
            onValueChange = onValueChange,
            placeholder = { Text(placeholder, style = MaterialTheme.typography.bodyLarge) },
            // A password is typed and read in fixed-width letters.
            textStyle = if (isPassword) MaterialTheme.typography.secret else androidx.compose.material3.LocalTextStyle.current,
            leadingIcon = { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            trailingIcon = trailingIcon,
            visualTransformation = if (isPassword && !passwordVisible) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = isError,
            supportingText = errorMessage?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                focusedIndicatorColor = MaterialTheme.colorScheme.primary,
                unfocusedIndicatorColor = Color.Transparent
            ),
            shape = MaterialTheme.shapes.small
        )
    }
}

@Composable
private fun GeneratorToggleChip(
    label: String,
    selected: Boolean,
    contentDescription: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        ),
        modifier = Modifier
            .size(36.dp)
            .semantics {
                this.contentDescription = contentDescription
            }
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

