package com.abdullah.snapgrab.core

import org.json.JSONObject

data class PlaylistEntry(
    val url: String,
    val title: String,
    val durationSeconds: Int?,
)

data class PlaylistInfo(
    val title: String,
    val entries: List<PlaylistEntry>,
    /** True when the source had more items than [PlaylistSupport.MAX_ENTRIES]. */
    val truncated: Boolean,
)

object PlaylistSupport {

    /**
     * Channels can hold thousands of videos. Enumerating all of them is slow and the
     * resulting list is unusable, so we cap it — and tell the user when we did.
     */
    const val MAX_ENTRIES = 200

    /**
     * Only *pure* collection URLs count. A `watch?v=...&list=...` link is deliberately
     * excluded: the user tapped share on one video that happens to sit in a playlist,
     * and silently queueing the other 200 would be hostile.
     */
    private val PLAYLIST_PATTERNS = listOf(
        Regex("""youtube\.com/playlist\?"""),
        Regex("""youtube\.com/@[^/?#]+(/(videos|shorts|streams|playlists))?/?($|[?#])"""),
        Regex("""youtube\.com/(channel|c|user)/[^/?#]+"""),
        Regex("""soundcloud\.com/[^/?#]+/sets/"""),
        Regex("""vimeo\.com/(channels|showcase|album)/"""),
        Regex("""dailymotion\.com/playlist/"""),
        Regex("""tiktok\.com/@[^/?#]+/?($|[?#])"""),
        Regex("""bilibili\.com/medialist/"""),
    )

    fun isPlaylistUrl(url: String): Boolean =
        PLAYLIST_PATTERNS.any { it.containsMatchIn(url) }

    /**
     * Parses `yt-dlp -J --flat-playlist` output.
     *
     * Flat mode deliberately skips resolving each video's formats — that would be one
     * network round trip per entry. We only need a URL and a title here; formats get
     * resolved per download, later.
     */
    fun parse(json: String): PlaylistInfo {
        val root = JSONObject(json)
        val playlistTitle = root.text("title").ifBlank {
            root.text("uploader").ifBlank { root.text("id") }
        }
        val isYouTube = root.optString("extractor_key").contains("youtube", ignoreCase = true) ||
            root.optString("extractor").contains("youtube", ignoreCase = true)

        val array = root.optJSONArray("entries")
        val entries = buildList {
            for (i in 0 until (array?.length() ?: 0)) {
                val item = array?.optJSONObject(i) ?: continue
                val url = resolveEntryUrl(item, isYouTube) ?: continue
                add(
                    PlaylistEntry(
                        url = url,
                        title = item.text("title").ifBlank { url },
                        durationSeconds = item.optInt("duration", 0).takeIf { it > 0 },
                    )
                )
            }
        }

        return PlaylistInfo(
            title = playlistTitle.ifBlank { "Playlist" },
            // A playlist may hold a video twice; the picker's rows are told apart by address.
            entries = entries.distinctBy { it.url },
            truncated = entries.size >= MAX_ENTRIES,
        )
    }

    private fun resolveEntryUrl(item: JSONObject, isYouTube: Boolean): String? {
        val direct = item.text("url").ifBlank { item.text("webpage_url") }
        if (direct.startsWith("http")) return direct

        // Older yt-dlp builds put the bare video id in "url" for flat YouTube playlists.
        val id = item.text("id").ifBlank { direct }
        return if (isYouTube && id.isNotBlank()) "https://www.youtube.com/watch?v=$id" else null
    }

    /** Android's `optString` reads a JSON `null` as the word "null"; this reads it as absent. */
    private fun JSONObject.text(name: String): String = if (isNull(name)) "" else optString(name)
}
