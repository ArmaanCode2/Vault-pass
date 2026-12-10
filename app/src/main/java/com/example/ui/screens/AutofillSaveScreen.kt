package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.models.VaultEntry

private const val NEW_LOGIN = Int.MIN_VALUE

/**
 * Autofill save screen, opened after the user tapped "Save" in Android's prompt. Saves the login as a new entry, or
 * updates the password of one of the site's or app's entries ([candidates]; [initialUpdate] is preselected). The
 * password is shown masked unless the user reveals it. [isWebsite]: the "never" button says website or app.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutofillSaveScreen(
    targetLabel: String,
    username: String,
    password: String,
    candidates: List<VaultEntry>,
    initialUpdate: VaultEntry?,
    defaultTitle: String,
    isWebsite: Boolean,
    onSave: (update: VaultEntry?, title: String, username: String) -> Unit,
    onNever: () -> Unit,
    onCancel: () -> Unit
) {
    var selectedId by rememberSaveable { mutableIntStateOf(initialUpdate?.id ?: NEW_LOGIN) }
    // Held in memory by the activity (see AutofillScreenDraft), not in the saved instance state.
    val draft: com.example.ui.AutofillScreenDraft = androidx.lifecycle.viewmodel.compose.viewModel(key = "autofill-save")
    val title = draft.title ?: defaultTitle
    val editedUsername = draft.username ?: username
    var showPassword by rememberSaveable { mutableStateOf(false) }
    val updating = candidates.firstOrNull { it.id == selectedId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(if (updating != null) R.string.autofill_save_update_title else R.string.autofill_save_title),
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_cancel))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = targetLabel,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (candidates.isNotEmpty()) {
                Column {
                    candidates.forEach { entry ->
                        val label = if (entry.username.isNotBlank()) "${entry.title} (${entry.username})" else entry.title
                        ChoiceRow(
                            text = stringResource(R.string.autofill_save_update_option, label),
                            selected = selectedId == entry.id,
                            onSelect = { selectedId = entry.id }
                        )
                    }
                    ChoiceRow(
                        text = stringResource(R.string.autofill_save_new_option),
                        selected = updating == null,
                        onSelect = { selectedId = NEW_LOGIN }
                    )
                }
            }

            if (updating == null) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { draft.title = it },
                    label = { Text(stringResource(R.string.common_title)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = editedUsername,
                    onValueChange = { draft.username = it },
                    label = { Text(stringResource(R.string.common_username)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }

            OutlinedTextField(
                value = password,
                onValueChange = {},
                readOnly = true,
                label = { Text(stringResource(R.string.common_password)) },
                singleLine = true,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = stringResource(
                                if (showPassword) R.string.autofill_save_hide_password else R.string.autofill_save_show_password
                            )
                        )
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            if (updating != null) {
                Text(
                    text = stringResource(R.string.autofill_save_update_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
                Button(onClick = { onSave(updating, title, editedUsername) }) {
                    Text(stringResource(if (updating != null) R.string.autofill_save_update_button else R.string.common_save))
                }
            }
            TextButton(onClick = onNever, modifier = Modifier.align(Alignment.Start)) {
                Text(stringResource(if (isWebsite) R.string.autofill_save_never_site else R.string.autofill_save_never_app))
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ChoiceRow(text: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
    }
}
