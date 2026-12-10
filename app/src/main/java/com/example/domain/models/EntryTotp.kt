package com.example.domain.models

import com.example.domain.security.Totp
import com.example.domain.security.TotpConfig

/**
 * An entry's two-factor (TOTP) setup, stored as one custom field with the reserved key [KEY] holding the normalised
 * `otpauth://totp/...` link (so sync with VaultPass Desktop and every export format carry it unchanged; Desktop shows
 * it as an ordinary custom field, and plain exports contain it like the password).
 */
object EntryTotp {
    const val KEY = "vp:otp"

    fun isTotpField(field: CustomField): Boolean = field.key == KEY

    /** The entry's TOTP setup, or null when it has none (or an unreadable one). */
    fun config(entry: VaultEntry): TotpConfig? = config(entry.customFields)

    fun config(fields: List<CustomField>): TotpConfig? = fields.firstOrNull { isTotpField(it) }?.value?.let { Totp.parse(it) }

    /** [fields] without any TOTP field, plus one holding [config] (none when [config] is null). */
    fun withConfig(fields: List<CustomField>, config: TotpConfig?): List<CustomField> =
        withRaw(fields, config?.toUri())

    /** The stored setup text, as it is (also when VaultPass can't read it); null when the entry has none. */
    fun rawValue(fields: List<CustomField>): String? = fields.firstOrNull { isTotpField(it) }?.value

    /**
     * [fields] without any TOTP field, plus one holding [raw] exactly (none when null or blank). The editor writes back
     * the text it loaded unless the user set a new setup, so a link VaultPass can't read (or with parameters it drops)
     * is never lost or rewritten.
     */
    fun withRaw(fields: List<CustomField>, raw: String?): List<CustomField> =
        fields.filterNot { isTotpField(it) } + listOfNotNull(raw?.takeIf { it.isNotBlank() }?.let { CustomField(KEY, it) })
}

/** Custom fields VaultPass reserves for itself (key prefix "vp:"): never shown or edited as ordinary custom fields. */
object ReservedFields {
    const val PREFIX = "vp:"

    fun isReserved(field: CustomField): Boolean = field.key.startsWith(PREFIX)

    /** The custom fields the user sees and edits. */
    fun visible(fields: List<CustomField>): List<CustomField> = fields.filterNot { isReserved(it) }
}
