package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.models.VaultEntry
import com.example.service.AutofillPick

/**
 * Autofill "Search VaultPass…": a searchable list of entries (title + the usual preview line, never a password).
 * [entries] is null while the vault is still loading. [targetLabel]: the page's domain or the app being filled,
 * shown at the top. [confirmationFor]: a question to ask before filling the picked entry (another site's entry on
 * a web page), or null to fill right away. [askFillAs]: the field being filled wasn't recognised, so the user
 * chooses whether the entry's username or password goes into it (passed to [onPick]; null otherwise). [title]: the
 * top bar's title (default "Choose an entry to fill"). [warning]: shown above the list (an app's signature changed).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutofillPickScreen(
    entries: List<VaultEntry>?,
    showRememberNote: Boolean,
    targetLabel: String,
    askFillAs: Boolean = false,
    title: String? = null,
    warning: String? = null,
    confirmationFor: (VaultEntry) -> String?,
    onPick: (VaultEntry, AutofillPick.FillAs?) -> Unit,
    onCancel: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var pendingConfirmation by remember { mutableStateOf<Pair<VaultEntry, String>?>(null) }
    var pendingFillAs by remember { mutableStateOf<VaultEntry?>(null) }

    fun confirmed(entry: VaultEntry) {
        if (askFillAs) pendingFillAs = entry else onPick(entry, null)
    }

    pendingConfirmation?.let { (entry, message) ->
        AlertDialog(
            onDismissRequest = { pendingConfirmation = null },
            title = { Text(stringResource(R.string.autofill_pick_mismatch_title)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = {
                    pendingConfirmation = null
                    confirmed(entry)
                }) { Text(stringResource(R.string.autofill_pick_fill_anyway)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirmation = null }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }

    pendingFillAs?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingFillAs = null },
            title = { Text(stringResource(R.string.autofill_pick_fill_as_title)) },
            text = { Text(stringResource(R.string.autofill_pick_fill_as_message)) },
            confirmButton = {
                Row {
                    TextButton(
                        enabled = entry.username.isNotBlank(),
                        onClick = {
                            pendingFillAs = null
                            onPick(entry, AutofillPick.FillAs.USERNAME)
                        }
                    ) { Text(stringResource(R.string.autofill_pick_fill_as_username)) }
                    TextButton(
                        enabled = entry.password.isNotBlank(),
                        onClick = {
                            pendingFillAs = null
                            onPick(entry, AutofillPick.FillAs.PASSWORD)
                        }
                    ) { Text(stringResource(R.string.autofill_pick_fill_as_password)) }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingFillAs = null }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title ?: stringResource(R.string.autofill_pick_title), fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_cancel))
                    }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            Text(
                text = targetLabel,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
            if (warning != null) {
                Text(
                    text = warning,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.dashboard_search_placeholder)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )
            if (showRememberNote) {
                Text(
                    text = stringResource(R.string.autofill_pick_remember_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            if (entries == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                return@Column
            }

            val results = remember(entries, query) { AutofillPick.search(entries, query) }
            if (results.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.autofill_pick_no_results),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                return@Column
            }

            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(results, key = { it.id }) { entry ->
                    ListItem(
                        headlineContent = { Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold) },
                        supportingContent = { Text(AutofillPick.previewLine(entry), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.VpnKey, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        modifier = Modifier
                            .padding(horizontal = 8.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable {
                                val confirmation = confirmationFor(entry)
                                if (confirmation == null) confirmed(entry) else pendingConfirmation = entry to confirmation
                            }
                    )
                }
            }
        }
    }
}

/**
 * One suggested entry and a question before it fills (a related site's login, or a login for the website an app
 * names): [entryLabel] is the entry, [message] says where it comes from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutofillConfirmScreen(
    title: String,
    entryLabel: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_cancel))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ListItem(
                headlineContent = { Text(entryLabel, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                leadingContent = { Icon(Icons.Default.VpnKey, contentDescription = null) }
            )
            Text(message, style = MaterialTheme.typography.bodyMedium)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
                Button(onClick = onConfirm) { Text(confirmLabel) }
            }
        }
    }
}

/** Quick Settings tile: copy the [entry]'s username or password ([onCopy] gets a label and the text). */
@Composable
fun QuickCopyDialog(entry: VaultEntry, onCopy: (label: String, text: String) -> Unit, onDismiss: () -> Unit) {
    val usernameLabel = stringResource(R.string.quick_copy_username)
    val passwordLabel = stringResource(R.string.quick_copy_password)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = { Text(AutofillPick.previewLine(entry)) },
        confirmButton = {
            Row {
                TextButton(enabled = entry.username.isNotBlank(), onClick = { onCopy(usernameLabel, entry.username) }) { Text(usernameLabel) }
                TextButton(enabled = entry.password.isNotBlank(), onClick = { onCopy(passwordLabel, entry.password) }) { Text(passwordLabel) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}
