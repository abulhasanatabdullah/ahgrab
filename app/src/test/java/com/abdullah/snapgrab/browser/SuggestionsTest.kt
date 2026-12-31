package com.abdullah.snapgrab.browser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Address bar suggestions, history and the small page rules. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SuggestionsTest {

    private fun visit(url: String, title: String = "", at: Long = 0) = HistoryEntry(url, title, at)
    private fun search(q: String) = visit(AddressInput.searchUrl(q))

    @Test
    fun `Google is asked about words, never about an address`() {
        assertTrue(Suggestions.wantsRemote("funny cats"))
        assertTrue(Suggestions.wantsRemote("বাংলা গান"))
        assertTrue(Suggestions.wantsRemote("1.5"))
        assertFalse(Suggestions.wantsRemote(""))
        assertFalse(Suggestions.wantsRemote("youtube.com"))
        assertFalse(Suggestions.wantsRemote("https://example.com/private?token=1"))
        assertFalse(Suggestions.wantsRemote("x".repeat(101)))
    }

    @Test
    fun `nothing typed in a private tab is sent out`() {
        assertFalse(Suggestions.wantsRemote("funny cats", incognito = true))
    }

    @Test
    fun `the suggestion request carries only the words and the language`() {
        assertEquals(
            "https://suggestqueries.google.com/complete/search?client=firefox&ie=UTF-8&oe=UTF-8&hl=bn&q=%E0%A6%97%E0%A6%BE%E0%A6%A8",
            Suggestions.remoteUrl("গান", "bn"),
        )
    }

    @Test
    fun `Google's reply is read, a broken one gives nothing`() {
        assertEquals(listOf("গান", "গান বাংলা"), Suggestions.parseRemote("""["গা",["গান","গান বাংলা"]]"""))
        assertEquals(emptyList<String>(), Suggestions.parseRemote("<html>"))
        assertEquals(emptyList<String>(), Suggestions.parseRemote("""["x"]"""))
    }

    @Test
    fun `own searches and pages come first, matching what is typed`() {
        val history = listOf(
            search("cat videos"),
            visit("https://en.wikipedia.org/wiki/Cat", "Cat - Wikipedia"),
            search("dog videos"),
            visit("https://example.com/", "Example"),
        )
        val bookmarks = listOf(Bookmark("https://catfacts.org/", "Cat facts"))
        val rows = Suggestions.local("cat", history, bookmarks)
        assertEquals(
            listOf(
                Suggestion.Search("cat videos", fromHistory = true),
                Suggestion.Page("https://catfacts.org/", "Cat facts", saved = true),
                Suggestion.Page("https://en.wikipedia.org/wiki/Cat", "Cat - Wikipedia", saved = false),
            ),
            rows,
        )
    }

    @Test
    fun `with nothing typed, the latest searches and pages`() {
        val history = listOf(search("a"), search("b"), visit("https://x.com/1", "one"), visit("https://x.com/2", "two"), visit("https://x.com/3", "three"))
        val rows = Suggestions.local("", history, emptyList())
        assertEquals(4, rows.size)
        assertEquals(Suggestion.Search("a", fromHistory = true), rows[0])
        assertEquals(Suggestion.Page("https://x.com/2", "two", saved = false), rows[3])
    }

    @Test
    fun `Google's guesses follow, without repeats or the typed words`() {
        val local = listOf(Suggestion.Search("cat videos", fromHistory = true))
        val rows = Suggestions.merge(local, listOf("cat", "Cat Videos", "cat memes"), typed = "cat")
        assertEquals(listOf(local[0], Suggestion.Search("cat memes", fromHistory = false)), rows)
    }

    @Test
    fun `a visit moves its page to the top and the list stays bounded`() {
        val list = listOf(visit("https://a.com/", at = 1), visit("https://b.com/", at = 2))
        val after = BrowserHistory.withVisit(list, visit("https://b.com/", "B", at = 3), max = 2)
        assertEquals(listOf("https://b.com/", "https://a.com/"), after.map { it.url })
        val full = (1..5).fold(emptyList<HistoryEntry>()) { acc, i -> BrowserHistory.withVisit(acc, visit("https://$i.com/"), max = 3) }
        assertEquals(listOf("https://5.com/", "https://4.com/", "https://3.com/"), full.map { it.url })
    }

    @Test
    fun `only web pages are kept, and they survive a save`() {
        assertFalse(BrowserHistory.isKeepable("about:blank"))
        assertFalse(BrowserHistory.isKeepable("data:text/html,x"))
        val history = listOf(visit("https://a.com/", "A", 5))
        val bookmarks = listOf(Bookmark("https://b.com/", "B"))
        val json = JSONObject(BrowserHistory.toJson(history, bookmarks))
        assertEquals(history, BrowserHistory.readHistory(json.getJSONArray("history")))
        assertEquals(bookmarks, BrowserHistory.readBookmarks(json.getJSONArray("bookmarks")))
    }

    @Test
    fun `searches are kept newest first, each once, any case`() {
        val list = listOf("বাংলা গান", "cats", "Cats", "news").foldIndexed(emptyList<SearchEntry>()) { i, acc, q ->
            BrowserHistory.withSearch(acc, SearchEntry(q, i.toLong()), max = 10)
        }
        assertEquals(listOf("news", "Cats", "বাংলা গান"), list.map { it.query })
        val bounded = (1..5).fold(emptyList<SearchEntry>()) { acc, i -> BrowserHistory.withSearch(acc, SearchEntry("q$i", 0), max = 3) }
        assertEquals(listOf("q5", "q4", "q3"), bounded.map { it.query })
    }

    @Test
    fun `a forgotten search is gone, any case`() {
        val list = listOf(SearchEntry("Cats", 2), SearchEntry("বাংলা গান", 1))
        assertEquals(listOf(SearchEntry("বাংলা গান", 1)), BrowserHistory.withoutSearch(list, " cats "))
        assertEquals(listOf(SearchEntry("Cats", 2)), BrowserHistory.withoutSearch(list, "বাংলা গান"))
    }

    @Test
    fun `searches survive a save, Bengali included`() {
        val searches = listOf(SearchEntry("বাংলা গান", 9), SearchEntry("cats", 3))
        val json = JSONObject(BrowserHistory.toJson(emptyList(), emptyList(), searches))
        assertEquals(searches, BrowserHistory.readSearches(json.getJSONArray("searches")))
        // A file from before searches were kept still reads.
        assertEquals(emptyList<SearchEntry>(), BrowserHistory.readSearches(JSONObject("{}").optJSONArray("searches")))
    }

    @Test
    fun `kept searches come first, newest first, before ones only in the history`() {
        val searches = listOf(SearchEntry("গান নতুন", 5), SearchEntry("গান পুরনো", 1))
        val history = listOf(search("গান বাংলা"), search("গান নতুন"))
        val rows = Suggestions.local("গান", history, emptyList(), searches)
        assertEquals(
            listOf("গান নতুন", "গান পুরনো", "গান বাংলা"),
            rows.filterIsInstance<Suggestion.Search>().map { it.query },
        )
        // With nothing typed, the latest searches show by themselves.
        val empty = Suggestions.local("", emptyList(), emptyList(), searches)
        assertEquals(listOf("গান নতুন", "গান পুরনো"), empty.filterIsInstance<Suggestion.Search>().map { it.query })
    }

    @Test
    fun `visits to a page are counted`() {
        val once = BrowserHistory.withVisit(emptyList(), visit("https://a.com/x"), max = 10)
        val twice = BrowserHistory.withVisit(once, visit("https://a.com/x"), max = 10)
        assertEquals(2, twice.single().visits)
        val json = JSONObject(BrowserHistory.toJson(twice, emptyList()))
        assertEquals(2, BrowserHistory.readHistory(json.getJSONArray("history")).single().visits)
    }

    @Test
    fun `most visited sites add up their pages, leaving out given sites and searches`() {
        val history = listOf(
            HistoryEntry("https://www.prothomalo.com/a", "", 10, visits = 2),
            HistoryEntry("https://m.youtube.com/watch?v=1", "", 9, visits = 9),
            HistoryEntry("https://www.prothomalo.com/b", "", 8, visits = 3),
            HistoryEntry("https://bdnews24.com/", "", 7, visits = 4),
            HistoryEntry(AddressInput.searchUrl("cats"), "", 6, visits = 50),
        )
        assertEquals(
            listOf("prothomalo.com" to "https://www.prothomalo.com/", "bdnews24.com" to "https://bdnews24.com/"),
            BrowserHistory.mostVisited(history, leaveOut = setOf("youtube.com")),
        )
    }

    @Test
    fun `translation goes through Google Translate into Bengali`() {
        assertEquals(
            "https://translate.google.com/translate?sl=auto&tl=bn&u=https%3A%2F%2Fexample.com%2Fa%3Fb%3D1",
            PageTools.translateUrl("https://example.com/a?b=1"),
        )
    }

    @Test
    fun `history search looks at titles and addresses`() {
        val list = listOf(visit("https://a.com/cats", "Pets"), visit("https://b.com/", "Dogs"))
        assertEquals(listOf(list[0]), BrowserHistory.search(list, "CAT"))
        assertEquals(list, BrowserHistory.search(list, " "))
    }

    @Test
    fun `desktop site keeps the phone's Chrome version`() {
        val mobile = "Mozilla/5.0 (Linux; Android 16; Pixel) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/142.0.7444.10 Mobile Safari/537.36"
        assertEquals(
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.7444.10 Safari/537.36",
            PageTools.desktopUserAgent(mobile),
        )
    }

    @Test
    fun `sites see an ordinary mobile browser, not a WebView`() {
        val webView = "Mozilla/5.0 (Linux; Android 16; Pixel Build/AB1; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/142.0.7444.10 Mobile Safari/537.36"
        val browser = "Mozilla/5.0 (Linux; Android 16; Pixel Build/AB1) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.7444.10 Mobile Safari/537.36"
        assertEquals(browser, PageTools.browserUserAgent(webView))
        // Already clean, or something else altogether: left as it is.
        assertEquals(browser, PageTools.browserUserAgent(browser))
        assertEquals("SomeAgent/1.0", PageTools.browserUserAgent("SomeAgent/1.0"))
    }

    @Test
    fun `pulling down never reloads a feed of videos`() {
        assertTrue(PageTools.isSwipeFeed("https://m.youtube.com/shorts/abc"))
        assertTrue(PageTools.isSwipeFeed("https://www.tiktok.com/@a/video/1"))
        assertTrue(PageTools.isSwipeFeed("https://www.instagram.com/reels/x/"))
        assertTrue(PageTools.isSwipeFeed("https://m.facebook.com/reel/1"))
        assertFalse(PageTools.isSwipeFeed("https://m.youtube.com/watch?v=1"))
        assertFalse(PageTools.isSwipeFeed("https://en.wikipedia.org/wiki/Shorts"))
    }
}
