package com.abdullah.snapgrab.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** android.net.Uri does the parsing, hence Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LinkCheckTest {

    @Test
    fun `ordinary video links pass`() {
        assertTrue(LinkCheck.isDownloadable("https://youtu.be/dQw4w9WgXcQ"))
        assertTrue(LinkCheck.isDownloadable("https://www.youtube.com/watch?v=abc&t=10s"))
        assertTrue(LinkCheck.isDownloadable("http://example.com/video.mp4"))
        assertTrue(LinkCheck.isDownloadable("HTTPS://Example.com/x"))
    }

    @Test
    fun `spaces around a pasted link are ignored`() {
        assertTrue(LinkCheck.isDownloadable("  https://vimeo.com/123 \n"))
    }

    /** All of these used to switch the button on, because they start with "http". */
    @Test
    fun `text that only starts like a link fails`() {
        assertFalse(LinkCheck.isDownloadable("http"))
        assertFalse(LinkCheck.isDownloadable("https://"))
        assertFalse(LinkCheck.isDownloadable("http:/"))
        assertFalse(LinkCheck.isDownloadable("httpfoo"))
        assertFalse(LinkCheck.isDownloadable("http:example.com"))
        assertFalse(LinkCheck.isDownloadable("https:///path-only"))
    }

    @Test
    fun `other schemes and plain text fail`() {
        assertFalse(LinkCheck.isDownloadable(""))
        assertFalse(LinkCheck.isDownloadable("   "))
        assertFalse(LinkCheck.isDownloadable("ftp://example.com/file"))
        assertFalse(LinkCheck.isDownloadable("file:///sdcard/video.mp4"))
        assertFalse(LinkCheck.isDownloadable("youtube.com/watch?v=abc"))
        assertFalse(LinkCheck.isDownloadable("javascript:alert(1)"))
    }

    @Test
    fun `a space inside is not a link`() {
        assertFalse(LinkCheck.isDownloadable("https://exa mple.com/video"))
    }
}
