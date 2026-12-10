package com.example.ui.screens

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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.models.VaultEntry

/**
 * Autofill "Generate strong password": shows a generated password ([generate] makes a new one), says whose password
 * rules it follows ([rulesSite]), and offers to save it: as the new password of [updateEntry] on a change-password
 * form, else as a new login with an editable title and username (off by default). The password always goes into the
 * autofill history.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutofillGenerateScreen(
    targetLabel: String,
    generate: () -> String,
    rulesSite: String?,
    updateEntry: VaultEntry?,
    defaultTitle: String,
    defaultUsername: String,
    onUse: (password: String, save: Boolean, title: String, username: String) -> Unit,
    onCancel: () -> Unit
) {
    // Held in memory by the activity (see AutofillScreenDraft): a rotation keeps the same password, and neither it
    // nor the typed title and username reach the saved instance state.
    val draft: com.example.ui.AutofillScreenDraft = androidx.lifecycle.viewmodel.compose.viewModel(key = "autofill-generate")
    val password = draft.password ?: generate().also { draft.password = it }
    // Off by default: a sign-up or password change can still fail, and Android's save prompt (or the history)
    // covers the password until the site accepts it.
    var save by rememberSaveable { mutableStateOf(false) }
    val title = draft.title ?: defaultTitle
    val username = draft.username ?: defaultUsername

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.autofill_generate), fontWeight = FontWeight.Bold) },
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = password,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { draft.password = generate() }) {
                    Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.autofill_generate_again))
                }
            }
            if (rulesSite != null) {
                Text(
                    text = stringResource(R.string.autofill_generate_rules, rulesSite),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (updateEntry != null) {
                        stringResource(R.string.autofill_generate_update, updateEntry.title)
                    } else {
                        stringResource(R.string.autofill_generate_save_new)
                    },
                    modifier = Modifier.weight(1f)
                )
                Switch(checked = save, onCheckedChange = { save = it })
            }
            if (save && updateEntry == null) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { draft.title = it },
                    label = { Text(stringResource(R.string.common_title)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { draft.username = it },
                    label = { Text(stringResource(R.string.common_username)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (!save) {
                Text(
                    text = stringResource(R.string.autofill_generate_save_later),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = stringResource(R.string.autofill_generate_history_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onCancel) { Text(stringResource(R.string.common_cancel)) }
                Button(onClick = { onUse(password, save, title, username) }) { Text(stringResource(R.string.autofill_generate_use)) }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
