package com.example.service

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap

/**
 * Signing certificates of an installed app (SHA-256, [PrivilegedBrowserList.certificateFingerprint] form): [current]
 * signs the app now; [accepted] adds the certificates it proved it rotated away from (Android 9+ key rotation).
 */
data class PackageSigners(val current: Set<String>, val accepted: Set<String>)

/** Where [AppSignatureCheck] gets an app's certificates (abstracted for tests). Null: not installed or not visible. */
fun interface PackageSignerSource {
    fun signers(packageName: String): PackageSigners?
}

/** [PackageSignerSource] backed by PackageManager (needs the app to be visible: see the manifest's `<queries>`). */
class PackageManagerSignerSource(private val packageManager: PackageManager) : PackageSignerSource {
    @Suppress("DEPRECATION")
    override fun signers(packageName: String): PackageSigners? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
                ?: return null
            val current = info.apkContentsSigners.orEmpty().map { PrivilegedBrowserList.certificateFingerprint(it.toByteArray()) }.toSet()
            val history = if (info.hasMultipleSigners()) {
                emptySet()
            } else {
                info.signingCertificateHistory.orEmpty().map { PrivilegedBrowserList.certificateFingerprint(it.toByteArray()) }.toSet()
            }
            PackageSigners(current, current + history)
        } else {
            val current = packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures.orEmpty()
                .map { PrivilegedBrowserList.certificateFingerprint(it.toByteArray()) }.toSet()
            PackageSigners(current, current)
        }
    } catch (e: Exception) {
        null
    }
}

/**
 * Trust on first use for apps: the first time VaultPass offers or links a login for an app, it remembers the app's
 * signing certificate ([pinOf]). Later requests from that package name are checked against it, so another app
 * installed under the same name (after the real one was removed) gets no login. A normal key rotation (the new
 * certificate proves the old one) moves the pin along; anything else is [Result.CHANGED].
 */
object AppSignatureCheck {
    enum class Result {
        OK,
        /** Signed with a certificate that doesn't prove the remembered one, or unreadable while a pin exists. */
        CHANGED,
        /** No pin yet and the app's certificates can't be read (not visible): asked first like a first use, nothing stored. */
        UNKNOWN
    }

    /**
     * Whether an app that gave [result] with [pinned] is one VaultPass has no certificate for yet: a login matched only
     * by an `androidapp://` website then asks first. That is the first fill ([Result.OK], which stores the pin) and an
     * app whose certificates can't be read ([Result.UNKNOWN]): it used to get such a login without a question, and
     * as nothing is ever pinned for it, any app using that package name would have.
     */
    fun isFirstUse(pinned: String?, result: Result): Boolean = pinned == null && result != Result.CHANGED

    /** The pin stored for [signers]: its current certificates, sorted, comma-separated. */
    fun pinOf(signers: PackageSigners): String = signers.current.sorted().joinToString(",")

    /** The check result and the pin to store (null: keep the stored one). */
    fun check(pinned: String?, signers: PackageSigners?): Pair<Result, String?> {
        // Fail closed: an app whose certificates can't be read is only trusted while nothing is pinned for it.
        if (signers == null || signers.current.isEmpty()) return (if (pinned != null) Result.CHANGED else Result.UNKNOWN) to null
        val current = pinOf(signers)
        if (pinned == null) return Result.OK to current
        if (pinned == current) return Result.OK to null
        val pinnedCertificates = pinned.split(',').filter { it.isNotEmpty() }.toSet()
        return if (pinnedCertificates.isNotEmpty() && signers.accepted.containsAll(pinnedCertificates)) {
            Result.OK to current
        } else {
            Result.CHANGED to null
        }
    }
}

/**
 * The websites an installed app names in its `asset_statements` meta-data (the app side of Digital Asset Links).
 * Only a hint: any app can name any site, so VaultPass asks before filling such a site's login into the app.
 */
object AppWebsites {
    private const val META_DATA = "asset_statements"
    private val json = Json { ignoreUnknownKeys = true }
    private val cache = ConcurrentHashMap<String, Pair<Long, Set<String>>>()

    /** Hosts the app [packageName] names; empty when none or unreadable. Reads another app's resources: background. */
    fun claimedHosts(context: Context, packageName: String): Set<String> {
        val pm = context.packageManager
        return try {
            val stamp = pm.getPackageInfo(packageName, 0).lastUpdateTime
            cache[packageName]?.takeIf { it.first == stamp }?.let { return it.second }
            val appInfo = pm.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
            val statements = when (val value = appInfo.metaData?.get(META_DATA)) {
                is Int -> pm.getResourcesForApplication(appInfo).getString(value)
                is String -> value
                else -> null
            }
            val hosts = statements?.let { parseStatements(it) }.orEmpty()
            cache[packageName] = stamp to hosts
            hosts
        } catch (e: Exception) {
            emptySet()
        }
    }

    /**
     * Hosts in a statements list: `{"target": {"namespace": "web", "site": "https://host"}}` and
     * `{"include": "https://host/.well-known/assetlinks.json"}`.
     */
    fun parseStatements(text: String): Set<String> = try {
        val root = json.parseToJsonElement(text) as? JsonArray ?: return emptySet()
        root.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val include = obj["include"]?.jsonPrimitive?.content
            val target = obj["target"] as? JsonObject
            val site = target?.takeIf { it["namespace"]?.jsonPrimitive?.content == "web" }?.get("site")?.jsonPrimitive?.content
            AutofillCredentialMatcher.extractHost(site ?: include)
        }.toSet()
    } catch (e: Exception) {
        emptySet()
    }
}
