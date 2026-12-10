package com.example.domain.models

import kotlinx.serialization.Serializable

@Serializable
data class CustomField(
    val key: String,
    val value: String
)

data class VaultListEntry(
    val id: Int,
    val title: String,
    val username: String,
    val isFavorite: Boolean,
    val isDecryptionFailed: Boolean = false,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    /** Whether the entry has a password (the list offers to copy it). The password itself is never in a list entry. */
    val hasPassword: Boolean = false
)

@Serializable
data class VaultEntry(
    val id: Int = 0,
    val title: String = "",
    val username: String = "",
    val password: String = "",
    val website: String = "",
    val notes: String = "",
    val category: String = "Personal",
    val tags: List<String> = emptyList(),
    val customFields: List<CustomField> = emptyList(),
    val isFavorite: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
    val isDecryptionFailed: Boolean = false,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val syncId: String = ""
)
