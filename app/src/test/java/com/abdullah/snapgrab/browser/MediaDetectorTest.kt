package com.abdullah.snapgrab.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The detector decides what is downloadable at all, so a regression here is invisible
 * until someone finds a site that silently stops offering a Download button.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaDetectorTest {

    @Test
    fun `recognises known video pages`() {
        assertTrue(MediaDetector.isVideoPage("https://www.youtube.com/watch?v=aqz-KE-bpKQ"))
        assertTrue(MediaDetector.isVideoPage("https://m.youtube.com/shorts/abc123"))
        assertTrue(MediaDetector.isVideoPage("https://www.instagram.com/reel/xyz/"))
        assertTrue(MediaDetector.isVideoPage("https://www.tiktok.com/@someone/video/123"))
        assertTrue(MediaDetector.isVideoPage("https://x.com/someone/status/123"))
    }

    @Test
    fun `a feed is not a video page`() {
        assertFalse(MediaDetector.isVideoPage("https://m.youtube.com/"))
        assertFalse(MediaDetector.isVideoPage("https://www.instagram.com/"))
        assertFalse(MediaDetector.isVideoPage("https://example.com/article/how-to-cook"))
    }

    @Test
    fun `manifests and whole files are worth offering`() {
        assertTrue(MediaDetector.isDirectMedia("https://x.test/hls/master.m3u8"))
        assertTrue(MediaDetector.isDirectMedia("https://x.test/dash.mpd"))
        assertTrue(MediaDetector.isDirectMedia("https://x.test/clip.mp4"))
        assertTrue(MediaDetector.isDirectMedia("https://x.test/audio.m4a"))
    }

    /**
     * The old check read only the last path segment, so a manifest behind a query string
     * was missed entirely — and those are common on sites that sign their URLs.
     */
    @Test
    fun `manifest is found even when the extension is not in the path`() {
        assertTrue(MediaDetector.isDirectMedia("https://x.test/hls/master?type=m3u8"))
        assertTrue(MediaDetector.isDirectMedia("https://x.test/play?format=m3u8&token=abc"))
        assertTrue(MediaDetector.isDirectMedia("https://x.test/master.m3u8?token=abc&e=1"))
    }

    /**
     * The reason the picker used to drown: a player emits hundreds of these per minute,
     * every one ends in a media extension, and downloading one gets you two seconds.
     */
    @Test
    fun `segments are rejected outright`() {
        assertFalse(MediaDetector.isDirectMedia("https://x.test/hls/seg-00001.ts"))
        assertFalse(MediaDetector.isDirectMedia("https://x.test/chunk_12.m4s"))
        assertFalse(MediaDetector.isDirectMedia("https://x.test/video/init.mp4"))
        assertFalse(MediaDetector.isDirectMedia("https://x.test/segment/9.mp4"))
        assertFalse(MediaDetector.isDirectMedia("https://x.test/dash/stream-3.mp4"))
    }

    /**
     * `.mp4` is both a real file and a chunk container, so dismissing it needs an explicit
     * marker. A numbered filename on its own must not be enough.
     */
    @Test
    fun `an ordinary numbered filename is not treated as a segment`() {
        assertTrue(MediaDetector.isDirectMedia("https://x.test/films/movie-2.mp4"))
        assertTrue(MediaDetector.isDirectMedia("https://x.test/ep01.mp4"))
    }

    @Test
    fun `noise and non-http schemes are ignored`() {
        assertFalse(MediaDetector.isDirectMedia("blob:https://x.test/9f8a"))
        assertFalse(MediaDetector.isDirectMedia("data:video/mp4;base64,AAAA"))
        assertFalse(MediaDetector.isDirectMedia("https://x.test/thumbnail.mp4"))
        assertFalse(MediaDetector.isDirectMedia("https://doubleclick.net/ad.mp4"))
        assertFalse(MediaDetector.isDirectMedia("https://x.test/page.html"))
    }

    /**
     * What a page's script hands back is whatever the page put there: an `og:video` tag's
     * text is not even resolved against the page. Only a web address may be offered.
     */
    @Test
    fun `text that is not a web address is never media or a video link`() {
        assertFalse(MediaDetector.isDirectMedia("--some-option=x.m3u8"))
        assertFalse(MediaDetector.isDirectMedia("-x video.mp4"))
        assertFalse(MediaDetector.isDirectMedia("javascript:void(0)//x.mp4"))
        assertFalse(MediaDetector.isDirectMedia("file:///sdcard/x.mp4"))
        assertFalse(MediaDetector.isDirectMedia("x.test/films/movie.mp4"))
        assertFalse(MediaDetector.isDownloadableLink("--x facebook.com/reel/1"))
        assertFalse(MediaDetector.isDownloadableLink("intent://youtube.com/watch?v=abc"))

        assertTrue(MediaDetector.isDirectMedia("HTTPS://x.test/master.m3u8"))
        assertTrue(MediaDetector.isDownloadableLink("https://m.facebook.com/reel/1"))
    }

    @Test
    fun `known page wins, then manifest, then plain file`() {
        val result = MediaDetector.candidates(
            pageUrl = "https://www.youtube.com/watch?v=abc",
            pageTitle = "Some video",
            sniffed = listOf(
                SniffedMedia("https://x.test/clip.mp4"),
                SniffedMedia("https://x.test/master.m3u8"),
            ),
        )

        assertEquals(
            listOf(CandidateKind.PAGE, CandidateKind.MANIFEST, CandidateKind.DIRECT),
            result.map { it.kind },
        )
        assertEquals("Some video", result.first().label)
    }

    /**
     * The "download from anywhere" path: no pattern matches the page, but something
     * media-shaped went past, so yt-dlp's generic extractor gets offered the page.
     */
    @Test
    fun `unknown page is offered as a last resort when media was seen`() {
        val result = MediaDetector.candidates(
            pageUrl = "https://some-site.test/watch/1",
            pageTitle = "Clip",
            sniffed = listOf(SniffedMedia("https://x.test/master.m3u8")),
        )

        assertEquals(listOf(CandidateKind.MANIFEST, CandidateKind.PAGE), result.map { it.kind })
    }

    @Test
    fun `an ordinary page with no media offers nothing`() {
        val result = MediaDetector.candidates(
            pageUrl = "https://example.com/article",
            pageTitle = "An article",
            sniffed = emptyList(),
        )

        assertTrue(result.isEmpty())
    }

    /** Headers are the whole point of sniffing; losing them makes the URL useless. */
    @Test
    fun `captured headers survive into the candidate`() {
        val headers = mapOf("Referer" to "https://some-site.test/", "User-Agent" to "test-ua")
        val result = MediaDetector.candidates(
            pageUrl = "https://some-site.test/watch/1",
            pageTitle = "Clip",
            sniffed = listOf(SniffedMedia("https://x.test/master.m3u8", headers)),
        )

        assertEquals(headers, result.first { it.kind == CandidateKind.MANIFEST }.headers)
    }

    @Test
    fun `the same url sniffed twice is offered once`() {
        val result = MediaDetector.candidates(
            pageUrl = "https://some-site.test/watch/1",
            pageTitle = "Clip",
            sniffed = listOf(
                SniffedMedia("https://x.test/master.m3u8"),
                SniffedMedia("https://x.test/master.m3u8"),
            ),
        )

        assertEquals(1, result.count { it.kind == CandidateKind.MANIFEST })
    }

    // --- Facebook and Instagram in the in-app browser ---------------------------------

    private val fbVideoPiece =
        "https://scontent.fdac151-1.fna.fbcdn.net/v/t42.1790-2/AQNTYs5_7XKba-Y86FDg.mp4" +
            "?_nc_cat=1&ccb=1-7&bytestart=0&byteend=1023&oh=00_abc&oe=6731"

    /**
     * What filled the picker with "AQNTYs5_…" entries: each byte range of each stream was
     * its own URL, and picking one saved a silent slice of video.
     */
    @Test
    fun `facebook stream slices are not offered but say a video is playing`() {
        assertFalse(MediaDetector.isDirectMedia(fbVideoPiece))
        assertTrue(MediaDetector.isStreamPiece(fbVideoPiece))
        // Even without a byte range: Meta's CDNs only ever serve split picture/sound.
        val whole = "https://scontent.cdninstagram.com/o1/v/t16/f2/m86/AQOa.mp4?efg=x"
        assertFalse(MediaDetector.isDirectMedia(whole))
        assertTrue(MediaDetector.isStreamPiece(whole))
    }

    @Test
    fun `a byte range on any site is a slice, a plain file is still a file`() {
        assertTrue(MediaDetector.isStreamPiece("https://x.test/v.mp4?bytestart=0&byteend=99"))
        assertTrue(MediaDetector.isDirectMedia("https://x.test/v.mp4?token=abc"))
        assertFalse(MediaDetector.isStreamPiece("https://x.test/v.mp4?token=abc"))
    }

    @Test
    fun `facebook addresses count as a video only when they name one`() {
        listOf(
            "https://m.facebook.com/watch/?v=123456789",
            "https://www.facebook.com/watch?ref=x&v=123456789",
            "https://m.facebook.com/somepage/videos/123456789/",
            "https://www.facebook.com/somepage/videos/some-title/123456789/",
            "https://m.facebook.com/reel/123456789",
            "https://www.facebook.com/share/v/1FNd8UXMb6/",
        ).forEach { assertTrue(it, MediaDetector.isVideoPage(it)) }

        listOf(
            "https://m.facebook.com/",
            "https://m.facebook.com/watch/",
            "https://m.facebook.com/somepage/videos/",
            "https://m.facebook.com/abdullah.muhammad",
            "https://m.facebook.com/groups/123456/",
        ).forEach { assertFalse(it, MediaDetector.isVideoPage(it)) }
    }

    @Test
    fun `facebook posts are recognised, and are downloadable links`() {
        listOf(
            "https://m.facebook.com/story.php?story_fbid=pfbid0abc&id=100",
            "https://m.facebook.com/permalink.php?id=100&story_fbid=123",
            "https://m.facebook.com/groups/123456/permalink/7890/",
            "https://www.facebook.com/somepage/posts/pfbid0abc",
        ).forEach {
            assertTrue(it, MediaDetector.isPostPage(it))
            assertTrue(it, MediaDetector.isDownloadableLink(it))
        }
        assertFalse(MediaDetector.isDownloadableLink("https://m.facebook.com/groups/123456/"))
    }

    /** The screenshot case: a feed with a video playing, and nothing usable sniffed. */
    @Test
    fun `a facebook feed with a video playing offers only the video playing`() {
        val result = MediaDetector.candidates(
            pageUrl = "https://m.facebook.com/abdullah.muhammad",
            pageTitle = "Facebook",
            sniffed = emptyList(),
            videoPlaying = true,
        )

        assertEquals(listOf(CandidateKind.PLAYING), result.map { it.kind })
        assertEquals("m.facebook.com", result.single().detail)
    }

    @Test
    fun `a facebook feed with nothing playing offers nothing`() {
        val result = MediaDetector.candidates(
            pageUrl = "https://m.facebook.com/",
            pageTitle = "Facebook",
            sniffed = emptyList(),
            videoPlaying = false,
        )

        assertTrue(result.isEmpty())
    }

    /** The old last resort offered the feed itself, which yt-dlp cannot download. */
    @Test
    fun `facebook never falls back to offering the feed page`() {
        val result = MediaDetector.candidates(
            pageUrl = "https://m.facebook.com/",
            pageTitle = "Facebook",
            sniffed = listOf(SniffedMedia("https://x.test/master.m3u8")),
        )

        assertEquals(listOf(CandidateKind.MANIFEST), result.map { it.kind })
    }

    @Test
    fun `a facebook post with a video playing is offered as the page`() {
        val post = "https://m.facebook.com/groups/123456/permalink/7890/"

        val playing = MediaDetector.candidates(post, "Post", emptyList(), videoPlaying = true)
        assertEquals(listOf(CandidateKind.PAGE), playing.map { it.kind })
        assertEquals(post, playing.single().url)

        // A text or photo post: nothing to offer.
        assertTrue(MediaDetector.candidates(post, "Post", emptyList(), videoPlaying = false).isEmpty())
    }

    /** Other sites keep their old behaviour: the playing signal adds nothing there. */
    @Test
    fun `other sites are unchanged by the playing signal`() {
        val result = MediaDetector.candidates(
            pageUrl = "https://some-site.test/watch/1",
            pageTitle = "Clip",
            sniffed = emptyList(),
            videoPlaying = true,
        )

        assertTrue(result.isEmpty())
    }

    // Download no longer lists the candidates: it starts on the best one and goes
    // straight to the quality sheet, as a shared link does. These pin that contract.

    @Test
    fun `download starts on the known page, not the sniffed streams beside it`() {
        val page = "https://www.youtube.com/watch?v=abc"
        val best = MediaDetector.best(
            pageUrl = page,
            pageTitle = "Some video",
            sniffed = listOf(
                SniffedMedia("https://x.test/clip.mp4"),
                SniffedMedia("https://x.test/master.m3u8"),
            ),
        )

        assertEquals(CandidateKind.PAGE, best?.kind)
        assertEquals(page, best?.url)
    }

    @Test
    fun `on an unknown site download starts on the manifest, headers and all`() {
        val headers = mapOf("Referer" to "https://some-site.test/", "User-Agent" to "test-ua")
        val best = MediaDetector.best(
            pageUrl = "https://some-site.test/watch/1",
            pageTitle = "Clip",
            sniffed = listOf(
                SniffedMedia("https://x.test/master.m3u8", headers),
                SniffedMedia("https://x.test/clip.mp4"),
            ),
        )

        assertEquals(CandidateKind.MANIFEST, best?.kind)
        assertEquals("https://x.test/master.m3u8", best?.url)
        assertEquals(headers, best?.headers)
    }

    @Test
    fun `a feed with a video playing starts on the playing video`() {
        val best = MediaDetector.best(
            pageUrl = "https://m.facebook.com/abdullah.muhammad",
            pageTitle = "Facebook",
            sniffed = emptyList(),
            videoPlaying = true,
        )

        assertEquals(CandidateKind.PLAYING, best?.kind)
    }

    @Test
    fun `nothing downloadable means nothing to start on`() {
        val best = MediaDetector.best(
            pageUrl = "https://example.com/article",
            pageTitle = "An article",
            sniffed = emptyList(),
        )

        assertEquals(null, best)
    }

    /**
     * A blob: player has no address to sniff, but the page's script saw the video: the page
     * itself is then what yt-dlp is handed, as for any other media-shaped page.
     */
    @Test
    fun `a video reported on the page offers the page`() {
        assertTrue(MediaDetector.candidates("https://site.test/clip", "Clip", emptyList()).isEmpty())
        val best = MediaDetector.best("https://site.test/clip", "Clip", emptyList(), videoOnPage = true)
        assertEquals(CandidateKind.PAGE, best?.kind)
        assertEquals("https://site.test/clip", best?.url)
    }

    @Test
    fun `a video on a feed is still not a page yt-dlp can take`() {
        assertTrue(MediaDetector.candidates("https://www.facebook.com/", "", emptyList(), videoOnPage = true).isEmpty())
    }
}
