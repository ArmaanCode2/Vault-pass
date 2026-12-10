package com.example.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.autofill.AutofillId
import androidx.core.os.BundleCompat
import com.example.domain.models.VaultEntry
import com.vaultpass.synccore.Hex
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Saving logins: which fields a fill response asks Android to watch (its SaveInfo and client state), what a save
 * request hands to the save screen, and whether a save is a new entry or a password update.
 *
 * Android shows its "Save to VaultPass?" prompt after a login form is submitted (or its fields disappear) when the
 * password field was changed by the user. A two-step login (username page, then password page) is watched across
 * both pages: the username step's response delays the save ([SaveFields.isUsernameStep], Android 10+) and the
 * password step reads the username from the earlier page.
 */
object AutofillSave {

    // Client state of a fill response: which fields a save reads, for which app and page.
    private const val STATE_PACKAGE = "com.example.autofill.SAVE_PACKAGE"
    private const val STATE_WEB_DOMAIN = "com.example.autofill.SAVE_WEB_DOMAIN"
    private const val STATE_WEB_SCHEME = "com.example.autofill.SAVE_WEB_SCHEME"
    private const val STATE_USERNAME_ID = "com.example.autofill.SAVE_USERNAME_ID"
    private const val STATE_PASSWORD_ID = "com.example.autofill.SAVE_PASSWORD_ID"
    private const val STATE_NEW_PASSWORD_ID = "com.example.autofill.SAVE_NEW_PASSWORD_ID"

    private const val SAVE_SCHEME = "vaultpass-autofill-save"
    private val TOKEN = Regex("[0-9a-f]{32}")

    /**
     * The fields a save reads. [passwordId] null: the username step of a two-step login. [newPasswordId]: the
     * new-password field of a change-password form; when it holds a value the save stores it and uses [passwordId]'s
     * value to find the entry to update, otherwise (a sign-in form next to a sign-up form) [passwordId]'s value is
     * the login's password.
     */
    data class SaveFields<ID : Any>(val usernameId: ID?, val passwordId: ID?, val newPasswordId: ID?) {
        /** Must hold a value for Android to offer the save: the password, or the username on a username step. */
        val requiredId: ID get() = passwordId ?: usernameId!!
        val optionalIds: List<ID> get() = listOfNotNull(usernameId, newPasswordId).filter { it != requiredId }.distinct()
        val isUsernameStep: Boolean get() = passwordId == null
    }

    /**
     * What a fill response watches for a save, from the detected [fields] and, when the page has no username field,
     * the username field remembered for it ([previousUsernameId], see [previousUsernameId]). Null: nothing to save.
     * A remembered field that is one of this page's password fields (an app reusing one box for both steps) is not a
     * username.
     */
    fun <ID : Any> saveFields(fields: DetectedLoginFields<ID>, previousUsernameId: ID?): SaveFields<ID>? {
        val password = fields.passwordId ?: return fields.usernameId?.let { SaveFields(it, null, null) }
        val username = fields.usernameId
            ?: previousUsernameId?.takeIf { it != password && it != fields.newPasswordId }
        return SaveFields(username, password, fields.newPasswordId)
    }

    /** A fill response's save state: [fields] of [packageName], [webDomain] / [webScheme] of the login frame. */
    data class SaveState(
        val packageName: String,
        val webDomain: String?,
        val webScheme: String?,
        val fields: SaveFields<AutofillId>
    )

    fun clientState(state: SaveState): Bundle = Bundle().apply {
        putString(STATE_PACKAGE, state.packageName)
        putString(STATE_WEB_DOMAIN, state.webDomain)
        putString(STATE_WEB_SCHEME, state.webScheme)
        putParcelable(STATE_USERNAME_ID, state.fields.usernameId)
        putParcelable(STATE_PASSWORD_ID, state.fields.passwordId)
        putParcelable(STATE_NEW_PASSWORD_ID, state.fields.newPasswordId)
    }

    fun readState(bundle: Bundle?): SaveState? {
        if (bundle == null) return null
        val packageName = bundle.getString(STATE_PACKAGE)?.takeIf { it.isNotBlank() } ?: return null
        fun id(key: String) = BundleCompat.getParcelable(bundle, key, AutofillId::class.java)
        val usernameId = id(STATE_USERNAME_ID)
        val passwordId = id(STATE_PASSWORD_ID)
        if (usernameId == null && passwordId == null) return null
        return SaveState(
            packageName,
            bundle.getString(STATE_WEB_DOMAIN),
            bundle.getString(STATE_WEB_SCHEME),
            SaveFields(usernameId, passwordId, id(STATE_NEW_PASSWORD_ID))
        )
    }

    /**
     * The username field to remember for a page without one, from the previous response's state ([previous]) of the
     * same app and page domain: the field of a username step (two-step login), or the username already remembered
     * for this same password field ([currentPasswordId]: a later request on the password page, or the response built
     * after unlocking, whose previous state is the password page's own).
     */
    fun previousUsernameId(previous: Bundle?, packageName: String, webDomain: String?, currentPasswordId: AutofillId?): AutofillId? {
        val state = readState(previous) ?: return null
        if (state.packageName != packageName || state.webDomain != webDomain) return null
        return when {
            state.fields.isUsernameStep -> state.fields.usernameId
            currentPasswordId != null && state.fields.passwordId == currentPasswordId -> state.fields.usernameId
            else -> null
        }
    }

    /** The value of the field [id] in the latest of [structures] (each a list of window roots) where it isn't empty. */
    fun <ID : Any> findValue(structures: List<List<AutofillFieldNode<ID>>>, id: ID): String? {
        for (roots in structures.asReversed()) {
            val queue = ArrayDeque(roots)
            while (queue.isNotEmpty()) {
                val node = queue.removeFirst()
                if (node.autofillId == id) {
                    val value = node.textValue
                    if (!value.isNullOrEmpty()) return value
                    break
                }
                for (i in 0 until node.childCount) queue.addLast(node.getChildAt(i))
            }
        }
        return null
    }

    /**
     * A login to save. [webDomain] and [webScheme]: the page's host and scheme, only from a verified browser (null:
     * the app [packageName] is the target). [oldPassword]: the current password typed into a change-password form.
     */
    data class PendingSave(
        val packageName: String,
        val webDomain: String?,
        val webScheme: String?,
        val username: String,
        val password: String,
        val oldPassword: String?
    ) {
        /** Never the username or passwords (a log line or crash report must not carry them). */
        override fun toString(): String = "PendingSave(packageName=$packageName, webDomain=$webDomain)"
    }

    /**
     * The login a save request carries: [state] says which fields to read from [structures] (the request's fill
     * contexts, oldest first). The same trust rules as filling: a page domain only from a [verifiedBrowser]; an
     * unverified app using a browser's package name, and VaultPass itself ([ownPackage]), get nothing.
     */
    fun pendingSave(
        state: SaveState?,
        structures: List<List<AutofillFieldNode<AutofillId>>>,
        verifiedBrowser: Boolean,
        ownPackage: String
    ): PendingSave? {
        if (state == null) return null
        val passwordId = state.fields.passwordId ?: return null
        val typedPassword = findValue(structures, passwordId)
        val newPassword = state.fields.newPasswordId?.let { findValue(structures, it) }
        // A change-password form stores the new password and looks up the entry by the current one.
        val password = newPassword ?: typedPassword ?: return null
        val oldPassword = if (newPassword != null) typedPassword else null
        val packageName = state.packageName
        if (packageName == ownPackage) return null
        val host = if (verifiedBrowser) {
            AutofillCredentialMatcher.extractHost(state.webDomain) ?: return null
        } else {
            if (AutofillCredentialMatcher.isBrowserPackageName(packageName)) return null
            null
        }
        return PendingSave(
            packageName = packageName,
            webDomain = host,
            webScheme = if (host != null) state.webScheme?.lowercase() else null,
            username = state.fields.usernameId?.let { findValue(structures, it) }?.trim().orEmpty(),
            password = password,
            oldPassword = oldPassword
        )
    }

    sealed class SavePlan {
        /** An entry for this site or app already has this username (or no username) and this password. */
        object AlreadySaved : SavePlan()
        data class Update(val entry: VaultEntry) : SavePlan()
        object New : SavePlan()
    }

    private fun sameUsername(entry: VaultEntry, username: String) =
        entry.username.trim().equals(username.trim(), ignoreCase = true)

    /**
     * New entry or password update, among the entries that autofill offers for this site or app ([candidates]):
     * the entry holding the change-password form's old password, else the entry with the same username, else (no
     * username) the only entry for the site. Entries that can't be decrypted are never updated.
     */
    fun decide(candidates: List<VaultEntry>, save: PendingSave): SavePlan {
        val usable = candidates.filter { !it.isDecryptionFailed }
        val oldPassword = save.oldPassword
        if (!oldPassword.isNullOrEmpty()) {
            val byOld = usable.filter { it.password == oldPassword }
            if (byOld.isNotEmpty()) return SavePlan.Update(byOld.firstOrNull { sameUsername(it, save.username) } ?: byOld.first())
        }
        if (save.username.isNotBlank()) {
            val sameUser = usable.filter { sameUsername(it, save.username) }
            if (sameUser.any { it.password == save.password }) return SavePlan.AlreadySaved
            sameUser.firstOrNull()?.let { return SavePlan.Update(it) }
            // The site's only entry without a username gets this login's username (and password).
            val withoutUsername = usable.filter { it.username.isBlank() }
            return if (withoutUsername.size == 1) SavePlan.Update(withoutUsername.single()) else SavePlan.New
        }
        if (usable.any { it.password == save.password }) return SavePlan.AlreadySaved
        return if (usable.size == 1) SavePlan.Update(usable.single()) else SavePlan.New
    }

    /**
     * `https://host`, `http://host` for an http page (so it is offered there again), the bare host when the page's
     * scheme is unknown (Android 8: then it is offered on https pages but never on http ones), or
     * `androidapp://package`.
     */
    fun websiteFor(save: PendingSave): String {
        val host = save.webDomain ?: return "androidapp://${save.packageName}"
        return when (save.webScheme) {
            "http" -> "http://$host"
            "https" -> "https://$host"
            else -> host
        }
    }

    /** What Android 8 (no save screen) does with a [plan]: never overwrite a password without the user's go-ahead. */
    enum class AutoSave { INSERT, ALREADY_SAVED, OPEN_APP }

    fun autoSave(plan: SavePlan, save: PendingSave, candidates: List<VaultEntry>): AutoSave = when (plan) {
        SavePlan.AlreadySaved -> AutoSave.ALREADY_SAVED
        is SavePlan.Update -> AutoSave.OPEN_APP
        SavePlan.New -> if (save.username.isBlank() && candidates.isNotEmpty()) AutoSave.OPEN_APP else AutoSave.INSERT
    }

    fun newEntry(save: PendingSave, title: String, username: String, now: Long): VaultEntry =
        VaultEntry(title = title.trim(), username = username.trim(), password = save.password, website = websiteFor(save), timestamp = now)

    /** [entry] with the new password; a blank username is filled from the form. */
    fun updatedEntry(entry: VaultEntry, save: PendingSave, now: Long): VaultEntry =
        entry.copy(password = save.password, username = entry.username.ifBlank { save.username }, timestamp = now)

    /** The site (registrable domain, else host) for a page, the app's label (else package name) for an app. */
    fun defaultTitle(save: PendingSave, publicSuffixList: PublicSuffixList?, appLabel: String?): String =
        save.webDomain?.let { publicSuffixList?.registrableDomain(it) ?: it }
            ?: appLabel?.takeIf { it.isNotBlank() } ?: save.packageName

    /** "Never save" list key: `web:<site>` for a page of a verified browser ([webHost]), else `app:<package>`. */
    fun neverSaveKey(packageName: String, webHost: String?, publicSuffixList: PublicSuffixList?): String =
        if (webHost != null) "web:" + (publicSuffixList?.registrableDomain(webHost) ?: webHost) else "app:$packageName"

    /** The save screen; its data URI carries only a random token (see [Store]), never the login. */
    fun createSaveIntent(context: Context, token: String): Intent =
        Intent(context, com.example.ui.AutofillAuthActivity::class.java).apply {
            data = Uri.Builder().scheme(SAVE_SCHEME).opaquePart(token).build()
        }

    fun readSaveToken(intent: Intent?): String? {
        val uri = intent?.data ?: return null
        if (uri.scheme != SAVE_SCHEME) return null
        return uri.schemeSpecificPart?.takeIf { TOKEN.matches(it) }
    }

    /**
     * Hands a save request to the save screen inside this process. Entries expire after 10 minutes and are removed
     * when the screen closes; a process restart drops them (the save is then lost, never written half-way).
     */
    object Store {
        const val TTL_MS = 10 * 60 * 1000L
        private class Item(val save: PendingSave, val createdAt: Long)
        private val items = ConcurrentHashMap<String, Item>()
        private val random = SecureRandom()
        internal var clock: () -> Long = { SystemClock.elapsedRealtime() }

        fun put(save: PendingSave): String {
            purge()
            val token = Hex.encode(ByteArray(16).also { random.nextBytes(it) })
            items[token] = Item(save, clock())
            return token
        }

        fun peek(token: String): PendingSave? {
            purge()
            return items[token]?.save
        }

        fun remove(token: String) {
            items.remove(token)
        }

        private fun purge() {
            val now = clock()
            items.entries.removeIf { now - it.value.createdAt > TTL_MS }
        }
    }
}
