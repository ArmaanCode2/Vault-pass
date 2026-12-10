package com.example.domain.models

/**
 * An entry's websites: its main [VaultEntry.website] plus any number of extra ones, stored as custom fields with the
 * reserved key [KEY] (so sync with VaultPass Desktop and every export format carry them unchanged; Desktop shows
 * them as ordinary custom fields). Autofill matches on all of them.
 */
object EntryWebsites {
    const val KEY = "vp:website"

    fun isExtraWebsite(field: CustomField): Boolean = field.key == KEY

    /** The extra websites (non-blank values of [KEY] fields), in order. */
    fun extra(entry: VaultEntry): List<String> = extra(entry.customFields)

    fun extra(fields: List<CustomField>): List<String> = fields.filter { isExtraWebsite(it) }.map { it.value.trim() }.filter { it.isNotEmpty() }

    /** The main website (when set) followed by the extra ones. */
    fun all(entry: VaultEntry): List<String> = (listOf(entry.website.trim()) + extra(entry)).filter { it.isNotEmpty() }

    /** The custom fields the user edits: everything but the extra websites. */
    fun otherFields(fields: List<CustomField>): List<CustomField> = fields.filterNot { isExtraWebsite(it) }

    /** [otherFields] followed by one [KEY] field per non-blank website. */
    fun combine(otherFields: List<CustomField>, websites: List<String>): List<CustomField> =
        otherFields.filterNot { isExtraWebsite(it) } + websites.map { it.trim() }.filter { it.isNotEmpty() }.map { CustomField(KEY, it) }
}
