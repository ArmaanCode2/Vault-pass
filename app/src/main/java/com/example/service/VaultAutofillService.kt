package com.example.service

import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class VaultAutofillService : AutofillService() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)

    override fun onDestroy() {
        super.onDestroy()
        serviceJob.cancel()
    }

    override fun onConnected() {
        super.onConnected()
        val app = application as com.example.VaultPassApplication
        app.container.autofillDiagnosticsRepository.log("Service connected to Android OS")
    }

    override fun onDisconnected() {
        super.onDisconnected()
        val app = application as com.example.VaultPassApplication
        app.container.autofillDiagnosticsRepository.log("Service disconnected from Android OS")
    }

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        val app = application as com.example.VaultPassApplication
        val diagnostics = app.container.autofillDiagnosticsRepository
        
        diagnostics.updateRequestStart()
        diagnostics.log("--- onFillRequest triggered ---")

        if (cancellationSignal.isCanceled) {
            diagnostics.log("Fill request was pre-cancelled by OS.")
            return
        }

        val callbackInvoked = AtomicBoolean(false)
        fun safeSuccess(response: android.service.autofill.FillResponse?) {
            if (cancellationSignal.isCanceled) return
            if (callbackInvoked.compareAndSet(false, true)) {
                try {
                    callback.onSuccess(response)
                } catch (e: Exception) {
                    diagnostics.logError("Failed to invoke onSuccess: ${e.message}")
                }
            }
        }
        
        // Long-press on a field → "Autofill": the user asked, so a field that isn't recognised still gets
        // "Search VaultPass…".
        val manualRequest = request.flags and FillRequest.FLAG_MANUAL_REQUEST != 0
        if (manualRequest) diagnostics.log("Manual autofill request")
        if (com.example.BuildConfig.DEBUG) recordForm(request)

        try {
            // F12: an auto-lock deadline that passed while the device slept locks before filling.
            app.container.vaultSessionManager.lockIfExpired()
            val dek = app.container.cryptoManager.getSoftwareDek()
            val isUnlocked = dek != null
            dek?.let { java.util.Arrays.fill(it, 0.toByte()) }

            val contexts = request.fillContexts
            if (contexts.isEmpty()) {
                safeSuccess(null)
                return
            }
            val structure = contexts.last().structure
            val clientState = request.clientState
            // The keyboard's request for suggestion chips (Android 11+), null when it shows none.
            val inlineRequest: Any? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) request.inlineSuggestionsRequest else null
            val fillJob = serviceScope.launch(Dispatchers.Default) {
                try {
                    val neverSaveKeys = app.container.settingsRepository.autofillNeverSave.first()
                    val fillResponse = if (isUnlocked) {
                        buildResponseForStructure(
                            this@VaultAutofillService,
                            structure,
                            app.container.vaultRepository,
                            diagnostics,
                            manualRequest,
                            clientState,
                            neverSaveKeys,
                            inlineRequest,
                            app.container.settingsRepository.autofillRelatedAllowed.first(),
                            app.container.settingsRepository.autofillCopyTotp.first()
                        )
                    } else {
                        diagnostics.log("Vault is locked. Launching Authentication Bridge.")
                        buildLockedResponse(structure, manualRequest, clientState, neverSaveKeys, inlineRequest, diagnostics)
                    }
                    safeSuccess(fillResponse)
                } catch (e: Exception) {
                    if (e !is kotlinx.coroutines.CancellationException) {
                        diagnostics.logError("Coroutine matching error: ${e.message}")
                        if (com.example.BuildConfig.DEBUG) e.printStackTrace()
                        safeSuccess(null)
                    }
                }
            }
            cancellationSignal.setOnCancelListener {
                diagnostics.log("Fill request cancellation received from OS.")
                fillJob.cancel()
            }
        } catch (e: Exception) {
            diagnostics.logError("onFillRequest catastrophic error: ${e.message}")
            if (com.example.BuildConfig.DEBUG) e.printStackTrace()
            safeSuccess(null)
        }
    }

    /** Debug builds: saves the form's shape (never typed values) for turning it into a test. */
    private fun recordForm(request: FillRequest) {
        val structure = request.fillContexts.lastOrNull()?.structure ?: return
        val diagnostics = (application as com.example.VaultPassApplication).container.autofillDiagnosticsRepository
        // A received structure may load its data lazily on first access, unsynchronised: load it here, before two
        // threads (this recorder and the fill path) read it.
        structure.windowNodeCount
        serviceScope.launch(Dispatchers.IO) {
            try {
                val form = AutofillFormRecorder.record(AutofillFieldDetector.roots(structure), structure.activityComponent?.packageName)
                val file = AutofillFormRecorder.save(this@VaultAutofillService, form)
                diagnostics.log("Form recorded: ${file.name}")
            } catch (e: Exception) {
                diagnostics.logError("Form recorder failed: ${e.message}")
            }
        }
    }

    /**
     * The locked-vault response: "Tap to unlock VaultPass" attached to the detected login fields (the same detection
     * the unlocked path uses: Android only shows the chip when one of the listed views is focused), plus the save
     * setup, so a login typed by hand while the vault is locked can still be saved.
     */
    private fun buildLockedResponse(
        structure: android.app.assist.AssistStructure,
        manualRequest: Boolean,
        clientState: android.os.Bundle?,
        neverSaveKeys: Set<String>,
        inlineRequest: Any?,
        diagnostics: com.example.repository.AutofillDiagnosticsRepository
    ): android.service.autofill.FillResponse? {
        val fields = AutofillFieldDetector.detect(structure) { message -> diagnostics.log(message) }
        val requestedPackage = structure.activityComponent?.packageName
        val verifiedBrowser = BrowserVerifier.get(this).isVerifiedBrowser(requestedPackage)
        // A manual request's unrecognised field too, unless it is a browser's own UI (no page domain): after
        // unlocking, nothing could be offered there.
        val fallbackId = fields.manualFallback(manualRequest)
            ?.takeIf { !verifiedBrowser || it.webDomain != null }
            ?.takeIf { it.webDomain != null || !AutofillCredentialMatcher.isBrowserPackageName(requestedPackage) }
            ?.id
        val ids = (fields.fieldIds + listOfNotNull(fallbackId) + fields.otpIds).distinct()
        if (ids.isEmpty()) {
            diagnostics.log("Locked vault and no username/password field found; nothing to offer.")
            return null
        }

        // Bound to the app this request really came from: after unlocking, only its form is answered.
        val intent = AutofillPick.createUnlockIntent(this, manualRequest, requestedPackage)
        // Must be mutable: the framework adds EXTRA_ASSIST_STRUCTURE through fill-in extras.
        val pendingIntent = android.app.PendingIntent.getActivity(
            this,
            nextAuthRequestCode(),
            intent,
            authPendingIntentFlags(android.os.Build.VERSION.SDK_INT)
        )
        val builder = android.service.autofill.FillResponse.Builder()
        AutofillPresentations.setUnlock(
            this, builder, ids, pendingIntent.intentSender, getString(com.example.R.string.autofill_unlock),
            AutofillPresentations.inline(inlineRequest)
        )
        // Android 8 can't open the unlock screen from a save, so a save prompt while locked would lose the login.
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val publicSuffixList = loadPublicSuffixList(this, diagnostics)
            saveSetupFor(this, requestedPackage, fields, verifiedBrowser, publicSuffixList, neverSaveKeys, clientState, diagnostics)
                ?.let { (saveInfo, state) -> builder.setSaveInfo(saveInfo).setClientState(state) }
        }
        diagnostics.log("Returned Authentication FillResponse for ${ids.size} field(s)")
        return builder.build()
    }

    /**
     * After the user tapped "Save" in Android's prompt: reads the login from the form and opens the VaultPass save
     * screen (Android 9+), which unlocks the vault if needed and asks before writing. Android 8 can't open a screen
     * from a save, so there the login is saved directly while the vault is unlocked.
     */
    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val app = application as com.example.VaultPassApplication
        val diagnostics = app.container.autofillDiagnosticsRepository
        diagnostics.log("onSaveRequest triggered")
        val state = AutofillSave.readState(request.clientState)
        val structures = request.fillContexts.map { AutofillFieldDetector.roots(it.structure) }
        serviceScope.launch(Dispatchers.Default) {
            try {
                val verifiedBrowser = BrowserVerifier.get(this@VaultAutofillService).isVerifiedBrowser(state?.packageName)
                val pending = AutofillSave.pendingSave(state, structures, verifiedBrowser, packageName)
                if (pending == null) {
                    diagnostics.log("Save request without a login to save")
                    callback.onSuccess()
                    return@launch
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                    val token = AutofillSave.Store.put(pending)
                    // The login leaves memory when the screen closes, or after the expiry if it never opens.
                    android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed({ AutofillSave.Store.remove(token) }, AutofillSave.Store.TTL_MS)
                    val pendingIntent = android.app.PendingIntent.getActivity(
                        this@VaultAutofillService,
                        nextAuthRequestCode(),
                        AutofillSave.createSaveIntent(this@VaultAutofillService, token),
                        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_CANCEL_CURRENT
                    )
                    diagnostics.log("Save request handed to the save screen")
                    callback.onSuccess(pendingIntent.intentSender)
                } else {
                    // Answer Android first (the save UI is waiting), then save and tell the user how it went.
                    callback.onSuccess()
                    val message = try {
                        saveWithoutScreen(pending)
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        diagnostics.logError("Save failed: ${e.message}")
                        com.example.R.string.autofill_save_failed
                    }
                    kotlinx.coroutines.withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(this@VaultAutofillService, message, android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                diagnostics.logError("Save request failed: ${e.message}")
                try {
                    callback.onFailure("VaultPass could not save this login")
                } catch (ignored: Exception) {
                }
            }
        }
    }

    /**
     * Android 8.x: saves [pending] without a screen, only while the vault is unlocked and only as a new entry: a save
     * fires when the form is sent, before the site says whether the password worked, so a saved password is never
     * replaced without the save screen's confirmation. Returns the message to show.
     */
    private suspend fun saveWithoutScreen(pending: AutofillSave.PendingSave): Int {
        val container = (application as com.example.VaultPassApplication).container
        container.vaultSessionManager.lockIfExpired()
        val dek = container.cryptoManager.getSoftwareDek() ?: return com.example.R.string.autofill_save_locked
        java.util.Arrays.fill(dek, 0.toByte())
        val repository = container.vaultRepository
        val candidates = saveCandidates(this, pending, repository)
        val plan = AutofillSave.decide(candidates, pending)
        return when (AutofillSave.autoSave(plan, pending, candidates)) {
            AutofillSave.AutoSave.ALREADY_SAVED -> com.example.R.string.autofill_save_already
            AutofillSave.AutoSave.OPEN_APP -> com.example.R.string.autofill_save_open_app
            AutofillSave.AutoSave.INSERT -> {
                val title = AutofillSave.defaultTitle(pending, loadPublicSuffixList(this, null), appLabel(this, pending.packageName))
                repository.insertEntry(AutofillSave.newEntry(pending, title, pending.username, System.currentTimeMillis()))
                com.example.R.string.autofill_save_done
            }
        }
    }

    companion object {
        /**
         * Android's autofill guide: no more than 20 datasets per response (Binder transaction size). The best
         * matches come first; "Search VaultPass…" (and a manual request's search on the focused field) always fit.
         */
        const val MAX_DATASETS = 20

        private val authRequestCodes = java.util.concurrent.atomic.AtomicInteger(
            (System.currentTimeMillis() and 0x3FFFFFFF).toInt()
        )

        /** A request code not used by an earlier, possibly still displayed, authentication PendingIntent. */
        private fun nextAuthRequestCode(): Int = authRequestCodes.incrementAndGet() and 0x7FFFFFFF

        /**
         * FLAG_MUTABLE exists from API 31 (and is required there for fill-in extras); below 31 PendingIntents
         * are mutable unless FLAG_IMMUTABLE is set.
         */
        @android.annotation.SuppressLint("InlinedApi")
        internal fun authPendingIntentFlags(sdkInt: Int): Int =
            if (sdkInt >= android.os.Build.VERSION_CODES.S) {
                android.app.PendingIntent.FLAG_MUTABLE or android.app.PendingIntent.FLAG_CANCEL_CURRENT
            } else {
                android.app.PendingIntent.FLAG_CANCEL_CURRENT
            }

        /**
         * Whether [entry] is still a match for the app or page a two-factor suggestion was made for. That
         * suggestion's intent can be used long after it was made, and again: since then the app may have been
         * unlinked, the entry's website changed, or the app replaced by another one under the same name.
         * [webDomain] and [webScheme] are the page a verified browser showed (null for an app).
         */
        internal suspend fun stillMatches(
            context: android.content.Context,
            vaultRepository: com.example.repository.VaultRepository,
            entry: com.example.domain.models.VaultEntry,
            packageName: String,
            webDomain: String?,
            webScheme: String?
        ): Boolean = kotlinx.coroutines.withContext(Dispatchers.IO) {
            val verifiedBrowser = BrowserVerifier.get(context).isVerifiedBrowser(packageName)
            // The page was a verified browser's: without the browser there is no page to match.
            if (webDomain != null && !verifiedBrowser) return@withContext false
            val linkableApp = !verifiedBrowser && AutofillCredentialMatcher.canLinkPackage(packageName) &&
                packageName != context.packageName
            val linkedSyncIds = if (linkableApp) {
                // As in buildResponseForStructure: a changed signature, or a pin that can't be read, gets nothing.
                val pinned = try {
                    vaultRepository.autofillAppCertPin(packageName)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    return@withContext false
                }
                val (result, _) = AppSignatureCheck.check(pinned, PackageManagerSignerSource(context.packageManager).signers(packageName))
                if (result == AppSignatureCheck.Result.CHANGED) return@withContext false
                try {
                    vaultRepository.linkedAutofillSyncIds(packageName)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    emptySet()
                }
            } else {
                emptySet()
            }
            val relatedSites = if (verifiedBrowser) {
                try {
                    RelatedSites.get(context)
                } catch (e: Exception) {
                    null
                }
            } else {
                null
            }
            AutofillCredentialMatcher.matchEntries(
                entries = listOf(entry),
                requestedPackage = packageName,
                requestedWebDomain = webDomain,
                publicSuffixList = loadPublicSuffixList(context, null),
                verifiedBrowser = verifiedBrowser,
                linkedSyncIds = linkedSyncIds,
                webScheme = webScheme,
                relatedSites = relatedSites
            ).isNotEmpty()
        }

        /** The Public Suffix List, or null (exact host matches only) when it can't be loaded. Off the main thread. */
        internal fun loadPublicSuffixList(
            context: android.content.Context,
            diagnostics: com.example.repository.AutofillDiagnosticsRepository?
        ): PublicSuffixList? = try {
            PublicSuffixList.get(context)
        } catch (e: Exception) {
            diagnostics?.logError("Public Suffix List unavailable, exact host matches only: ${e.message}")
            null
        }

        /** The app's label, or null when it can't be read. */
        internal fun appLabel(context: android.content.Context, packageName: String): String? = try {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
        } catch (e: Exception) {
            null
        }

        /**
         * The save prompt for a fill response: SaveInfo and client state, or null when nothing should be saved here
         * (no login field, VaultPass itself, a browser's own UI, an unverified app using a browser's package name, or
         * a site or app on the "Never save" list). The page domain only counts from a [verifiedBrowser], as for filling.
         */
        internal fun saveSetupFor(
            context: android.content.Context,
            requestedPackage: String?,
            fields: DetectedLoginFields<android.view.autofill.AutofillId>,
            verifiedBrowser: Boolean,
            publicSuffixList: PublicSuffixList?,
            neverSaveKeys: Set<String>,
            previousState: android.os.Bundle?,
            diagnostics: com.example.repository.AutofillDiagnosticsRepository?
        ): Pair<android.service.autofill.SaveInfo, android.os.Bundle>? {
            if (requestedPackage.isNullOrBlank() || requestedPackage == context.packageName) return null
            val host = if (verifiedBrowser) {
                AutofillCredentialMatcher.extractHost(fields.webDomain) ?: return null
            } else {
                if (AutofillCredentialMatcher.isBrowserPackageName(requestedPackage)) return null
                null
            }
            if (AutofillSave.neverSaveKey(requestedPackage, host, publicSuffixList) in neverSaveKeys) {
                diagnostics?.log("Save not offered: on the Never save list")
                return null
            }
            val previousUsername = AutofillSave.previousUsernameId(previousState, requestedPackage, fields.webDomain, fields.passwordId)
            val saveFields = AutofillSave.saveFields(fields, previousUsername) ?: return null
            val saveInfo = buildSaveInfo(saveFields, android.os.Build.VERSION.SDK_INT) ?: return null
            diagnostics?.log("Save offered (username step: ${saveFields.isUsernameStep}, earlier username field: ${previousUsername != null})")
            val state = AutofillSave.SaveState(requestedPackage, fields.webDomain, fields.webScheme, saveFields)
            return saveInfo to AutofillSave.clientState(state)
        }

        /**
         * Save when the password field holds a value (or, on a username step, the username field: the save waits for
         * the password page, Android 10+). Also when the fields just disappear (apps that keep the login screen open).
         */
        internal fun buildSaveInfo(
            fields: AutofillSave.SaveFields<android.view.autofill.AutofillId>,
            sdkInt: Int
        ): android.service.autofill.SaveInfo? {
            if (fields.isUsernameStep && sdkInt < android.os.Build.VERSION_CODES.Q) return null
            val type = when {
                fields.isUsernameStep -> android.service.autofill.SaveInfo.SAVE_DATA_TYPE_USERNAME
                fields.usernameId != null -> android.service.autofill.SaveInfo.SAVE_DATA_TYPE_PASSWORD or
                    android.service.autofill.SaveInfo.SAVE_DATA_TYPE_USERNAME
                else -> android.service.autofill.SaveInfo.SAVE_DATA_TYPE_PASSWORD
            }
            var flags = android.service.autofill.SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE
            if (fields.isUsernameStep) flags = flags or android.service.autofill.SaveInfo.FLAG_DELAY_SAVE
            val builder = android.service.autofill.SaveInfo.Builder(type, arrayOf(fields.requiredId)).setFlags(flags)
            if (fields.optionalIds.isNotEmpty()) builder.setOptionalIds(fields.optionalIds.toTypedArray())
            return builder.build()
        }

        /** The entries autofill would offer for the save's site or app (the candidates for a password update). */
        suspend fun saveCandidates(
            context: android.content.Context,
            save: AutofillSave.PendingSave,
            vaultRepository: com.example.repository.VaultRepository
        ): List<com.example.domain.models.VaultEntry> {
            val linkedSyncIds = if (save.webDomain == null) vaultRepository.linkedAutofillSyncIds(save.packageName) else emptySet()
            return AutofillCredentialMatcher.matchEntries(
                entries = vaultRepository.getAllEntriesSync(),
                requestedPackage = save.packageName,
                requestedWebDomain = save.webDomain,
                publicSuffixList = loadPublicSuffixList(context, null),
                verifiedBrowser = save.webDomain != null,
                linkedSyncIds = linkedSyncIds,
                webScheme = save.webScheme
            ).map { it.entry }
        }

        /** Debug log line for one match: position, score and reason only, never the entry's title or username. */
        internal fun matchLogLine(index: Int, match: AutofillCredentialMatcher.ScoredEntry): String =
            "MATCH #${index + 1}: Score=${match.score}, Reason='${match.reason}'"

        /** Debug log line for a built dataset: its number and which fields it fills, never entry content. */
        internal fun datasetLogLine(number: Int, usernamePopulated: Boolean, passwordPopulated: Boolean): String =
            "DATASET BUILT #$number: UsernamePopulated=$usernamePopulated, PasswordPopulated=$passwordPopulated"

        suspend fun buildResponseForStructure(
            context: android.content.Context,
            structure: android.app.assist.AssistStructure,
            vaultRepository: com.example.repository.VaultRepository,
            diagnostics: com.example.repository.AutofillDiagnosticsRepository? = null,
            manualRequest: Boolean = false,
            clientState: android.os.Bundle? = null,
            neverSaveKeys: Set<String> = emptySet(),
            inlineRequest: Any? = null,
            relatedAllowed: Set<String> = emptySet(),
            copyTotpCode: Boolean = true
        ): android.service.autofill.FillResponse? {
            diagnostics?.log("Vault is unlocked. Analyzing AssistStructure...")

            val componentName = structure.activityComponent
            val requestedPackageName: String? = componentName?.packageName
            diagnostics?.log("Detected PackageName: $requestedPackageName")

            // Same field detection as the locked (authentication) path in onFillRequest.
            val fields = AutofillFieldDetector.detect(structure) { message -> diagnostics?.log(message) }
            val usernameId = fields.usernameId
            val passwordId = fields.passwordId
            val requestedWebDomain = fields.webDomain
            val requestedWebScheme = fields.webScheme

            diagnostics?.updatePackageAndDomain(requestedPackageName, requestedWebDomain)
            // A webDomain is only trusted from a browser whose signing certificate is in the bundled privileged list.
            val verifiedBrowser = BrowserVerifier.get(context).isVerifiedBrowser(requestedPackageName)
            if (requestedWebDomain != null && !verifiedBrowser) {
                diagnostics?.log("WebDomain ignored: $requestedPackageName is not a verified browser")
            }

            // Parsed once and cached; this function always runs on a background dispatcher.
            val publicSuffixList = loadPublicSuffixList(context, diagnostics)
            val saveSetup = saveSetupFor(context, requestedPackageName, fields, verifiedBrowser, publicSuffixList, neverSaveKeys, clientState, diagnostics)
            val inline = AutofillPresentations.inline(inlineRequest)
            val pickWebDomain = if (verifiedBrowser) AutofillCredentialMatcher.extractHost(requestedWebDomain) else null
            val pickScheme = if (verifiedBrowser) requestedWebScheme else null

            // A native app: the package must be signed as when VaultPass first filled it (trust on first use).
            val linkableApp = requestedPackageName != null && !verifiedBrowser &&
                AutofillCredentialMatcher.canLinkPackage(requestedPackageName) && requestedPackageName != context.packageName
            var newPin: String? = null
            var signatureChanged = false
            var firstUse = false
            if (linkableApp) {
                var pinReadFailed = false
                val pinned = try {
                    vaultRepository.autofillAppCertPin(requestedPackageName!!)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    pinReadFailed = true
                    null
                }
                val (result, pin) = AppSignatureCheck.check(pinned, PackageManagerSignerSource(context.packageManager).signers(requestedPackageName!!))
                diagnostics?.log("App signature check: $result")
                // A pin that can't be read is treated like a changed signature (fail closed).
                signatureChanged = result == AppSignatureCheck.Result.CHANGED || pinReadFailed
                firstUse = !pinReadFailed && AppSignatureCheck.isFirstUse(pinned, result)
                newPin = pin
            }

            val entries = vaultRepository.getAllEntriesSync()
            // Entries the user linked to this app via "Search VaultPass…" (never for browsers).
            val linkedSyncIds = if (linkableApp && !signatureChanged) {
                try {
                    vaultRepository.linkedAutofillSyncIds(requestedPackageName!!)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    diagnostics?.logError("Could not read autofill app links: ${e.message}")
                    emptySet()
                }
            } else {
                emptySet()
            }
            val relatedSites = if (verifiedBrowser) {
                try {
                    RelatedSites.get(context)
                } catch (e: Exception) {
                    diagnostics?.logError("Related sites list unavailable: ${e.message}")
                    null
                }
            } else {
                null
            }
            val scoredMatches = if (signatureChanged) {
                diagnostics?.log("App signature changed: only 'Search VaultPass' is offered")
                emptyList()
            } else {
                AutofillCredentialMatcher.matchEntries(
                    entries = entries,
                    requestedPackage = requestedPackageName,
                    requestedWebDomain = requestedWebDomain,
                    publicSuffixList = publicSuffixList,
                    verifiedBrowser = verifiedBrowser,
                    linkedSyncIds = linkedSyncIds,
                    webScheme = requestedWebScheme,
                    relatedSites = relatedSites
                )
            }
            scoredMatches.forEachIndexed { index, match -> diagnostics?.log(matchLogLine(index, match)) }
            // A related site's login is offered directly once the user allowed that pair of sites; until then it
            // asks first. Either way it says which site the login was saved for.
            val pageSite = pickWebDomain?.let { publicSuffixList?.registrableDomain(it) ?: it }
            val (relatedAskFirst, notRelatedAsk) = scoredMatches.partition { match ->
                val site = match.relatedSite
                site != null && (pageSite == null || RelatedSites.allowedPairKey(pageSite, site) !in relatedAllowed)
            }
            // First fill for an app with no pin: an entry matched only by its androidapp:// website (it may come from
            // sync, so any app using that package name could be asking) asks first; a link the user made here doesn't.
            val (firstUseAsk, direct) = notRelatedAsk.partition { match ->
                firstUse && match.entry.syncId !in linkedSyncIds
            }
            val matchedEntries = direct.map { it.entry }

            // The websites the app names (its asset statements): those sites' logins, offered with a question.
            val claimSuggestions = if (linkableApp && !signatureChanged) {
                val hosts = AppWebsites.claimedHosts(context, requestedPackageName!!)
                val shown = scoredMatches.map { it.entry.id }.toSet()
                hosts.flatMap { host ->
                    val site = publicSuffixList?.registrableDomain(host) ?: host
                    entries.filter { entry ->
                        entry.id !in shown && !entry.isDecryptionFailed &&
                            AutofillCredentialMatcher.calculateMatchScoreWithReason(
                                entry, AutofillCredentialMatcher.Target.Web(host), publicSuffixList
                            ).first > 0
                    }.map { it to site }
                }.distinctBy { it.first.id }.take(MAX_SUGGESTIONS)
            } else {
                emptyList()
            }
            if (claimSuggestions.isNotEmpty()) diagnostics?.log("Suggestions for the app's own website: ${claimSuggestions.size}")

            diagnostics?.log("Total matching entries found: ${matchedEntries.size}")
            diagnostics?.log("Target Username AutofillId: $usernameId")
            diagnostics?.log("Target Password AutofillId: $passwordId")

            diagnostics?.updateMatches(matchedEntries.size, if (usernameId != null || passwordId != null) matchedEntries.size else 0)

            // Manual request on a text field that isn't a detected login field: "Search VaultPass…" on that field too
            // (for a verified browser only on an identified page). The picker asks whether to fill the username or
            // the password there, and never links the app.
            val fallback = fields.manualFallback(manualRequest)
            val fallbackDomain = if (verifiedBrowser) AutofillCredentialMatcher.extractHost(fallback?.webDomain) else null
            val offerFallback = fallback != null && !requestedPackageName.isNullOrBlank() && (!verifiedBrowser || fallbackDomain != null)
            val hasLoginFields = usernameId != null || passwordId != null
            // "Search VaultPass…": offered to native apps and to verified browsers on an identified page (only apps get
            // a saved link).
            val offerSearch = hasLoginFields && !requestedPackageName.isNullOrBlank() && (!verifiedBrowser || pickWebDomain != null)
            // "Generate strong password" on sign-up and change-password forms.
            val offerGenerate = hasLoginFields && fields.newPasswordIds.isNotEmpty() && !requestedPackageName.isNullOrBlank() &&
                requestedPackageName != context.packageName &&
                (if (verifiedBrowser) pickWebDomain != null else !AutofillCredentialMatcher.isBrowserPackageName(requestedPackageName))
            val relatedShown = relatedAskFirst.take(MAX_SUGGESTIONS)
            val firstUseShown = firstUseAsk.take(MAX_SUGGESTIONS)
            // Two-factor codes: the code boxes get the current code of the matching entries with a TOTP setup.
            val totpEntries = if (fields.otpIds.isNotEmpty() && !requestedPackageName.isNullOrBlank()) {
                matchedEntries.filter { com.example.domain.models.EntryTotp.config(it) != null }.take(MAX_SUGGESTIONS)
            } else {
                emptyList()
            }
            if (totpEntries.isNotEmpty()) diagnostics?.log("Two-factor code suggestions: ${totpEntries.size}")

            // Keyboard chips: the entries get theirs first; one chip stays free for the pinned search chip.
            if (offerSearch || offerFallback) inline?.reservePinned()

            if (!hasLoginFields && totpEntries.isEmpty()) {
                val fallbackDataset = if (offerFallback) buildFallbackDataset(context, requestedPackageName!!, fallbackDomain, fallback!!, verifiedBrowser, signatureChanged, inline) else null
                if (fallbackDataset != null) {
                    diagnostics?.log("Manual request: 'Search VaultPass' offered on the focused field")
                    return android.service.autofill.FillResponse.Builder().addDataset(fallbackDataset).build()
                }
                diagnostics?.log("Empty response (no valid fields found)")
                return null
            }

            val extraCount = listOf(offerSearch, offerFallback, offerGenerate).count { it } +
                relatedShown.size + firstUseShown.size + claimSuggestions.size + totpEntries.size
            if (matchedEntries.isEmpty() && extraCount == 0 && saveSetup == null) {
                diagnostics?.log("Empty response (no matches and no requesting package)")
                return null
            }

            val responseBuilder = android.service.autofill.FillResponse.Builder()
            var datasetsAdded = 0
            val entryLimit = MAX_DATASETS - extraCount
            val relatedOf = direct.associate { it.entry.id to it.relatedSite }

            for (entry in matchedEntries) {
                if (datasetsAdded == entryLimit) {
                    diagnostics?.log("Dataset limit reached; further matches are reachable through 'Search VaultPass'")
                    break
                }
                // An allowed related site's login still names the site it was saved for.
                val subtitle = relatedOf[entry.id]?.let { suggestionSubtitle(context, entry, it) } ?: entry.username.takeIf { it.isNotBlank() }
                // An entry with a TOTP setup fills through VaultPass, which then copies its current code.
                val copiesCode = copyTotpCode && passwordId != null && com.example.domain.models.EntryTotp.config(entry) != null &&
                    AutofillPick.fillValues(entry, usernameId, passwordId).isNotEmpty()
                val dataset = if (copiesCode) {
                    buildPickDataset(
                        context, AutofillPick.createTotpIntent(
                            context, AutofillPick.TotpRequest(
                                requestedPackageName!!, pickWebDomain, pickScheme, entry.syncId, AutofillPick.TotpMode.LOGIN, usernameId, passwordId
                            )
                        ),
                        listOfNotNull(usernameId, passwordId), entry.title, subtitle, AutofillPresentations.Kind.ENTRY, inline
                    )
                } else {
                    buildEntryDataset(context, entry, usernameId, passwordId, inline, subtitle)
                }
                if (dataset != null) {
                    responseBuilder.addDataset(dataset)
                    datasetsAdded++
                    val usernamePopulated = usernameId != null && entry.username.isNotBlank()
                    val passwordPopulated = passwordId != null && entry.password.isNotBlank()
                    diagnostics?.log(datasetLogLine(datasetsAdded, usernamePopulated, passwordPopulated))
                }
            }

            totpEntries.forEach { entry ->
                val request = AutofillPick.TotpRequest(
                    requestedPackageName!!, pickWebDomain, pickScheme, entry.syncId, AutofillPick.TotpMode.CODE,
                    otpIds = fields.otpIds, otpSplit = fields.otpSplit
                )
                val subtitle = if (entry.username.isNotBlank()) "${entry.title} · ${entry.username}" else entry.title
                buildPickDataset(
                    context, AutofillPick.createTotpIntent(context, request), fields.otpIds,
                    context.getString(com.example.R.string.autofill_totp_code), subtitle, AutofillPresentations.Kind.CODE, inline
                )?.let { responseBuilder.addDataset(it) }
            }

            val loginIds = listOfNotNull(usernameId, passwordId)
            fun suggestionDataset(entry: com.example.domain.models.VaultEntry, suggestion: AutofillPick.Suggestion, webDomain: String?, subtitle: String?) =
                buildPickDataset(
                    context, AutofillPick.createIntent(
                        context, requestedPackageName!!, webDomain, usernameId, passwordId, webScheme = pickScheme, suggestion = suggestion
                    ),
                    loginIds, entry.title, subtitle, AutofillPresentations.Kind.ENTRY, inline
                )
            relatedShown.forEach { match ->
                val site = match.relatedSite!!
                suggestionDataset(match.entry, AutofillPick.Suggestion(match.entry.syncId, site, AutofillPick.SuggestionKind.RELATED_SITE),
                    pickWebDomain, suggestionSubtitle(context, match.entry, site))?.let { responseBuilder.addDataset(it) }
            }
            firstUseShown.forEach { match ->
                suggestionDataset(match.entry, AutofillPick.Suggestion(match.entry.syncId, requestedPackageName!!, AutofillPick.SuggestionKind.APP_FIRST_USE),
                    null, match.entry.username.takeIf { it.isNotBlank() })?.let { responseBuilder.addDataset(it) }
            }
            claimSuggestions.forEach { (entry, site) ->
                suggestionDataset(entry, AutofillPick.Suggestion(entry.syncId, site, AutofillPick.SuggestionKind.APP_WEBSITE),
                    null, suggestionSubtitle(context, entry, site))?.let { responseBuilder.addDataset(it) }
            }
            if (offerGenerate) {
                val request = AutofillPick.GenerateRequest(
                    requestedPackageName!!, pickWebDomain, pickScheme, fields.newPasswordIds, usernameId,
                    if (fields.formKind == LoginFormKind.CHANGE_PASSWORD) passwordId else null
                )
                buildPickDataset(
                    context, AutofillPick.createGenerateIntent(context, request), fields.newPasswordIds,
                    context.getString(com.example.R.string.autofill_generate), null, AutofillPresentations.Kind.GENERATE, inline
                )?.let { responseBuilder.addDataset(it) }
            }
            if (offerSearch) {
                buildPickDataset(
                    context, AutofillPick.createIntent(
                        context, requestedPackageName!!, pickWebDomain, usernameId, passwordId, webScheme = pickScheme,
                        signatureChanged = signatureChanged
                    ),
                    loginIds, context.getString(com.example.R.string.autofill_search_vault), null,
                    AutofillPresentations.Kind.SEARCH, inline, pinned = true
                )?.let {
                    responseBuilder.addDataset(it)
                    diagnostics?.log("Added 'Search VaultPass' dataset for $requestedPackageName")
                }
            }
            if (offerFallback) {
                buildFallbackDataset(context, requestedPackageName!!, fallbackDomain, fallback!!, verifiedBrowser, signatureChanged, inline)?.let {
                    responseBuilder.addDataset(it)
                    diagnostics?.log("Manual request: 'Search VaultPass' offered on the focused field")
                }
            }
            // A site with no saved login still gets the save prompt.
            saveSetup?.let { (saveInfo, state) -> responseBuilder.setSaveInfo(saveInfo).setClientState(state) }
            if (datasetsAdded == 0 && extraCount == 0 && saveSetup == null) {
                diagnostics?.log("Empty response (matched entries have nothing to fill)")
                return null
            }

            // First fill for this app (or a proven key rotation): remember how it is signed.
            if (newPin != null && datasetsAdded > 0) {
                try {
                    vaultRepository.setAutofillAppCertPin(requestedPackageName!!, newPin)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    diagnostics?.logError("Could not store the app's signature: ${e.message}")
                }
            }

            diagnostics?.log("FillResponse generated? YES (Datasets built: $datasetsAdded)")
            return responseBuilder.build()
        }

        /** "Search VaultPass…" on a manual request's unrecognised [fallback] field (the picker asks what goes in). */
        private fun buildFallbackDataset(
            context: android.content.Context,
            requestedPackageName: String,
            fallbackDomain: String?,
            fallback: FocusedField<android.view.autofill.AutofillId>,
            verifiedBrowser: Boolean,
            signatureChanged: Boolean,
            inline: AutofillPresentations.Inline?
        ): android.service.autofill.Dataset? = buildPickDataset(
            context, AutofillPick.createIntent(
                context, requestedPackageName, fallbackDomain, null, null, fallback.id,
                if (verifiedBrowser) fallback.webScheme else null, signatureChanged = signatureChanged
            ),
            listOf(fallback.id), context.getString(com.example.R.string.autofill_search_vault), null,
            AutofillPresentations.Kind.SEARCH, inline, pinned = true
        )

        /** At most this many related-site and app-website suggestions each. */
        private const val MAX_SUGGESTIONS = 3

        /**
         * "from adobe.com · username" (or just "from adobe.com"): names the site the login was saved for first, so a
         * long username can't push it out of the one-line row.
         */
        private fun suggestionSubtitle(
            context: android.content.Context,
            entry: com.example.domain.models.VaultEntry,
            site: String
        ): String {
            val from = context.getString(com.example.R.string.autofill_suggestion_from, site)
            return if (entry.username.isNotBlank()) "$from · ${entry.username}" else from
        }

        /**
         * A dataset filling [entry]'s username into [usernameId] and its password into [passwordId], shown with its
         * title and username (dropdown row, and a keyboard chip when [inline] allows one). Null when it would fill
         * nothing.
         */
        fun buildEntryDataset(
            context: android.content.Context,
            entry: com.example.domain.models.VaultEntry,
            usernameId: android.view.autofill.AutofillId?,
            passwordId: android.view.autofill.AutofillId?,
            inline: AutofillPresentations.Inline? = null,
            subtitle: String? = entry.username.takeIf { it.isNotBlank() }
        ): android.service.autofill.Dataset? {
            val values = AutofillPick.fillValues(entry, usernameId, passwordId)
            if (values.isEmpty()) return null
            val builder = AutofillPresentations.dataset(context, entry.title, subtitle, AutofillPresentations.Kind.ENTRY, inline)
            for ((id, value) in values) {
                builder.setValue(id, android.view.autofill.AutofillValue.forText(value))
            }
            return builder.build()
        }

        /**
         * An authentication-required dataset on [ids] that opens AutofillAuthActivity with [intent] (pick, suggestion
         * or generate mode); the activity's result supplies the values. Same mutability rules and unique request codes
         * as the unlock chip.
         */
        private fun buildPickDataset(
            context: android.content.Context,
            intent: android.content.Intent,
            ids: List<android.view.autofill.AutofillId>,
            title: String,
            subtitle: String?,
            kind: AutofillPresentations.Kind,
            inline: AutofillPresentations.Inline?,
            pinned: Boolean = false
        ): android.service.autofill.Dataset? {
            val distinct = ids.distinct()
            if (distinct.isEmpty()) return null
            val pendingIntent = android.app.PendingIntent.getActivity(
                context,
                nextAuthRequestCode(),
                intent,
                authPendingIntentFlags(android.os.Build.VERSION.SDK_INT)
            )
            val builder = AutofillPresentations.dataset(context, title, subtitle, kind, inline, pinned)
            // Values are supplied by the activity's result; null placeholders are allowed with authentication.
            for (id in distinct) builder.setValue(id, null)
            builder.setAuthentication(pendingIntent.intentSender)
            return builder.build()
        }
    }
}
