package com.abdullah.snapgrab.browser

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * The user's own browser shortcuts, kept alongside the built-in ones.
 *
 * A handful of name/url pairs does not justify a database table and the schema
 * migration that would come with it, so these live in their own preferences file as
 * JSON. The download history in Room is untouched by this.
 */
object SiteStore {

    private const val TAG = "SiteStore"
    private const val FILE = "sites"
    private const val KEY_SITES = "custom_sites"

    private val _customSites = MutableStateFlow<List<SiteShortcut>>(emptyList())
    val customSites: StateFlow<List<SiteShortcut>> = _customSites

    @Volatile
    private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            _customSites.value = read(context)
            loaded = true
        }
    }

    /** Built-ins first, then whatever the user added. */
    fun allSites(): List<SiteShortcut> = DEFAULT_SITES + _customSites.value

    /**
     * @return null on success, or a reason the site could not be added.
     */
    fun add(context: Context, rawName: String, rawUrl: String): AddResult {
        val url = normaliseUrl(rawUrl) ?: return AddResult.InvalidUrl

        val host = runCatching { Uri.parse(url).host }.getOrNull()
        if (host.isNullOrBlank()) return AddResult.InvalidUrl

        val name = rawName.trim().ifBlank { host.removePrefix("www.") }

        val existing = allSites()
        if (existing.any { it.url.equals(url, ignoreCase = true) }) return AddResult.Duplicate

        val site = SiteShortcut(
            name = name,
            url = url,
            symbol = name.first().uppercase(),
            custom = true,
        )
        _customSites.value = _customSites.value + site
        write(context, _customSites.value)
        return AddResult.Added
    }

    fun remove(context: Context, site: SiteShortcut) {
        if (!site.custom) return
        _customSites.value = _customSites.value.filterNot { it.url == site.url }
        write(context, _customSites.value)
    }

    /**
     * Accepts "example.com", "www.example.com/x" or a full URL. Anything with spaces
     * or no dot in the host is rejected — this is a site shortcut, not a search box.
     */
    private fun normaliseUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null

        val withScheme = when {
            trimmed.startsWith("http://", ignoreCase = true) -> trimmed
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> "https://$trimmed"
        }

        val host = runCatching { Uri.parse(withScheme).host }.getOrNull() ?: return null
        if (!host.contains('.')) return null
        return withScheme
    }

    private fun read(context: Context): List<SiteShortcut> {
        val json = prefs(context).getString(KEY_SITES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    val name = item.optString("name")
                    val url = item.optString("url")
                    if (name.isBlank() || url.isBlank()) continue
                    add(
                        SiteShortcut(
                            name = name,
                            url = url,
                            symbol = name.first().uppercase(),
                            custom = true,
                        )
                    )
                }
            }
        }.onFailure { Log.w(TAG, "could not read saved sites", it) }.getOrDefault(emptyList())
    }

    private fun write(context: Context, sites: List<SiteShortcut>) {
        val array = JSONArray()
        sites.forEach { site ->
            array.put(JSONObject().put("name", site.name).put("url", site.url))
        }
        prefs(context).edit().putString(KEY_SITES, array.toString()).apply()
    }

    enum class AddResult { Added, InvalidUrl, Duplicate }
}
