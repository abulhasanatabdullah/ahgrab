package com.abdullah.snapgrab.core

/**
 * Reduces a link to an identity, so the same video shared twice is recognised as the same
 * video.
 *
 * Comparing raw URLs does not work for this. Sharing a YouTube video from the app appends
 * a `?si=` token that is different every single time, so two shares of one video never
 * match as strings — which is precisely the case someone hits when they forget they
 * already downloaded something. A Short and its watch URL are also the same video wearing
 * two different addresses.
 *
 * This is only ever used to compare one link against another. It is never fetched, so it
 * does not have to be a valid URL — just stable.
 */
object DownloadKey {

    /**
     * Query parameters that identify the *visit* rather than the video: share tokens,
     * campaign tags, and a playback position.
     */
    private val TRACKING = setOf(
        "si", "feature", "pp", "t", "start", "ab_channel", "spm",
        "fbclid", "igshid", "igsh", "mibextid", "rdid", "gclid", "mc_cid", "mc_eid",
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
    )

    fun normalize(raw: String): String {
        val withoutFragment = raw.trim().substringBefore('#')
        if (withoutFragment.isBlank()) return ""

        val schemeless = withoutFragment.substringAfter("://", withoutFragment)
        val hostAndPath = schemeless.substringBefore('?')
        val query = schemeless.substringAfter('?', "")

        val host = hostAndPath.substringBefore('/')
            .substringAfterLast('@')   // strip any userinfo
            .substringBefore(':')      // strip any port
            .lowercase()
            .removePrefix("www.")
            .removePrefix("m.")

        // Paths and video ids are case-sensitive, so only the host is lowercased.
        val path = hostAndPath.substringAfter('/', "").trim('/')

        val params = query.split('&')
            .filter { it.isNotBlank() }
            .map { it.substringBefore('=') to it.substringAfter('=', "") }
            .filterNot { (name, _) -> name.lowercase() in TRACKING }

        youtubeVideoId(host, path, params)?.let { return "youtube.com/watch?v=$it" }

        val stableQuery = params
            .sortedBy { (name, _) -> name.lowercase() }
            .joinToString("&") { (name, value) -> "$name=$value" }

        return buildString {
            append(host)
            if (path.isNotEmpty()) append('/').append(path)
            if (stableQuery.isNotEmpty()) append('?').append(stableQuery)
        }
    }

    /**
     * Collapses every YouTube address for one video onto a single identity: `youtu.be`
     * short links, `/shorts/`, `/live/` and ordinary watch URLs all name the same file.
     */
    private fun youtubeVideoId(
        host: String,
        path: String,
        params: List<Pair<String, String>>,
    ): String? {
        val id = when {
            host == "youtu.be" -> path.substringBefore('/')
            host == "youtube.com" || host.endsWith(".youtube.com") -> when {
                path.startsWith("shorts/") -> path.removePrefix("shorts/").substringBefore('/')
                path.startsWith("live/") -> path.removePrefix("live/").substringBefore('/')
                path == "watch" -> params.firstOrNull { it.first == "v" }?.second
                else -> null
            }

            else -> null
        }
        return id?.takeIf { it.isNotBlank() }
    }
}
