package com.abdullah.snapgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure string work, so no Robolectric — these run in milliseconds. */
class DownloadKeyTest {

    private fun same(a: String, b: String) =
        assertEquals(DownloadKey.normalize(a), DownloadKey.normalize(b))

    /**
     * The reported case. Sharing a YouTube video appends a `?si=` token that differs on
     * every share, so comparing raw URLs would never spot the repeat.
     */
    @Test
    fun `two shares of one video match despite different share tokens`() {
        same(
            "https://youtu.be/aqz-KE-bpKQ?si=AAAAAAAAAAAAAAAA",
            "https://youtu.be/aqz-KE-bpKQ?si=BBBBBBBBBBBBBBBB",
        )
    }

    @Test
    fun `every youtube address for one video collapses to one identity`() {
        val watch = "https://www.youtube.com/watch?v=aqz-KE-bpKQ"
        same(watch, "https://youtu.be/aqz-KE-bpKQ")
        same(watch, "https://m.youtube.com/watch?v=aqz-KE-bpKQ")
        same(watch, "https://www.youtube.com/shorts/aqz-KE-bpKQ")
        same(watch, "https://www.youtube.com/live/aqz-KE-bpKQ")
        same(watch, "http://youtube.com/watch?v=aqz-KE-bpKQ")
    }

    @Test
    fun `a playback position does not make it a different video`() {
        same(
            "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
            "https://www.youtube.com/watch?v=aqz-KE-bpKQ&t=214s",
        )
    }

    @Test
    fun `a fragment does not make it a different video`() {
        same("https://x.test/clip.mp4", "https://x.test/clip.mp4#t=10")
    }

    /** The whole point is telling videos apart, so this must not over-match. */
    @Test
    fun `different videos stay different`() {
        assertNotEquals(
            DownloadKey.normalize("https://www.youtube.com/watch?v=aqz-KE-bpKQ"),
            DownloadKey.normalize("https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
        )
        assertNotEquals(
            DownloadKey.normalize("https://x.test/a.mp4"),
            DownloadKey.normalize("https://x.test/b.mp4"),
        )
    }

    @Test
    fun `video ids stay case sensitive`() {
        assertNotEquals(
            DownloadKey.normalize("https://youtu.be/aBcDeFgHiJk"),
            DownloadKey.normalize("https://youtu.be/abcdefghijk"),
        )
    }

    @Test
    fun `on other sites the host is normalised and tracking is dropped`() {
        same("https://WWW.Example.test/video/9", "https://example.test/video/9/")
        same(
            "https://example.test/video/9?utm_source=twitter&fbclid=xyz",
            "https://example.test/video/9",
        )
    }

    @Test
    fun `query order does not matter`() {
        same("https://example.test/play?b=2&a=1", "https://example.test/play?a=1&b=2")
    }

    /** A meaningful parameter must survive, or two different videos would collide. */
    @Test
    fun `identifying parameters are kept`() {
        assertNotEquals(
            DownloadKey.normalize("https://example.test/play?id=1"),
            DownloadKey.normalize("https://example.test/play?id=2"),
        )
    }

    @Test
    fun `a lookalike host is not treated as youtube`() {
        val key = DownloadKey.normalize("https://notyoutube.com/watch?v=aqz-KE-bpKQ")
        assertTrue(key, key.startsWith("notyoutube.com"))
    }

    @Test
    fun `blank input yields no key, so nothing can match it`() {
        assertEquals("", DownloadKey.normalize(""))
        assertEquals("", DownloadKey.normalize("   "))
    }

    @Test
    fun `the share tags of Instagram and Facebook do not make a link new`() {
        assertEquals(
            DownloadKey.normalize("https://www.instagram.com/reel/AbC/?igsh=one"),
            DownloadKey.normalize("https://www.instagram.com/reel/AbC/?igsh=two"),
        )
        assertEquals(
            DownloadKey.normalize("https://www.facebook.com/reel/12"),
            DownloadKey.normalize("https://www.facebook.com/reel/12?mibextid=x1&rdid=y2"),
        )
    }
}
