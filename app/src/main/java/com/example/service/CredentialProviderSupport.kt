package com.example.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.credentials.provider.AuthenticationAction
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePasswordCredentialRequest
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.CallingAppInfo
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.PasswordCredentialEntry
import androidx.credentials.provider.PublicKeyCredentialEntry
import com.example.R
import com.example.di.AppContainer
import com.example.domain.models.EntryPasskeys
import com.example.domain.models.VaultEntry
import com.example.domain.security.WebAuthn
import com.example.repository.VaultRepository
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger

/**
 * Who sent a Credential Manager request.
 *
 * Only a browser in Google's privileged list, signed with a listed release certificate, may ask for a website's
 * logins and passkeys (Android hands its page origin over). Any other app asks for itself: its origin is its signing
 * certificate ("android:apk-key-hash:..."), which sites check, and its logins are the ones linked to it, as in autofill.
 */
sealed class CredentialCaller {
    abstract val packageName: String

    data class Browser(override val packageName: String, val origin: String, val host: String, val scheme: String) : CredentialCaller()

    /** [origin]: the app's WebAuthn origin; null when its signing certificate couldn't be read. */
    data class App(override val packageName: String, val origin: String?, val signers: PackageSigners?) : CredentialCaller() {
        val pin: String? get() = signers?.takeIf { it.current.isNotEmpty() }?.let { AppSignatureCheck.pinOf(it) }
    }

    /** Set a web origin without being a verified browser: gets nothing. */
    data class Untrusted(override val packageName: String) : CredentialCaller()
}

/**
 * VaultPass's Credential Manager provider (Android 14+), the parts the service and [com.example.ui.CredentialProviderActivity]
 * share: the caller, the logins and passkeys it may get, and the entries shown in Android's sign-in sheet.
 */
object CredentialProviderSupport {
    const val ACTION_UNLOCK = "com.example.credential.UNLOCK"
    const val ACTION_GET_PASSKEY = "com.example.credential.GET_PASSKEY"
    const val ACTION_GET_PASSWORD = "com.example.credential.GET_PASSWORD"
    const val ACTION_CREATE_PASSKEY = "com.example.credential.CREATE_PASSKEY"
    const val ACTION_CREATE_PASSWORD = "com.example.credential.CREATE_PASSWORD"
    const val EXTRA_SYNC_ID = "com.example.credential.SYNC_ID"
    const val EXTRA_CREDENTIAL_ID = "com.example.credential.CREDENTIAL_ID"

    /** Entries per sign-in sheet request (passkeys and logins together). */
    const val MAX_ENTRIES = 20

    @Volatile
    private var allowlist: String? = null

    /**
     * The privileged browsers in the form `CallingAppInfo.getOrigin` reads: the bundled list's release certificates
     * only ("AA:BB:..."), as autofill trusts them. Reads an asset: background thread.
     */
    fun privilegedAllowlist(context: Context): String =
        allowlist ?: allowlistJson(PrivilegedBrowserList.get(context)).also { allowlist = it }

    fun allowlistJson(list: PrivilegedBrowserList): String = buildJsonObject {
        putJsonArray("apps") {
            for (packageName in list.packageNames.sorted()) {
                addJsonObject {
                    put("type", "android")
                    putJsonObject("info") {
                        put("package_name", packageName)
                        putJsonArray("signatures") {
                            for (fingerprint in list.fingerprints(packageName).sorted()) {
                                addJsonObject {
                                    put("build", "release")
                                    put("cert_fingerprint_sha256", fingerprint.chunked(2).joinToString(":"))
                                }
                            }
                        }
                    }
                }
            }
        }
    }.toString()

    /** `https://host[:port]` -> host and scheme; null for anything but an http(s) origin with a valid host. */
    fun webTarget(origin: String): Pair<String, String>? {
        val scheme = origin.substringBefore("://", "").lowercase()
        if (scheme != "https" && scheme != "http") return null
        val host = AutofillCredentialMatcher.extractHost(origin) ?: return null
        return host to scheme
    }

    /**
     * The site a passkey request is for: its rpId, else (browsers only) the page's host. Null when the rpId isn't a
     * plain host name (an app can send any text).
     */
    fun rpIdFor(requestRpId: String?, caller: CredentialCaller): String? {
        if (requestRpId == null) return (caller as? CredentialCaller.Browser)?.host
        return requestRpId.takeIf { it.length <= 253 && AutofillCredentialMatcher.extractHost(it) == it }
    }

    /** "Allowed to use this site's passkeys" key: package, signing certificates and site; null when unsigned. */
    fun passkeyAppKey(app: CredentialCaller.App, rpId: String): String? =
        app.pin?.let { "${app.packageName}|$it|${rpId.lowercase()}" }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun resolveCaller(context: Context, info: CallingAppInfo): CredentialCaller {
        val origin = try {
            info.getOrigin(privilegedAllowlist(context))
        } catch (e: Exception) {
            // IllegalStateException: an origin set by an app that isn't a listed browser. Anything else: the list
            // couldn't be read, so no origin can be trusted.
            return if (info.isOriginPopulated()) CredentialCaller.Untrusted(info.packageName) else appCaller(info)
        }
        if (origin == null) return appCaller(info)
        val (host, scheme) = webTarget(origin) ?: return CredentialCaller.Untrusted(info.packageName)
        return CredentialCaller.Browser(info.packageName, origin, host, scheme)
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun appCaller(info: CallingAppInfo): CredentialCaller.App {
        val signing = info.signingInfoCompat
        val signers = signing.apkContentsSigners
        val current = signers.map { PrivilegedBrowserList.certificateFingerprint(it.toByteArray()) }.toSet()
        // Certificates the app proved it rotated away from (as PackageManagerSignerSource reads them).
        val history = if (signing.hasMultipleSigners) {
            emptySet()
        } else {
            signing.signingCertificateHistory.map { PrivilegedBrowserList.certificateFingerprint(it.toByteArray()) }.toSet()
        }
        return CredentialCaller.App(
            packageName = info.packageName,
            origin = signers.firstOrNull()?.let { WebAuthn.appOrigin(it.toByteArray()) },
            signers = if (current.isEmpty()) null else PackageSigners(current, current + history)
        )
    }

    /**
     * The logins a caller may get. [firstUse]: an app VaultPass never filled (no signing pin yet); its logins matched
     * only by an `androidapp://` website ask first (any app can use a package name), linked ones don't.
     */
    data class PasswordMatches(
        val entries: List<VaultEntry>,
        val firstUse: Boolean = false,
        val linkedSyncIds: Set<String> = emptySet()
    ) {
        fun asksFirst(entry: VaultEntry): Boolean = firstUse && entry.syncId !in linkedSyncIds
    }

    /** Same rules as autofill ([AutofillCredentialMatcher]); only logins with a user name and a password. */
    suspend fun passwordMatches(
        context: Context,
        caller: CredentialCaller,
        entries: List<VaultEntry>,
        repository: VaultRepository
    ): PasswordMatches {
        val matched = when (caller) {
            is CredentialCaller.Untrusted -> return PasswordMatches(emptyList())
            is CredentialCaller.Browser -> return PasswordMatches(
                AutofillCredentialMatcher.matchEntries(
                    entries = entries,
                    requestedPackage = caller.packageName,
                    requestedWebDomain = caller.host,
                    publicSuffixList = VaultAutofillService.loadPublicSuffixList(context, null),
                    verifiedBrowser = true,
                    webScheme = caller.scheme
                ).map { it.entry }.filter { usable(it) }
            )
            is CredentialCaller.App -> caller
        }
        if (matched.packageName == context.packageName || !AutofillCredentialMatcher.canLinkPackage(matched.packageName)) {
            return PasswordMatches(emptyList())
        }
        val pinned = try {
            repository.autofillAppCertPin(matched.packageName)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            // A pin that can't be read counts as a changed signature (fail closed).
            return PasswordMatches(emptyList())
        }
        val (result, _) = AppSignatureCheck.check(pinned, matched.signers)
        if (result == AppSignatureCheck.Result.CHANGED) return PasswordMatches(emptyList())
        val linked = repository.linkedAutofillSyncIds(matched.packageName)
        val found = AutofillCredentialMatcher.matchEntries(
            entries = entries,
            requestedPackage = matched.packageName,
            requestedWebDomain = null,
            publicSuffixList = null,
            verifiedBrowser = false,
            linkedSyncIds = linked
        ).map { it.entry }.filter { usable(it) }
        return PasswordMatches(found, firstUse = pinned == null && result == AppSignatureCheck.Result.OK, linkedSyncIds = linked)
    }

    private fun usable(entry: VaultEntry): Boolean =
        !entry.isDecryptionFailed && !entry.isDeleted && entry.username.isNotBlank() && entry.password.isNotEmpty()

    /** The vault is locked: one "Unlock VaultPass" action; the activity answers with the real entries once it's open. */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun lockedResponse(context: Context): BeginGetCredentialResponse =
        BeginGetCredentialResponse.Builder()
            .addAuthenticationAction(
                AuthenticationAction(context.getString(R.string.credential_unlock_action), pendingIntent(context, ACTION_UNLOCK))
            )
            .build()

    /** The passkeys and logins VaultPass shows in the sign-in sheet for [request] (vault open). */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    suspend fun beginGetResponse(context: Context, request: BeginGetCredentialRequest, container: AppContainer): BeginGetCredentialResponse {
        val info = request.callingAppInfo ?: return BeginGetCredentialResponse()
        val caller = resolveCaller(context, info)
        if (caller is CredentialCaller.Untrusted) return BeginGetCredentialResponse()
        val entries = container.vaultRepository.getAllEntriesSync().filter { !it.isDecryptionFailed && !it.isDeleted }
        val builder = BeginGetCredentialResponse.Builder()
        var count = 0
        var passwords: PasswordMatches? = null
        for (option in request.beginGetCredentialOptions) {
            when (option) {
                is BeginGetPublicKeyCredentialOption -> {
                    val options = WebAuthn.parseRequestOptions(option.requestJson) ?: continue
                    val rpId = rpIdFor(options.rpId, caller) ?: continue
                    for ((entry, passkey) in EntryPasskeys.matching(entries, rpId, options.allowCredentialIds)) {
                        if (count >= MAX_ENTRIES) break
                        val credentialEntry = PublicKeyCredentialEntry.Builder(
                            context,
                            passkey.label,
                            pendingIntent(context, ACTION_GET_PASSKEY, entry.syncId, passkey.credentialId),
                            option
                        )
                        val displayName = passkey.userDisplayName.takeIf { it.isNotBlank() && it != passkey.label } ?: entry.title
                        if (displayName.isNotBlank() && displayName != passkey.label) credentialEntry.setDisplayName(displayName)
                        builder.addCredentialEntry(credentialEntry.build())
                        count++
                    }
                }
                is BeginGetPasswordOption -> {
                    val matches = passwords ?: passwordMatches(context, caller, entries, container.vaultRepository).also { passwords = it }
                    for (entry in matches.entries) {
                        if (count >= MAX_ENTRIES) break
                        if (option.allowedUserIds.isNotEmpty() && entry.username !in option.allowedUserIds) continue
                        val credentialEntry = PasswordCredentialEntry.Builder(
                            context,
                            entry.username,
                            pendingIntent(context, ACTION_GET_PASSWORD, entry.syncId),
                            option
                        )
                        if (entry.title.isNotBlank() && entry.title != entry.username) credentialEntry.setDisplayName(entry.title)
                        builder.addCredentialEntry(credentialEntry.build())
                        count++
                    }
                }
            }
        }
        return builder.build()
    }

    /** "Save in VaultPass" for a new passkey or login; nothing when VaultPass can't (or mustn't) save it. */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    suspend fun beginCreateResponse(context: Context, request: BeginCreateCredentialRequest, container: AppContainer): BeginCreateCredentialResponse {
        val info = request.callingAppInfo ?: return BeginCreateCredentialResponse()
        val caller = resolveCaller(context, info)
        if (caller is CredentialCaller.Untrusted) return BeginCreateCredentialResponse()
        val action = when (request) {
            is BeginCreatePublicKeyCredentialRequest -> {
                val options = WebAuthn.parseCreationOptions(request.requestJson) ?: return BeginCreateCredentialResponse()
                // VaultPass makes ES256 keys only.
                if (!options.supportsEs256 || rpIdFor(options.rpId, caller) == null) return BeginCreateCredentialResponse()
                ACTION_CREATE_PASSKEY
            }
            is BeginCreatePasswordCredentialRequest -> {
                if (caller.packageName == context.packageName) return BeginCreateCredentialResponse()
                if (caller is CredentialCaller.App && !AutofillCredentialMatcher.canLinkPackage(caller.packageName)) {
                    return BeginCreateCredentialResponse()
                }
                val webHost = (caller as? CredentialCaller.Browser)?.host
                val key = AutofillSave.neverSaveKey(caller.packageName, webHost, VaultAutofillService.loadPublicSuffixList(context, null))
                if (key in container.settingsRepository.autofillNeverSave.first()) return BeginCreateCredentialResponse()
                ACTION_CREATE_PASSWORD
            }
            else -> return BeginCreateCredentialResponse()
        }
        val entry = CreateEntry.Builder(context.getString(R.string.app_name), pendingIntent(context, action))
            .setDescription(context.getString(R.string.credential_create_description))
            .build()
        return BeginCreateCredentialResponse(listOf(entry), null)
    }

    private val requestCodes = AtomicInteger(SecureRandom().nextInt(1 shl 20))

    /**
     * Mutable (Android adds the request to it), never one-shot, and unique: its own request code and data URI, so two
     * entries' intents are never merged.
     */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun pendingIntent(context: Context, action: String, syncId: String? = null, credentialId: String? = null): PendingIntent {
        val code = requestCodes.incrementAndGet()
        val intent = Intent(context, com.example.ui.CredentialProviderActivity::class.java)
            .setAction(action)
            .setData(Uri.parse("vaultpass-credential:$code"))
            .putExtra(EXTRA_SYNC_ID, syncId)
            .putExtra(EXTRA_CREDENTIAL_ID, credentialId)
        return PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
