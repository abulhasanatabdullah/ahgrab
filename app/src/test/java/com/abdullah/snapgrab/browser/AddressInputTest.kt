package com.abdullah.snapgrab.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the address bar opens for typed text, and what it shows for a page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AddressInputTest {

    private fun search(q: String) = AddressInput.searchUrl(q)

    @Test
    fun `blank input opens nothing`() {
        assertNull(AddressInput.toUrl(""))
        assertNull(AddressInput.toUrl("   "))
    }

    @Test
    fun `a full address opens as typed`() {
        assertEquals("https://m.youtube.com/watch?v=abc", AddressInput.toUrl("https://m.youtube.com/watch?v=abc"))
        assertEquals("http://example.com", AddressInput.toUrl("  http://example.com "))
    }

    @Test
    fun `an upper-case scheme still opens as an address`() {
        assertEquals("https://example.com/A", AddressInput.toUrl("HTTPS://example.com/A"))
        assertEquals("http://example.com", AddressInput.toUrl("Http://example.com"))
    }

    @Test
    fun `a real domain opens over https`() {
        assertEquals("https://youtube.com", AddressInput.toUrl("youtube.com"))
        assertEquals("https://m.facebook.com/watch?v=1", AddressInput.toUrl("m.facebook.com/watch?v=1"))
        assertEquals("https://prothomalo.com.bd", AddressInput.toUrl("prothomalo.com.bd"))
        assertEquals("https://YouTube.COM", AddressInput.toUrl("YouTube.COM"))
    }

    @Test
    fun `a dot that is not a domain is searched for`() {
        assertEquals(search("1.5"), AddressInput.toUrl("1.5"))
        assertEquals(search("video.mp4"), AddressInput.toUrl("video.mp4"))
        assertEquals(search("v1.2.3"), AddressInput.toUrl("v1.2.3"))
        assertEquals(search(".com"), AddressInput.toUrl(".com"))
    }

    @Test
    fun `words are searched for, Bengali included`() {
        assertEquals(search("funny cats"), AddressInput.toUrl("funny cats"))
        assertEquals(search("বাংলা গান"), AddressInput.toUrl("বাংলা গান"))
        assertEquals(search("youtube.com cats"), AddressInput.toUrl("youtube.com cats"))
        assertEquals(search("https:// cats"), AddressInput.toUrl("https:// cats"))
    }

    @Test
    fun `a search is a plain Google search, encoded`() {
        assertEquals("https://www.google.com/search?q=a+b%26c", search("a b&c"))
    }

    @Test
    fun `the words searched for are read back from a results page`() {
        assertEquals("বাংলা গান", AddressInput.searchQuery(search("বাংলা গান")))
        assertEquals("a b&c", AddressInput.searchQuery("https://www.google.com/search?client=x&q=a+b%26c&sa=X"))
        assertEquals("cats", AddressInput.searchQuery("https://www.google.com.bd/search?q=cats"))
        assertNull(AddressInput.searchQuery("https://www.google.com/maps?q=cats"))
        assertNull(AddressInput.searchQuery("https://example.com/search?q=cats"))
        assertNull(AddressInput.searchQuery("https://www.google.com/search?tbm=vid"))
    }

    @Test
    fun `at rest the bar shows the site, while editing the whole address`() {
        val url = "https://m.youtube.com/watch?v=abc"
        assertEquals("youtube.com", AddressInput.displayText(url, editing = false))
        assertEquals(url, AddressInput.displayText(url, editing = true))
        assertEquals("facebook.com", AddressInput.displayText("https://www.facebook.com/x", editing = false))
        assertEquals("vimeo.com", AddressInput.displayText("https://vimeo.com/1", editing = false))
    }

    @Test
    fun `a results page shows its words either way`() {
        val url = search("cats")
        assertEquals("cats", AddressInput.displayText(url, editing = false))
        assertEquals("cats", AddressInput.displayText(url, editing = true))
    }

    @Test
    fun `no page shows nothing`() {
        assertEquals("", AddressInput.displayText("", editing = false))
    }
}
