package com.abdullah.snapgrab.browser

import android.content.Context
import androidx.core.content.edit
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** One row under the address bar while the user types. */
sealed interface Suggestion {
    /** Words to search Google for: typed before ([fromHistory]), or Google's own guess. */
    data class Search(val query: String, val fromHistory: Boolean) : Suggestion

    /** A page seen before or saved ([saved]). */
    data class Page(val url: String, val title: String, val saved: Boolean) : Suggestion
}

/**
 * What the address bar suggests: the user's own searches and pages first (from this phone
 * only), then Google's guesses. Pure apart from [fetchRemote], so the rules are tested.
 */
object Suggestions {

    private const val REMOTE = "https://suggestqueries.google.com/complete/search?client=firefox&ie=UTF-8&oe=UTF-8"
    private const val MAX = 8

    /**
     * Suggestions from the user's own past: earlier searches that match [text], then
     * saved and visited pages whose title or address does. With nothing typed yet, the
     * latest searches and pages.
     */
    fun local(
        text: String,
        history: List<HistoryEntry>,
        bookmarks: List<Bookmark>,
        searches: List<SearchEntry> = emptyList(),
    ): List<Suggestion> {
        val q = text.trim()
        // The searches kept by their words, newest first; then any older ones known only
        // from a results page in the history.
        val pastSearches = (searches.map { it.query } + history.mapNotNull { AddressInput.searchQuery(it.url) })
            .distinctBy { it.lowercase() }
            .filter { q.isEmpty() || (it.contains(q, ignoreCase = true) && !it.equals(q, ignoreCase = true)) }
            .take(if (q.isEmpty()) 5 else 3)
            .map { Suggestion.Search(it, fromHistory = true) }
        val savedUrls = bookmarks.map { it.url }.toSet()
        val pages = (bookmarks.map { it.url to it.title } + history
            .filter { AddressInput.searchQuery(it.url) == null }
            .map { it.url to it.title })
            .distinctBy { it.first }
            .filter { (url, title) ->
                q.isEmpty() || title.contains(q, ignoreCase = true) || url.contains(q, ignoreCase = true)
            }
            .take(if (q.isEmpty()) 2 else 3)
            .map { (url, title) -> Suggestion.Page(url, title, saved = url in savedUrls) }
        return pastSearches + pages
    }

    /**
     * Whether Google is asked about [text] at all: not for nothing, not for something
     * that is itself an address (that would hand a private link to a search service),
     * and not for very long text. Never for what is typed in a private tab.
     */
    fun wantsRemote(text: String, incognito: Boolean = false): Boolean {
        val q = text.trim()
        return !incognito && q.isNotEmpty() && q.length <= 100 && !AddressInput.isAddress(q)
    }

    fun remoteUrl(text: String, language: String): String =
        "$REMOTE&hl=${URLEncoder.encode(language, "UTF-8")}&q=${URLEncoder.encode(text.trim(), "UTF-8")}"

    /** Google's guesses out of its reply, `["typed", ["guess 1", "guess 2", …]]`. */
    fun parseRemote(body: String): List<String> = runCatching {
        val array = JSONArray(body).getJSONArray(1)
        (0 until array.length()).map { array.optString(it) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    /** The rows to show: the user's own first, then Google's that are not already there. */
    fun merge(local: List<Suggestion>, remote: List<String>, typed: String): List<Suggestion> {
        val seen = local.filterIsInstance<Suggestion.Search>().map { it.query.lowercase() }.toMutableSet()
        seen += typed.trim().lowercase()
        val fromGoogle = remote.filter { seen.add(it.lowercase()) }.map { Suggestion.Search(it, fromHistory = false) }
        return (local + fromGoogle).take(MAX)
    }

    /**
     * Asks Google what [text] might be heading for. No cookies go with it, nor anything
     * else of the user's: a plain request with the typed words and the app's language.
     * An empty list on any failure; the bar works without it.
     */
    suspend fun fetchRemote(text: String, language: String): List<String> = withContext(Dispatchers.IO) {
        runCatching {
            val connection = URL(remoteUrl(text, language)).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 3_000
                connection.readTimeout = 3_000
                connection.useCaches = false
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("Accept", "application/json")
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return@runCatching emptyList()
                parseRemote(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(emptyList())
    }
}

/** Browse's own settings. */
object BrowserPrefs {
    private const val FILE = "browser_prefs"
    private const val KEY_SUGGESTIONS = "search_suggestions"
    private const val KEY_TEXT_ZOOM = "text_zoom"

    /** "Text size" choices, as WebView text zoom percentages: small, normal, large. */
    val TEXT_ZOOMS = listOf(85, 100, 125)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** On by default: Google is asked for suggestions as the user types a search. */
    fun searchSuggestions(context: Context): Boolean = prefs(context).getBoolean(KEY_SUGGESTIONS, true)

    fun setSearchSuggestions(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_SUGGESTIONS, enabled) }
    }

    /** The text size pages are shown at, one of [TEXT_ZOOMS]; normal (100) by default. */
    fun textZoom(context: Context): Int =
        prefs(context).getInt(KEY_TEXT_ZOOM, 100).takeIf { it in TEXT_ZOOMS } ?: 100

    fun setTextZoom(context: Context, zoom: Int) {
        require(zoom in TEXT_ZOOMS) { "unsupported text size $zoom" }
        prefs(context).edit { putInt(KEY_TEXT_ZOOM, zoom) }
    }
}

/** Small pure rules for how pages are shown. */
object PageTools {

    private val CHROME_VERSION = Regex("""Chrome/([\d.]+)""")
    private val WEBVIEW_VERSION = Regex("""Version/[\d.]+ (?=Chrome/)""")

    /**
     * What Chrome on this phone would send, from what its WebView sends: without the
     * "; wv" and "Version/4.0" marks. Some sites, Google's sign-in among them, refuse a
     * browser that says it is a WebView.
     */
    fun browserUserAgent(webView: String): String =
        webView.replace("; wv)", ")").replace(WEBVIEW_VERSION, "")

    /**
     * The User-Agent for "Desktop site": what Chrome on a Linux desktop sends, with the
     * phone's own Chrome version, so sites serve their full layout.
     */
    fun desktopUserAgent(mobile: String): String {
        val version = CHROME_VERSION.find(mobile)?.groupValues?.get(1) ?: "130.0.0.0"
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version Safari/537.36"
    }

    /** The page at [url] through Google Translate, into [language] ("bn"). */
    fun translateUrl(url: String, language: String = "bn"): String =
        "https://translate.google.com/translate?sl=auto&tl=$language&u=" + URLEncoder.encode(url, "UTF-8")

    /**
     * Pages that are a vertical feed of full-screen videos (YouTube Shorts, reels,
     * TikTok), where pulling down means "previous video", never "reload".
     */
    fun isSwipeFeed(url: String): Boolean {
        val lower = url.lowercase()
        val host = AddressInput.siteName(url) ?: return false
        return when {
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> true
            host == "youtube.com" -> "/shorts" in lower
            host == "instagram.com" || host == "facebook.com" -> "/reel" in lower
            else -> false
        }
    }
}
