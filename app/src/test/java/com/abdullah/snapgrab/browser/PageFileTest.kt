package com.abdullah.snapgrab.browser

import android.webkit.WebViewClient
import com.abdullah.snapgrab.ui.isPageItself
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The browser's pure rules for files, load errors and site icons. */
class PageFileTest {

    @Test
    fun `a video or audio type is media`() {
        assertTrue(PageFile.isMedia("https://a.com/x", "video/mp4", "x"))
        assertTrue(PageFile.isMedia("https://a.com/x", "audio/mpeg; charset=binary", null))
        assertTrue(PageFile.isMedia("https://a.com/x", "application/vnd.apple.mpegurl", null))
    }

    @Test
    fun `a generic type is judged by the file's name`() {
        assertTrue(PageFile.isMedia("https://a.com/get?id=1", "application/octet-stream", "talk.MP4"))
        assertTrue(PageFile.isMedia("https://a.com/files/song.mp3?sig=x", "application/octet-stream", "download"))
        assertFalse(PageFile.isMedia("https://a.com/files/book.pdf", "application/pdf", "book.pdf"))
        assertFalse(PageFile.isMedia("https://a.com/app.apk", "application/vnd.android.package-archive", "app.apk"))
        assertFalse(PageFile.isMedia("https://a.com/x", null, null))
    }

    @Test
    fun `an unreachable site is told apart from other errors`() {
        assertEquals(PageErrorKind.Unreachable, pageErrorKind(WebViewClient.ERROR_HOST_LOOKUP))
        assertEquals(PageErrorKind.Unreachable, pageErrorKind(WebViewClient.ERROR_CONNECT))
        assertEquals(PageErrorKind.Unreachable, pageErrorKind(WebViewClient.ERROR_TIMEOUT))
        assertEquals(PageErrorKind.Insecure, pageErrorKind(WebViewClient.ERROR_FAILED_SSL_HANDSHAKE))
        assertEquals(PageErrorKind.Other, pageErrorKind(WebViewClient.ERROR_UNKNOWN))
        assertEquals(PageErrorKind.Other, pageErrorKind(WebViewClient.ERROR_BAD_URL))
    }

    @Test
    fun `a certificate error is the page's own only for the page's address`() {
        assertTrue(isPageItself("https://bad.example/", "https://bad.example", ""))
        assertTrue(isPageItself("https://bad.example/a#top", "", "https://bad.example/a"))
        assertFalse(isPageItself("https://ads.other.net/x.js", "https://bad.example/", "https://bad.example/"))
        assertFalse(isPageItself("", "", ""))
    }

    @Test
    fun `site icons are kept per site name`() {
        assertEquals("youtube.com.png", FaviconStore.key("https://m.youtube.com/watch?v=1"))
        assertEquals("youtube.com.png", FaviconStore.key("https://www.youtube.com/"))
        assertEquals("prothomalo.com.png", FaviconStore.key("https://www.prothomalo.com/bangladesh"))
        assertNull(FaviconStore.key("about:blank"))
        assertNull(FaviconStore.key("https://localhost/"))
    }
}
