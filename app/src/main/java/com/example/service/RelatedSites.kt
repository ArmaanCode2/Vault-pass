package com.example.service

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.InputStream

/**
 * Apple's shared-credentials list (MIT licence), bundled as assets/shared_credentials.json (source and date in
 * assets/licenses/shared_credentials_NOTICE.txt): groups of sites that use the same login. A "shared" group works
 * both ways; a "from"/"to" entry lets logins saved for a "from" site be offered on its "to" sites only.
 *
 * Apple's terms of use for the list: suggestions must name the site the login was saved for and need the user's
 * explicit consent, so VaultPass asks before the first fill for each pair of sites.
 */
class RelatedSites private constructor(
    private val shared: List<Set<String>>,
    private val oneWay: List<Pair<Set<String>, Set<String>>>
) {
    /** Sites whose logins may be offered on a page with [host] and registrable domain [site]. */
    fun sourcesFor(host: String, site: String?): Set<String> {
        val keys = setOfNotNull(host.lowercase(), site?.lowercase())
        val result = HashSet<String>()
        for (group in shared) if (group.any { it in keys }) result += group
        for ((from, to) in oneWay) if (to.any { it in keys }) result += from
        result -= keys
        return result
    }

    companion object {
        const val ASSET_NAME = "shared_credentials.json"

        @Volatile
        private var loaded: RelatedSites? = null

        /** The bundled list, parsed once. Reads an asset: call off the main thread. */
        fun get(context: Context): RelatedSites {
            loaded?.let { return it }
            return synchronized(this) {
                loaded ?: context.applicationContext.assets.open(ASSET_NAME).use { parse(it) }.also { loaded = it }
            }
        }

        fun parse(input: InputStream): RelatedSites {
            val root = Json.parseToJsonElement(input.bufferedReader(Charsets.UTF_8).readText()) as JsonArray
            fun domains(value: Any?): Set<String> =
                (value as? JsonArray)?.mapNotNull { it.jsonPrimitive.content.trim().lowercase().takeIf { d -> d.isNotEmpty() } }?.toSet().orEmpty()
            val shared = mutableListOf<Set<String>>()
            val oneWay = mutableListOf<Pair<Set<String>, Set<String>>>()
            for (item in root) {
                val obj = item as? JsonObject ?: continue
                domains(obj["shared"]).takeIf { it.size > 1 }?.let { shared += it }
                val from = domains(obj["from"])
                val to = domains(obj["to"])
                if (from.isNotEmpty() && to.isNotEmpty()) oneWay += from to to
            }
            return RelatedSites(shared, oneWay)
        }

        /** Key of an allowed pair in the settings: the page's site and the site the login was saved for. */
        fun allowedPairKey(pageSite: String, loginSite: String): String = "$pageSite>$loginSite"
    }
}
