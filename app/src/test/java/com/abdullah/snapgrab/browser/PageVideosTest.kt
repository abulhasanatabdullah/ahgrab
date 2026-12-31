package com.abdullah.snapgrab.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The list Download shows on a page with several videos. What must never come back is the
 * old list of streams: one video as five rows named "master.m3u8", "720p.m3u8" and so on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PageVideosTest {

    private val pageHeaders = mapOf("Referer" to "https://site.test/page")
    private val numbered: (Int) -> String = { "Page – video $it" }

    private fun element(
        name: String = "",
        duration: Int? = null,
        sources: List<String> = emptyList(),
        started: Boolean = false,
    ) = PageVideoElement(name, duration, sources, started)

    private fun list(elements: List<PageVideoElement>, sniffed: List<SniffedMedia> = emptyList()) =
        PageVideos.list(elements, sniffed, pageHeaders, numbered)

    // Grouping: one video, one row.

    @Test
    fun `two videos with files of their own are two rows, in page order`() {
        val rows = list(
            listOf(
                element("Goal of the week", 205, listOf("https://cdn.test/a.mp4")),
                element("Post-match talk", 64, listOf("https://cdn.test/b.mp4")),
            ),
        )

        assertEquals(listOf("Goal of the week", "Post-match talk"), rows.map { it.name })
        assertEquals(listOf(205, 64), rows.map { it.durationSeconds })
        assertEquals("https://cdn.test/a.mp4", rows[0].candidate.url)
        assertEquals(CandidateKind.DIRECT, rows[0].candidate.kind)
    }

    @Test
    fun `a manifest and its renditions are one video, not several rows`() {
        val sniffed = listOf(
            SniffedMedia("https://cdn.test/v/1/master.m3u8", mapOf("Referer" to "https://site.test/")),
            SniffedMedia("https://cdn.test/v/1/720p/index.m3u8"),
            SniffedMedia("https://cdn.test/v/1/audio/index.m3u8"),
            SniffedMedia("https://cdn.test/v/2/clip.mp4"),
        )
        val rows = list(
            listOf(
                element("First", sources = listOf("https://cdn.test/v/1/master.m3u8")),
                element("Second", sources = listOf("https://cdn.test/v/2/clip.mp4")),
            ),
            sniffed,
        )

        assertEquals(2, rows.size)
        assertEquals("https://cdn.test/v/1/master.m3u8", rows[0].candidate.url)
        assertEquals(CandidateKind.MANIFEST, rows[0].candidate.kind)
        // The headers the browser really sent go with it, not the fallback.
        assertEquals(mapOf("Referer" to "https://site.test/"), rows[0].candidate.headers)
    }

    @Test
    fun `the same file under a fresh token is the same video`() {
        val rows = list(
            listOf(
                element("Only", sources = listOf("https://cdn.test/a.mp4?token=2")),
                element("Other", sources = listOf("https://cdn.test/b.mp4")),
            ),
            listOf(SniffedMedia("https://cdn.test/a.mp4?token=1", mapOf("Cookie" to "x"))),
        )

        assertEquals(2, rows.size)
        assertEquals("https://cdn.test/a.mp4?token=1", rows[0].candidate.url)
        assertEquals(mapOf("Cookie" to "x"), rows[0].candidate.headers)
    }

    @Test
    fun `an element's own source never fetched gets the page as referer`() {
        val rows = list(
            listOf(
                element("A", sources = listOf("https://cdn.test/a.mp4")),
                element("B", sources = listOf("https://cdn.test/b.mp4")),
            ),
        )

        assertEquals(pageHeaders, rows[1].candidate.headers)
    }

    @Test
    fun `a carousel's copy of the same video is merged into one row`() {
        val rows = list(
            listOf(
                element("", sources = listOf("https://cdn.test/a.mp4")),
                element("Holiday clip", 30, listOf("https://cdn.test/a.mp4")),
                element("Other", sources = listOf("https://cdn.test/b.mp4")),
            ),
        )

        assertEquals(listOf("Holiday clip", "Other"), rows.map { it.name })
        assertEquals(30, rows[0].durationSeconds)
    }

    @Test
    fun `a lone blob player takes the stream no element named`() {
        val rows = list(
            listOf(
                element("Live match", sources = listOf("blob:https://site.test/1234")),
                element("Highlights", sources = listOf("https://cdn.test/h.mp4")),
            ),
            listOf(
                SniffedMedia("https://cdn.test/h.mp4"),
                SniffedMedia("https://hls.test/stream/master.m3u8", mapOf("Referer" to "https://site.test/")),
            ),
        )

        assertEquals(listOf("Live match", "Highlights"), rows.map { it.name })
        assertEquals("https://hls.test/stream/master.m3u8", rows[0].candidate.url)
        assertEquals(mapOf("Referer" to "https://site.test/"), rows[0].candidate.headers)
    }

    @Test
    fun `of several blob players only the one played can own the loose stream`() {
        val rows = list(
            listOf(
                element("Not played", sources = listOf("blob:https://site.test/1")),
                element("Played", sources = listOf("blob:https://site.test/2"), started = true),
                element("File", sources = listOf("https://cdn.test/f.mp4")),
            ),
            listOf(SniffedMedia("https://hls.test/x/master.m3u8")),
        )

        assertEquals(listOf("Played", "File"), rows.map { it.name })
        assertEquals("https://hls.test/x/master.m3u8", rows[0].candidate.url)
    }

    @Test
    fun `blob players that cannot be told apart are left out, not guessed`() {
        val rows = list(
            listOf(
                element("One", sources = listOf("blob:https://site.test/1")),
                element("Two", sources = listOf("blob:https://site.test/2")),
            ),
            listOf(
                SniffedMedia("https://hls.test/a/master.m3u8"),
                SniffedMedia("https://hls.test/b/master.m3u8"),
            ),
        )

        // Nothing to choose between: Download goes straight to the quality sheet.
        assertTrue(rows.size < 2)
    }

    @Test
    fun `streams with no video element add no rows of their own`() {
        val rows = list(
            listOf(element("Only video", sources = listOf("https://cdn.test/a.mp4"))),
            listOf(
                SniffedMedia("https://cdn.test/a.mp4"),
                SniffedMedia("https://other.test/master.m3u8"),
                SniffedMedia("https://other.test/clip.mp4"),
            ),
        )

        assertEquals(1, rows.size)
    }

    @Test
    fun `chunks and ads in a video tag are not videos`() {
        val rows = list(
            listOf(
                element("Chunk", sources = listOf("https://cdn.test/seg-1.m4s")),
                element("Ad", sources = listOf("https://adservice.test/spot.mp4")),
                element("Real", sources = listOf("https://cdn.test/real.mp4")),
            ),
        )

        assertEquals(listOf("Real"), rows.map { it.name })
    }

    @Test
    fun `a source without a media extension is still the element's video`() {
        val rows = list(
            listOf(
                element("A", sources = listOf("https://site.test/stream?id=5")),
                element("B", sources = listOf("https://site.test/stream?id=6")),
            ),
        )

        // Same address before the query, but two elements: each keeps its own.
        assertEquals(listOf("https://site.test/stream?id=5", "https://site.test/stream?id=6"), rows.map { it.candidate.url })
    }

    // Which of a video's sources.

    @Test
    fun `a video's manifest is taken over the small file the browser plays`() {
        // Wikipedia: the browser plays the 240p webm, but the page lists a DASH manifest
        // with every quality first.
        assertEquals(
            "https://up.test/v.ogv/v.ogv.3x1080p.vp9.mpd",
            PageVideos.bestSource(
                listOf(
                    "https://up.test/v.ogv/v.ogv.240p.vp9.webm",
                    "https://up.test/v.ogv/v.ogv.3x1080p.vp9.mpd",
                    "https://up.test/v.ogv/v.ogv.360p.mpeg4.mov",
                ),
            ),
        )
    }

    @Test
    fun `with no manifest the largest rendition is taken`() {
        assertEquals(
            "https://up.test/v.360p.mpeg4.mov",
            PageVideos.bestSource(listOf("https://up.test/v.240p.vp9.webm", "https://up.test/v.360p.mpeg4.mov")),
        )
        // No hint at all: the page's own first choice.
        assertEquals(
            "https://up.test/a.mp4",
            PageVideos.bestSource(listOf("blob:https://site.test/1", "https://up.test/a.mp4", "https://up.test/b.mp4")),
        )
        assertEquals(null, PageVideos.bestSource(listOf("blob:https://site.test/1")))
    }

    @Test
    fun `a video's other sources are its own, never handed to a blob player`() {
        val rows = list(
            listOf(
                element("Files", sources = listOf("https://up.test/a.240p.webm", "https://up.test/a.360p.mov")),
                element("Blob", sources = listOf("blob:https://site.test/1")),
            ),
            listOf(SniffedMedia("https://up.test/a.240p.webm"), SniffedMedia("https://up.test/a.360p.mov")),
        )

        assertEquals(listOf("Files"), rows.map { it.name })
        assertEquals("https://up.test/a.360p.mov", rows.single().candidate.url)
    }

    // Names.

    @Test
    fun `a video with no usable name is named by the page and its number`() {
        val rows = list(
            listOf(
                element("Intro", sources = listOf("https://cdn.test/a.mp4")),
                element("", sources = listOf("https://cdn.test/b.mp4")),
                element("clip.mp4", sources = listOf("https://cdn.test/c.mp4")),
            ),
        )

        assertEquals(listOf("Intro", "Page – video 2", "Page – video 3"), rows.map { it.name })
    }

    @Test
    fun `a name two videos share is the heading over both, so neither keeps it`() {
        val rows = list(
            listOf(
                element("Gallery", sources = listOf("https://cdn.test/a.mp4")),
                element("gallery", sources = listOf("https://cdn.test/b.mp4")),
                element("Own name", sources = listOf("https://cdn.test/c.mp4")),
            ),
        )

        assertEquals(listOf("Page – video 1", "Page – video 2", "Own name"), rows.map { it.name })
    }

    @Test
    fun `addresses, file names, clocks and player words are not names`() {
        listOf(
            "https://cdn.test/v/master.m3u8",
            "master.m3u8",
            "CLIP_0042.MP4",
            "/videos/2024/clip",
            "blob:https://site.test/1",
            "3:25",
            "00:00 / 04:10",
            "Video",
            "Video player",
            "ভিডিও",
            " ",
            "x",
        ).forEach { assertEquals("not a name: '$it'", "", PageVideos.cleanName(it)) }
    }

    @Test
    fun `a real name is tidied and cut short`() {
        assertEquals("How to fold a shirt", PageVideos.cleanName("  How to\n  fold a   shirt "))
        assertEquals("রান্নার ভিডিও: ভাপা পিঠা", PageVideos.cleanName("রান্নার ভিডিও: ভাপা পিঠা"))
        val long = PageVideos.cleanName("word ".repeat(60))
        assertEquals(100, long.length)
        assertTrue(long.endsWith("…"))
    }

    // What the page script hands back.

    @Test
    fun `parses the page script's quoted JSON`() {
        val result = "\"[{\\\"name\\\":\\\"Clip\\\",\\\"duration\\\":204.6,\\\"sources\\\":[\\\"blob:x\\\",\\\"https://a.test/v.mp4\\\",\\\"\\\"],\\\"started\\\":true}," +
            "{\\\"name\\\":null,\\\"duration\\\":null,\\\"sources\\\":[],\\\"started\\\":false}]\""

        val elements = PageVideos.parse(result)

        assertEquals(2, elements.size)
        assertEquals(PageVideoElement("Clip", 205, listOf("blob:x", "https://a.test/v.mp4"), true), elements[0])
        assertEquals(PageVideoElement("", null, emptyList(), false), elements[1])
    }

    @Test
    fun `a live stream's endless length is no length`() {
        // JSON.stringify writes Infinity as null; a zero means not loaded yet.
        val elements = PageVideos.parse("[{\"name\":\"Live\",\"duration\":0,\"sources\":[],\"started\":true}]")
        assertEquals(null, elements.single().durationSeconds)
    }

    @Test
    fun `nothing or rubbish from the page is no videos`() {
        assertTrue(PageVideos.parse(null).isEmpty())
        assertTrue(PageVideos.parse("null").isEmpty())
        assertTrue(PageVideos.parse("\"not json\"").isEmpty())
        assertTrue(PageVideos.parse("[1, \"a\"]").isEmpty())
    }

    // Where the list may appear at all.

    @Test
    fun `known sites keep going straight to the quality sheet`() {
        assertFalse(MediaDetector.mayListVideos("https://www.youtube.com/watch?v=abc"))
        assertFalse(MediaDetector.mayListVideos("https://m.facebook.com/watch/?v=123"))
        assertFalse(MediaDetector.mayListVideos("https://m.facebook.com/"))
        assertFalse(MediaDetector.mayListVideos("https://www.instagram.com/"))
        assertFalse(MediaDetector.mayListVideos(""))
        assertTrue(MediaDetector.mayListVideos("https://some-site.test/watch/1"))
    }
}
