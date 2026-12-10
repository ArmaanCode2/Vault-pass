package com.example.service

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/**
 * Chrome on Android (135+) passes web forms to an autofill service like VaultPass only after the user picks
 * "Autofill using another service" in Chrome's settings; Chrome stopped supporting compatibility mode from 137.
 * Each Chrome channel reports that choice through its own content provider and opens the settings page through an
 * intent (Android Developers blog, February 2025; provider and intent filter as declared in Chromium's
 * chrome/android/java/AndroidManifest.xml). The channels are listed in the manifest's `<queries>`.
 */
object ChromeAutofillSetup {

    /** Chrome channels and the names shown for them. */
    val CHROME_CHANNELS: Map<String, String> = linkedMapOf(
        "com.android.chrome" to "Chrome",
        "com.chrome.beta" to "Chrome Beta",
        "com.chrome.dev" to "Chrome Dev",
        "com.chrome.canary" to "Chrome Canary"
    )

    private const val PROVIDER_SUFFIX = ".AutofillThirdPartyModeContentProvider"
    private const val PROVIDER_PATH = "autofill_third_party_mode"
    const val STATE_COLUMN = "autofill_third_party_state"

    /** [UNKNOWN]: Chrome older than 135 (no provider) or the query failed. */
    enum class State { ON, OFF, UNKNOWN }

    fun providerUri(packageName: String): Uri = Uri.parse("content://$packageName$PROVIDER_SUFFIX/$PROVIDER_PATH")

    /** Installed Chrome channels, in [CHROME_CHANNELS] order. */
    fun installedChannels(context: Context): List<String> = CHROME_CHANNELS.keys.filter { packageName ->
        try {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    /** Whether the Chrome channel [packageName] uses another autofill service (1) or its own (0). Call off the main thread. */
    fun state(context: Context, packageName: String): State = try {
        context.contentResolver.query(providerUri(packageName), arrayOf(STATE_COLUMN), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(STATE_COLUMN)
            when {
                index < 0 || !cursor.moveToFirst() -> State.UNKNOWN
                cursor.getInt(index) == 1 -> State.ON
                else -> State.OFF
            }
        } ?: State.UNKNOWN
    } catch (e: Exception) {
        State.UNKNOWN
    }

    /** Opens Chrome's "Autofill services" page: the action and categories Chrome's intent filter declares. */
    fun settingsIntent(packageName: String): Intent = Intent(Intent.ACTION_APPLICATION_PREFERENCES).apply {
        addCategory(Intent.CATEGORY_DEFAULT)
        addCategory(Intent.CATEGORY_APP_BROWSER)
        addCategory(Intent.CATEGORY_PREFERENCE)
        setPackage(packageName)
    }
}
