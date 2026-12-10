package com.example.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.autofill.AutofillId
import com.example.domain.models.VaultEntry
import com.example.domain.models.VaultListPreview

/**
 * "Search VaultPass…": the authentication-required dataset that opens [com.example.ui.AutofillAuthActivity] in pick
 * mode, and the non-UI parts of that flow (search, the values the picked dataset fills, whether to save an app link).
 */
object AutofillPick {

    private const val PICK_SCHEME = "vaultpass-autofill-pick"
    private const val UNLOCK_SCHEME = "vaultpass-autofill-unlock"
    private const val EXTRA_USERNAME_ID = "com.example.autofill.PICK_USERNAME_ID"
    private const val EXTRA_PASSWORD_ID = "com.example.autofill.PICK_PASSWORD_ID"
    private const val EXTRA_FIELD_ID = "com.example.autofill.PICK_FIELD_ID"
    private const val EXTRA_SUGGESTED_SYNC_ID = "com.example.autofill.PICK_SUGGESTED_SYNC_ID"
    private const val EXTRA_SUGGESTION_SITE = "com.example.autofill.PICK_SUGGESTION_SITE"
    private const val EXTRA_SUGGESTION_KIND = "com.example.autofill.PICK_SUGGESTION_KIND"
    private const val EXTRA_SIGNATURE_CHANGED = "com.example.autofill.PICK_SIGNATURE_CHANGED"
    private const val EXTRA_NEW_PASSWORD_IDS = "com.example.autofill.GENERATE_NEW_PASSWORD_IDS"
    private const val EXTRA_CURRENT_PASSWORD_ID = "com.example.autofill.GENERATE_CURRENT_PASSWORD_ID"
    private const val GENERATE_SCHEME = "vaultpass-autofill-generate"
    private const val QUICK_COPY_SCHEME = "vaultpass-quick-copy"
    private const val TOTP_SCHEME = "vaultpass-autofill-totp"
    private const val EXTRA_TOTP_SYNC_ID = "com.example.autofill.TOTP_SYNC_ID"
    private const val EXTRA_TOTP_MODE = "com.example.autofill.TOTP_MODE"
    private const val EXTRA_OTP_IDS = "com.example.autofill.TOTP_OTP_IDS"
    private const val EXTRA_OTP_SPLIT = "com.example.autofill.TOTP_OTP_SPLIT"
    private const val UNLOCK_RESPONSE = "response"
    private const val UNLOCK_MANUAL = "manual"
    private const val HTTP_PREFIX = "http://"

    /**
     * A pick-mode launch: the requesting app, the login fields detected in its fill request and, for a verified
     * browser, the page's host ([webDomain]; null for native apps). [fieldId]: set instead of the login fields when
     * the user asked for autofill by hand on a field that isn't recognised; the user then says what goes into it.
     * [webScheme]: "http" when the page is known to be http, else null. [suggestion]: one entry to confirm before it
     * fills (a related site's login, or a login for the website the app names). [signatureChanged]: the app is signed
     * with another certificate than when VaultPass last filled it.
     */
    data class Request(
        val packageName: String,
        val usernameId: AutofillId?,
        val passwordId: AutofillId?,
        val webDomain: String? = null,
        val fieldId: AutofillId? = null,
        val webScheme: String? = null,
        val suggestion: Suggestion? = null,
        val signatureChanged: Boolean = false
    )

    /** An entry offered with a question: [site] is the website it was saved for (related) or the app names (claim). */
    data class Suggestion(val syncId: String, val site: String, val kind: SuggestionKind)

    enum class SuggestionKind {
        /** Apple's shared-credentials list says [Suggestion.site] and the page's site share logins. */
        RELATED_SITE,
        /** The app names [Suggestion.site] as its website (its own asset statements; not proof). */
        APP_WEBSITE,
        /**
         * First fill for an app VaultPass hasn't pinned yet, of an entry linked only by its `androidapp://` website
         * ([Suggestion.site] is the package name): the user confirms it is the real app.
         */
        APP_FIRST_USE
    }

    /**
     * A "Generate strong password" launch: the requesting app, the page (verified browser only), the new-password
     * fields to fill (create and confirm boxes), and the username and current-password fields whose typed values
     * prefill the save options.
     */
    data class GenerateRequest(
        val packageName: String,
        val webDomain: String?,
        val webScheme: String?,
        val newPasswordIds: List<AutofillId>,
        val usernameId: AutofillId?,
        val currentPasswordId: AutofillId?
    )

    /** What to put into an unrecognised field ([Request.fieldId]). */
    enum class FillAs { USERNAME, PASSWORD }

    /**
     * Pick mode, the requesting package and the page's domain are carried in the intent's data URI
     * (`vaultpass-autofill-pick:<package>#<webDomain>`, or `#http://<webDomain>` for an http page): the fill-in intent
     * the framework merges into the mutable PendingIntent can add extras but cannot replace data that is already set.
     */
    fun createIntent(
        context: Context,
        packageName: String,
        webDomain: String?,
        usernameId: AutofillId?,
        passwordId: AutofillId?,
        fieldId: AutofillId? = null,
        webScheme: String? = null,
        suggestion: Suggestion? = null,
        signatureChanged: Boolean = false
    ): Intent =
        Intent(context, com.example.ui.AutofillAuthActivity::class.java).apply {
            data = targetUri(PICK_SCHEME, packageName, webDomain, webScheme)
            usernameId?.let { putExtra(EXTRA_USERNAME_ID, it) }
            passwordId?.let { putExtra(EXTRA_PASSWORD_ID, it) }
            fieldId?.let { putExtra(EXTRA_FIELD_ID, it) }
            suggestion?.let {
                putExtra(EXTRA_SUGGESTED_SYNC_ID, it.syncId)
                putExtra(EXTRA_SUGGESTION_SITE, it.site)
                putExtra(EXTRA_SUGGESTION_KIND, it.kind.name)
            }
            if (signatureChanged) putExtra(EXTRA_SIGNATURE_CHANGED, true)
        }

    /** `<scheme>:<package>#<webDomain>` (`#http://<webDomain>` for an http page): data a fill-in intent can't replace. */
    private fun targetUri(scheme: String, packageName: String, webDomain: String?, webScheme: String?): Uri {
        val fragment = when {
            webDomain.isNullOrBlank() -> null
            webScheme.equals("http", ignoreCase = true) -> "$HTTP_PREFIX$webDomain"
            else -> webDomain
        }
        return Uri.Builder().scheme(scheme).opaquePart(packageName).apply { if (fragment != null) fragment(fragment) }.build()
    }

    /** (package, webDomain, webScheme) of a [targetUri] with [scheme]; null for another intent. */
    private fun readTarget(intent: Intent?, scheme: String): Triple<String, String?, String?>? {
        val uri = intent?.data ?: return null
        if (uri.scheme != scheme) return null
        val packageName = uri.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return null
        val fragment = uri.fragment?.takeIf { it.isNotBlank() }
        val isHttp = fragment?.startsWith(HTTP_PREFIX) == true
        val webDomain = (if (isHttp) fragment!!.removePrefix(HTTP_PREFIX) else fragment)?.takeIf { it.isNotBlank() }
        return Triple(packageName, webDomain, if (isHttp) "http" else null)
    }

    fun createGenerateIntent(context: Context, request: GenerateRequest): Intent =
        Intent(context, com.example.ui.AutofillAuthActivity::class.java).apply {
            data = targetUri(GENERATE_SCHEME, request.packageName, request.webDomain, request.webScheme)
            putParcelableArrayListExtra(EXTRA_NEW_PASSWORD_IDS, ArrayList(request.newPasswordIds))
            request.usernameId?.let { putExtra(EXTRA_USERNAME_ID, it) }
            request.currentPasswordId?.let { putExtra(EXTRA_CURRENT_PASSWORD_ID, it) }
        }

    fun readGenerateRequest(intent: Intent?): GenerateRequest? {
        val (packageName, webDomain, webScheme) = readTarget(intent, GENERATE_SCHEME) ?: return null
        val ids = androidx.core.content.IntentCompat.getParcelableArrayListExtra(intent!!, EXTRA_NEW_PASSWORD_IDS, AutofillId::class.java)
            ?.takeIf { it.isNotEmpty() } ?: return null
        return GenerateRequest(
            packageName, webDomain, webScheme, ids,
            androidx.core.content.IntentCompat.getParcelableExtra(intent, EXTRA_USERNAME_ID, AutofillId::class.java),
            androidx.core.content.IntentCompat.getParcelableExtra(intent, EXTRA_CURRENT_PASSWORD_ID, AutofillId::class.java)
        )
    }

    /**
     * A two-factor fill: [CODE] puts the entry [syncId]'s current code into the code boxes ([otpIds], one digit per box
     * when [otpSplit]); [LOGIN] fills its username and password and copies the current code. The code is worked out
     * when the user taps the suggestion, so it is never one that ran out while the list was open.
     */
    data class TotpRequest(
        val packageName: String,
        val webDomain: String?,
        val webScheme: String?,
        val syncId: String,
        val mode: TotpMode,
        val usernameId: AutofillId? = null,
        val passwordId: AutofillId? = null,
        val otpIds: List<AutofillId> = emptyList(),
        val otpSplit: Boolean = false
    )

    enum class TotpMode { CODE, LOGIN }

    /** Opens the see-through [com.example.ui.AutofillCodeActivity]: nothing flashes when the vault is open. */
    fun createTotpIntent(context: Context, request: TotpRequest): Intent =
        Intent(context, com.example.ui.AutofillCodeActivity::class.java).apply {
            data = targetUri(TOTP_SCHEME, request.packageName, request.webDomain, request.webScheme)
            putExtra(EXTRA_TOTP_SYNC_ID, request.syncId)
            putExtra(EXTRA_TOTP_MODE, request.mode.name)
            request.usernameId?.let { putExtra(EXTRA_USERNAME_ID, it) }
            request.passwordId?.let { putExtra(EXTRA_PASSWORD_ID, it) }
            putParcelableArrayListExtra(EXTRA_OTP_IDS, ArrayList(request.otpIds))
            putExtra(EXTRA_OTP_SPLIT, request.otpSplit)
        }

    fun readTotpRequest(intent: Intent?): TotpRequest? {
        val (packageName, webDomain, webScheme) = readTarget(intent, TOTP_SCHEME) ?: return null
        intent!!
        val syncId = intent.getStringExtra(EXTRA_TOTP_SYNC_ID)?.takeIf { it.isNotEmpty() } ?: return null
        val mode = intent.getStringExtra(EXTRA_TOTP_MODE)?.let { name -> TotpMode.values().firstOrNull { it.name == name } } ?: return null
        return TotpRequest(
            packageName, webDomain, webScheme, syncId, mode,
            androidx.core.content.IntentCompat.getParcelableExtra(intent, EXTRA_USERNAME_ID, AutofillId::class.java),
            androidx.core.content.IntentCompat.getParcelableExtra(intent, EXTRA_PASSWORD_ID, AutofillId::class.java),
            androidx.core.content.IntentCompat.getParcelableArrayListExtra(intent, EXTRA_OTP_IDS, AutofillId::class.java).orEmpty(),
            intent.getBooleanExtra(EXTRA_OTP_SPLIT, false)
        )
    }

    /**
     * What a code fills: one digit per box when the boxes are split and as many as the code's digits, else the whole
     * code into the first box (sites with split boxes usually spread a pasted code themselves).
     */
    fun <ID : Any> codeValues(code: String, otpIds: List<ID>, split: Boolean): List<Pair<ID, String>> =
        if (split && otpIds.size == code.length) {
            otpIds.zip(code.map { it.toString() })
        } else {
            listOfNotNull(otpIds.firstOrNull()?.let { it to code })
        }

    /** The Quick Settings tile's screen: search the vault and copy a username or password. */
    fun createQuickCopyIntent(context: Context): Intent =
        Intent(context, com.example.ui.AutofillAuthActivity::class.java).apply {
            data = Uri.Builder().scheme(QUICK_COPY_SCHEME).opaquePart("open").build()
        }

    fun isQuickCopy(intent: Intent?): Boolean = intent?.data?.scheme == QUICK_COPY_SCHEME

    /**
     * The locked-vault "Tap to unlock" intent (whole fill response). It also carries a data URI, so a fill-in intent
     * can't turn it into pick mode. [manualRequest]: the user asked for autofill by hand, so the response built after
     * unlocking offers "Search VaultPass…" on the focused field when no login field is found.
     */
    fun createUnlockIntent(context: Context, manualRequest: Boolean = false, requestingPackage: String? = null): Intent =
        Intent(context, com.example.ui.AutofillAuthActivity::class.java).apply {
            data = Uri.Builder().scheme(UNLOCK_SCHEME)
                .opaquePart(if (manualRequest) UNLOCK_MANUAL else UNLOCK_RESPONSE)
                .fragment(requestingPackage?.takeIf { it.isNotBlank() })
                .build()
        }

    /**
     * Whether the unlock [intent] may answer a form that says it belongs to [structurePackage]. The form description
     * arrives through the fill-in extras, which the app showing the form sends itself: an app could send one that
     * names a browser and another site. So the service writes the app it really got the request from into the
     * intent's data URI ([createUnlockIntent]'s requestingPackage, which a fill-in can't change), and only a form
     * from that app is answered. An intent without it (none are made any more) is refused.
     */
    fun unlockAllowedFor(intent: Intent?, structurePackage: String?): Boolean {
        val uri = intent?.data ?: return false
        if (uri.scheme != UNLOCK_SCHEME) return false
        val bound = uri.fragment?.takeIf { it.isNotBlank() } ?: return false
        return bound == structurePackage
    }

    /** Whether [intent] is the unlock intent of a manual (long-press → Autofill) request. */
    fun isManualUnlock(intent: Intent?): Boolean {
        val uri = intent?.data ?: return false
        return uri.scheme == UNLOCK_SCHEME && uri.schemeSpecificPart == UNLOCK_MANUAL
    }

    /** The pick request of [intent], or null when the activity was started to unlock the whole fill response. */
    fun readRequest(intent: Intent?): Request? {
        val (packageName, webDomain, webScheme) = readTarget(intent, PICK_SCHEME) ?: return null
        intent!!
        val suggestedSyncId = intent.getStringExtra(EXTRA_SUGGESTED_SYNC_ID)
        val suggestionSite = intent.getStringExtra(EXTRA_SUGGESTION_SITE)
        val suggestionKind = intent.getStringExtra(EXTRA_SUGGESTION_KIND)
            ?.let { name -> SuggestionKind.values().firstOrNull { it.name == name } }
        return Request(
            packageName = packageName,
            usernameId = androidx.core.content.IntentCompat.getParcelableExtra(intent, EXTRA_USERNAME_ID, AutofillId::class.java),
            passwordId = androidx.core.content.IntentCompat.getParcelableExtra(intent, EXTRA_PASSWORD_ID, AutofillId::class.java),
            webDomain = webDomain,
            fieldId = androidx.core.content.IntentCompat.getParcelableExtra(intent, EXTRA_FIELD_ID, AutofillId::class.java),
            webScheme = webScheme,
            suggestion = if (suggestedSyncId != null && suggestionSite != null && suggestionKind != null) {
                Suggestion(suggestedSyncId, suggestionSite, suggestionKind)
            } else {
                null
            },
            signatureChanged = intent.getBooleanExtra(EXTRA_SIGNATURE_CHANGED, false)
        )
    }

    /**
     * On an http page, an entry not saved with an explicit `http://` website needs the user's go-ahead (automatic
     * suggestions never offer it there, see [AutofillCredentialMatcher]).
     */
    fun needsHttpConfirmation(request: Request, entry: VaultEntry): Boolean =
        request.webScheme == "http" &&
            com.example.domain.models.EntryWebsites.all(entry).none { AutofillCredentialMatcher.hasExplicitHttpScheme(it) }

    /**
     * Whether picking an entry for [request] saves a link: native apps only, never web pages (verified browsers),
     * known browser package names or VaultPass itself. Never for an unrecognised field ([Request.fieldId]): it may
     * be a chat or search box, and a link would offer the entry to that app from then on.
     */
    fun shouldSaveLink(request: Request, ownPackageName: String): Boolean =
        request.webDomain == null && request.fieldId == null &&
            AutofillCredentialMatcher.canLinkPackage(request.packageName) && request.packageName != ownPackageName

    /**
     * The (username, password) fields a picked entry fills. Normally the detected login fields; for an unrecognised
     * field ([fieldId]) that field alone, as the username or the password the user chose ([fillAs]; null: nothing).
     */
    fun <ID : Any> targetFields(usernameId: ID?, passwordId: ID?, fieldId: ID?, fillAs: FillAs?): Pair<ID?, ID?> =
        if (fieldId == null) {
            usernameId to passwordId
        } else {
            when (fillAs) {
                FillAs.USERNAME -> fieldId to null
                FillAs.PASSWORD -> null to fieldId
                null -> null to null
            }
        }

    /**
     * For a web page: the picked [entry] is for another site than [pageHost]. Returns the entry's site (its
     * registrable domain, else its host, or "" when it has no web address) when the user must confirm, null when
     * the entry belongs to the page's site. [publicSuffixList] null: hosts are compared exactly.
     */
    fun siteMismatch(entry: VaultEntry, pageHost: String, publicSuffixList: PublicSuffixList?): String? {
        val pageSite = siteOf(pageHost, publicSuffixList) ?: return ""
        val entrySites = com.example.domain.models.EntryWebsites.all(entry)
            .mapNotNull { AutofillCredentialMatcher.extractHost(it)?.let { host -> siteOf(host, publicSuffixList) } }
        if (entrySites.isEmpty()) return ""
        return if (pageSite in entrySites) null else entrySites.first()
    }

    /** The site of a host for display and comparison: its registrable domain, else the host itself. */
    fun siteOf(host: String, publicSuffixList: PublicSuffixList?): String? {
        val normalized = AutofillCredentialMatcher.extractHost(host) ?: return null
        return publicSuffixList?.registrableDomain(normalized) ?: normalized
    }

    /**
     * Entries shown in the pick list, filtered by [query] (every word must appear in the title, username or one of
     * the websites).
     * Entries that can't be decrypted are left out. Passwords, notes and custom fields are never searched.
     */
    fun search(entries: List<VaultEntry>, query: String): List<VaultEntry> {
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotBlank() }
        return entries.filter { entry ->
            !entry.isDecryptionFailed && words.all { word ->
                entry.title.lowercase().contains(word) ||
                    entry.username.lowercase().contains(word) ||
                    com.example.domain.models.EntryWebsites.all(entry).any { it.lowercase().contains(word) }
            }
        }
    }

    /** The second line of a pick-list row: the same preview as every other list (never a password). */
    fun previewLine(entry: VaultEntry): String = VaultListPreview.line(entry)

    /**
     * What a dataset built from [entry] fills: the username into [usernameId] and the password into [passwordId].
     * Blank values and missing fields are skipped; empty when there is nothing to fill.
     */
    fun <ID : Any> fillValues(entry: VaultEntry, usernameId: ID?, passwordId: ID?): List<Pair<ID, String>> {
        if (entry.isDecryptionFailed) return emptyList()
        val values = mutableListOf<Pair<ID, String>>()
        if (usernameId != null && entry.username.isNotBlank()) values += usernameId to entry.username
        if (passwordId != null && entry.password.isNotBlank()) values += passwordId to entry.password
        return values
    }
}
