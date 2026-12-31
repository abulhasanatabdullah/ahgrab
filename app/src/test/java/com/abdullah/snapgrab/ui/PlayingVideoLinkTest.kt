package com.abdullah.snapgrab.ui

import com.abdullah.snapgrab.browser.MediaDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the in-page lookup hands back is a JSON array, quoted by evaluateJavascript, of
 * every link near the playing video. Only the ones yt-dlp can resolve may reach it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayingVideoLinkTest {

    /** As evaluateJavascript returns `JSON.stringify([...])`: a JSON string of a JSON array. */
    private fun jsResult(vararg urls: String): String =
        org.json.JSONObject.quote(org.json.JSONArray(urls.toList()).toString())

    @Test
    fun `only links yt-dlp can resolve are kept, nearest first`() {
        val result = jsResult(
            "https://m.facebook.com/photo.php?fbid=1",
            "https://m.facebook.com/groups/123/permalink/456/",
            "https://m.facebook.com/watch/?v=789",
            "https://m.facebook.com/groups/123/",
        )

        assertEquals(
            listOf(
                "https://m.facebook.com/groups/123/permalink/456/",
                "https://m.facebook.com/watch/?v=789",
            ),
            parseJsUrls(result) { MediaDetector.isDownloadableLink(it) },
        )
    }

    @Test
    fun `a page's text that is not a web address is dropped whatever it looks like`() {
        val result = jsResult(
            "--not-a-link=x.m3u8",
            "  https://cdn.test/master.m3u8  ",
            "https://cdn.test/a b.mp4",
            "data:video/mp4;base64,AAAA",
        )
        assertEquals(listOf("https://cdn.test/master.m3u8"), parseJsUrls(result))
        // Even a [keep] that accepts anything gets only web addresses.
        assertEquals(listOf("https://cdn.test/master.m3u8"), parseJsUrls(result) { true })
    }

    @Test
    fun `nothing found and no answer both mean no link`() {
        assertTrue(parseJsUrls(jsResult()) { MediaDetector.isDownloadableLink(it) }.isEmpty())
        assertTrue(parseJsUrls("null") { MediaDetector.isDownloadableLink(it) }.isEmpty())
    }

    @Test
    fun `the default still keeps only media worth offering`() {
        val result = jsResult("https://x.test/clip.mp4", "https://x.test/page.html")
        assertEquals(listOf("https://x.test/clip.mp4"), parseJsUrls(result))
    }
}
