package com.abdullah.snapgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaylistSupportTest {

    @Test
    fun `pure collection urls open the batch picker`() {
        assertTrue(PlaylistSupport.isPlaylistUrl("https://www.youtube.com/playlist?list=PL123"))
        assertTrue(PlaylistSupport.isPlaylistUrl("https://www.youtube.com/@BlenderOfficial/videos"))
        assertTrue(PlaylistSupport.isPlaylistUrl("https://www.youtube.com/channel/UC123"))
        assertTrue(PlaylistSupport.isPlaylistUrl("https://soundcloud.com/artist/sets/an-album"))
    }

    /**
     * Deliberate: the user tapped share on *one* video that happens to sit in a playlist.
     * Silently queueing the other two hundred would be hostile.
     */
    @Test
    fun `a video that merely belongs to a playlist stays a single download`() {
        assertFalse(PlaylistSupport.isPlaylistUrl("https://www.youtube.com/watch?v=abc&list=PL123"))
        assertFalse(PlaylistSupport.isPlaylistUrl("https://www.youtube.com/watch?v=abc"))
        assertFalse(PlaylistSupport.isPlaylistUrl("https://youtu.be/abc"))
    }

    @Test
    fun `parses titles, durations and absolute urls`() {
        val info = PlaylistSupport.parse(
            """
            {
              "title": "Blender - Videos",
              "extractor_key": "YoutubeTab",
              "entries": [
                { "url": "https://www.dailymotion.com/video/x1", "title": "First", "duration": 110 },
                { "url": "https://www.dailymotion.com/video/x2", "title": "Second" }
              ]
            }
            """.trimIndent()
        )

        assertEquals("Blender - Videos", info.title)
        assertEquals(listOf("First", "Second"), info.entries.map { it.title })
        assertEquals(110, info.entries[0].durationSeconds)
        assertNull(info.entries[1].durationSeconds)
        assertFalse(info.truncated)
    }

    /** Flat YouTube listings hand back a bare video id rather than a URL. */
    @Test
    fun `a bare youtube id is expanded into a watch url`() {
        val info = PlaylistSupport.parse(
            """
            {
              "title": "Channel",
              "extractor_key": "YoutubeTab",
              "entries": [ { "id": "aqz-KE-bpKQ", "url": "aqz-KE-bpKQ", "title": "Clip" } ]
            }
            """.trimIndent()
        )

        assertEquals("https://www.youtube.com/watch?v=aqz-KE-bpKQ", info.entries.single().url)
    }

    @Test
    fun `an entry with no usable url is skipped rather than crashing the sheet`() {
        val info = PlaylistSupport.parse(
            """
            {
              "title": "Mixed",
              "extractor_key": "Generic",
              "entries": [
                { "title": "no url here" },
                { "url": "https://x.test/video.mp4", "title": "Good one" }
              ]
            }
            """.trimIndent()
        )

        assertEquals(listOf("Good one"), info.entries.map { it.title })
    }

    @Test
    fun `a listing with no entries yields none`() {
        val info = PlaylistSupport.parse("""{ "title": "Empty", "entries": [] }""")

        assertTrue(info.entries.isEmpty())
        assertEquals("Empty", info.title)
    }

    @Test
    fun `an untitled listing still gets a name`() {
        val info = PlaylistSupport.parse("""{ "entries": [] }""")

        assertTrue(info.title.isNotBlank())
    }

    /** yt-dlp writes `null` for a title it could not read; Android turns that into "null". */
    @Test
    fun `a null title falls back instead of reading as the word null`() {
        val info = PlaylistSupport.parse(
            """
            {
              "title": null,
              "uploader": "Someone",
              "extractor_key": "YoutubeTab",
              "entries": [
                { "url": "https://www.youtube.com/watch?v=abc", "title": null },
                { "url": null, "webpage_url": null, "id": "def", "title": "Second" }
              ]
            }
            """
        )

        assertEquals("Someone", info.title)
        assertEquals("https://www.youtube.com/watch?v=abc", info.entries[0].title)
        assertEquals("https://www.youtube.com/watch?v=def", info.entries[1].url)
    }

    @Test
    fun `a video that is in a playlist twice is listed once`() {
        val info = PlaylistSupport.parse(
            """{"title":"t","entries":[
                {"url":"https://x.test/a","title":"A"},
                {"url":"https://x.test/a","title":"A"},
                {"url":"https://x.test/b","title":"B"}]}""",
        )
        assertEquals(listOf("https://x.test/a", "https://x.test/b"), info.entries.map { it.url })
    }
}
