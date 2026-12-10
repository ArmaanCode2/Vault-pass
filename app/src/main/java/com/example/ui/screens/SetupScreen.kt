package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.ui.SetupResult
import com.example.ui.theme.StatusColors
import com.example.ui.VaultViewModel
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(viewModel: VaultViewModel) {
    // In memory only, like the lock screen's field: the saved instance state outlives this screen.
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    val isSettingUp by viewModel.isSettingUp.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()

    // The acknowledgement below: creating the vault waits for it.
    // Not saved, like the passwords: after a rotation the fields are empty, and so is the box.
    var understood by remember { mutableStateOf(false) }
    val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val confirmRecoveryError = stringResource(R.string.setup_error_confirm_no_recovery)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // Clear of the system bars and of the keyboard: with it open, the form scrolls instead of being covered.
            .systemBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Logo / Icon
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.2f), CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Shield,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp)
                )
            }
            
            Spacer(modifier = Modifier.height(24.dp))
            
            Text(
                text = stringResource(R.string.setup_welcome_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            
            Spacer(modifier = Modifier.height(8.dp))
            
            Text(
                text = stringResource(R.string.setup_welcome_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            
            Spacer(modifier = Modifier.height(40.dp))
            
            val minLengthError = stringResource(R.string.setup_error_min_length)
            val maxLengthError = stringResource(R.string.setup_error_max_length)
            val weakReasonTemplate = stringResource(R.string.setup_error_weak_reason)
            val tooWeakTemplate = stringResource(R.string.setup_error_too_weak)
            val mismatchError = stringResource(R.string.setup_error_mismatch)
            val vaultExistsError = stringResource(R.string.setup_error_vault_exists)
            val setupFailedError = stringResource(R.string.setup_error_failed)

            val triggerSetup = triggerSetup@{
                if (isSettingUp) return@triggerSetup
                val score = com.example.domain.security.SecurityAnalyzer.scorePassword(password)
                val reasons = com.example.domain.security.SecurityAnalyzer.getWeaknessReasons(password)
                if (password.length < 8) {
                    errorMessage = minLengthError
                } else if (password.length > 250) {
                    errorMessage = maxLengthError
                } else if (score < 40) {
                    errorMessage = if (reasons.isNotEmpty()) String.format(weakReasonTemplate, reasons.first()) else String.format(tooWeakTemplate, score)
                } else if (password != confirmPassword) {
                    errorMessage = mismatchError
                } else if (!understood) {
                    errorMessage = confirmRecoveryError
                    // The box and this message sit below the fields: with the keyboard up (Done pressed on the
                    // last field) they would be hidden behind it.
                    keyboardController?.hide()
                } else {
                    errorMessage = null
                    coroutineScope.launch {
                        when (viewModel.setupMasterPasswordSync(password)) {
                            SetupResult.VAULT_EXISTS -> {
                                // Never overwrite an existing vault (F17): explain, and re-check which screen applies.
                                errorMessage = vaultExistsError
                                viewModel.retryLaunchCheck()
                            }
                            SetupResult.FAILED -> {
                                // Nothing was kept: Setup stays, the user can simply try again.
                                errorMessage = setupFailedError
                                viewModel.retryLaunchCheck()
                            }
                            SetupResult.CREATED, SetupResult.IN_PROGRESS -> Unit
                        }
                    }
                }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                shape = MaterialTheme.shapes.large,
                border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha=0.1f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val textFieldColors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha=0.5f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface.copy(alpha=0.3f),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = MaterialTheme.colorScheme.onSurface,
                        unfocusedTextColor = MaterialTheme.colorScheme.onSurface
                    )
                    
                    TextField(
                        value = password,
                        onValueChange = { password = it; errorMessage = null },
                        placeholder = { Text(stringResource(R.string.lock_master_password_placeholder), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha=0.05f), MaterialTheme.shapes.small),
                        shape = MaterialTheme.shapes.small,
                        singleLine = true,
                        colors = textFieldColors,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Next
                        ),
                        trailingIcon = {
                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                Icon(
                                    imageVector = if (passwordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = stringResource(R.string.lock_toggle_password_visibility),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    )

                    // How strong the password is, while it is typed (it was only said after tapping Create).
                    if (password.isNotEmpty()) {
                        val score = remember(password) { com.example.domain.security.SecurityAnalyzer.scorePassword(password) }
                        val reason = remember(password) { com.example.domain.security.SecurityAnalyzer.getWeaknessReasons(password).firstOrNull() }
                        // The same rules, in the same order, as the checks when "Create Vault" is tapped: what is
                        // red here is what would be refused there.
                        val weak = stringResource(R.string.security_weak)
                        val (strengthLabel, strengthColor) = when {
                            password.length < 8 -> minLengthError to MaterialTheme.colorScheme.error
                            password.length > 250 -> maxLengthError to MaterialTheme.colorScheme.error
                            score < 40 -> (if (reason != null) "$weak · $reason" else weak) to MaterialTheme.colorScheme.error
                            score <= 70 -> stringResource(R.string.security_medium) to StatusColors.fair
                            else -> stringResource(R.string.security_strong) to StatusColors.good
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinearProgressIndicator(
                                progress = { score / 100f },
                                modifier = Modifier.fillMaxWidth().height(6.dp),
                                color = strengthColor,
                                trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.2f)
                            )
                            Text(
                                text = strengthLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = strengthColor
                            )
                        }
                    }

                    TextField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it; errorMessage = null },
                        placeholder = { Text(stringResource(R.string.setup_confirm_password_placeholder), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha=0.05f), MaterialTheme.shapes.small),
                        shape = MaterialTheme.shapes.small,
                        singleLine = true,
                        colors = textFieldColors,
                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { triggerSetup() }
                        )
                    )
                    
                    // There is no way back in without the Master Password: said here, and agreed to, before the vault exists.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .toggleable(
                                value = understood,
                                role = androidx.compose.ui.semantics.Role.Checkbox,
                                onValueChange = { understood = it; errorMessage = null }
                            )
                            .heightIn(min = 48.dp)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = understood, onCheckedChange = null)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            stringResource(R.string.setup_understand_no_recovery),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    if (errorMessage != null) {
                        Text(
                            text = errorMessage!!,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center
                        )
                    }
                    
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    Button(
                        onClick = { triggerSetup() },
                        enabled = !isSettingUp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        shape = MaterialTheme.shapes.medium,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                    ) {
                        if (isSettingUp) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Text(
                                stringResource(R.string.setup_create_vault_button),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }
        }
    }
}
