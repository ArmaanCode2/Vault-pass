package com.example.data.models

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Autofill: the signing certificate(s) of the app [packageName] when VaultPass first offered or linked a login for it
 * ([certSha256]: SHA-256 fingerprints, sorted, comma-separated; see AppSignatureCheck). Later requests from that
 * package name must come from an app signed the same way (or proving a key rotation). Local to this device: never
 * synced, exported or backed up.
 */
@Entity(tableName = "autofill_app_certs")
data class AutofillAppCertEntity(
    @PrimaryKey val packageName: String,
    val certSha256: String,
    val pinnedAt: Long
)
