package com.abdullah.snapgrab.browser

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Saved pages: kept, found again by any form of their address, let go, and put back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SavedPagesTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun clean() {
        BrowserHistory.unloadForTest()
        BrowserHistory.clear(context)
        BrowserHistory.awaitWrites()
        BrowserHistory.unloadForTest()
    }

    @After
    fun tearDown() = clean()

    /** As if the app had been closed and opened again. */
    private fun restart() {
        BrowserHistory.awaitWrites()
        BrowserHistory.unloadForTest()
        BrowserHistory.ensureLoaded(context)
    }

    @Test
    fun `a page is the same page whatever small difference its address has`() {
        val saved = "https://en.wikipedia.org/wiki/Cat"
        listOf(
            "https://en.wikipedia.org/wiki/Cat/",
            "https://en.m.wikipedia.org/wiki/Cat",
            "https://www.en.wikipedia.org/wiki/Cat",
            "http://EN.Wikipedia.org/wiki/Cat",
            "https://en.wikipedia.org/wiki/Cat#History",
        ).forEach { assertTrue(it, BrowserHistory.samePage(saved, it)) }
        assertTrue(BrowserHistory.samePage("https://m.facebook.com/", "https://www.facebook.com"))
        assertTrue(BrowserHistory.samePage("https://example.com", "https://example.com/"))
    }

    @Test
    fun `a different path, query or site is a different page`() {
        val saved = "https://en.wikipedia.org/wiki/Cat"
        assertFalse(BrowserHistory.samePage(saved, "https://en.wikipedia.org/wiki/Dog"))
        assertFalse(BrowserHistory.samePage(saved, "https://de.wikipedia.org/wiki/Cat"))
        assertFalse(BrowserHistory.samePage("https://x.com/?a=1", "https://x.com/?a=2"))
        // "m" as the site's own name is not a mobile prefix.
        assertFalse(BrowserHistory.samePage("https://m.com/", "https://com/"))
    }

    @Test
    fun `saving the same page again keeps one`() {
        assertTrue(BrowserHistory.addBookmark(context, "https://en.wikipedia.org/wiki/Cat", "Cat"))
        BrowserHistory.addBookmark(context, "https://en.m.wikipedia.org/wiki/Cat", "Cat")
        assertEquals(1, BrowserHistory.bookmarks.value.size)
        assertFalse("only web pages", BrowserHistory.addBookmark(context, "about:blank", ""))
    }

    @Test
    fun `a saved page reached again by another address can be removed`() {
        BrowserHistory.addBookmark(context, "https://en.wikipedia.org/wiki/Cat", "Cat")
        BrowserHistory.addBookmark(context, "https://example.com/", "Example")
        assertTrue(BrowserHistory.isSaved(BrowserHistory.bookmarks.value, "https://en.m.wikipedia.org/wiki/Cat#Name"))
        val removal = BrowserHistory.removeBookmark(context, "https://en.m.wikipedia.org/wiki/Cat#Name")
        assertEquals(SavedRemoval(Bookmark("https://en.wikipedia.org/wiki/Cat", "Cat"), 0), removal)
        assertEquals(listOf("https://example.com/"), BrowserHistory.bookmarks.value.map { it.url })
        assertNull("nothing left to remove", BrowserHistory.removeBookmark(context, "https://en.wikipedia.org/wiki/Cat"))
    }

    @Test
    fun `undo puts the page back where it was`() {
        listOf("a", "b", "c").forEach { BrowserHistory.addBookmark(context, "https://$it.com/", it) }
        val removal = BrowserHistory.removeBookmark(context, "https://b.com/")!!
        BrowserHistory.restoreBookmark(context, removal)
        BrowserHistory.restoreBookmark(context, removal)
        assertEquals(listOf("a", "b", "c"), BrowserHistory.bookmarks.value.map { it.title })
    }

    @Test
    fun `saving and removing last past a restart`() {
        BrowserHistory.addBookmark(context, "https://a.com/x", "A")
        BrowserHistory.addBookmark(context, "https://b.com/y", "B")
        restart()
        assertEquals(listOf("A", "B"), BrowserHistory.bookmarks.value.map { it.title })
        BrowserHistory.removeBookmark(context, "https://a.com/x/")
        restart()
        assertEquals(listOf("B"), BrowserHistory.bookmarks.value.map { it.title })
    }

    @Test
    fun `clearing the browser's data clears the saved pages too`() {
        BrowserHistory.addBookmark(context, "https://a.com/", "A")
        BrowserHistory.clear(context)
        restart()
        assertTrue(BrowserHistory.bookmarks.value.isEmpty())
    }
}
