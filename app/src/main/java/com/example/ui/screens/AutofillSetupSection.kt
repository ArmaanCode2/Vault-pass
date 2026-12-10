package com.example.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.res.pluralStringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.R
import com.example.service.ChromeAutofillSetup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the autofill setup rows show; read again each time the screen resumes (back from system or Chrome settings). */
private data class AutofillSetupStatus(
    val serviceEnabled: Boolean,
    val chromes: List<Pair<String, ChromeAutofillSetup.State>>,
    /** VaultPass in Android 14+'s sign-in sheet; null below Android 14 or when it can't be read. */
    val passkeysEnabled: Boolean?
)

private val EnabledGreen = Color(0xFF2E7D32)

/**
 * Settings rows for autofill setup: VaultPass as Android's autofill service, then one row per installed Chrome
 * channel for Chrome's "Autofill using another service" switch, VaultPass in Android 14+'s sign-in sheet (passkeys),
 * the "Never save" list (when it has entries), then a tip about filling by hand.
 */
@Composable
fun AutofillSetupSection(settingsRepository: com.example.repository.SettingsRepository) {
    // The autofill framework (and AutofillManager) exists from Android 8.0.
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) {
        AutofillTip(stringResource(R.string.settings_autofill_needs_android_8))
        return
    }
    val context = LocalContext.current
    val showMessage = com.example.ui.rememberShowMessage()
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        refresh++
        onPauseOrDispose { }
    }
    val status by produceState<AutofillSetupStatus?>(initialValue = null, refresh) {
        value = withContext(Dispatchers.IO) {
            val autofillManager = context.getSystemService(android.view.autofill.AutofillManager::class.java)
            AutofillSetupStatus(
                serviceEnabled = autofillManager?.hasEnabledAutofillServices() == true,
                chromes = ChromeAutofillSetup.installedChannels(context).map { it to ChromeAutofillSetup.state(context, it) },
                passkeysEnabled = passkeyProviderEnabled(context)
            )
        }
    }
    val isAutofillEnabled = status?.serviceEnabled == true

    SettingsRow(
        title = stringResource(R.string.settings_autofill_enable),
        subtitle = if (isAutofillEnabled) stringResource(R.string.settings_autofill_enabled) else stringResource(R.string.settings_autofill_subtitle),
        icon = Icons.Default.Edit,
        iconColor = if (isAutofillEnabled) EnabledGreen else MaterialTheme.colorScheme.primary,
        iconBgColor = if (isAutofillEnabled) EnabledGreen.copy(alpha = 0.2f) else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f),
        trailingContent = { Icon(Icons.Default.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = null) },
        onClick = {
            if (isAutofillEnabled) {
                showMessage(context.getString(R.string.msg_autofill_already_provider))
            } else {
                val intent = android.content.Intent(android.provider.Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE)
                intent.data = android.net.Uri.parse("package:${context.packageName}")
                try {
                    context.startActivity(intent)
                } catch (e: Exception) {
                    showMessage(context.getString(R.string.msg_autofill_settings_failed))
                }
            }
        }
    )

    status?.chromes?.forEach { (packageName, state) ->
        // Chrome's switch only matters (and only shows the other services) once VaultPass is Android's service.
        val subtitle = when {
            !isAutofillEnabled -> stringResource(R.string.settings_autofill_chrome_service_first)
            state == ChromeAutofillSetup.State.ON -> stringResource(R.string.settings_autofill_chrome_on)
            state == ChromeAutofillSetup.State.OFF -> stringResource(R.string.settings_autofill_chrome_off)
            else -> stringResource(R.string.settings_autofill_chrome_unknown)
        }
        val color = when {
            !isAutofillEnabled -> MaterialTheme.colorScheme.onSurfaceVariant
            state == ChromeAutofillSetup.State.ON -> EnabledGreen
            state == ChromeAutofillSetup.State.OFF -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.tertiary
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
        SettingsRow(
            title = ChromeAutofillSetup.CHROME_CHANNELS[packageName] ?: packageName,
            subtitle = subtitle,
            icon = Icons.Default.Language,
            iconColor = color,
            iconBgColor = color.copy(alpha = 0.2f),
            trailingContent = { Icon(Icons.Default.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = null) },
            onClick = {
                try {
                    context.startActivity(ChromeAutofillSetup.settingsIntent(packageName))
                } catch (e: Exception) {
                    showMessage(context.getString(R.string.settings_autofill_chrome_open_failed))
                }
            }
        )
    }

    PasskeysRow(status)

    NeverSaveRow(settingsRepository)

    // After autofill fills a login whose entry has a 2FA setup, its current code goes to the clipboard.
    val copyTotp by settingsRepository.autofillCopyTotp.collectAsStateWithLifecycle(initialValue = true)
    val toggleScope = androidx.compose.runtime.rememberCoroutineScope()
    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
    SettingsRow(
        title = stringResource(R.string.settings_autofill_copy_totp),
        subtitle = stringResource(R.string.settings_autofill_copy_totp_subtitle),
        icon = Icons.Default.Timer,
        trailingContent = {
            androidx.compose.material3.Switch(
                checked = copyTotp,
                onCheckedChange = { enabled -> toggleScope.launch { settingsRepository.setAutofillCopyTotp(enabled) } }
            )
        }
    )

    AutofillTip(stringResource(R.string.settings_autofill_tip))
}

/** Whether Android 14+ has VaultPass turned on as a sign-in sheet provider; null when unknown. Off the main thread. */
private fun passkeyProviderEnabled(context: android.content.Context): Boolean? {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
    return try {
        context.getSystemService(android.credentials.CredentialManager::class.java)?.isEnabledCredentialProviderService(
            android.content.ComponentName(context, com.example.service.VaultCredentialProviderService::class.java)
        )
    } catch (e: Exception) {
        null
    }
}

/**
 * "Passkeys and sign-in sheet": on Android 14+ opens Android's provider settings (Passwords, passkeys & accounts),
 * where the user turns VaultPass on; below Android 14 a note says it needs Android 14.
 */
@Composable
private fun PasskeysRow(status: AutofillSetupStatus?) {
    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        AutofillTip(stringResource(R.string.settings_passkeys_needs_android_14))
        return
    }
    val context = LocalContext.current
    val showMessage = com.example.ui.rememberShowMessage()
    val enabled = status?.passkeysEnabled
    val color = when (enabled) {
        true -> EnabledGreen
        false -> MaterialTheme.colorScheme.error
        null -> MaterialTheme.colorScheme.tertiary
    }
    SettingsRow(
        title = stringResource(R.string.settings_passkeys_title),
        subtitle = when (enabled) {
            true -> stringResource(R.string.settings_passkeys_on)
            false -> stringResource(R.string.settings_passkeys_off)
            null -> stringResource(R.string.settings_passkeys_unknown)
        },
        icon = Icons.Default.Key,
        iconColor = color,
        iconBgColor = color.copy(alpha = 0.2f),
        trailingContent = { Icon(Icons.Default.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = null) },
        onClick = {
            // What androidx's CredentialManager.createSettingsPendingIntent() opens, started directly.
            val intent = android.content.Intent("android.settings.CREDENTIAL_PROVIDER")
                .setData(android.net.Uri.parse("package:${context.packageName}"))
            try {
                context.startActivity(intent)
            } catch (e: Exception) {
                showMessage(context.getString(R.string.settings_passkeys_open_failed))
            }
        }
    )
}

/** The "Never save" list: a row with the count, opening a dialog where entries can be removed. */
@Composable
private fun NeverSaveRow(settingsRepository: com.example.repository.SettingsRepository) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val neverSave by settingsRepository.autofillNeverSave.collectAsStateWithLifecycle(initialValue = emptySet())
    var showDialog by remember { mutableStateOf(false) }
    if (neverSave.isEmpty()) return

    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
    SettingsRow(
        title = stringResource(R.string.settings_autofill_never_save),
        subtitle = pluralStringResource(R.plurals.settings_autofill_never_save_count, neverSave.size, neverSave.size),
        icon = Icons.Default.Block,
        iconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        iconBgColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        trailingContent = { Icon(Icons.Default.ChevronRight, tint = MaterialTheme.colorScheme.onSurfaceVariant, contentDescription = null) },
        onClick = { showDialog = true }
    )
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(stringResource(R.string.settings_autofill_never_save_title)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    neverSave.sorted().forEach { key ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(neverSaveLabel(context, key), modifier = Modifier.weight(1f))
                            TextButton(onClick = { scope.launch { settingsRepository.removeAutofillNeverSave(key) } }) {
                                Text(stringResource(R.string.settings_autofill_never_save_remove))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDialog = false }) { Text(stringResource(R.string.common_close)) }
            }
        )
    }
}

/** "amazon.in (website)" for `web:amazon.in`; "Label (package)" or the package for `app:<package>`. */
private fun neverSaveLabel(context: android.content.Context, key: String): String = when {
    key.startsWith("web:") -> context.getString(R.string.settings_autofill_never_save_website, key.removePrefix("web:"))
    key.startsWith("app:") -> {
        val packageName = key.removePrefix("app:")
        val label = com.example.service.VaultAutofillService.appLabel(context, packageName)
        if (label.isNullOrBlank() || label == packageName) packageName else "$label ($packageName)"
    }
    else -> key
}

@Composable
private fun AutofillTip(text: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            Icons.Default.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
        )
    }
}
