package com.example.domain.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One passkey (WebAuthn discoverable credential) kept in the vault. Ids and keys are base64url without padding;
 * [keyValue] is the P-256 private key (PKCS#8). The names follow the fields password managers commonly export
 * passkeys with, so a later import/export can map them one to one.
 */
@Serializable
data class PasskeyRecord(
    val credentialId: String,
    val rpId: String,
    val rpName: String = "",
    val userHandle: String,
    val userName: String = "",
    val userDisplayName: String = "",
    val keyAlgorithm: String = "ECDSA",
    val keyCurve: String = "P-256",
    val keyValue: String,
    val counter: Long = 0,
    val discoverable: Boolean = true,
    val createdAt: Long = 0
) {
    /** The account name shown for the passkey: its user name, else its display name, else the site. */
    val label: String get() = userName.ifBlank { userDisplayName.ifBlank { rpId } }

    override fun toString(): String = "PasskeyRecord(rpId=$rpId, userName=$userName, credentialId=$credentialId)"
}

/**
 * An entry's passkeys, each stored as one custom field with the reserved key [KEY] holding the [PasskeyRecord] as JSON
 * (so sync with VaultPass Desktop, backups and every export carry them unchanged; Desktop shows them as ordinary custom
 * fields, and plain exports contain the private key like the password). A field VaultPass can't read is kept as it is.
 */
object EntryPasskeys {
    const val KEY = "vp:passkey"

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun isPasskeyField(field: CustomField): Boolean = field.key == KEY

    /** Whether the entry holds a passkey field (also one VaultPass can't read). */
    fun has(entry: VaultEntry): Boolean = entry.customFields.any { isPasskeyField(it) }

    fun parse(value: String): PasskeyRecord? = try {
        json.decodeFromString<PasskeyRecord>(value).takeIf {
            it.credentialId.isNotBlank() && it.rpId.isNotBlank() && it.userHandle.isNotBlank() && it.keyValue.isNotBlank()
        }
    } catch (e: Exception) {
        null
    }

    fun encode(record: PasskeyRecord): String = json.encodeToString(PasskeyRecord.serializer(), record)

    /** The readable passkeys, in order. */
    fun passkeys(entry: VaultEntry): List<PasskeyRecord> = passkeys(entry.customFields)

    fun passkeys(fields: List<CustomField>): List<PasskeyRecord> = fields.filter { isPasskeyField(it) }.mapNotNull { parse(it.value) }

    /**
     * [fields] with [record] added; a passkey with the same id is replaced, and so is one for the same account (same
     * site and user handle, as an authenticator overwrites an account's passkey) when [replaceSameAccount].
     */
    fun withPasskey(fields: List<CustomField>, record: PasskeyRecord, replaceSameAccount: Boolean = true): List<CustomField> =
        fields.filterNot { field ->
            isPasskeyField(field) && parse(field.value)?.let {
                (replaceSameAccount && sameAccount(it, record)) || it.credentialId == record.credentialId
            } == true
        } + CustomField(KEY, encode(record))

    /**
     * The entry editor's fields with the passkey fields of the entry as stored now ([stored], null when it can't be
     * read). The editor never changes passkeys, and one may have been added (sign-in sheet, sync) while it was open.
     */
    fun keepStored(edited: List<CustomField>, stored: List<CustomField>?): List<CustomField> =
        if (stored == null) edited else edited.filterNot { isPasskeyField(it) } + stored.filter { isPasskeyField(it) }

    /** [fields] without the passkey [credentialId]. */
    fun withoutPasskey(fields: List<CustomField>, credentialId: String): List<CustomField> =
        fields.filterNot { isPasskeyField(it) && parse(it.value)?.credentialId == credentialId }

    fun sameAccount(a: PasskeyRecord, b: PasskeyRecord): Boolean = a.rpId.equals(b.rpId, ignoreCase = true) && a.userHandle == b.userHandle

    /** Whether [record] may answer a sign-in for [rpId]; [allowedIds] (normalised ids) empty means any of the site's. */
    fun matches(record: PasskeyRecord, rpId: String, allowedIds: Set<String>): Boolean =
        record.rpId.equals(rpId, ignoreCase = true) && (allowedIds.isEmpty() || record.credentialId in allowedIds)

    /** Every readable passkey in [entries] that may answer a sign-in for [rpId], with its entry. */
    fun matching(entries: List<VaultEntry>, rpId: String, allowedIds: Set<String>): List<Pair<VaultEntry, PasskeyRecord>> =
        entries.filter { !it.isDecryptionFailed }.flatMap { entry ->
            passkeys(entry).filter { matches(it, rpId, allowedIds) }.map { entry to it }
        }

    /** Whether one of [excludedIds] (the site's "already registered" list) is a passkey for [rpId] in [entries]. */
    fun isExcluded(entries: List<VaultEntry>, rpId: String, excludedIds: Set<String>): Boolean =
        excludedIds.isNotEmpty() && matching(entries, rpId, excludedIds).isNotEmpty()

    /**
     * The entry a new passkey goes into: the one holding a passkey for the same account, else a login for the site
     * ([forSite]) with the same user name; null means a new entry.
     */
    fun targetEntry(
        entries: List<VaultEntry>,
        record: PasskeyRecord,
        forSite: (VaultEntry) -> Boolean
    ): VaultEntry? {
        val usable = entries.filter { !it.isDecryptionFailed && !it.isDeleted }
        usable.firstOrNull { entry -> passkeys(entry).any { sameAccount(it, record) } }?.let { return it }
        val userName = record.userName.trim()
        if (userName.isEmpty()) return null
        return usable.firstOrNull { it.username.trim().equals(userName, ignoreCase = true) && forSite(it) }
    }
}
