package com.abdullah.snapgrab.browser

import android.net.Uri
import com.abdullah.snapgrab.core.LinkCheck
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * What the detector script (see [FrameDetectorScript]) found in one frame of a page: the
 * addresses its `<video>` elements and its own declarations (an `og:video` tag, a JSON-LD
 * `VideoObject`) name, and whether a video is there at all.
 *
 * The frame's page wrote every byte of the message, so [parse] trusts nothing in it: an
 * oversize or malformed message is dropped, and an address is kept only if it is a web
 * address that [MediaDetector] would offer.
 */
data class FrameVideos(
    /** The frame's own address: the best Referer for a stream that frame's player fetched. */
    val frameUrl: String,
    /** Worth handing on as downloads, in the order the frame listed them. */
    val sources: List<String>,
    /** A video is there to download, whether or not its address is known (a `blob:` player). */
    val hasVideo: Boolean,
) {
    companion object {
        /** Far more than any real page sends; a bigger message is a page misbehaving. */
        private const val MAX_MESSAGE = 64 * 1024
        private const val MAX_VIDEOS = 30
        private const val MAX_SOURCES = 12
        private const val MAX_URL = 4096

        fun parse(message: String?): FrameVideos? {
            if (message == null || message.length > MAX_MESSAGE) return null
            val root = runCatching { JSONTokener(message).nextValue() }.getOrNull() as? JSONObject ?: return null
            val frameUrl = root.optString("frame").trim()
            if (!LinkCheck.isDownloadable(frameUrl) || frameUrl.length > MAX_URL) return null

            val sources = mutableListOf<String>()
            var hasVideo = false

            val videos = root.optJSONArray("videos") ?: JSONArray()
            for (i in 0 until minOf(videos.length(), MAX_VIDEOS)) {
                val video = videos.optJSONObject(i) ?: continue
                // Looser than the network sniffer: a video tag's own source is a video
                // whatever its address ends in.
                urlsOf(video.optJSONArray("sources")).filter(MediaDetector::isElementSource).forEach(sources::add)
                if (video.optBoolean("has") || video.optBoolean("started")) hasVideo = true
            }

            // A declaration is only the page's word for it, so it must look like media.
            val declared = urlsOf(root.optJSONArray("declared")).filter(MediaDetector::isDirectMedia)
            if (declared.isNotEmpty()) hasVideo = true
            sources += declared

            return FrameVideos(frameUrl, sources.distinct(), hasVideo)
        }

        private fun urlsOf(array: JSONArray?): List<String> {
            if (array == null) return emptyList()
            return (0 until minOf(array.length(), MAX_SOURCES))
                .map { array.optString(it).trim() }
                .filter { it.length <= MAX_URL && LinkCheck.isDownloadable(it) }
        }

        /**
         * A message from the top frame that does not come from the page now showing: the
         * old page's script answering late, after the user has gone elsewhere. Only the
         * site is compared, since a single-page app changes its address without a new page.
         */
        fun isFromAnotherPage(frameUrl: String, pageUrl: String): Boolean {
            if (pageUrl.isBlank()) return false
            return originOf(frameUrl) != originOf(pageUrl)
        }

        private fun originOf(url: String): String {
            val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return url
            return "${uri.scheme?.lowercase()}://${uri.host?.lowercase()}:${uri.port}"
        }
    }
}
