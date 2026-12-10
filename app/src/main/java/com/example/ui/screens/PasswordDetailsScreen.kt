package com.example.ui.screens

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavController
import com.example.R
import com.example.ui.VaultViewModel
import com.example.util.WebsiteUrl
import kotlinx.coroutines.launch

@Composable
fun PasswordDetailsScreen(
    viewModel: VaultViewModel,
    navController: NavController,
    entryId: Int?
) {
    if (entryId == null) {
        LaunchedEffect(Unit) { navController.popBackStack() }
        return
    }

    var loadedEntry by remember { mutableStateOf<com.example.domain.models.VaultEntry?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }
    var isSavingFavorite by remember { mutableStateOf(false) }

    LaunchedEffect(entryId) {
        loadedEntry = viewModel.getEntryById(entryId)
        isLoading = false
    }

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    if (isLoading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val entry = loadedEntry
    if (entry == null) {
        // Gone, or in the recycle bin (e.g. just deleted from the editor): leave once.
        LaunchedEffect(Unit) { navController.popBackStack() }
        return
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
        ) {
            // Top App Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Only while this screen is the settled top one: a second tap on the way out popped the next screen too.
                IconButton(onClick = androidx.lifecycle.compose.dropUnlessResumed { navController.popBackStack() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                if (!entry.isDecryptionFailed) {
                    IconButton(onClick = { navController.navigate("edit_entry/${entry.id}") }, enabled = !isSavingFavorite) {
                        Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.common_edit), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Spacer(modifier = Modifier.width(48.dp))
                }
            }

            // Main Content
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)
            ) {
                if (entry.isDecryptionFailed) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                stringResource(R.string.details_decryption_error),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }

                // Header Section
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(16.dp))
                                .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f), RoundedCornerShape(16.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = entry.title.firstOrNull()?.uppercaseChar()?.toString() ?: "?",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Column {
                            Text(entry.title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                            Text(entry.category, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (!entry.isDecryptionFailed) {
                        IconButton(
                            onClick = {
                                // Shown at once; put back if it wasn't saved (e.g. the vault locked).
                                val favorite = !entry.isFavorite
                                loadedEntry = entry.copy(isFavorite = favorite)
                                isSavingFavorite = true
                                coroutineScope.launch {
                                    if (!viewModel.setFavorite(entry.id, favorite)) {
                                        loadedEntry = loadedEntry?.copy(isFavorite = !favorite)
                                        Toast.makeText(context, R.string.details_favorite_failed, Toast.LENGTH_SHORT).show()
                                    }
                                    isSavingFavorite = false
                                }
                            },
                            enabled = !isSavingFavorite
                        ) {
                            Icon(
                                if (entry.isFavorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                                contentDescription = stringResource(R.string.common_favorite),
                                tint = if (entry.isFavorite) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Credential Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        if (entry.username.isNotBlank()) {
                            CredentialField(
                                label = stringResource(R.string.entry_username_label),
                                value = entry.username,
                                onCopy = { viewModel.copyToClipboard(context, "Username", entry.username) },
                                isPassword = false
                            )
                        }
                        if (entry.password.isNotBlank()) {
                            CredentialField(
                                label = stringResource(R.string.common_password),
                                value = entry.password,
                                onCopy = { viewModel.copyToClipboard(context, "Password", entry.password) },
                                isPassword = true,
                                // "Hide passwords by default" off: the password shows without a tap.
                                initiallyRevealed = !viewModel.hidePasswordsByDefault.collectAsStateWithLifecycle().value
                            )
                        }
                        
                        com.example.domain.models.ReservedFields.visible(entry.customFields).forEach { field ->
                            if (field.value.isNotBlank()) {
                                CredentialField(
                                    label = field.key,
                                    value = field.value,
                                    onCopy = { viewModel.copyToClipboard(context, field.key, field.value) },
                                    isPassword = true
                                )
                            }
                        }
                    }
                }

                // Two-factor code (TOTP): the current code with its countdown
                com.example.domain.models.EntryTotp.config(entry)?.let { totp ->
                    var now by remember { mutableStateOf(System.currentTimeMillis()) }
                    LaunchedEffect(totp) {
                        while (true) {
                            now = System.currentTimeMillis()
                            kotlinx.coroutines.delay(1000 - now % 1000)
                        }
                    }
                    val code = com.example.domain.security.Totp.code(totp, now)
                    val remaining = com.example.domain.security.Totp.secondsRemaining(totp, now)
                    SectionCard(title = stringResource(R.string.details_totp_title)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp))
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    com.example.domain.security.Totp.formatForDisplay(code),
                                    style = MaterialTheme.typography.headlineMedium.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    stringResource(R.string.details_totp_remaining, remaining),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (remaining <= 5) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                LinearProgressIndicator(
                                    progress = { remaining / totp.period.toFloat() },
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                                )
                            }
                            IconButton(onClick = { viewModel.copyToClipboard(context, "2FA code", code) }) {
                                Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.details_totp_copy))
                            }
                        }
                        totp.issuer?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                // Passkeys (made through Android's sign-in sheet): site and account; removable with a question.
                val passkeys = com.example.domain.models.EntryPasskeys.passkeys(entry)
                if (passkeys.isNotEmpty()) {
                    var passkeyToRemove by remember(entry) { mutableStateOf<com.example.domain.models.PasskeyRecord?>(null) }
                    SectionCard(title = stringResource(R.string.details_passkeys_title)) {
                        passkeys.forEach { passkey ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp))
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
                                    Text(passkey.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val created = passkey.createdAt.takeIf { it > 0 }?.let {
                                        stringResource(
                                            R.string.details_passkey_created,
                                            java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(it))
                                        )
                                    }
                                    Text(
                                        listOfNotNull(passkey.rpId, created).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { passkeyToRemove = passkey }) {
                                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.details_passkey_remove))
                                }
                            }
                        }
                        Text(
                            stringResource(R.string.details_passkeys_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    passkeyToRemove?.let { passkey ->
                        AlertDialog(
                            onDismissRequest = { passkeyToRemove = null },
                            title = { Text(stringResource(R.string.details_passkey_remove_title)) },
                            text = { Text(stringResource(R.string.details_passkey_remove_message, passkey.rpId)) },
                            confirmButton = {
                                TextButton(onClick = {
                                    passkeyToRemove = null
                                    coroutineScope.launch {
                                        try {
                                            val current = viewModel.getEntryById(entry.id) ?: return@launch
                                            viewModel.vaultRepository.updateEntry(
                                                current.copy(
                                                    customFields = com.example.domain.models.EntryPasskeys.withoutPasskey(current.customFields, passkey.credentialId),
                                                    timestamp = System.currentTimeMillis()
                                                )
                                            )
                                            viewModel.recalculateSecurityStats()
                                            loadedEntry = viewModel.getEntryById(entry.id)
                                        } catch (e: kotlinx.coroutines.CancellationException) {
                                            throw e
                                        } catch (e: Exception) {
                                            // E.g. the vault locked first: nothing was removed.
                                            if (com.example.BuildConfig.DEBUG) e.printStackTrace()
                                        }
                                    }
                                }) {
                                    Text(stringResource(R.string.details_passkey_remove_confirm), color = MaterialTheme.colorScheme.error)
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { passkeyToRemove = null }) { Text(stringResource(R.string.common_cancel)) }
                            }
                        )
                    }
                }

                // Website Details (the main website and any extra ones)
                val websites = com.example.domain.models.EntryWebsites.all(entry)
                if (websites.isNotEmpty()) {
                    SectionCard(title = stringResource(R.string.common_website)) {
                      websites.forEach { site ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp))
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Language, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(site, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            val browserUrl = WebsiteUrl.browserUrl(site)
                            if (browserUrl != null) {
                                TextButton(
                                    onClick = {
                                        try {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(browserUrl)).addCategory(Intent.CATEGORY_BROWSABLE)
                                            )
                                        } catch (e: ActivityNotFoundException) {
                                            Toast.makeText(context, R.string.details_open_no_app, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primaryContainer)
                                ) {
                                    Text(stringResource(R.string.details_open_website))
                                }
                            }
                        }
                      }
                    }
                }

                // Apps autofill offers this entry to: links made on this phone (removable here) and androidapp://
                // websites (removed by editing the entry). Labels are read off the main thread.
                data class LinkedApp(val packageName: String, val label: String, val removable: Boolean)
                var linkedApps by remember(entry) { mutableStateOf<List<LinkedApp>>(emptyList()) }
                val linkScope = rememberCoroutineScope()
                suspend fun loadLinkedApps(): List<LinkedApp> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val linked = viewModel.vaultRepository.linkedAutofillPackages(entry.syncId)
                    val fromWebsites = com.example.domain.models.EntryWebsites.all(entry)
                        .mapNotNull { com.example.service.AutofillCredentialMatcher.linkedAppPackage(it) }
                        .filter { it !in linked }
                    (linked.map { it to true } + fromWebsites.distinct().map { it to false }).map { (packageName, removable) ->
                        val label = com.example.service.VaultAutofillService.appLabel(context, packageName)
                        LinkedApp(packageName, if (label.isNullOrBlank() || label == packageName) packageName else "$label ($packageName)", removable)
                    }
                }
                LaunchedEffect(entry) { linkedApps = loadLinkedApps() }
                if (linkedApps.isNotEmpty()) {
                    SectionCard(title = stringResource(R.string.details_linked_apps)) {
                        linkedApps.forEach { app ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp))
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Apps, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    app.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(vertical = 12.dp)
                                )
                                if (app.removable) {
                                    IconButton(onClick = {
                                        linkScope.launch {
                                            viewModel.vaultRepository.unlinkAutofillApp(app.packageName, entry.syncId)
                                            linkedApps = loadLinkedApps()
                                        }
                                    }) {
                                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.details_unlink_app))
                                    }
                                }
                            }
                        }
                        Text(
                            stringResource(R.string.details_linked_apps_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Notes Area
                if (entry.notes.isNotBlank()) {
                    SectionCard(title = stringResource(R.string.common_notes)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp))
                                .padding(12.dp)
                                .defaultMinSize(minHeight = 100.dp)
                        ) {
                            Text(entry.notes, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                
                Spacer(modifier = Modifier.height(100.dp))
            }
        }
        
        // Persistent Footer Actions
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface.copy(alpha=0.9f))
                .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha=0.1f))
                .padding(16.dp)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                OutlinedButton(
                    onClick = { showDeleteConfirm = true },
                    modifier = Modifier.weight(1f).height(48.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.common_delete), style = MaterialTheme.typography.titleMedium)
                }
                
                if (!entry.isDecryptionFailed) {
                    Button(
                        onClick = { navController.navigate("edit_entry/${entry.id}") },
                        enabled = !isSavingFavorite,
                        modifier = Modifier.weight(1f).height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.entry_edit_title), style = MaterialTheme.typography.titleMedium)
                    }
                }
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
                    viewModel.deleteEntry(entry.id)
                    showDeleteConfirm = false
                    navController.popBackStack()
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
}

@Composable
fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
fun CredentialField(
    label: String,
    value: String,
    onCopy: () -> Unit,
    isPassword: Boolean = false,
    initiallyRevealed: Boolean = false
) {
    var isRevealed by remember { mutableStateOf(initiallyRevealed) }
    
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
            if (isPassword) {
                // The badge was removed here based on user request.
            }
        }
        
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(8.dp))
                .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isPassword && !isRevealed) {
                Text("••••••••••••••••", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
            } else {
                Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isPassword) {
                    IconButton(onClick = { isRevealed = !isRevealed }) {
                        Icon(if (isRevealed) Icons.Default.VisibilityOff else Icons.Default.Visibility, contentDescription = stringResource(R.string.lock_toggle_password_visibility), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(onClick = onCopy) {
                    Icon(Icons.Default.ContentCopy, contentDescription = stringResource(R.string.common_copy), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

