package com.example.ui

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.RequiresApi
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.credentials.CreatePasswordRequest
import androidx.credentials.CreatePasswordResponse
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.GetCredentialResponse
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PasswordCredential
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.domerrors.InvalidStateError
import androidx.credentials.exceptions.domerrors.NotAllowedError
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.exceptions.publickeycredential.GetPublicKeyCredentialDomException
import androidx.credentials.provider.PendingIntentHandler
import androidx.credentials.provider.ProviderCreateCredentialRequest
import androidx.credentials.provider.ProviderGetCredentialRequest
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.VaultPassApplication
import com.example.domain.models.EntryPasskeys
import com.example.domain.models.PasskeyRecord
import com.example.domain.models.VaultEntry
import com.example.domain.security.WebAuthn
import com.example.service.AutofillCredentialMatcher
import com.example.service.AutofillSave
import com.example.service.CredentialCaller
import com.example.service.CredentialProviderSupport
import com.example.service.VaultAutofillService
import com.example.ui.screens.LockScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.security.interfaces.ECPublicKey
import kotlin.coroutines.resume

/**
 * Opened by Android's sign-in sheet when the user picks a VaultPass entry (see [CredentialProviderSupport]): unlocks
 * the vault if needed, asks what needs asking, and hands the passkey assertion, new passkey or login back to Android.
 *
 * - Passkeys: the user is verified (unlocking the vault here, else the phone's screen lock) before anything is signed.
 *   An app (not a browser) asks once per app, signing certificate and site, since VaultPass can't check offline that
 *   the app belongs to the site; the site still checks the app's signing certificate in the passkey's origin.
 * - Logins: as autofill. An app VaultPass never filled asks first for logins matched only by `androidapp://`.
 *
 * The window is see-through: nothing is drawn unless there is a lock screen or a question.
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class CredentialProviderActivity : FragmentActivity() {

    private val viewModel: VaultViewModel by viewModels {
        val app = application as VaultPassApplication
        VaultViewModelFactory(app.container.vaultRepository, app.container.settingsRepository)
    }

    private val container get() = (application as VaultPassApplication).container

    /** What the window shows once the vault is open. */
    private sealed class Screen {
        object Nothing : Screen()
        data class Confirm(
            val title: String,
            val entryLabel: String,
            val message: String,
            val confirmLabel: String,
            val onResult: (Boolean) -> Unit
        ) : Screen()
        data class Save(
            val save: AutofillSave.PendingSave,
            val candidates: List<VaultEntry>,
            val initialUpdate: VaultEntry?,
            val defaultTitle: String,
            val onResult: (SaveChoice) -> Unit
        ) : Screen()
    }

    private sealed class SaveChoice {
        data class Save(val update: VaultEntry?, val title: String, val username: String) : SaveChoice()
        object Never : SaveChoice()
        object Cancel : SaveChoice()
    }

    private enum class Verification { VERIFIED, FAILED, UNAVAILABLE }

    private var screen by mutableStateOf<Screen>(Screen.Nothing)

    /** Locked when the request arrived: unlocking here (master password or VaultPass biometrics) verifies the user. */
    private var lockedAtStart = true
    private var started = false

    /** A new passkey is being saved: Back waits, so it is either saved and handed over, or neither. */
    private var saving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lockedAtStart = savedInstanceState?.getBoolean(STATE_LOCKED_AT_START)
            ?: !com.example.service.VaultCredentialProviderService.vaultOpen(container)

        val action = intent.action
        val valid = when (action) {
            CredentialProviderSupport.ACTION_UNLOCK -> PendingIntentHandler.retrieveBeginGetCredentialRequest(intent) != null
            CredentialProviderSupport.ACTION_GET_PASSKEY, CredentialProviderSupport.ACTION_GET_PASSWORD ->
                PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) != null
            CredentialProviderSupport.ACTION_CREATE_PASSKEY, CredentialProviderSupport.ACTION_CREATE_PASSWORD ->
                PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent) != null
            else -> false
        }
        if (!valid) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }

        // Secure from the first frame; cleared only once the setting loads as off.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.settingsRepository.disableScreenshots.collect { disable ->
                    if (disable) {
                        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
            }
        }

        onBackPressedDispatcher.addCallback(this) { cancel() }

        setContent {
            // The stored appearance from the first frame on (not the defaults until the settings arrive).
            val firstAppearance = androidx.compose.runtime.remember { viewModel.settingsRepository.appearanceForFirstFrame() }
            val themeMode by viewModel.settingsRepository.themeMode.collectAsStateWithLifecycle(initialValue = firstAppearance.themeMode)
            val accentColorName by viewModel.settingsRepository.accentColor.collectAsStateWithLifecycle(initialValue = firstAppearance.accentColor)
            val fontSizeName by viewModel.settingsRepository.fontSize.collectAsStateWithLifecycle(initialValue = firstAppearance.fontSize)
            val isUnlocked by viewModel.isUnlocked.collectAsStateWithLifecycle()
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

            LaunchedEffect(isUnlocked) {
                if (isUnlocked) start(action.orEmpty())
            }

            val current = screen
            if (isUnlocked && current is Screen.Nothing) return@setContent
            MyApplicationTheme(
                darkTheme = isDarkTheme,
                amoled = themeMode == 3,
                accentColor = accentColor,
                fontSize = com.example.ui.theme.FontSize.fromName(fontSizeName)
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when {
                        !isUnlocked -> LockScreen(viewModel = viewModel, onShowBiometricPrompt = { showBiometricPrompt() })
                        current is Screen.Confirm -> com.example.ui.screens.AutofillConfirmScreen(
                            title = current.title,
                            entryLabel = current.entryLabel,
                            message = current.message,
                            confirmLabel = current.confirmLabel,
                            onConfirm = { current.onResult(true) },
                            onCancel = { current.onResult(false) }
                        )
                        current is Screen.Save -> com.example.ui.screens.AutofillSaveScreen(
                            targetLabel = saveTargetLabel(current.save),
                            username = current.save.username,
                            password = current.save.password,
                            candidates = current.candidates,
                            initialUpdate = current.initialUpdate,
                            defaultTitle = current.defaultTitle,
                            isWebsite = current.save.webDomain != null,
                            onSave = { update, title, username -> current.onResult(SaveChoice.Save(update, title, username)) },
                            onNever = { current.onResult(SaveChoice.Never) },
                            onCancel = { current.onResult(SaveChoice.Cancel) }
                        )
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_LOCKED_AT_START, lockedAtStart)
    }

    /** Runs the request once the vault is open. Any failure ends it with an error Android passes on to the app. */
    private fun start(action: String) {
        if (started) return
        started = true
        lifecycleScope.launch {
            try {
                when (action) {
                    CredentialProviderSupport.ACTION_UNLOCK -> answerUnlock()
                    CredentialProviderSupport.ACTION_GET_PASSKEY -> getPasskey()
                    CredentialProviderSupport.ACTION_GET_PASSWORD -> getPassword()
                    CredentialProviderSupport.ACTION_CREATE_PASSKEY -> createPasskey()
                    CredentialProviderSupport.ACTION_CREATE_PASSWORD -> createPassword()
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                container.autofillDiagnosticsRepository.logError("Sign-in sheet: ${e.message}")
                if (com.example.BuildConfig.DEBUG) e.printStackTrace()
                when (action) {
                    CredentialProviderSupport.ACTION_GET_PASSKEY, CredentialProviderSupport.ACTION_GET_PASSWORD ->
                        finishGet(GetCredentialUnknownException(e.message))
                    CredentialProviderSupport.ACTION_CREATE_PASSKEY, CredentialProviderSupport.ACTION_CREATE_PASSWORD ->
                        finishCreate(CreateCredentialUnknownException(e.message))
                    else -> cancel()
                }
            }
        }
    }

    /** The vault was locked when the sheet asked: now it's open, Android gets the real entries. */
    private suspend fun answerUnlock() {
        val request = PendingIntentHandler.retrieveBeginGetCredentialRequest(intent) ?: return cancel()
        val response = withContext(Dispatchers.IO) {
            CredentialProviderSupport.beginGetResponse(this@CredentialProviderActivity, request, container)
        }
        val result = Intent()
        PendingIntentHandler.setBeginGetCredentialResponse(result, response)
        setResult(RESULT_OK, result)
        finish()
    }

    private suspend fun getPasskey() {
        val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) ?: return cancel()
        val caller = withContext(Dispatchers.IO) { CredentialProviderSupport.resolveCaller(this@CredentialProviderActivity, request.callingAppInfo) }
        if (caller is CredentialCaller.Untrusted) return finishGet(GetCredentialUnknownException("Untrusted origin"))
        val syncId = intent.getStringExtra(CredentialProviderSupport.EXTRA_SYNC_ID)
        val credentialId = intent.getStringExtra(CredentialProviderSupport.EXTRA_CREDENTIAL_ID)
        val entry = container.vaultRepository.getAllEntriesSync().firstOrNull { it.syncId == syncId && !it.isDecryptionFailed && !it.isDeleted }
        val passkey = entry?.let { EntryPasskeys.passkeys(it) }?.firstOrNull { it.credentialId == credentialId }
            ?: return notAvailable()
        // The option this passkey answers: its site, and its id when the site names the passkeys it accepts.
        val (option, options) = request.credentialOptions.filterIsInstance<GetPublicKeyCredentialOption>().firstNotNullOfOrNull { option ->
            val options = WebAuthn.parseRequestOptions(option.requestJson) ?: return@firstNotNullOfOrNull null
            val rpId = CredentialProviderSupport.rpIdFor(options.rpId, caller) ?: return@firstNotNullOfOrNull null
            if (EntryPasskeys.matches(passkey, rpId, options.allowCredentialIds)) option to options else null
        } ?: return notAvailable()
        val rpId = CredentialProviderSupport.rpIdFor(options.rpId, caller)!!

        if (caller is CredentialCaller.App && !appAllowed(caller, rpId, passkey.label)) return finishGet(GetCredentialCancellationException())
        val verification = verify(getString(R.string.credential_verify_use, rpId))
        if (verification == Verification.FAILED) return finishGet(GetCredentialCancellationException())
        val verified = verification == Verification.VERIFIED
        if (!verified && options.userVerificationRequired) {
            toast(R.string.credential_needs_screen_lock)
            return finishGet(GetPublicKeyCredentialDomException(NotAllowedError(), "User verification is not available"))
        }

        val response = withContext(Dispatchers.Default) {
            val authenticatorData = WebAuthn.authenticatorData(rpId, flags(verified))
            val (clientDataJson, clientDataHash) = clientData(caller, WebAuthn.TYPE_GET, options.challenge, option.clientDataHash)
                ?: return@withContext null
            val privateKey = WebAuthn.privateKey(WebAuthn.decode(passkey.keyValue) ?: return@withContext null)
            WebAuthn.assertionResponseJson(
                credentialId = WebAuthn.decode(passkey.credentialId) ?: return@withContext null,
                clientDataJson = clientDataJson,
                authenticatorData = authenticatorData,
                signature = WebAuthn.sign(privateKey, authenticatorData, clientDataHash),
                userHandle = WebAuthn.decode(passkey.userHandle) ?: return@withContext null
            )
        } ?: return finishGet(GetCredentialUnknownException("The passkey can't be read"))
        val result = Intent()
        PendingIntentHandler.setGetCredentialResponse(result, GetCredentialResponse(PublicKeyCredential(response)))
        setResult(RESULT_OK, result)
        finish()
    }

    private suspend fun getPassword() {
        val request = PendingIntentHandler.retrieveProviderGetCredentialRequest(intent) ?: return cancel()
        val caller = withContext(Dispatchers.IO) { CredentialProviderSupport.resolveCaller(this@CredentialProviderActivity, request.callingAppInfo) }
        val syncId = intent.getStringExtra(CredentialProviderSupport.EXTRA_SYNC_ID)
        val entries = container.vaultRepository.getAllEntriesSync()
        // Checked again here: the login must still be one this caller may get.
        val matches = withContext(Dispatchers.IO) {
            CredentialProviderSupport.passwordMatches(this@CredentialProviderActivity, caller, entries, container.vaultRepository)
        }
        val entry = matches.entries.firstOrNull { it.syncId == syncId } ?: return notAvailable()

        if (caller is CredentialCaller.App) {
            if (matches.asksFirst(entry)) {
                val fill = confirm(
                    title = getString(R.string.autofill_first_use_title),
                    entryLabel = entryLabel(entry),
                    message = getString(R.string.autofill_first_use_message, appDisplayName(caller.packageName)),
                    confirmLabel = getString(R.string.autofill_suggestion_fill)
                )
                if (!fill) return finishGet(GetCredentialCancellationException())
                container.vaultRepository.linkAutofillApp(caller.packageName, entry.syncId)
            }
            // The first fill remembers how the app is signed (trust on first use, shared with autofill).
            if (matches.firstUse) caller.pin?.let { container.vaultRepository.setAutofillAppCertPin(caller.packageName, it) }
        }
        if (container.settingsRepository.autofillCopyTotp.first()) {
            com.example.domain.models.EntryTotp.config(entry)?.let { totp ->
                container.clipboardClearScheduler.copy(
                    getString(R.string.autofill_totp_code),
                    com.example.domain.security.Totp.code(totp, System.currentTimeMillis())
                )
                val clears = container.settingsRepository.clipboardClearTimer.first() > 0
                toast(if (clears) R.string.autofill_totp_copied else R.string.autofill_totp_copied_no_clear)
            }
        }
        val result = Intent()
        PendingIntentHandler.setGetCredentialResponse(result, GetCredentialResponse(PasswordCredential(entry.username, entry.password)))
        setResult(RESULT_OK, result)
        finish()
    }

    private suspend fun createPasskey() {
        val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent) ?: return cancel()
        val callingRequest = request.callingRequest as? CreatePublicKeyCredentialRequest ?: return cancel()
        val caller = withContext(Dispatchers.IO) { CredentialProviderSupport.resolveCaller(this@CredentialProviderActivity, request.callingAppInfo) }
        if (caller is CredentialCaller.Untrusted) return finishCreate(CreateCredentialUnknownException("Untrusted origin"))
        val options = WebAuthn.parseCreationOptions(callingRequest.requestJson)
            ?: return finishCreate(CreateCredentialUnknownException("Unreadable request"))
        val rpId = CredentialProviderSupport.rpIdFor(options.rpId, caller)
            ?: return finishCreate(CreateCredentialUnknownException("No site"))
        if (!options.supportsEs256) return finishCreate(CreateCredentialUnknownException("No supported algorithm"))

        val entries = container.vaultRepository.getAllEntriesSync()
        if (EntryPasskeys.isExcluded(entries, rpId, options.excludeCredentialIds)) {
            toast(R.string.credential_passkey_exists)
            return finishCreate(CreatePublicKeyCredentialDomException(InvalidStateError(), "A passkey for this account is already saved"))
        }
        val accountLabel = options.userName.ifBlank { options.userDisplayName.ifBlank { rpId } }
        val draft = PasskeyRecord(
            credentialId = "",
            rpId = rpId,
            rpName = options.rpName,
            userHandle = WebAuthn.encode(options.userHandle),
            userName = options.userName,
            userDisplayName = options.userDisplayName,
            keyValue = ""
        )
        val psl = withContext(Dispatchers.IO) { VaultAutofillService.loadPublicSuffixList(this@CredentialProviderActivity, null) }
        val target = EntryPasskeys.targetEntry(entries, draft) { entry ->
            AutofillCredentialMatcher.calculateMatchScoreWithReason(entry, AutofillCredentialMatcher.Target.Web(rpId), psl).first > 0
        }
        // A browser's new passkey replaces the account's old one (as an authenticator does); an app's is added next to
        // it, so an app can never delete a passkey.
        val replacesExisting = caller is CredentialCaller.Browser && target != null &&
            EntryPasskeys.passkeys(target).any { EntryPasskeys.sameAccount(it, draft) }
        val message = buildString {
            append(if (target != null) getString(R.string.credential_create_into_entry, target.title) else getString(R.string.credential_create_new_entry))
            if (replacesExisting) append(" ").append(getString(R.string.credential_create_replaces))
            if (caller is CredentialCaller.App) append("\n\n").append(getString(R.string.credential_create_app_note, appDisplayName(caller.packageName), rpId))
        }
        val create = confirm(
            title = getString(R.string.credential_create_title),
            entryLabel = "$accountLabel · $rpId",
            message = message,
            confirmLabel = getString(R.string.credential_create_confirm)
        )
        if (!create) return finishCreate(CreateCredentialCancellationException())
        val verification = verify(getString(R.string.credential_verify_create, rpId))
        if (verification == Verification.FAILED) return finishCreate(CreateCredentialCancellationException())
        val verified = verification == Verification.VERIFIED
        if (!verified && options.userVerificationRequired) {
            toast(R.string.credential_needs_screen_lock)
            return finishCreate(CreatePublicKeyCredentialDomException(NotAllowedError(), "User verification is not available"))
        }

        val keyPair = withContext(Dispatchers.Default) { WebAuthn.generateKeyPair() }
        val credentialId = WebAuthn.newCredentialId()
        val now = System.currentTimeMillis()
        val record = draft.copy(
            credentialId = WebAuthn.encode(credentialId),
            keyValue = WebAuthn.encode(keyPair.private.encoded),
            createdAt = now
        )
        // Worked out first, so nothing is saved that Android can't hand to the site.
        val response = withContext(Dispatchers.Default) {
            val authenticatorData = WebAuthn.authenticatorData(
                rpId, flags(verified), attestedCredentialData = WebAuthn.attestedCredentialData(credentialId, keyPair.public as ECPublicKey)
            )
            // "None" attestation signs nothing: only the client data the app or browser expects is needed.
            val (clientDataJson, _) = clientData(caller, WebAuthn.TYPE_CREATE, options.challenge, callingRequest.clientDataHash)
                ?: return@withContext null
            WebAuthn.registrationResponseJson(credentialId, clientDataJson, authenticatorData, keyPair.public.encoded, options.credProps)
        } ?: return finishCreate(CreateCredentialUnknownException("The app's signing certificate can't be read"))
        if (isFinishing) return
        // Saved before Android gets the passkey: a site must never register a passkey VaultPass lost.
        saving = true
        try {
            val current = target?.let { container.vaultRepository.getEntryById(it.id) }?.takeIf { !it.isDecryptionFailed && !it.isDeleted }
            if (current != null) {
                val fields = EntryPasskeys.withPasskey(current.customFields, record, replaceSameAccount = caller is CredentialCaller.Browser)
                container.vaultRepository.updateEntry(current.copy(customFields = fields, timestamp = now))
            } else {
                container.vaultRepository.insertEntry(
                    VaultEntry(
                        title = options.rpName.ifBlank { psl?.registrableDomain(rpId) ?: rpId },
                        username = options.userName,
                        website = "https://$rpId",
                        customFields = EntryPasskeys.withPasskey(emptyList(), record),
                        timestamp = now
                    )
                )
            }
        } catch (e: Exception) {
            saving = false
            if (e is kotlinx.coroutines.CancellationException) throw e
            container.autofillDiagnosticsRepository.logError("Passkey not saved: ${e.message}")
            toast(R.string.credential_passkey_save_failed)
            return finishCreate(CreateCredentialUnknownException("The passkey could not be saved"))
        }
        if (caller is CredentialCaller.App) {
            CredentialProviderSupport.passkeyAppKey(caller, rpId)?.let { container.settingsRepository.addPasskeyAppAllowed(it) }
        }
        toast(R.string.credential_passkey_saved)
        val result = Intent()
        PendingIntentHandler.setCreateCredentialResponse(result, CreatePublicKeyCredentialResponse(response))
        setResult(RESULT_OK, result)
        finish()
    }

    /** An app or browser saving a login through the sheet: the autofill save screen (new login or new password). */
    private suspend fun createPassword() {
        val request = PendingIntentHandler.retrieveProviderCreateCredentialRequest(intent) ?: return cancel()
        val callingRequest = request.callingRequest as? CreatePasswordRequest ?: return cancel()
        val caller = withContext(Dispatchers.IO) { CredentialProviderSupport.resolveCaller(this@CredentialProviderActivity, request.callingAppInfo) }
        if (caller is CredentialCaller.Untrusted) return finishCreate(CreateCredentialUnknownException("Untrusted origin"))
        val browser = caller as? CredentialCaller.Browser
        val save = AutofillSave.PendingSave(caller.packageName, browser?.host, browser?.scheme, callingRequest.id, callingRequest.password, null)
        val candidates = withContext(Dispatchers.IO) { VaultAutofillService.saveCandidates(this@CredentialProviderActivity, save, container.vaultRepository) }
        val plan = AutofillSave.decide(candidates, save)
        if (plan == AutofillSave.SavePlan.AlreadySaved) {
            toast(R.string.autofill_save_already)
            return finishCreatePassword()
        }
        val psl = withContext(Dispatchers.IO) { VaultAutofillService.loadPublicSuffixList(this@CredentialProviderActivity, null) }
        val defaultTitle = AutofillSave.defaultTitle(save, psl, VaultAutofillService.appLabel(this, save.packageName))
        val choice = suspendCancellableCoroutine { continuation ->
            screen = Screen.Save(
                save = save,
                candidates = candidates.filter { !it.isDecryptionFailed },
                initialUpdate = (plan as? AutofillSave.SavePlan.Update)?.entry,
                defaultTitle = defaultTitle
            ) { choice ->
                screen = Screen.Nothing
                if (continuation.isActive) continuation.resume(choice)
            }
        }
        when (choice) {
            is SaveChoice.Save -> {
                try {
                    val now = System.currentTimeMillis()
                    if (choice.update != null) {
                        container.vaultRepository.updateEntry(AutofillSave.updatedEntry(choice.update, save, now))
                    } else {
                        val title = choice.title.ifBlank { AutofillSave.defaultTitle(save, psl, null) }
                        container.vaultRepository.insertEntry(AutofillSave.newEntry(save, title, choice.username, now))
                    }
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    container.autofillDiagnosticsRepository.logError("Save failed: ${e.message}")
                    toast(R.string.autofill_save_failed)
                    return finishCreate(CreateCredentialUnknownException("The login could not be saved"))
                }
                toast(if (choice.update != null) R.string.autofill_save_updated else R.string.autofill_save_done)
                finishCreatePassword()
            }
            SaveChoice.Never -> {
                viewModel.settingsRepository.addAutofillNeverSave(AutofillSave.neverSaveKey(save.packageName, save.webDomain, psl))
                toast(R.string.autofill_save_never_done)
                finishCreate(CreateCredentialCancellationException())
            }
            SaveChoice.Cancel -> finishCreate(CreateCredentialCancellationException())
        }
    }

    /**
     * An app using a site's passkey for the first time (with this signing certificate): asked once, remembered. The
     * key includes the certificate, so an app reinstalled with another key asks again.
     */
    private suspend fun appAllowed(caller: CredentialCaller.App, rpId: String, account: String): Boolean {
        val key = CredentialProviderSupport.passkeyAppKey(caller, rpId)
        if (key != null && key in container.settingsRepository.passkeyAppsAllowed.first()) return true
        val allowed = confirm(
            title = getString(R.string.credential_passkey_app_title),
            entryLabel = "$account · $rpId",
            message = getString(R.string.credential_passkey_app_message, appDisplayName(caller.packageName), rpId),
            confirmLabel = getString(R.string.credential_continue)
        )
        if (allowed && key != null) container.settingsRepository.addPasskeyAppAllowed(key)
        return allowed
    }

    private fun flags(verified: Boolean): Int =
        WebAuthn.FLAG_UP or WebAuthn.FLAG_BE or WebAuthn.FLAG_BS or if (verified) WebAuthn.FLAG_UV else 0

    /**
     * The client data and its hash. A browser computes its own client data and passes only the hash: VaultPass signs
     * that and returns a placeholder (the browser puts its own back). For an app, VaultPass builds it with the app's
     * origin. Null when the app's origin is unknown.
     */
    private fun clientData(caller: CredentialCaller, type: String, challenge: String, providedHash: ByteArray?): Pair<ByteArray, ByteArray>? =
        when (caller) {
            is CredentialCaller.Browser -> {
                val json = WebAuthn.clientDataJson(type, challenge, caller.origin)
                json to (providedHash ?: WebAuthn.sha256(json))
            }
            is CredentialCaller.App -> caller.origin?.let { origin ->
                val json = WebAuthn.clientDataJson(type, challenge, origin, caller.packageName)
                json to WebAuthn.sha256(json)
            }
            is CredentialCaller.Untrusted -> null
        }

    /**
     * Verifies the user for a passkey: done when the vault was unlocked here; otherwise the phone's screen lock
     * (strong biometrics or PIN, pattern, password). UNAVAILABLE: the phone has no screen lock.
     */
    private suspend fun verify(subtitle: String): Verification {
        if (lockedAtStart) return Verification.VERIFIED
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) return Verification.UNAVAILABLE
        return suspendCancellableCoroutine { continuation ->
            val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    if (continuation.isActive) continuation.resume(Verification.VERIFIED)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (continuation.isActive) continuation.resume(Verification.FAILED)
                }
                // onAuthenticationFailed (a finger not recognised): the prompt stays open for another try.
            })
            prompt.authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle(getString(R.string.credential_verify_title))
                    .setSubtitle(subtitle)
                    .setAllowedAuthenticators(authenticators)
                    .build()
            )
            continuation.invokeOnCancellation { prompt.cancelAuthentication() }
        }
    }

    private suspend fun confirm(title: String, entryLabel: String, message: String, confirmLabel: String): Boolean =
        suspendCancellableCoroutine { continuation ->
            screen = Screen.Confirm(title, entryLabel, message, confirmLabel) { ok ->
                screen = Screen.Nothing
                if (continuation.isActive) continuation.resume(ok)
            }
        }

    /** Back pressed or the request can't be read: the sheet's request ends as cancelled. */
    private fun cancel() {
        if (saving) return
        when (val current = screen) {
            is Screen.Confirm -> return current.onResult(false)
            is Screen.Save -> return current.onResult(SaveChoice.Cancel)
            Screen.Nothing -> Unit
        }
        when (intent.action) {
            CredentialProviderSupport.ACTION_GET_PASSKEY, CredentialProviderSupport.ACTION_GET_PASSWORD ->
                finishGet(GetCredentialCancellationException())
            CredentialProviderSupport.ACTION_CREATE_PASSKEY, CredentialProviderSupport.ACTION_CREATE_PASSWORD ->
                finishCreate(CreateCredentialCancellationException())
            else -> {
                setResult(RESULT_CANCELED)
                finish()
            }
        }
    }

    private fun notAvailable() {
        toast(R.string.credential_not_available)
        finishGet(NoCredentialException())
    }

    private fun finishGet(error: GetCredentialException) {
        val result = Intent()
        PendingIntentHandler.setGetCredentialException(result, error)
        setResult(RESULT_OK, result)
        finish()
    }

    private fun finishCreate(error: CreateCredentialException) {
        val result = Intent()
        PendingIntentHandler.setCreateCredentialException(result, error)
        setResult(RESULT_OK, result)
        finish()
    }

    private fun finishCreatePassword() {
        val result = Intent()
        PendingIntentHandler.setCreateCredentialResponse(result, CreatePasswordResponse())
        setResult(RESULT_OK, result)
        finish()
    }

    private fun toast(message: Int) = android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()

    private fun entryLabel(entry: VaultEntry): String =
        if (entry.username.isNotBlank()) "${entry.title} (${entry.username})" else entry.title

    private fun saveTargetLabel(save: AutofillSave.PendingSave): String {
        val label = save.webDomain?.let { getString(R.string.autofill_pick_target_site, it) }
            ?: getString(R.string.autofill_pick_target_app, appDisplayName(save.packageName))
        return if (save.webScheme == "http") "$label (http)" else label
    }

    /** "Label (package)", or the package alone: the package name is always shown (an app can choose any label). */
    private fun appDisplayName(packageName: String): String {
        val label = VaultAutofillService.appLabel(this, packageName)
        return if (label.isNullOrBlank() || label == packageName) packageName else "$label ($packageName)"
    }

    private val biometricPromptManager by lazy { com.example.security.BiometricPromptManager(this) }

    private fun showBiometricPrompt() {
        biometricPromptManager.showBiometricPrompt(
            settingsRepository = viewModel.settingsRepository,
            subtitle = getString(R.string.credential_unlock_subtitle),
            onSuccess = { dek ->
                // False only when the vault was locked again while it opened.
                if (!viewModel.unlockWithBiometrics(dek)) {
                    withContext(Dispatchers.Main) { toast(R.string.lock_interrupted) }
                }
            },
            onInvalidated = { viewModel.disableBiometricUnlock() }
        )
    }

    private companion object {
        const val STATE_LOCKED_AT_START = "locked_at_start"
    }
}
