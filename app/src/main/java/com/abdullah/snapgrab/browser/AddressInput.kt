package com.abdullah.snapgrab.browser

import android.util.Patterns
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * What the browser's address bar turns typed text into, and what it shows for a page.
 * Pure, so the rules are unit-tested.
 */
object AddressInput {

    private const val SEARCH_URL = "https://www.google.com/search?q="

    private val SCHEME = Regex("^https?://", RegexOption.IGNORE_CASE)

    /**
     * The page to open for [input]: the address itself when it is one, otherwise a Google
     * search for it. Null for blank input, which opens nothing.
     *
     * - "https://…" and "HTTP://…" open as typed, the scheme lower-cased.
     * - A real domain ("youtube.com", "m.facebook.com/watch?v=1") opens over https. "Real"
     *   means a top-level domain Android knows ([Patterns.WEB_URL]), so "1.5" or
     *   "video.mp4" — a dot, but no domain — are searched for instead.
     * - Anything with a space is a search.
     */
    fun toUrl(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        if (SCHEME.containsMatchIn(text)) {
            val rest = text.substringAfter("://")
            if (rest.isNotBlank() && rest.none { it.isWhitespace() }) {
                return text.substringBefore("://").lowercase() + "://" + rest
            }
        }
        if (text.none { it.isWhitespace() } && looksLikeDomain(text)) return "https://$text"
        return searchUrl(text)
    }

    /** Whether [input] would open as an address rather than be searched for. */
    fun isAddress(input: String): Boolean = toUrl(input)?.let { searchQuery(it) == null } ?: false

    fun searchUrl(query: String): String = SEARCH_URL + URLEncoder.encode(query.trim(), "UTF-8")

    /**
     * Whether [text] (with no scheme) starts with a domain name on a real top-level
     * domain. Case does not matter: "YouTube.COM" is a domain too.
     */
    private fun looksLikeDomain(text: String): Boolean {
        val host = text.substringBefore('/').substringBefore('?').substringBefore('#')
        if (!host.contains('.') || host.startsWith('.') || host.endsWith('.')) return false
        val lowered = host.lowercase() + text.substring(host.length)
        return Patterns.WEB_URL.matcher(lowered).matches()
    }

    /**
     * The words searched for, when [url] is a Google results page; null for any other page.
     */
    fun searchQuery(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        val google = host == "google.com" || host.startsWith("www.google.") || host.startsWith("google.")
        if (!google || uri.rawPath != "/search") return null
        val query = uri.rawQuery ?: return null
        return query.split('&')
            .firstOrNull { it.startsWith("q=") }
            ?.removePrefix("q=")
            ?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            ?.takeIf { it.isNotBlank() }
    }

    /**
     * What the address bar shows for the page at [url], the way Chrome does: the words
     * searched for on a Google results page; otherwise, while the user is [editing], the
     * whole address, and at rest just the site's name ("youtube.com" for
     * https://m.youtube.com/watch?v=…).
     */
    fun displayText(url: String, editing: Boolean): String {
        if (url.isBlank()) return ""
        searchQuery(url)?.let { return it }
        if (editing) return url
        return siteName(url) ?: url
    }

    /**
     * [text] as it fits in [room] pixels, [width] measuring a string: whole if it fits,
     * else as much of its start as fits followed by "…".
     */
    fun ellipsized(text: String, room: Int, width: (String) -> Int): String {
        if (text.isEmpty() || width(text) <= room) return text
        var low = 0
        var high = text.length - 1
        while (low < high) {
            val mid = (low + high + 1) / 2
            if (width(text.take(mid) + ELLIPSIS) <= room) low = mid else high = mid - 1
        }
        return text.take(low) + ELLIPSIS
    }

    private const val ELLIPSIS = "…"

    /** The page's host without a leading "www." or "m.", or null when it has none. */
    fun siteName(url: String): String? {
        val host = runCatching { URI(url).host }.getOrNull()?.lowercase() ?: return null
        return host.removePrefix("www.").removePrefix("m.").ifBlank { null }
    }
}
