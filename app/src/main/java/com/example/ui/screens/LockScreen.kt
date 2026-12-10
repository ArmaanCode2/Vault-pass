package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import com.example.R
import com.example.ui.VaultViewModel
import com.example.ui.theme.largeCard
import kotlinx.coroutines.launch

@Composable
fun LockScreen(
    viewModel: VaultViewModel,
    onShowBiometricPrompt: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    
    val isBiometricEnabled by viewModel.settingsRepository.isBiometricEnabled.collectAsStateWithLifecycle(initialValue = false)

    var hasAutoPrompted by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(isBiometricEnabled) {
        if (isBiometricEnabled && !hasAutoPrompted) {
            hasAutoPrompted = true
            onShowBiometricPrompt()
        }
    }

    val lockoutState by viewModel.lockoutState.collectAsStateWithLifecycle()
    var lockoutSeconds by remember { mutableStateOf(0) }

    LaunchedEffect(lockoutState) {
        while (true) {
            val remainingMs = viewModel.lockoutRemainingMs(lockoutState)
            if (remainingMs > 0) {
                lockoutSeconds = ((remainingMs + 999) / 1000).toInt()
                kotlinx.coroutines.delay(500)
            } else {
                lockoutSeconds = 0
                break
            }
        }
    }

    val isLockedOut = lockoutSeconds > 0

    // Premium UI Background Effect (Optional ambient glows could be added to Box/Surface)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // Clear of the system bars and of the keyboard: with it open, the screen scrolls instead of being covered.
            .systemBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header
            Box(
                modifier = Modifier
                    .size(96.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, shape = CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Security,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(48.dp)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(stringResource(R.string.lock_vault_locked), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            
            Spacer(modifier = Modifier.height(32.dp))

            // Glass Panel Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)),
                shape = MaterialTheme.shapes.largeCard
            ) {
                Column(
                    modifier = Modifier.padding(24.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (isBiometricEnabled) {
                        // The fingerprint button: one tap target that says what it does (it was a bare circle).
                        Column(
                            modifier = Modifier
                                .clip(MaterialTheme.shapes.large)
                                .clickable(role = androidx.compose.ui.semantics.Role.Button) { onShowBiometricPrompt() }
                                .padding(horizontal = 24.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(72.dp)
                                    .background(MaterialTheme.colorScheme.primaryContainer, shape = CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Filled.Fingerprint,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(40.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                stringResource(R.string.lock_use_biometrics),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    val isUnlocking by viewModel.isUnlocking.collectAsStateWithLifecycle()
                    val coroutineScope = rememberCoroutineScope()
                    val isButtonDisabled = isUnlocking || isLockedOut
                    // Nothing typed is not an attempt: Unlock (and the keyboard's Done) wait for a password.
                    val canSubmit = !isButtonDisabled && password.isNotEmpty()
                    val incorrectPasswordError = stringResource(R.string.lock_incorrect_password)
                    val migrationFailedError = stringResource(R.string.lock_migration_failed)
                    val interruptedError = stringResource(R.string.lock_interrupted)

                    val performUnlock = {
                        if (canSubmit) {
                            coroutineScope.launch {
                                val result = viewModel.unlockWithPassword(password)
                                if (result == com.example.ui.AuthResult.INVALID_PASSWORD) {
                                    errorMessage = incorrectPasswordError
                                } else if (result == com.example.ui.AuthResult.MIGRATION_FAILED) {
                                    errorMessage = migrationFailedError
                                } else if (result == com.example.ui.AuthResult.INTERRUPTED) {
                                    errorMessage = interruptedError
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; errorMessage = null },
                        placeholder = { Text(stringResource(R.string.lock_master_password_placeholder)) },
                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !isLockedOut,
                        shape = MaterialTheme.shapes.medium,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { performUnlock() }
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = Color.Transparent,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedContainerColor = MaterialTheme.colorScheme.surface,
                            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            val icon = if (passwordVisible) Icons.Filled.Visibility else Icons.Filled.VisibilityOff
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(icon, contentDescription = stringResource(R.string.lock_toggle_password_visibility), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    )

                    if (isLockedOut) {
                        Spacer(modifier = Modifier.height(8.dp))
                        val minutes = lockoutSeconds / 60
                        val seconds = lockoutSeconds % 60
                        val formattedTime = String.format("%02d:%02d", minutes, seconds)
                        Text(stringResource(R.string.lock_lockout_warning, formattedTime), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    } else if (errorMessage != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(errorMessage!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Button(
                        onClick = { performUnlock() },
                        enabled = canSubmit,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = MaterialTheme.shapes.large,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    ) {
                        if (isUnlocking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Default.LockOpen, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.lock_unlock_button), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    

                }
            }
            
            Spacer(modifier = Modifier.height(32.dp))
            // Readable text (it was at half strength), and what it says is true of a vault kept on this phone.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Security, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.common_encrypted_on_device), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val context = androidx.compose.ui.platform.LocalContext.current
            // A button, so it has a full-size touch target.
            TextButton(onClick = {
                try {
                    val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(com.example.util.Constants.PRIVACY_POLICY_URL))
                    context.startActivity(intent)
                } catch (e: Exception) {
                    if (com.example.BuildConfig.DEBUG) {
                        e.printStackTrace()
                    }
                }
            }) {
                Text(stringResource(R.string.common_privacy_policy), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
