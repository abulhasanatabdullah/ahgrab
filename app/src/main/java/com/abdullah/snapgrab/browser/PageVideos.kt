package com.abdullah.snapgrab.browser

import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.math.roundToInt

/** One `<video>` element, as the page's own script described it. */
data class PageVideoElement(
    /** The nearest words on the page that name it; blank when there were none. */
    val name: String,
    /** Its length in whole seconds, or null when the page does not know it yet (or it is live). */
    val durationSeconds: Int?,
    /** `currentSrc`, `src` and its `<source>` tags, in that order. May be `blob:`. */
    val sources: List<String>,
    /** Playing now, or played at some point: what tells one `blob:` player from another. */
    val started: Boolean,
)

/** One row of the list Download shows: one video, however many streams it was seen as. */
data class PageVideo(
    val name: String,
    val durationSeconds: Int?,
    val candidate: MediaCandidate,
)

/**
 * Turns what a page shows — its `<video>` elements — and what it fetched — the sniffed
 * streams — into one row per video.
 *
 * The rows are the page's videos, never its streams. A list of streams is what the user
 * could make nothing of: one video arrives as a manifest, its renditions, its sound on
 * its own and the loose file of a preview, under names like "master.m3u8" that tell
 * nothing apart. So a row starts from a video element, and a stream only ever fills one
 * in; a stream no element can be tied to adds no row of its own.
 */
object PageVideos {

    /** Longer than this is a paragraph caught by mistake, not a name. */
    private const val MAX_NAME = 100

    /** What players call every video, which names none of them. */
    private val GENERIC_NAMES = setOf(
        "video", "videos", "video player", "player", "play", "play video", "media",
        "embedded video", "ভিডিও", "ভিডিও প্লেয়ার",
    )

    private val MEDIA_FILE_NAME = Regex(
        """^[^\s/]+\.(mp4|m4v|webm|mkv|mov|3gp|m3u8|mpd|ts|m4s|mp3|m4a|aac|ogg|opus|wav)(\?\S*)?$""",
        RegexOption.IGNORE_CASE,
    )

    /** "3:25", "00:00 / 04:10", "12": a player's clock, not a name. */
    private val CLOCK_OR_NUMBER = Regex("""^[\d\s:./\-–]+$""")

    /**
     * The rows for a page, in the page's order. Fewer than two means there is nothing to
     * choose between, and Download goes straight to the quality sheet as it always did.
     *
     * [fallbackHeaders] go with an element's own source the browser was never seen
     * fetching (the page as referer). [fallbackName] names row `number` (1-based) when
     * the page gave it no usable name of its own.
     */
    fun list(
        elements: List<PageVideoElement>,
        sniffed: List<SniffedMedia>,
        fallbackHeaders: Map<String, String>,
        fallbackName: (number: Int) -> String,
    ): List<PageVideo> {
        val claimed = mutableSetOf<String>()
        val rows = arrayOfNulls<Row>(elements.size)
        val unaddressed = mutableListOf<Int>()

        elements.forEachIndexed { index, element ->
            val source = bestSource(element.sources)
            if (source == null) {
                // A `blob:` player (hls.js, dash.js and the like) or one not loaded yet.
                // Only worth a row if it is loaded or has been played.
                if (element.sources.isNotEmpty() || element.started) unaddressed += index
                return@forEachIndexed
            }
            val match = sniffed.firstOrNull { it.url == source }
                ?: sniffed.firstOrNull { withoutQuery(it.url) == withoutQuery(source) }
            // Its other sources, the same stream under another query string, and — for a
            // manifest — the renditions it lists, which sit beside it: all this one video.
            val own = element.sources.map(::withoutQuery).toSet()
            sniffed.forEach {
                if (withoutQuery(it.url) in own ||
                    (MediaDetector.isManifest(source) && MediaDetector.isManifest(it.url) && sameFolder(it.url, source))
                ) {
                    claimed += it.url
                }
            }
            rows[index] = Row(element, match?.url ?: source, match?.headers ?: fallbackHeaders)
        }

        // What the page fetched that no element names. With one `blob:` player on the
        // page (or one that has been played), it is that player's; with several there is
        // no telling whose is whose, and guessing would download the wrong video.
        val loose = sniffed.filter { it.url !in claimed }
        if (loose.isNotEmpty()) {
            val owner = unaddressed.singleOrNull()
                ?: unaddressed.filter { elements[it].started }.singleOrNull()
            val stream = MediaDetector.candidates(pageUrl = "", pageTitle = "", sniffed = loose).firstOrNull()
            if (owner != null && stream != null) {
                rows[owner] = Row(elements[owner], stream.url, stream.headers)
            }
        }

        // The same video twice (a carousel's copy of a slide): one row, keeping whichever
        // copy says more about it.
        val unique = rows.filterNotNull()
            .groupBy { it.url }
            .map { (_, same) ->
                same.first().copy(
                    name = same.map { cleanName(it.name) }.firstOrNull { it.isNotEmpty() }.orEmpty(),
                    durationSeconds = same.firstNotNullOfOrNull { it.durationSeconds },
                )
            }

        // A name two rows share is the heading above both, not either one's own.
        val names = unique.map { cleanName(it.name) }
        return unique.mapIndexed { i, row ->
            val name = names[i].takeIf { it.isNotEmpty() && names.count { n -> n.equals(it, ignoreCase = true) } == 1 }
            PageVideo(
                name = name ?: fallbackName(i + 1),
                durationSeconds = row.durationSeconds,
                candidate = MediaCandidate(
                    url = row.url,
                    label = name.orEmpty(),
                    detail = hostOf(row.url),
                    kind = if (MediaDetector.isManifest(row.url)) CandidateKind.MANIFEST else CandidateKind.DIRECT,
                    headers = row.headers,
                ),
            )
        }
    }

    /**
     * Which of a video's sources to download. A manifest first: it carries every quality,
     * and the quality sheet offers them all. Otherwise the largest the addresses admit to
     * ("…360p.mov" over "…240p.webm"), and with no such hint, the page's own first choice.
     * A page lists its smallest rendition first as often as not, and the browser plays it.
     */
    fun bestSource(sources: List<String>): String? {
        val usable = sources.filter(MediaDetector::isElementSource)
        return usable.firstOrNull(MediaDetector::isManifest)
            ?: usable.maxByOrNull { heightIn(it) }
    }

    private val HEIGHT = Regex("""(?<![a-z0-9])(\d{3,4})p(?![a-z])""", RegexOption.IGNORE_CASE)

    private fun heightIn(url: String): Int =
        HEIGHT.findAll(withoutQuery(url)).lastOrNull()?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /**
     * [raw] as a row's name, or blank when it names nothing: an address, a file name, a
     * player's clock or what every player calls itself. Spaces are tidied and a long
     * text is cut short.
     */
    fun cleanName(raw: String): String {
        val text = raw.replace(Regex("""\s+"""), " ").trim()
        if (text.length < 2) return ""
        val lower = text.lowercase()
        if ("://" in text || lower.startsWith("blob:") || lower.startsWith("www.")) return ""
        if (MEDIA_FILE_NAME.matches(text)) return ""
        if ('/' in text && ' ' !in text) return ""
        if (CLOCK_OR_NUMBER.matches(text)) return ""
        if (lower in GENERIC_NAMES) return ""
        return if (text.length <= MAX_NAME) text else text.take(MAX_NAME - 1).trimEnd() + "…"
    }

    /**
     * What the page script returns (see the browser's `LIST_PAGE_VIDEOS`): a JSON array,
     * itself JSON-quoted by `evaluateJavascript`. Anything malformed is skipped.
     */
    fun parse(result: String?): List<PageVideoElement> {
        if (result.isNullOrBlank() || result == "null") return emptyList()
        val unwrapped = runCatching { JSONTokener(result).nextValue() }.getOrNull()
        val array = when (unwrapped) {
            is String -> runCatching { JSONArray(unwrapped) }.getOrNull()
            is JSONArray -> unwrapped
            else -> null
        } ?: return emptyList()

        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(
                    PageVideoElement(
                        name = item.optString("name").takeUnless { item.isNull("name") }.orEmpty(),
                        durationSeconds = durationOf(item),
                        sources = sourcesOf(item),
                        started = item.optBoolean("started"),
                    )
                )
            }
        }
    }

    private fun durationOf(item: JSONObject): Int? {
        if (item.isNull("duration")) return null
        val seconds = item.optDouble("duration")
        if (seconds.isNaN() || seconds.isInfinite() || seconds <= 0.0) return null
        return seconds.roundToInt().coerceAtLeast(1)
    }

    private fun sourcesOf(item: JSONObject): List<String> {
        val array = item.optJSONArray("sources") ?: return emptyList()
        return (0 until array.length())
            .map { array.optString(it).trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    private data class Row(
        val name: String,
        val durationSeconds: Int?,
        val url: String,
        val headers: Map<String, String>,
    ) {
        constructor(element: PageVideoElement, url: String, headers: Map<String, String>) :
            this(element.name, element.durationSeconds, url, headers)
    }

    private fun withoutQuery(url: String): String = url.substringBefore('#').substringBefore('?')

    /**
     * Two addresses on one host whose folders are one inside the other:
     * `/v/1/master.m3u8` and `/v/1/720p/index.m3u8`, the way a manifest's renditions sit.
     */
    private fun sameFolder(a: String, b: String): Boolean {
        val ua = runCatching { a.toUri() }.getOrNull() ?: return false
        val ub = runCatching { b.toUri() }.getOrNull() ?: return false
        if (!ua.host.equals(ub.host, ignoreCase = true)) return false
        val fa = folderOf(ua.path.orEmpty())
        val fb = folderOf(ub.path.orEmpty())
        if (fa == "/" || fb == "/") return fa == fb
        return fa.startsWith(fb) || fb.startsWith(fa)
    }

    private fun folderOf(path: String): String = path.substringBeforeLast('/', "") + "/"

    private fun hostOf(url: String): String =
        runCatching { url.toUri().host }.getOrNull().orEmpty().lowercase()
}
