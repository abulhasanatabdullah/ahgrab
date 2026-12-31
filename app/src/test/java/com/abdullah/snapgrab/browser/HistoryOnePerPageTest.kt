package com.abdullah.snapgrab.browser

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Recently viewed" lists a page once, whatever small difference its address has. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HistoryOnePerPageTest {

    private fun visit(url: String, title: String = "", at: Long = 0, visits: Int = 1) = HistoryEntry(url, title, at, visits)

    @Test
    fun `a page with and without its #part is one entry, the newest, its visits added up`() {
        val once = BrowserHistory.withVisit(emptyList(), visit("https://en.wikipedia.org/wiki/Dog", "Dog", at = 1), max = 10)
        val twice = BrowserHistory.withVisit(once, visit("https://en.wikipedia.org/wiki/Dog#History", "Dog", at = 2), max = 10)
        assertEquals(1, twice.size)
        assertEquals("https://en.wikipedia.org/wiki/Dog#History", twice.single().url)
        assertEquals(2L, twice.single().visitedAt)
        assertEquals(2, twice.single().visits)
    }

    @Test
    fun `m-dot, www-dot and a trailing slash are the same page too, other pages are not`() {
        val list = listOf(
            visit("https://m.facebook.com/", at = 1),
            visit("https://example.com/a", at = 2),
        )
        val after = BrowserHistory.withVisit(list.reversed(), visit("https://www.facebook.com", at = 3), max = 10)
        assertEquals(listOf("https://www.facebook.com", "https://example.com/a"), after.map { it.url })
    }

    @Test
    fun `a history kept before is read back with each page once`() {
        val stored = listOf(
            visit("https://en.wikipedia.org/wiki/Dog#History", "Dog", at = 3, visits = 2),
            visit("https://example.com/", "Example", at = 2),
            visit("https://en.wikipedia.org/wiki/Dog", "Dog", at = 1, visits = 3),
        )
        val json = JSONObject(BrowserHistory.toJson(stored, emptyList()))
        val read = BrowserHistory.readHistory(json.getJSONArray("history"))
        assertEquals(listOf("https://en.wikipedia.org/wiki/Dog#History", "https://example.com/"), read.map { it.url })
        assertEquals(5, read.first().visits)
    }

    @Test
    fun `most visited counts a page once under the same rule`() {
        val history = listOf(
            visit("https://en.wikipedia.org/wiki/Dog#History", at = 3, visits = 1),
            visit("https://en.wikipedia.org/wiki/Dog", at = 2, visits = 1),
            visit("https://example.com/", at = 1, visits = 3),
        )
        // Two visits to one Wikipedia page, three to example.com: example.com first.
        assertEquals(
            listOf("example.com", "en.wikipedia.org"),
            BrowserHistory.mostVisited(history, leaveOut = emptySet()).map { it.first },
        )
    }
}
