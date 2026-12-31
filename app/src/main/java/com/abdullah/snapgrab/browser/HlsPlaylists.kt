package com.abdullah.snapgrab.browser

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Tells an HLS master playlist from the playlists it lists. A player fetches both, and
 * the one fetched last is a single quality (often the lowest, with the sound maybe
 * apart): handing yt-dlp that one gives a quality sheet with nothing better in it. The
 * master carries every quality.
 */
object HlsPlaylists {

    private val QUOTED_URI = Regex("""[:,]URI="([^"]*)"""")

    fun isHls(url: String): Boolean {
        val lower = url.lowercase()
        return ".m3u8" in lower || "format=m3u8" in lower || "type=m3u8" in lower
    }

    /**
     * The addresses listed by the playlist [text], fetched from [url], when it is a
     * master: its qualities (`#EXT-X-STREAM-INF`) and its separate sound, subtitle and
     * preview-frame playlists. Null for anything else: a single quality's playlist, or
     * not a playlist at all.
     */
    fun childrenOfMaster(url: String, text: String): Set<String>? {
        val base = url.toHttpUrlOrNull() ?: return null
        if (!text.trimStart('\uFEFF', ' ', '\r', '\n').startsWith("#EXTM3U")) return null

        val children = mutableSetOf<String>()
        fun add(address: String) {
            base.resolve(address)?.let { children += key(it.toString()) }
        }

        var master = false
        var variantNext = false
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
            when {
                line.startsWith("#EXT-X-STREAM-INF:") -> {
                    master = true
                    variantNext = true
                }
                line.startsWith("#EXT-X-MEDIA:") || line.startsWith("#EXT-X-I-FRAME-STREAM-INF:") ->
                    QUOTED_URI.find(line)?.let { add(it.groupValues[1]) }
                line.startsWith("#") -> Unit
                variantNext -> {
                    add(line)
                    variantNext = false
                }
            }
        }
        return children.takeIf { master }
    }

    /**
     * [sniffed] without what the [masters] (address as sniffed, to what it lists) already
     * contain. A master is never dropped, and the order is left as it was.
     */
    fun withoutVariants(sniffed: List<SniffedMedia>, masters: Map<String, Set<String>>): List<SniffedMedia> {
        if (masters.isEmpty()) return sniffed
        val children = masters.values.flatten().toSet()
        return sniffed.filter { it.url in masters || key(it.url) !in children }
    }

    /**
     * One playlist, one key: the #fragment aside, and the `_HLS_` parameters a low-latency
     * player adds to each reload.
     */
    private fun key(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        val builder = parsed.newBuilder().fragment(null)
        parsed.queryParameterNames.filter { it.startsWith("_HLS_") }
            .forEach { builder.removeAllQueryParameters(it) }
        return builder.build().toString()
    }
}
