package com.abdullah.snapgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * No Robolectric here — the ladder and the size formatter are plain Kotlin, so these run
 * in milliseconds.
 */
class OptionBuilderTest {

    @Test
    fun `the generic ladder ends in audio`() {
        val options = OptionBuilder.generic()

        assertEquals(listOf("1080p", "720p", "480p", "360p", "MP3"), options.map { it.label })
        assertTrue(options.last().audioOnly)
        assertTrue(options.dropLast(1).none { it.audioOnly })
    }

    /**
     * Format *expressions*, never format ids: ids differ per site and per video, and the
     * expression is what makes one picker work everywhere.
     */
    @Test
    fun `every rung asks for a height ceiling with a fallback`() {
        val rung = OptionBuilder.generic().first { it.label == "720p" }

        assertTrue(rung.selector, rung.selector.contains("height<=720"))
        assertTrue(rung.selector, rung.selector.contains("/"))
        assertFalse(rung.selector.contains("height<=1080"))
    }

    @Test
    fun `audio rung asks for best audio only`() {
        val mp3 = OptionBuilder.generic().last()

        assertTrue(mp3.audioOnly)
        assertEquals("ba/b", mp3.selector)
    }

    @Test
    fun `sizes are rendered at a sensible precision`() {
        assertEquals("1.0 KB", OptionBuilder.formatBytes(1024))
        assertEquals("1.0 MB", OptionBuilder.formatBytes(1024L * 1024))
        assertEquals("1.5 MB", OptionBuilder.formatBytes(1024L * 1024 * 3 / 2))
        // Past three digits the decimal is noise.
        assertEquals("150 MB", OptionBuilder.formatBytes(1024L * 1024 * 150))
    }

    @Test
    fun `an unknown size is a dash rather than zero`() {
        assertEquals("—", OptionBuilder.formatBytes(0))
        assertEquals("—", OptionBuilder.formatBytes(-1))
    }

    // --- Upright videos ------------------------------------------------------------------

    /** A video's info as yt-dlp's JSON gives it, video-only formats of the given sizes. */
    private fun info(vararg sizes: Pair<Int, Int>): com.yausername.youtubedl_android.mapper.VideoInfo {
        val formats = sizes.joinToString(",") { (w, h) ->
            """{"format_id":"${w}x$h","vcodec":"avc1","acodec":"none","width":$w,"height":$h}"""
        }
        return com.yausername.youtubedl_android.YoutubeDL.objectMapper.readValue(
            """{"title":"t","formats":[$formats]}""",
            com.yausername.youtubedl_android.mapper.VideoInfo::class.java,
        )
    }

    @Test
    fun `a format's p is its shorter side, either way up`() {
        assertEquals(720, OptionBuilder.shortSide(1280, 720))
        assertEquals(720, OptionBuilder.shortSide(720, 1280))
        assertEquals(1080, OptionBuilder.shortSide(1080, 1080))
        // No width reported: height is all there is.
        assertEquals(480, OptionBuilder.shortSide(0, 480))
    }

    /** The feed video from the bug report: 720p used to fetch 360×640. */
    @Test
    fun `an upright video is offered by its width`() {
        val options = OptionBuilder.build(info(360 to 640, 720 to 1280, 1080 to 1920))

        assertEquals(listOf("1080p", "720p", "480p", "360p", "MP3"), options.map { it.label })
    }

    /** The reel from the bug report: 1440×1800 appeared as "1440p", and that was right. */
    @Test
    fun `an upright video's rungs stop at its width, not its height`() {
        val options = OptionBuilder.build(info(720 to 900, 1080 to 1350, 1440 to 1800))

        assertEquals(listOf("1440p", "1080p", "720p", "480p"), options.dropLast(1).map { it.label })
        // Its height (1800) would have promised 2160p-class rungs had it counted.
        assertFalse(options.any { it.label == "2160p" })
    }

    @Test
    fun `a landscape video is offered by its height, as before`() {
        val options = OptionBuilder.build(info(640 to 360, 1280 to 720, 1920 to 1080))

        assertEquals(listOf("1080p", "720p", "480p", "360p", "MP3"), options.map { it.label })
    }

    /**
     * The selector itself: landscape capped by height, upright by width, then the nearest
     * size above (worst of the sized formats), and the best only when nothing has a size.
     * The order is what matters, since yt-dlp takes the first alternative that matches.
     */
    @Test
    fun `the selector caps the shorter side and never jumps to the biggest file`() {
        val parts = OptionBuilder.videoSelector(720).split("/")

        assertEquals(
            listOf(
                "bv*[height<=720][aspect_ratio>=1]+ba",
                "bv*[width<=720][aspect_ratio<1]+ba",
                "b[height<=720][aspect_ratio>=1]",
                "b[width<=720][aspect_ratio<1]",
                "wv*[aspect_ratio>0]+ba",
                "w[aspect_ratio>0]",
                "bv*+ba",
                "b",
            ),
            parts,
        )
    }

    @Test
    fun `every video rung uses the either-way-up selector`() {
        val built = OptionBuilder.build(info(720 to 1280)).filterNot { it.audioOnly }
        val generic = OptionBuilder.generic().filterNot { it.audioOnly }

        (built + generic).forEach { option ->
            val p = option.label.removeSuffix("p").toInt()
            assertEquals(option.label, OptionBuilder.videoSelector(p), option.selector)
        }
    }
}
