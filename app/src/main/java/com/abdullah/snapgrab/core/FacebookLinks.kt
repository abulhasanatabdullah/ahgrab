package com.abdullah.snapgrab.core

import com.fasterxml.jackson.databind.node.ObjectNode
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.mapper.VideoInfo
import java.net.URI

/**
 * Where a Facebook share or group link really points, found without the user's login.
 *
 * [url] is the video's own address, `watch/?v=<id>`. [withoutCookies] is set once a
 * logged-in resolve of that address has been seen to land on another video too, so the
 * download stays anonymous as well.
 */
internal data class PublicVideo(
    val url: String,
    val id: String,
    val title: String?,
    val withoutCookies: Boolean = false,
)

/**
 * What a download runs against: the link itself, or the video a page link points at.
 * [title] is the page's title for that video, given to the file because the video's own
 * address often has none ("Facebook").
 */
internal data class DownloadTarget(val url: String, val useCookies: Boolean, val title: String? = null)

/**
 * Facebook links that do not name a video directly.
 *
 * A share link (`/share/v/…`) or a group post sends yt-dlp to a whole page. Logged in,
 * that page also carries the feed's other videos, and yt-dlp's Facebook extractor takes
 * formats from them: on a real group post every quality came from a different, wrong
 * video, none of them the one posted. Without the login the same page has only the post,
 * and yt-dlp finds the right video id. So these links are first resolved anonymously to
 * that id, and only the video's own address (`watch/?v=<id>`) is then fetched with the
 * login, which keeps whatever better quality the login gives.
 *
 * Links that already name a video (`watch/?v=`, `/reel/<id>`, `/videos/<id>`) are left
 * alone: they resolved correctly logged in.
 */
internal object FacebookLinks {

    private val PAGE_PATHS = listOf(
        Regex("^/share/[vrp]/[^/]+/?$"),
        Regex("^/groups/[^/]+/(?:permalink|posts)/[^/]+/?$"),
        Regex("^/(?:story|permalink)\\.php$"),
        Regex("^/[^/]+/posts/[^/]+/?$"),
    )

    private val NUMERIC_ID = Regex("^\\d+$")

    /** True for a Facebook link that points at a page rather than at a video. */
    fun needsPublicLookup(url: String): Boolean {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        if (host == "fb.watch" || host.endsWith(".fb.watch")) return true
        val facebook = host == "facebook.com" || host.endsWith(".facebook.com") ||
            host == "fb.com" || host.endsWith(".fb.com")
        if (!facebook) return false
        val path = uri.path.orEmpty()
        return PAGE_PATHS.any { it.matches(path) }
    }

    /** The video's own address, or null when [id] is not a Facebook video id. */
    fun watchUrl(id: String): String? =
        id.takeIf { NUMERIC_ID.matches(it) }?.let { "https://www.facebook.com/watch/?v=$it" }

    /** A title that says nothing about the video: what a logged-in resolve often returns. */
    fun isPlaceholderTitle(title: String?): Boolean {
        val trimmed = title?.trim().orEmpty()
        return trimmed.isEmpty() || trimmed.equals("Facebook", ignoreCase = true) ||
            NUMERIC_ID.matches(trimmed)
    }

    /**
     * Reads an anonymous `--dump-json` of a page link. Anything but exactly one Facebook
     * video — a post with several, a playlist, another site — gives null, and the link is
     * then resolved as it always was.
     */
    fun parsePublicVideo(out: String): PublicVideo? {
        val lines = out.lines().filter { it.isNotBlank() }
        if (lines.size != 1) return null
        val node = runCatching { YoutubeDL.objectMapper.readTree(lines.single()) }.getOrNull()
            ?: return null
        if (!node.isObject) return null
        if (node.path("_type").asText("video") != "video") return null
        if (!node.path("extractor_key").asText().startsWith("Facebook")) return null
        val id = node.path("id").asText()
        val url = watchUrl(id) ?: return null
        val title = node.path("title").takeIf { it.isTextual }?.asText()
            ?.takeUnless { isPlaceholderTitle(it) }
        return PublicVideo(url = url, id = id, title = title)
    }

    /** [json] parsed with its title replaced: the video's own address often has none. */
    fun withTitle(json: String, title: String): VideoInfo {
        val node = YoutubeDL.objectMapper.readTree(json) as ObjectNode
        node.put("title", title)
        node.put("fulltitle", title)
        return YoutubeDL.objectMapper.treeToValue(node, VideoInfo::class.java)
    }
}
