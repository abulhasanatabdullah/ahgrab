package com.abdullah.snapgrab.core

import org.json.JSONObject

/**
 * The request headers the browser used, carried through to yt-dlp.
 *
 * A stream URL lifted out of a page is usually worthless on its own: CDNs check
 * `Referer` and `Origin` to stop exactly that kind of hotlinking, and some serve a
 * different response (or none) to a client whose `User-Agent` does not match the one
 * that was handed the manifest. Replaying the browser's own headers is what turns a
 * sniffed URL into a download that actually works.
 */
object HttpHeaders {

    /**
     * Deliberately a short allowlist rather than "everything the WebView sent".
     *
     * `Cookie` is excluded on purpose — [com.abdullah.snapgrab.browser.CookieJar] already
     * hands yt-dlp a proper cookie file per host, and duplicating live session tokens
     * into the downloads database would put them somewhere they do not belong. The
     * `sec-fetch-*` and `accept-encoding` families are excluded because they describe the
     * browser's own fetch, and replaying them can make a server answer with something
     * yt-dlp cannot read.
     */
    private val ALLOWED = setOf("referer", "user-agent", "origin")

    fun sanitize(raw: Map<String, String>): Map<String, String> =
        raw.asSequence()
            .filter { (name, value) -> name.lowercase() in ALLOWED && value.isNotBlank() }
            // Normalised so the same header from two sources cannot appear twice under
            // different capitalisation.
            .associate { (name, value) -> canonical(name) to value }

    private fun canonical(name: String): String = when (name.lowercase()) {
        "referer" -> "Referer"
        "user-agent" -> "User-Agent"
        "origin" -> "Origin"
        else -> name
    }

    fun encode(headers: Map<String, String>): String =
        if (headers.isEmpty()) "" else JSONObject(headers.toMap()).toString()

    fun decode(stored: String?): Map<String, String> {
        if (stored.isNullOrBlank()) return emptyMap()
        val json = runCatching { JSONObject(stored) }.getOrNull() ?: return emptyMap()
        return buildMap {
            json.keys().forEach { key ->
                val value = json.optString(key)
                if (value.isNotBlank()) put(key, value)
            }
        }
    }
}
