package com.abdullah.snapgrab.browser

import android.net.Uri

/**
 * [PLAYING] is "the video playing on this page" when the page's own URL does not name it
 * (a Facebook feed, a group, a profile). Its URL is only the page's; the real link is
 * looked up in the page when the user picks it.
 */
enum class CandidateKind { PAGE, MANIFEST, DIRECT, PLAYING }

/**
 * What a sniffed URL turned out to be.
 *
 * [SEGMENT] is the one that matters. A live HLS or DASH player fetches hundreds of
 * two-second chunks, every one of which ends in a media extension. Treating those as
 * downloads buries the one URL worth having under a wall of noise, and downloading a
 * single chunk gets the user two seconds of video.
 */
private enum class MediaClass { MANIFEST, FILE, SEGMENT, NONE }

data class MediaCandidate(
    val url: String,
    val label: String,
    val detail: String,
    val kind: CandidateKind,
    /**
     * Request headers captured when the browser fetched this URL. Most CDNs reject a
     * bare request for a stream, so these travel with the candidate all the way to
     * yt-dlp.
     */
    val headers: Map<String, String> = emptyMap(),
)

/** A URL the browser was seen fetching, together with the headers it was fetched with. */
data class SniffedMedia(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Works out what, on the page the user is looking at, can actually be downloaded.
 *
 * The important subtlety: for YouTube, Facebook, Instagram and friends the thing to
 * hand yt-dlp is the **page URL**, not whatever media URL the player is streaming.
 * Those players use MSE and hand the `<video>` tag a `blob:` URL that means nothing
 * outside that tab. Sniffing raw requests only pays off on plain sites that serve a
 * real file, or that expose an HLS/DASH manifest.
 */
object MediaDetector {

    private val VIDEO_PAGE_PATTERNS = listOf(
        Regex("""youtube\.com/watch\?.*\bv="""),
        Regex("""youtube\.com/shorts/"""),
        Regex("""youtube\.com/live/"""),
        Regex("""youtu\.be/\w"""),
        // Only addresses that name one video. `facebook.com/watch` alone is the Watch
        // feed, and `/<page>/videos/` alone is a page's video tab: yt-dlp can download
        // neither, and offering them is what put a useless "Page" at the top of the list.
        Regex("""facebook\.com/watch/?\?(?:.*&)?v=\d+"""),
        Regex("""facebook\.com/[^/?#]+/videos/(?:[^/?#]+/)?\d+"""),
        Regex("""facebook\.com/reel/\d+"""),
        Regex("""facebook\.com/share/[rv]/"""),
        Regex("""fb\.watch/"""),
        Regex("""instagram\.com/(p|reel|reels|tv)/"""),
        Regex("""tiktok\.com/@[^/]+/video/"""),
        Regex("""tiktok\.com/v/"""),
        Regex("""vm\.tiktok\.com/\w"""),
        Regex("""(twitter|x)\.com/[^/]+/status/"""),
        Regex("""dailymotion\.com/video/"""),
        Regex("""vimeo\.com/\d+"""),
        Regex("""twitch\.tv/videos/"""),
        Regex("""reddit\.com/r/[^/]+/comments/"""),
        Regex("""pinterest\.[a-z.]+/pin/"""),
        Regex("""soundcloud\.com/[^/]+/[^/]+"""),
    )

    /**
     * Matched anywhere in the URL rather than as a file extension, because plenty of
     * sites hand the manifest out as `/hls/master?type=m3u8` or bolt a signing token on
     * the end. Keying off the last path segment alone missed all of those.
     */
    private val MANIFEST_MARKERS = listOf(".m3u8", ".mpd", "format=m3u8", "type=m3u8")

    private val FILE_EXTENSIONS = setOf(
        "mp4", "webm", "mkv", "mov", "m4v", "3gp",
        "mp3", "m4a", "aac", "opus", "ogg", "wav",
    )

    /** Chunk containers. These are never a whole video, only ever a slice of one. */
    private val SEGMENT_EXTENSIONS = setOf("ts", "m4s")

    /**
     * `.mp4` is both a real file and a DASH chunk container, so it needs an explicit
     * marker before being dismissed — a plain `movie-2.mp4` must not be mistaken for a
     * numbered segment and silently dropped.
     */
    private val SEGMENT_MARKERS = listOf(
        "init.mp4", "/seg-", "segment", "/chunk", "/frag", "/dash/", "/sq/",
    )

    /**
     * A post that may carry a video: worth handing yt-dlp only once a video has been seen
     * playing on it, since most posts are text or photos.
     */
    private val POST_PAGE_PATTERNS = listOf(
        Regex("""facebook\.com/(?:story|permalink)\.php\?(?:.*&)?story_fbid="""),
        Regex("""facebook\.com/groups/[^/?#]+/(?:permalink|posts)/\d+"""),
        Regex("""facebook\.com/[^/?#]+/posts/[^/?#]+"""),
    )

    /**
     * Query parameters that make a request fetch only part of a file. Facebook's player
     * asks for its video and audio streams a byte range at a time, each as its own URL,
     * so one video used to show up in the picker over and over, and picking any of them
     * saved a silent slice.
     */
    private val RANGE_PARAMS = listOf("bytestart=", "byteend=")

    /**
     * Meta's video CDNs. Their players play DASH: the picture and the sound arrive as
     * separate streams, so no single URL from them is ever a whole video with sound.
     */
    private val SPLIT_STREAM_HOSTS = listOf(".fbcdn.net", ".cdninstagram.com")

    /** Sites whose bare pages (feeds, profiles, groups) yt-dlp cannot download. */
    private val FEED_ONLY_HOSTS = listOf("facebook.com", "instagram.com")

    /** Junk that technically ends in a media extension but is never the video. */
    private val NOISE = listOf(
        "thumbnail", "thumb_", "preview", "/ads/", "adservice",
        "doubleclick", "googlesyndication", "analytics", "sprite",
    )

    fun isVideoPage(url: String): Boolean =
        VIDEO_PAGE_PATTERNS.any { it.containsMatchIn(url) }

    /** A post address that is worth offering once a video has been seen playing on it. */
    fun isPostPage(url: String): Boolean =
        POST_PAGE_PATTERNS.any { it.containsMatchIn(url) }

    /** A link the in-page lookup found that yt-dlp can actually resolve. */
    fun isDownloadableLink(url: String): Boolean = isWebUrl(url) && (isVideoPage(url) || isPostPage(url))

    /**
     * An absolute http(s) address. What a page's script hands back is whatever the page
     * chose to put there (an `og:video` tag's text is not even resolved against the page),
     * and anything else must never be offered: it ends up as yt-dlp's argument.
     */
    private fun isWebUrl(url: String): Boolean =
        url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

    private fun hostOf(url: String): String =
        runCatching { Uri.parse(url).host }.getOrNull().orEmpty().lowercase()

    private fun isFeedOnlySite(url: String): Boolean {
        val host = hostOf(url)
        return FEED_ONLY_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    private fun classify(url: String): MediaClass {
        // blob:, data: and anything that is not a web address at all.
        if (!isWebUrl(url)) return MediaClass.NONE
        val lower = url.lowercase()
        if (NOISE.any { it in lower }) return MediaClass.NONE

        if (MANIFEST_MARKERS.any { it in lower }) return MediaClass.MANIFEST

        val extension = runCatching { Uri.parse(url).lastPathSegment }
            .getOrNull()
            ?.substringAfterLast('.', "")
            ?.lowercase()
            .orEmpty()

        if (extension in FILE_EXTENSIONS || extension in SEGMENT_EXTENSIONS) {
            if (RANGE_PARAMS.any { it in lower }) return MediaClass.SEGMENT
            val host = hostOf(url)
            if (SPLIT_STREAM_HOSTS.any { host.endsWith(it) }) return MediaClass.SEGMENT
        }
        if (extension in SEGMENT_EXTENSIONS) return MediaClass.SEGMENT
        if (SEGMENT_MARKERS.any { it in lower }) return MediaClass.SEGMENT
        if (extension in FILE_EXTENSIONS) return MediaClass.FILE
        return MediaClass.NONE
    }

    /**
     * True if a sniffed request is worth remembering at all. Segments are kept out of
     * the store entirely — a player emits them faster than anything could use them, and
     * thirty chunk URLs would push the real manifest out of the buffer.
     */
    fun isDirectMedia(url: String): Boolean = when (classify(url)) {
        MediaClass.MANIFEST, MediaClass.FILE -> true
        MediaClass.SEGMENT, MediaClass.NONE -> false
    }

    /**
     * A slice of a video being played: not worth offering, but proof that a video is
     * playing on the page, which is what lets a feed offer [CandidateKind.PLAYING].
     */
    fun isStreamPiece(url: String): Boolean = classify(url) == MediaClass.SEGMENT

    /** An HLS or DASH manifest, as opposed to a whole file. */
    fun isManifest(url: String): Boolean = classify(url) == MediaClass.MANIFEST

    /**
     * A `<video>` element's own source that can be handed on as it is. Looser than
     * [isDirectMedia]: a video tag's source is a video whatever its address ends in
     * (`/stream?id=5`), but never a chunk, an ad, or a `blob:` that means nothing outside
     * the tab.
     */
    fun isElementSource(url: String): Boolean {
        if (!isWebUrl(url)) return false
        if (NOISE.any { it in url.lowercase() }) return false
        return classify(url) != MediaClass.SEGMENT
    }

    /**
     * A page where Download may offer a list of its videos. Not a known site's page:
     * there yt-dlp is handed the page, as before, and a feed's video is looked up in place.
     */
    fun mayListVideos(pageUrl: String): Boolean =
        pageUrl.isNotBlank() && !isVideoPage(pageUrl) && !isPostPage(pageUrl) && !isFeedOnlySite(pageUrl)

    /**
     * Builds the list shown when the user taps Download, best candidate first.
     *
     * Order is deliberate: a known video page beats everything, because yt-dlp's
     * extractor for that site knows more than we can infer. A manifest beats a plain
     * file, because on a site serving both, the loose `.mp4` lying around is usually a
     * preview or a single rendition while the manifest carries every quality.
     */
    fun candidates(
        pageUrl: String,
        pageTitle: String,
        sniffed: List<SniffedMedia>,
        /** A [isStreamPiece] request has been seen since this page was opened. */
        videoPlaying: Boolean = false,
        /** The page's own script reported a video on it (see [FrameVideos]). */
        videoOnPage: Boolean = false,
    ): List<MediaCandidate> {
        val result = mutableListOf<MediaCandidate>()
        val knownPage = pageUrl.isNotBlank() &&
            (isVideoPage(pageUrl) || (videoPlaying && isPostPage(pageUrl)))
        val feedOnly = isFeedOnlySite(pageUrl)

        // A feed, profile or group on a site yt-dlp can only reach through a video's own
        // address. The page knows that address; it is looked up when this is picked.
        if (!knownPage && videoPlaying && feedOnly) {
            result += MediaCandidate(
                url = pageUrl,
                // Blank: the picker shows a translated "The video playing here".
                label = "",
                detail = hostOf(pageUrl),
                kind = CandidateKind.PLAYING,
            )
        }

        if (knownPage) {
            result += MediaCandidate(
                url = pageUrl,
                // Blank when the page has no title; the picker shows a translated
                // "This page" instead.
                label = pageTitle,
                detail = Uri.parse(pageUrl).host.orEmpty(),
                kind = CandidateKind.PAGE,
            )
        }

        // Newest first: on a page with several players the one just interacted with is
        // the one wanted.
        val seen = sniffed.asReversed().distinctBy { it.url }
        val ranked = seen.sortedBy { if (classify(it.url) == MediaClass.MANIFEST) 0 else 1 }

        ranked.take(8).forEach { media ->
            val manifest = classify(media.url) == MediaClass.MANIFEST
            result += MediaCandidate(
                url = media.url,
                label = Uri.parse(media.url).lastPathSegment ?: media.url.take(40),
                detail = Uri.parse(media.url).host.orEmpty(),
                kind = if (manifest) CandidateKind.MANIFEST else CandidateKind.DIRECT,
                headers = media.headers,
            )
        }

        // Last resort for a site we have no pattern for. yt-dlp's generic extractor
        // handles a great many pages on its own, so offering the page is far better than
        // offering nothing -- but only once something media-shaped has been seen or a
        // video is on the page, or every ordinary web page would sprout a Download
        // button. Not on Facebook or Instagram: yt-dlp has no answer for their feeds,
        // only for a video's own address.
        if (!knownPage && !feedOnly && (sniffed.isNotEmpty() || videoOnPage) && pageUrl.isNotBlank()) {
            result += MediaCandidate(
                url = pageUrl,
                // Blank when the page has no title; the picker shows a translated
                // "This page" instead.
                label = pageTitle,
                detail = hostOf(pageUrl),
                kind = CandidateKind.PAGE,
            )
        }

        return result
    }

    /**
     * What Download starts on, without asking. [candidates] is ranked best-first, and
     * the rows below the top are almost always other guesses at the *same* video — a
     * manifest beside the loose files of its renditions — not different videos to
     * choose between. Listing their raw names ("master.m3u8", "clip.mp4") asked the
     * user to tell those apart when nothing on screen could: the quality sheet is the
     * choice worth showing, exactly as for a shared or pasted link.
     */
    fun best(
        pageUrl: String,
        pageTitle: String,
        sniffed: List<SniffedMedia>,
        videoPlaying: Boolean = false,
        videoOnPage: Boolean = false,
    ): MediaCandidate? = candidates(pageUrl, pageTitle, sniffed, videoPlaying, videoOnPage).firstOrNull()
}
