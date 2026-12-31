package com.abdullah.snapgrab.browser

import android.content.Context
import android.util.Log
import java.io.File
import java.net.URI
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** A page the browser showed, newest first in [BrowserHistory.history], and how often. */
data class HistoryEntry(val url: String, val title: String, val visitedAt: Long, val visits: Int = 1)

/** A page the user kept, in the order they kept them. */
data class Bookmark(val url: String, val title: String)

/** A saved page just let go, and where it stood in the list, so it can be put back. */
data class SavedRemoval(val bookmark: Bookmark, val index: Int)

/** Words the user searched for, newest first in [BrowserHistory.searches]. */
data class SearchEntry(val query: String, val searchedAt: Long)

/**
 * Browse's history and saved pages ("সেভ করা পাতা"). On this phone only: one JSON file in
 * app-private storage, which backups leave out, never sent anywhere. Cleared with the
 * rest of the browser's data.
 *
 * Read and written on the main thread through [history] and [bookmarks]; the file is
 * written off it.
 */
object BrowserHistory {

    private const val TAG = "BrowserHistory"
    private const val FILE = "browser_history.json"

    /** Pages kept at most; the oldest go first. */
    const val MAX_ENTRIES = 500

    /** Searches kept at most. */
    const val MAX_SEARCHES = 200

    private val io = Executors.newSingleThreadExecutor()

    private val _history = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val history: StateFlow<List<HistoryEntry>> = _history

    private val _bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())
    val bookmarks: StateFlow<List<Bookmark>> = _bookmarks

    /**
     * Every search the user made, kept by its words — whether or not Google's page for it
     * ever opened (a lost connection, a check page), so it is offered again next time.
     */
    private val _searches = MutableStateFlow<List<SearchEntry>>(emptyList())
    val searches: StateFlow<List<SearchEntry>> = _searches

    @Volatile
    private var loaded = false

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE)

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            runCatching {
                val f = file(context)
                if (f.isFile) {
                    val json = JSONObject(f.readText())
                    _history.value = readHistory(json.optJSONArray("history"))
                    _bookmarks.value = readBookmarks(json.optJSONArray("bookmarks"))
                    _searches.value = readSearches(json.optJSONArray("searches"))
                }
            }.onFailure { Log.w(TAG, "could not read the browser history", it) }
            loaded = true
        }
    }

    /** Notes a visit to [url]: a page already in the history moves to the top. */
    fun record(context: Context, url: String, title: String, now: Long = System.currentTimeMillis()) {
        if (!isKeepable(url)) return
        ensureLoaded(context)
        _history.value = withVisit(_history.value, HistoryEntry(url, title, now), MAX_ENTRIES)
        save(context)
    }

    /** The title came after the page: put it on the newest entry for [url]. */
    fun updateTitle(context: Context, url: String, title: String) {
        if (title.isBlank()) return
        val list = _history.value
        val first = list.firstOrNull() ?: return
        if (!samePage(first.url, url) || first.title == title) return
        _history.value = listOf(first.copy(title = title)) + list.drop(1)
        save(context)
    }

    /** Notes a search for [query]; the same words searched again move to the top. */
    fun recordSearch(context: Context, query: String, now: Long = System.currentTimeMillis()) {
        if (query.isBlank()) return
        ensureLoaded(context)
        _searches.value = withSearch(_searches.value, SearchEntry(query.trim(), now), MAX_SEARCHES)
        save(context)
    }

    /**
     * Forgets the search for [query], any case, with the result pages it left in the
     * history, so it is not suggested again by either road.
     */
    fun removeSearch(context: Context, query: String) {
        _searches.value = withoutSearch(_searches.value, query)
        _history.value = _history.value.filterNot { AddressInput.searchQuery(it.url)?.equals(query.trim(), ignoreCase = true) == true }
        save(context)
    }

    fun remove(context: Context, url: String) {
        _history.value = _history.value.filterNot { samePage(it.url, url) }
        save(context)
    }

    /** Keeps [url] as a saved page, unless it (in any form of its address) already is one. */
    fun addBookmark(context: Context, url: String, title: String): Boolean {
        if (!isKeepable(url)) return false
        ensureLoaded(context)
        _bookmarks.value = withBookmark(_bookmarks.value, Bookmark(url, title))
        save(context)
        return true
    }

    /**
     * Lets the saved page [url] go, matched as [samePage] does, so the page reached again
     * by a slightly different address can still be removed. What went, for an undo.
     */
    fun removeBookmark(context: Context, url: String): SavedRemoval? {
        ensureLoaded(context)
        val list = _bookmarks.value
        val at = list.indexOfFirst { samePage(it.url, url) }
        if (at < 0) return null
        _bookmarks.value = withoutBookmark(list, url)
        save(context)
        return SavedRemoval(list[at], at)
    }

    /** Puts a page just removed back where it was. */
    fun restoreBookmark(context: Context, removal: SavedRemoval) {
        ensureLoaded(context)
        _bookmarks.value = withRestored(_bookmarks.value, removal)
        save(context)
    }

    /** Deletes the history and the saved pages, with the rest of the browser's data. */
    fun clear(context: Context) {
        _history.value = emptyList()
        _bookmarks.value = emptyList()
        _searches.value = emptyList()
        val f = file(context)
        io.execute { runCatching { f.delete() } }
    }

    private fun save(context: Context) {
        val snapshot = toJson(_history.value, _bookmarks.value, _searches.value)
        val f = file(context)
        io.execute {
            runCatching { f.writeText(snapshot) }
                .onFailure { Log.w(TAG, "could not save the browser history", it) }
        }
    }

    /** Host parts that only pick a mobile or "www" copy of the same site. */
    private val SAME_SITE_LABELS = setOf("www", "m", "mobile")

    /**
     * What makes two addresses the same page for saving: the scheme, a "www." or mobile
     * "m." part of the host (en.m.wikipedia.org is en.wikipedia.org), the host's case, a
     * trailing "/" and the "#" part do not count. The path's case and the query do.
     */
    internal fun pageKey(url: String): String {
        val trimmed = url.trim().substringBefore('#')
        val uri = runCatching { URI(trimmed) }.getOrNull()
        val host = uri?.host?.lowercase() ?: return trimmed.trimEnd('/')
        val labels = host.split('.')
        val site = labels.filterIndexed { i, label -> i >= labels.size - 2 || label !in SAME_SITE_LABELS }
            .joinToString(".")
        val port = uri.port.takeIf { it != -1 && it != 80 && it != 443 }?.let { ":$it" }.orEmpty()
        val path = uri.rawPath.orEmpty().trimEnd('/')
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        return site + port + path + query
    }

    /** Whether [a] and [b] are the same page, as [pageKey] sees it. */
    fun samePage(a: String, b: String): Boolean = pageKey(a) == pageKey(b)

    /** Whether [url] is one of the [saved] pages, in any form of its address. */
    fun isSaved(saved: List<Bookmark>, url: String): Boolean =
        isKeepable(url) && saved.any { samePage(it.url, url) }

    internal fun withBookmark(list: List<Bookmark>, bookmark: Bookmark): List<Bookmark> =
        if (isSaved(list, bookmark.url)) list else list + bookmark

    internal fun withoutBookmark(list: List<Bookmark>, url: String): List<Bookmark> =
        list.filterNot { samePage(it.url, url) }

    internal fun withRestored(list: List<Bookmark>, removal: SavedRemoval): List<Bookmark> =
        if (isSaved(list, removal.bookmark.url)) {
            list
        } else {
            list.toMutableList().apply { add(removal.index.coerceIn(0, size), removal.bookmark) }
        }

    /** For tests: waits for the file writes asked for so far. */
    internal fun awaitWrites() {
        io.submit { }.get()
    }

    /** For tests: forgets what was read, as a fresh start of the app would. */
    internal fun unloadForTest() {
        synchronized(this) {
            loaded = false
            _history.value = emptyList()
            _bookmarks.value = emptyList()
            _searches.value = emptyList()
        }
    }

    /** Only real web pages: not about:blank, not the WebView's data: error pages. */
    internal fun isKeepable(url: String): Boolean =
        url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

    /**
     * [entry] on top of [list], any earlier visit to the same page dropped, at most [max]
     * kept. The same page as [samePage] sees it: with or without its "#History" part, a
     * trailing "/", "www." or "m.", it is one entry, the newest address, its visits added up.
     */
    internal fun withVisit(list: List<HistoryEntry>, entry: HistoryEntry, max: Int): List<HistoryEntry> {
        val before = list.filter { samePage(it.url, entry.url) }
        val counted = entry.copy(visits = before.sumOf { it.visits } + 1)
        return (listOf(counted) + list.filterNot { samePage(it.url, entry.url) }).take(max)
    }

    /**
     * [list] (newest first) with each page once: the newest entry stands for all of its
     * visits. For a history kept before pages were matched this way.
     */
    internal fun onePerPage(list: List<HistoryEntry>): List<HistoryEntry> {
        val seen = LinkedHashMap<String, HistoryEntry>()
        list.forEach { entry ->
            val key = pageKey(entry.url)
            val kept = seen[key]
            seen[key] = kept?.copy(visits = kept.visits + entry.visits) ?: entry
        }
        return seen.values.toList()
    }

    /**
     * The user's most visited sites, by all their pages' visits added up: each as its name
     * ("youtube.com") and the address to open (the site's front page, on the host last
     * used). Google's results pages and the sites in [leaveOut] are not counted.
     */
    fun mostVisited(history: List<HistoryEntry>, leaveOut: Set<String>, limit: Int = 4): List<Pair<String, String>> =
        // Each page once (as the history keeps them), so a page is not counted twice.
        onePerPage(history).asSequence()
            .filter { AddressInput.searchQuery(it.url) == null }
            .mapNotNull { entry -> AddressInput.siteName(entry.url)?.let { it to entry } }
            .filter { (site, _) -> site !in leaveOut }
            .groupBy({ it.first }, { it.second })
            .map { (site, entries) ->
                val latest = entries.maxBy { it.visitedAt }
                val host = runCatching { java.net.URI(latest.url).host }.getOrNull() ?: site
                Triple(site, "https://$host/", entries.sumOf { it.visits })
            }
            .sortedWith(compareByDescending<Triple<String, String, Int>> { it.third }.thenBy { it.first })
            .take(limit)
            .map { it.first to it.second }

    /** [entry] on top of [list], an earlier search for the same words (any case) dropped. */
    internal fun withSearch(list: List<SearchEntry>, entry: SearchEntry, max: Int): List<SearchEntry> =
        (listOf(entry) + list.filterNot { it.query.equals(entry.query, ignoreCase = true) }).take(max)

    internal fun withoutSearch(list: List<SearchEntry>, query: String): List<SearchEntry> =
        list.filterNot { it.query.equals(query.trim(), ignoreCase = true) }

    /** The entries whose title or address contains [query], any case; all of them for a blank one. */
    fun search(list: List<HistoryEntry>, query: String): List<HistoryEntry> {
        val q = query.trim()
        if (q.isEmpty()) return list
        return list.filter { it.title.contains(q, ignoreCase = true) || it.url.contains(q, ignoreCase = true) }
    }

    internal fun toJson(
        history: List<HistoryEntry>,
        bookmarks: List<Bookmark>,
        searches: List<SearchEntry> = emptyList(),
    ): String {
        val h = JSONArray()
        history.forEach {
            h.put(JSONObject().put("url", it.url).put("title", it.title).put("at", it.visitedAt).put("n", it.visits))
        }
        val b = JSONArray()
        bookmarks.forEach { b.put(JSONObject().put("url", it.url).put("title", it.title)) }
        val q = JSONArray()
        searches.forEach { q.put(JSONObject().put("q", it.query).put("at", it.searchedAt)) }
        return JSONObject().put("history", h).put("bookmarks", b).put("searches", q).toString()
    }

    internal fun readSearches(array: JSONArray?): List<SearchEntry> = buildList {
        if (array == null) return@buildList
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val query = o.optString("q").trim()
            if (query.isNotEmpty()) add(SearchEntry(query, o.optLong("at")))
        }
    }.take(MAX_SEARCHES)

    internal fun readHistory(array: JSONArray?): List<HistoryEntry> = buildList {
        if (array == null) return@buildList
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val url = o.optString("url")
            if (isKeepable(url)) add(HistoryEntry(url, o.optString("title"), o.optLong("at"), o.optInt("n", 1).coerceAtLeast(1)))
        }
    }.let(::onePerPage).take(MAX_ENTRIES)

    internal fun readBookmarks(array: JSONArray?): List<Bookmark> = buildList {
        if (array == null) return@buildList
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val url = o.optString("url")
            if (isKeepable(url)) add(Bookmark(url, o.optString("title")))
        }
    }
}
