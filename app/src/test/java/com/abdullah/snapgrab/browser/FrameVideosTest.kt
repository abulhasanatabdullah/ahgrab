package com.abdullah.snapgrab.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What a frame's script says is the page's word, never trusted: see [FrameVideos.parse]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FrameVideosTest {

    private fun message(videos: String = "[]", declared: String = "[]", frame: String = "https://p.test/embed") =
        """{"frame":"$frame","videos":$videos,"declared":$declared}"""

    @Test
    fun `a video tag's address is kept whatever it ends in`() {
        val found = FrameVideos.parse(
            message(videos = """[{"sources":["https://cdn.test/stream?id=5"],"started":false,"has":true}]"""),
        )
        assertNotNull(found)
        assertEquals(listOf("https://cdn.test/stream?id=5"), found!!.sources)
        assertTrue(found.hasVideo)
        assertEquals("https://p.test/embed", found.frameUrl)
    }

    @Test
    fun `a blob player is a video with no address`() {
        val found = FrameVideos.parse(message(videos = """[{"sources":[],"started":true,"has":true}]"""))!!
        assertTrue(found.hasVideo)
        assertTrue(found.sources.isEmpty())
    }

    @Test
    fun `an empty video tag is not a video`() {
        val found = FrameVideos.parse(message(videos = """[{"sources":[],"started":false,"has":false}]"""))!!
        assertFalse(found.hasVideo)
    }

    @Test
    fun `chunks, ads and non-web addresses are dropped`() {
        val found = FrameVideos.parse(
            message(
                videos = """[{"sources":["https://x.test/seg-001.ts","https://x.test/ads/clip.mp4",
                    "blob:https://x.test/abc","javascript:alert(1)","file:///etc/passwd","https://x.test/ok.mp4"],
                    "started":false,"has":true}]""",
            ),
        )!!
        assertEquals(listOf("https://x.test/ok.mp4"), found.sources)
    }

    @Test
    fun `a declared address must look like media`() {
        val found = FrameVideos.parse(
            message(declared = """["https://x.test/v.mp4","https://www.youtube.com/embed/abc","https://x.test/page.html"]"""),
        )!!
        assertEquals(listOf("https://x.test/v.mp4"), found.sources)
        assertTrue(found.hasVideo)
    }

    @Test
    fun `a declaration that is not media does not make a video`() {
        val found = FrameVideos.parse(message(declared = """["https://x.test/page.html"]"""))!!
        assertFalse(found.hasVideo)
    }

    @Test
    fun `the same address twice is listed once`() {
        val found = FrameVideos.parse(
            message(videos = """[{"sources":["https://x.test/a.mp4"],"has":true},{"sources":["https://x.test/a.mp4"],"has":true}]"""),
        )!!
        assertEquals(listOf("https://x.test/a.mp4"), found.sources)
    }

    @Test
    fun `malformed or hostile messages are dropped`() {
        assertNull(FrameVideos.parse(null))
        assertNull(FrameVideos.parse(""))
        assertNull(FrameVideos.parse("not json"))
        assertNull(FrameVideos.parse("[1,2,3]"))
        assertNull(FrameVideos.parse("""{"videos":[]}"""))
        assertNull(FrameVideos.parse(message(frame = "javascript:alert(1)")))
        assertNull(FrameVideos.parse(message(frame = "file:///sdcard/x")))
    }

    @Test
    fun `an oversize message is dropped`() {
        val big = "x".repeat(70_000)
        assertNull(FrameVideos.parse(message(declared = """["https://x.test/$big.mp4"]""")))
    }

    @Test
    fun `no more than a dozen sources per video are read`() {
        val many = (1..40).joinToString(",") { "\"https://x.test/v$it.mp4\"" }
        val found = FrameVideos.parse(message(videos = """[{"sources":[$many],"has":true}]"""))!!
        assertEquals(12, found.sources.size)
    }

    @Test
    fun `a late answer from the page before is told apart`() {
        assertTrue(FrameVideos.isFromAnotherPage("https://old.test/a", "https://new.test/b"))
        assertFalse(FrameVideos.isFromAnotherPage("https://new.test/a", "https://new.test/b"))
        // A single-page app moves on without a new page.
        assertFalse(FrameVideos.isFromAnotherPage("https://new.test/watch?v=1", "https://new.test/watch?v=2"))
        assertFalse(FrameVideos.isFromAnotherPage("https://new.test/a", ""))
    }
}
