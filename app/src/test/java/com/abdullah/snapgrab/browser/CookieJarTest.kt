package com.abdullah.snapgrab.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The cookie bridge fails silently: a cookie scoped to the wrong domain is simply not sent,
 * and the only symptom is a "sign in" message that signing in does not fix. Pure string
 * work plus OkHttp's bundled Public Suffix List, so no Robolectric.
 */
class CookieJarTest {

    /** The domain column of every cookie line in a generated file. */
    private fun domains(url: String, raw: String = "c_user=1; xs=abc"): Set<String> {
        val file = CookieJar.netscapeFile(url, raw)
        assertNotNull("no cookie file for $url", file)
        return file!!.lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.substringBefore('\t') }
            .toSet()
    }

    @Test
    fun `mobile facebook cookies are scoped to the whole site`() {
        assertEquals(setOf(".facebook.com"), domains("https://m.facebook.com/watch/?v=123"))
    }

    @Test
    fun `www instagram cookies are scoped to the whole site`() {
        assertEquals(setOf(".instagram.com"), domains("https://www.instagram.com/reel/xyz/"))
    }

    /** A "last two labels" heuristic would hand the session to every .co.uk site. */
    @Test
    fun `a multi-label public suffix keeps the registrable domain`() {
        assertEquals(setOf(".bbc.co.uk"), domains("https://foo.bbc.co.uk/iplayer"))
    }

    @Test
    fun `every youtube address reaches the same file`() {
        val site = CookieJar.siteKey("https://www.youtube.com/watch?v=aqz-KE-bpKQ")
        assertEquals("youtube.com", site)
        assertEquals(site, CookieJar.siteKey("https://m.youtube.com/shorts/aqz-KE-bpKQ"))
        // youtu.be is a registrable domain of its own; DownloadKey folds the video link
        // onto youtube.com, which is the session the browser actually holds.
        assertEquals(site, CookieJar.siteKey("https://youtu.be/aqz-KE-bpKQ?si=AAAA"))
    }

    @Test
    fun `mobile and desktop hosts share one file`() {
        assertEquals("facebook.com", CookieJar.siteKey("https://m.facebook.com/"))
        assertEquals("facebook.com", CookieJar.siteKey("https://www.facebook.com/reel/1"))
        assertEquals("facebook.com", CookieJar.siteKey("https://web.facebook.com/"))
    }

    @Test
    fun `secure flag and expiry are unchanged`() {
        val https = CookieJar.netscapeFile("https://m.facebook.com/", "a=1")!!.lines()[1]
        assertEquals(".facebook.com\tTRUE\t/\tTRUE\t0\ta\t1", https)
        val http = CookieJar.netscapeFile("http://example.com/", "a=1")!!.lines()[1]
        assertEquals(".example.com\tTRUE\t/\tFALSE\t0\ta\t1", http)
    }

    @Test
    fun `values keep everything after the first equals sign`() {
        val line = CookieJar.netscapeFile("https://x.com/", " ct0 = a=b ")!!.lines()[1]
        assertEquals(".x.com\tTRUE\t/\tTRUE\t0\tct0\ta=b", line)
    }

    private fun cookieLines(file: String?) =
        file.orEmpty().lines().filter { it.isNotBlank() && !it.startsWith("#") }.toSet()

    /**
     * A cookie only this host has stays with this host: widening it to `.example.com`
     * would hand it to every other host on the site.
     */
    @Test
    fun `a cookie only this host has is written for this host alone`() {
        val file = CookieJar.netscapeFile(
            url = "https://m.facebook.com/watch",
            raw = "c_user=1; m_pixel_ratio=2",
            siteRaw = "c_user=1",
        )
        assertEquals(
            setOf(
                ".facebook.com\tTRUE\t/\tTRUE\t0\tc_user\t1",
                "m.facebook.com\tFALSE\t/\tTRUE\t0\tm_pixel_ratio\t2",
            ),
            cookieLines(file),
        )
    }

    /** Visiting another host of the site must not drop what the first one recorded. */
    @Test
    fun `another host's cookies are kept, the site's are replaced`() {
        val www = CookieJar.netscapeFile(
            url = "https://www.instagram.com/",
            raw = "sessionid=old; ig_www=1",
            siteRaw = "sessionid=old",
        )
        val help = CookieJar.netscapeFile(
            url = "https://help.instagram.com/",
            raw = "sessionid=new",
            siteRaw = "sessionid=new",
            existing = www,
        )
        assertEquals(
            setOf(
                ".instagram.com\tTRUE\t/\tTRUE\t0\tsessionid\tnew",
                "www.instagram.com\tFALSE\t/\tTRUE\t0\tig_www\t1",
            ),
            cookieLines(help),
        )
    }

    /** Signed out: the site's cookies are gone, and with nothing else left, so is the file. */
    @Test
    fun `a logout empties the file`() {
        val before = CookieJar.netscapeFile("https://www.youtube.com/", raw = "SID=1", siteRaw = "SID=1")
        assertNull(CookieJar.netscapeFile("https://www.youtube.com/", raw = null, siteRaw = null, existing = before))
    }

    /** Same name, different value on this host: the host's own cookie, kept for it alone. */
    @Test
    fun `a host value that differs from the site's stays with the host`() {
        val file = CookieJar.netscapeFile("https://m.x.com/", raw = "lang=bn", siteRaw = "lang=en")
        assertEquals(
            setOf(".x.com\tTRUE\t/\tTRUE\t0\tlang\ten", "m.x.com\tFALSE\t/\tTRUE\t0\tlang\tbn"),
            cookieLines(file),
        )
    }

    @Test
    fun `nothing is written without cookies or a registrable domain`() {
        assertNull(CookieJar.netscapeFile("https://m.facebook.com/", null))
        assertNull(CookieJar.netscapeFile("https://m.facebook.com/", "  "))
        assertNull(CookieJar.netscapeFile("https://m.facebook.com/", "; =orphan"))
        assertNull(CookieJar.netscapeFile("about:blank", "a=1"))
        assertNull(CookieJar.netscapeFile("http://192.168.1.10/", "a=1"))
        assertNull(CookieJar.netscapeFile("https://co.uk/", "a=1"))
    }
}
