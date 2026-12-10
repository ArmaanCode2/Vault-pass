package com.example.ui

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.VaultPassApplication
import com.example.ui.screens.AutofillPickScreen
import com.example.ui.screens.LockScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

open class AutofillAuthActivity : FragmentActivity() {

    private val viewModel: VaultViewModel by viewModels {
        val app = application as VaultPassApplication
        VaultViewModelFactory(app.container.vaultRepository, app.container.settingsRepository)
    }

    /** The page structure the framework adds to the (mutable) authentication PendingIntent's fill-in extras. */
    private var assistStructure: android.app.assist.AssistStructure? = null

    /** Set when started from the "Search VaultPass…" dataset: the user picks one entry to fill. */
    private var pickRequest: com.example.service.AutofillPick.Request? = null
    private var pickInProgress = false

    /** Loaded in the background for pick mode on a web page (site comparison); null until then: exact hosts. */
    @Volatile
    private var publicSuffixList: com.example.service.PublicSuffixList? = null

    /** Set when started from a save request: the token of the login waiting in [com.example.service.AutofillSave.Store]. */
    private var saveToken: String? = null
    private var saveInProgress = false

    /** Set when started from "Generate strong password". */
    private var generateRequest: com.example.service.AutofillPick.GenerateRequest? = null
    private var generateInProgress = false

    /** Started from the Quick Settings tile: search and copy, nothing is filled. */
    private var quickCopy = false

    /** Set when started from a two-factor suggestion: the code (or the login, copying the code) fills on its own. */
    private var totpRequest: com.example.service.AutofillPick.TotpRequest? = null
    private var totpInProgress = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // IntentCompat avoids the typed getParcelableExtra bug on API 33.
        assistStructure = androidx.core.content.IntentCompat.getParcelableExtra(
            intent,
            android.view.autofill.AutofillManager.EXTRA_ASSIST_STRUCTURE,
            android.app.assist.AssistStructure::class.java
        )
        pickRequest = com.example.service.AutofillPick.readRequest(intent)
        saveToken = com.example.service.AutofillSave.readSaveToken(intent)
        generateRequest = com.example.service.AutofillPick.readGenerateRequest(intent)
        quickCopy = com.example.service.AutofillPick.isQuickCopy(intent)
        totpRequest = com.example.service.AutofillPick.readTotpRequest(intent)
        val pendingSave = saveToken?.let { com.example.service.AutofillSave.Store.peek(it) }
        if (saveToken != null && pendingSave == null) {
            android.widget.Toast.makeText(this, R.string.autofill_save_expired, android.widget.Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        if (pickRequest?.webDomain != null || pendingSave != null || generateRequest?.webDomain != null) {
            lifecycleScope.launch(Dispatchers.IO) {
                publicSuffixList = try {
                    com.example.service.PublicSuffixList.get(this@AutofillAuthActivity)
                } catch (e: Exception) {
                    null
                }
            }
        }
        val pickTargetLabel = pickRequest?.let { pickTargetLabel(it) }.orEmpty()
        if (assistStructure == null && pickRequest == null && pendingSave == null && generateRequest == null && !quickCopy && totpRequest == null) {
            (application as VaultPassApplication).container.autofillDiagnosticsRepository
                .logError("Autofill authentication started without EXTRA_ASSIST_STRUCTURE; nothing can be filled.")
        }

        // Secure from the first frame; cleared below only once the setting loads as off.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.settingsRepository.disableScreenshots.collect { disable ->
                    if (disable) {
                        window.setFlags(
                            WindowManager.LayoutParams.FLAG_SECURE,
                            WindowManager.LayoutParams.FLAG_SECURE
                        )
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
            }
        }

        onBackPressedDispatcher.addCallback(this) {
            setResult(RESULT_CANCELED)
            finish()
        }

        setContent {
            // The stored appearance from the first frame on (not the defaults until the settings arrive).
            val firstAppearance = androidx.compose.runtime.remember { viewModel.settingsRepository.appearanceForFirstFrame() }
            val themeMode by viewModel.settingsRepository.themeMode.collectAsStateWithLifecycle(initialValue = firstAppearance.themeMode)
            val accentColorName by viewModel.settingsRepository.accentColor.collectAsStateWithLifecycle(initialValue = firstAppearance.accentColor)
            val fontSizeName by viewModel.settingsRepository.fontSize.collectAsStateWithLifecycle(initialValue = firstAppearance.fontSize)

            val isDarkTheme = when (themeMode) {
                1 -> false
                2, 3 -> true
                else -> isSystemInDarkTheme()
            }
            
            val accentColor = try {
                com.example.ui.theme.AccentColor.valueOf(accentColorName)
            } catch (e: Exception) {
                com.example.ui.theme.AccentColor.BLUE
            }

            val isUnlocked by viewModel.isUnlocked.collectAsStateWithLifecycle()
            val pick = pickRequest
            val generate = generateRequest

            val totp = totpRequest
            LaunchedEffect(isUnlocked) {
                // A two-factor fill needs no choice: it completes as soon as the vault is open.
                if (isUnlocked && totp != null) completeTotp(totp)
            }

            LaunchedEffect(isUnlocked) {
                // Pick, save, generate and quick-copy modes stay open after unlocking: the user chooses first.
                if (isUnlocked && pick == null && pendingSave == null && generate == null && !quickCopy && totp == null) {
                    // Only the form of the app the unlock chip was made for: the structure comes from that app's
                    // fill-in extras, so one naming another app (a browser on some site) gets no answer.
                    val structure = assistStructure?.takeIf {
                        com.example.service.AutofillPick.unlockAllowedFor(intent, it.activityComponent?.packageName)
                    }

                    val app = application as VaultPassApplication
                    var fillResponse: android.service.autofill.FillResponse? = null
                    if (structure != null) {
                        withContext(Dispatchers.IO) {
                            try {
                                fillResponse = com.example.service.VaultAutofillService.buildResponseForStructure(
                                    this@AutofillAuthActivity,
                                    structure,
                                    app.container.vaultRepository,
                                    app.container.autofillDiagnosticsRepository,
                                    manualRequest = com.example.service.AutofillPick.isManualUnlock(intent),
                                    clientState = androidx.core.content.IntentCompat.getParcelableExtra(
                                        intent,
                                        android.view.autofill.AutofillManager.EXTRA_CLIENT_STATE,
                                        Bundle::class.java
                                    ),
                                    neverSaveKeys = app.container.settingsRepository.autofillNeverSave.first(),
                                    inlineRequest = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                                        androidx.core.content.IntentCompat.getParcelableExtra(
                                            intent,
                                            android.view.autofill.AutofillManager.EXTRA_INLINE_SUGGESTIONS_REQUEST,
                                            android.view.inputmethod.InlineSuggestionsRequest::class.java
                                        )
                                    } else {
                                        null
                                    },
                                    relatedAllowed = app.container.settingsRepository.autofillRelatedAllowed.first(),
                                    copyTotpCode = app.container.settingsRepository.autofillCopyTotp.first()
                                )
                            } catch (e: Exception) {
                                if (com.example.BuildConfig.DEBUG) e.printStackTrace()
                            }
                        }
                    }

                    if (fillResponse != null) {
                        val resultIntent = android.content.Intent().apply {
                            putExtra(android.view.autofill.AutofillManager.EXTRA_AUTHENTICATION_RESULT, fillResponse)
                        }
                        setResult(RESULT_OK, resultIntent)
                    } else {
                        setResult(RESULT_CANCELED)
                    }
                    finish()
                }
            }

            // A two-factor fill with the vault open shows nothing (AutofillCodeActivity's window is see-through).
            if (totp != null && isUnlocked) return@setContent
            MyApplicationTheme(
                darkTheme = isDarkTheme,
                amoled = themeMode == 3,
                accentColor = accentColor,
                fontSize = com.example.ui.theme.FontSize.fromName(fontSizeName)
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (pendingSave != null && isUnlocked) {
                        SaveRoute(pendingSave)
                    } else if (generate != null && isUnlocked) {
                        GenerateRoute(generate)
                    } else if (quickCopy && isUnlocked) {
                        QuickCopyRoute()
                    } else if (pick != null && pick.suggestion != null && isUnlocked) {
                        SuggestionRoute(pick, pick.suggestion)
                    } else if (pick != null && isUnlocked) {
                        val entries by viewModel.allDecryptedEntries.collectAsStateWithLifecycle()
                        AutofillPickScreen(
                            entries = entries,
                            showRememberNote = com.example.service.AutofillPick.shouldSaveLink(pick, packageName),
                            targetLabel = pickTargetLabel,
                            askFillAs = pick.fieldId != null,
                            warning = if (pick.signatureChanged) getString(R.string.autofill_pick_signature_changed) else null,
                            confirmationFor = { entry -> mismatchConfirmation(pick, entry) },
                            onPick = { entry, fillAs -> completePick(pick, entry, fillAs) },
                            onCancel = {
                                setResult(RESULT_CANCELED)
                                finish()
                            }
                        )
                    } else {
                        LockScreen(
                            viewModel = viewModel,
                            onShowBiometricPrompt = { showBiometricPrompt() }
                        )
                    }
                }
            }
        }
    }

    /**
     * Suggestion mode: one entry offered with a question (a related site's login, or a login for the website the app
     * names). Filling it allows that pair of sites from then on, or links the app (with its signature).
     */
    @androidx.compose.runtime.Composable
    private fun SuggestionRoute(
        request: com.example.service.AutofillPick.Request,
        suggestion: com.example.service.AutofillPick.Suggestion
    ) {
        val entries by viewModel.allDecryptedEntries.collectAsStateWithLifecycle()
        // The page's site must be the registrable domain the service compares with: wait for the list.
        var siteList by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<com.example.service.PublicSuffixList?>(null) }
        var listReady by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(request.webDomain == null) }
        LaunchedEffect(Unit) {
            if (request.webDomain != null) {
                siteList = withContext(Dispatchers.IO) {
                    try {
                        com.example.service.PublicSuffixList.get(this@AutofillAuthActivity)
                    } catch (e: Exception) {
                        null
                    }
                }
                listReady = true
            }
        }
        val loaded = entries ?: return
        if (!listReady) return
        val entry = loaded.firstOrNull { it.syncId == suggestion.syncId && !it.isDecryptionFailed }
        if (entry == null) {
            LaunchedEffect(Unit) {
                setResult(RESULT_CANCELED)
                finish()
            }
            return
        }
        val pageSite = request.webDomain?.let { com.example.service.AutofillPick.siteOf(it, siteList) ?: it }
        val (title, message) = when (suggestion.kind) {
            com.example.service.AutofillPick.SuggestionKind.RELATED_SITE ->
                getString(R.string.autofill_related_title) to
                    getString(R.string.autofill_related_message, suggestion.site, pageSite ?: request.webDomain.orEmpty())
            com.example.service.AutofillPick.SuggestionKind.APP_WEBSITE ->
                getString(R.string.autofill_app_website_title) to
                    getString(R.string.autofill_app_website_message, appDisplayName(request.packageName), suggestion.site)
            com.example.service.AutofillPick.SuggestionKind.APP_FIRST_USE ->
                getString(R.string.autofill_first_use_title) to
                    getString(R.string.autofill_first_use_message, appDisplayName(request.packageName))
        }
        com.example.ui.screens.AutofillConfirmScreen(
            title = title,
            entryLabel = if (entry.username.isNotBlank()) "${entry.title} (${entry.username})" else entry.title,
            message = message,
            confirmLabel = getString(R.string.autofill_suggestion_fill),
            onConfirm = {
                lifecycleScope.launch {
                    // Stored before the screen closes, so the next fill offers this pair of sites directly.
                    if (suggestion.kind == com.example.service.AutofillPick.SuggestionKind.RELATED_SITE && pageSite != null) {
                        viewModel.settingsRepository.addAutofillRelatedAllowed(
                            com.example.service.RelatedSites.allowedPairKey(pageSite, suggestion.site)
                        )
                    }
                    completePick(request, entry, null)
                }
            },
            onCancel = {
                setResult(RESULT_CANCELED)
                finish()
            }
        )
    }

    /**
     * Generate mode: a password following the site's rules (Apple's list), kept in the encrypted autofill history and,
     * unless the user turns it off, saved as a new login (sign-up) or as the new password of the entry holding the
     * typed current password (change password; the old one goes into the history too). Fills every new-password box.
     */
    @androidx.compose.runtime.Composable
    private fun GenerateRoute(request: com.example.service.AutofillPick.GenerateRequest) {
        val app = application as VaultPassApplication
        val structure = assistStructure
        val typed = androidx.compose.runtime.remember(structure) {
            val roots = structure?.let { listOf(com.example.service.AutofillFieldDetector.roots(it)) }.orEmpty()
            val username = request.usernameId?.let { com.example.service.AutofillSave.findValue(roots, it) }?.trim().orEmpty()
            val current = request.currentPasswordId?.let { com.example.service.AutofillSave.findValue(roots, it) }
            username to current
        }
        var rules by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<com.example.service.PasswordRules?>(null) }
        var updateTarget by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<com.example.domain.models.VaultEntry?>(null) }
        var ready by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
        LaunchedEffect(request) {
            withContext(Dispatchers.IO) {
                rules = request.webDomain?.let { host ->
                    try {
                        com.example.service.PasswordRulesList.get(this@AutofillAuthActivity).forHost(host)
                    } catch (e: Exception) {
                        null
                    }
                }
                val current = typed.second
                if (!current.isNullOrEmpty()) {
                    val probe = com.example.service.AutofillSave.PendingSave(
                        request.packageName, request.webDomain, request.webScheme, typed.first, current, current
                    )
                    updateTarget = com.example.service.VaultAutofillService.saveCandidates(this@AutofillAuthActivity, probe, app.container.vaultRepository)
                        .firstOrNull { !it.isDecryptionFailed && it.password == current }
                }
            }
            ready = true
        }
        if (!ready) return
        val probe = com.example.service.AutofillSave.PendingSave(request.packageName, request.webDomain, request.webScheme, typed.first, "", null)
        val defaultTitle = androidx.compose.runtime.remember(request) {
            com.example.service.AutofillSave.defaultTitle(
                probe, publicSuffixList, com.example.service.VaultAutofillService.appLabel(this, request.packageName)
            )
        }
        com.example.ui.screens.AutofillGenerateScreen(
            targetLabel = pickTargetLabel(com.example.service.AutofillPick.Request(request.packageName, null, null, request.webDomain)),
            generate = { (rules ?: com.example.service.PasswordRules()).generate() },
            rulesSite = if (rules != null) request.webDomain else null,
            updateEntry = updateTarget,
            defaultTitle = defaultTitle,
            defaultUsername = typed.first,
            onUse = { password, save, title, username -> completeGenerate(request, password, save, title, username, updateTarget) },
            onCancel = {
                setResult(RESULT_CANCELED)
                finish()
            }
        )
    }

    private fun completeGenerate(
        request: com.example.service.AutofillPick.GenerateRequest,
        password: String,
        save: Boolean,
        title: String,
        username: String,
        updateTarget: com.example.domain.models.VaultEntry?
    ) {
        if (generateInProgress) return
        generateInProgress = true
        val container = (application as VaultPassApplication).container
        lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val site = request.webDomain ?: request.packageName
            // The password is only filled once it is kept somewhere: a form filled with a password VaultPass lost
            // would lock the user out of the new account.
            try {
                val history = mutableListOf(
                    com.example.repository.AutofillHistoryItem(site, password, com.example.repository.AutofillHistoryItem.Kind.GENERATED, now)
                )
                if (save && updateTarget != null) {
                    history += com.example.repository.AutofillHistoryItem(
                        site, updateTarget.password, com.example.repository.AutofillHistoryItem.Kind.REPLACED, now
                    )
                }
                container.autofillHistoryRepository.add(*history.toTypedArray())
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                container.autofillDiagnosticsRepository.logError("Generated password not stored: ${e.message}")
                android.widget.Toast.makeText(this@AutofillAuthActivity, R.string.autofill_generate_store_failed, android.widget.Toast.LENGTH_LONG).show()
                generateInProgress = false
                return@launch
            }
            try {
                if (save) {
                    val pending = com.example.service.AutofillSave.PendingSave(request.packageName, request.webDomain, request.webScheme, username, password, null)
                    if (updateTarget != null) {
                        container.vaultRepository.updateEntry(com.example.service.AutofillSave.updatedEntry(updateTarget, pending, now))
                    } else {
                        val entryTitle = title.ifBlank { com.example.service.AutofillSave.defaultTitle(pending, publicSuffixList, null) }
                        container.vaultRepository.insertEntry(com.example.service.AutofillSave.newEntry(pending, entryTitle, username, now))
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                container.autofillDiagnosticsRepository.logError("Generated login not saved: ${e.message}")
                android.widget.Toast.makeText(this@AutofillAuthActivity, R.string.autofill_generate_save_failed, android.widget.Toast.LENGTH_LONG).show()
            }
            val builder = com.example.service.AutofillPresentations.dataset(
                this@AutofillAuthActivity, getString(R.string.autofill_generate), null, com.example.service.AutofillPresentations.Kind.GENERATE, null
            )
            request.newPasswordIds.forEach { builder.setValue(it, android.view.autofill.AutofillValue.forText(password)) }
            val result = android.content.Intent().putExtra(android.view.autofill.AutofillManager.EXTRA_AUTHENTICATION_RESULT, builder.build())
            // Android 12+: fill once without keeping the filled values as a suggestion, so the form doesn't look
            // "filled from a dataset" and Android can still offer to save the login after the sign-up.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                result.putExtra(android.view.autofill.AutofillManager.EXTRA_AUTHENTICATION_RESULT_EPHEMERAL_DATASET, true)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    /**
     * Two-factor fill: the entry's current code into the code boxes, or its username and password with the code put on
     * the clipboard (cleared after the user's delay). Worked out now, when the user tapped the suggestion.
     */
    private fun completeTotp(request: com.example.service.AutofillPick.TotpRequest) {
        if (totpInProgress) return
        totpInProgress = true
        val container = (application as VaultPassApplication).container
        lifecycleScope.launch {
            val entry = try {
                container.vaultRepository.getAllEntriesSync().firstOrNull { it.syncId == request.syncId && !it.isDecryptionFailed }
                    // Checked again now: the suggestion may be older than an unlink or a changed website.
                    ?.takeIf {
                        com.example.service.VaultAutofillService.stillMatches(
                            this@AutofillAuthActivity, container.vaultRepository, it,
                            request.packageName, request.webDomain, request.webScheme
                        )
                    }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                null
            }
            val config = entry?.let { com.example.domain.models.EntryTotp.config(it) }
            val code = config?.let { com.example.domain.security.Totp.code(it, System.currentTimeMillis()) }
            val values = when (request.mode) {
                com.example.service.AutofillPick.TotpMode.CODE ->
                    code?.let { com.example.service.AutofillPick.codeValues(it, request.otpIds, request.otpSplit) }.orEmpty()
                com.example.service.AutofillPick.TotpMode.LOGIN ->
                    entry?.let { com.example.service.AutofillPick.fillValues(it, request.usernameId, request.passwordId) }.orEmpty()
            }
            if (values.isEmpty()) {
                setResult(RESULT_CANCELED)
                finish()
                return@launch
            }
            if (request.mode == com.example.service.AutofillPick.TotpMode.LOGIN && code != null) copyTotpCode(code)
            val builder = com.example.service.AutofillPresentations.dataset(
                this@AutofillAuthActivity, entry!!.title, null, com.example.service.AutofillPresentations.Kind.CODE, null
            )
            values.forEach { (id, value) -> builder.setValue(id, android.view.autofill.AutofillValue.forText(value)) }
            val result = android.content.Intent().putExtra(android.view.autofill.AutofillManager.EXTRA_AUTHENTICATION_RESULT, builder.build())
            // Android 12+: fill once and keep the suggestion, so a second tap works out a fresh code (and copies again).
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                result.putExtra(android.view.autofill.AutofillManager.EXTRA_AUTHENTICATION_RESULT_EPHEMERAL_DATASET, true)
            }
            setResult(RESULT_OK, result)
            finish()
        }
    }

    /** Puts [code] on the clipboard (marked sensitive, cleared after the user's delay) and says so. */
    private suspend fun copyTotpCode(code: String) {
        val container = (application as VaultPassApplication).container
        container.clipboardClearScheduler.copy(getString(R.string.autofill_totp_code), code)
        val clears = container.settingsRepository.clipboardClearTimer.first() > 0
        android.widget.Toast.makeText(
            this, if (clears) R.string.autofill_totp_copied else R.string.autofill_totp_copied_no_clear, android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    /** Quick Settings tile: search the vault, then copy the username or password (the clipboard clears itself). */
    @androidx.compose.runtime.Composable
    private fun QuickCopyRoute() {
        val entries by viewModel.allDecryptedEntries.collectAsStateWithLifecycle()
        var chosen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<com.example.domain.models.VaultEntry?>(null) }
        AutofillPickScreen(
            entries = entries,
            showRememberNote = false,
            targetLabel = getString(R.string.quick_copy_subtitle),
            title = getString(R.string.quick_copy_title),
            confirmationFor = { null },
            onPick = { entry, _ -> chosen = entry },
            onCancel = { finish() }
        )
        chosen?.let { entry ->
            com.example.ui.screens.QuickCopyDialog(
                entry = entry,
                onCopy = { label, text ->
                    (application as VaultPassApplication).container.clipboardClearScheduler.copy(label, text)
                    android.widget.Toast.makeText(this, R.string.quick_copy_done, android.widget.Toast.LENGTH_SHORT).show()
                    finish()
                },
                onDismiss = { chosen = null }
            )
        }
    }

    /**
     * Save mode: finds the entries for the save's site or app, then either says the login is already saved or shows
     * the save screen (new entry, or a password update the user confirms).
     */
    @androidx.compose.runtime.Composable
    private fun SaveRoute(save: com.example.service.AutofillSave.PendingSave) {
        val app = application as VaultPassApplication
        var candidates by androidx.compose.runtime.remember {
            androidx.compose.runtime.mutableStateOf<List<com.example.domain.models.VaultEntry>?>(null)
        }
        LaunchedEffect(save) {
            candidates = withContext(Dispatchers.IO) {
                com.example.service.VaultAutofillService.saveCandidates(this@AutofillAuthActivity, save, app.container.vaultRepository)
            }
        }
        val found = candidates ?: return
        val plan = androidx.compose.runtime.remember(found) { com.example.service.AutofillSave.decide(found, save) }
        if (plan == com.example.service.AutofillSave.SavePlan.AlreadySaved) {
            LaunchedEffect(Unit) {
                android.widget.Toast.makeText(this@AutofillAuthActivity, R.string.autofill_save_already, android.widget.Toast.LENGTH_SHORT).show()
                finish()
            }
            return
        }
        val defaultTitle = androidx.compose.runtime.remember(save) {
            com.example.service.AutofillSave.defaultTitle(
                save, publicSuffixList, com.example.service.VaultAutofillService.appLabel(this, save.packageName)
            )
        }
        com.example.ui.screens.AutofillSaveScreen(
            targetLabel = saveTargetLabel(save),
            username = save.username,
            password = save.password,
            candidates = found.filter { !it.isDecryptionFailed },
            initialUpdate = (plan as? com.example.service.AutofillSave.SavePlan.Update)?.entry,
            defaultTitle = defaultTitle,
            isWebsite = save.webDomain != null,
            onSave = { update, title, username -> completeSave(save, update, title, username) },
            onNever = { neverSave(save) },
            onCancel = { finish() }
        )
    }

    private fun saveTargetLabel(save: com.example.service.AutofillSave.PendingSave): String =
        pickTargetLabel(com.example.service.AutofillPick.Request(save.packageName, null, null, save.webDomain))
            .let { label -> if (save.webScheme == "http") "$label (http)" else label }

    /** Writes the new entry or the updated password, then closes. */
    private fun completeSave(
        save: com.example.service.AutofillSave.PendingSave,
        update: com.example.domain.models.VaultEntry?,
        title: String,
        username: String
    ) {
        if (saveInProgress) return
        saveInProgress = true
        val repository = (application as VaultPassApplication).container.vaultRepository
        lifecycleScope.launch {
            val message = try {
                val now = System.currentTimeMillis()
                if (update != null) {
                    repository.updateEntry(com.example.service.AutofillSave.updatedEntry(update, save, now))
                    R.string.autofill_save_updated
                } else {
                    val entryTitle = title.ifBlank { com.example.service.AutofillSave.defaultTitle(save, publicSuffixList, null) }
                    repository.insertEntry(com.example.service.AutofillSave.newEntry(save, entryTitle, username, now))
                    R.string.autofill_save_done
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                (application as VaultPassApplication).container.autofillDiagnosticsRepository.logError("Save failed: ${e.message}")
                R.string.autofill_save_failed
            }
            android.widget.Toast.makeText(this@AutofillAuthActivity, message, android.widget.Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    /** Adds the save's site or app to the "Never save" list, then closes. */
    private fun neverSave(save: com.example.service.AutofillSave.PendingSave) {
        if (saveInProgress) return
        saveInProgress = true
        val key = com.example.service.AutofillSave.neverSaveKey(save.packageName, save.webDomain, publicSuffixList)
        lifecycleScope.launch {
            viewModel.settingsRepository.addAutofillNeverSave(key)
            android.widget.Toast.makeText(this@AutofillAuthActivity, R.string.autofill_save_never_done, android.widget.Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onDestroy() {
        // However the save screen closes, the login waiting for it goes too (not on a rotation).
        if (isFinishing) saveToken?.let { com.example.service.AutofillSave.Store.remove(it) }
        super.onDestroy()
    }

    /** "Filling on the website bank.com" / "Filling in the app Label (package)" for the top of the picker. */
    private fun pickTargetLabel(request: com.example.service.AutofillPick.Request): String {
        request.webDomain?.let { return getString(R.string.autofill_pick_target_site, it) }
        return getString(R.string.autofill_pick_target_app, appDisplayName(request.packageName))
    }

    /** "Label (package)", or the package alone: the package name is always shown (an app can choose any label). */
    private fun appDisplayName(packageName: String): String {
        val label = com.example.service.VaultAutofillService.appLabel(this, packageName)
        return if (label.isNullOrBlank() || label == packageName) packageName else "$label ($packageName)"
    }

    /** The question to ask before filling [entry] into a page of another site; null when no question is needed. */
    private fun mismatchConfirmation(
        request: com.example.service.AutofillPick.Request,
        entry: com.example.domain.models.VaultEntry
    ): String? {
        val pageHost = request.webDomain ?: return null
        val psl = publicSuffixList
        val pageSite = com.example.service.AutofillPick.siteOf(pageHost, psl) ?: pageHost
        val entrySite = com.example.service.AutofillPick.siteMismatch(entry, pageHost, psl)
        if (entrySite == null) {
            return if (com.example.service.AutofillPick.needsHttpConfirmation(request, entry)) {
                getString(R.string.autofill_pick_http_message, pageSite)
            } else {
                null
            }
        }
        return if (entrySite.isEmpty()) {
            getString(R.string.autofill_pick_mismatch_no_site, pageSite)
        } else {
            getString(R.string.autofill_pick_mismatch_message, entrySite, pageSite)
        }
    }

    /**
     * Returns a dataset filling the picked entry into the detected fields (or, for an unrecognised field, the value
     * the user chose: [fillAs]) and, for a native app (never a browser), remembers the choice so that app is offered
     * the entry directly next time.
     */
    private fun completePick(
        request: com.example.service.AutofillPick.Request,
        entry: com.example.domain.models.VaultEntry,
        fillAs: com.example.service.AutofillPick.FillAs?
    ) {
        if (pickInProgress) return
        val (usernameId, passwordId) = com.example.service.AutofillPick.targetFields(
            request.usernameId, request.passwordId, request.fieldId, fillAs
        )
        val dataset = com.example.service.VaultAutofillService.buildEntryDataset(this, entry, usernameId, passwordId)
        if (dataset == null) {
            android.widget.Toast.makeText(this, R.string.autofill_pick_nothing_to_fill, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        pickInProgress = true
        val app = application as VaultPassApplication
        lifecycleScope.launch {
            if (com.example.service.AutofillPick.shouldSaveLink(request, packageName)) {
                try {
                    if (!app.container.vaultRepository.linkAutofillApp(request.packageName, entry.syncId)) {
                        app.container.autofillDiagnosticsRepository.log("Autofill link not saved for ${request.packageName}")
                    }
                    // Remember how the app is signed (after a signature change the user saw the warning and chose).
                    withContext(Dispatchers.IO) {
                        com.example.service.PackageManagerSignerSource(packageManager).signers(request.packageName)
                    }?.let { signers ->
                        val pinned = app.container.vaultRepository.autofillAppCertPin(request.packageName)
                        if (pinned == null || request.signatureChanged) {
                            app.container.vaultRepository.setAutofillAppCertPin(request.packageName, com.example.service.AppSignatureCheck.pinOf(signers))
                        }
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    app.container.autofillDiagnosticsRepository.logError("Could not save autofill link: ${e.message}")
                }
            }
            // Filling a password from an entry with a 2FA setup copies its code too (when the setting is on).
            if (passwordId != null && entry.password.isNotBlank() && app.container.settingsRepository.autofillCopyTotp.first()) {
                com.example.domain.models.EntryTotp.config(entry)?.let {
                    copyTotpCode(com.example.domain.security.Totp.code(it, System.currentTimeMillis()))
                }
            }
            val resultIntent = android.content.Intent().apply {
                putExtra(android.view.autofill.AutofillManager.EXTRA_AUTHENTICATION_RESULT, dataset)
            }
            setResult(RESULT_OK, resultIntent)
            finish()
        }
    }

    private val biometricPromptManager by lazy { com.example.security.BiometricPromptManager(this) }

    private fun showBiometricPrompt() {
        biometricPromptManager.showBiometricPrompt(
            settingsRepository = viewModel.settingsRepository,
            subtitle = "Log in to autofill your credential",
            onSuccess = { dek ->
                // False only when the vault was locked again while it opened.
                if (!viewModel.unlockWithBiometrics(dek)) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        android.widget.Toast.makeText(this@AutofillAuthActivity, R.string.lock_interrupted, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onInvalidated = { viewModel.disableBiometricUnlock() }
        )
    }
}
