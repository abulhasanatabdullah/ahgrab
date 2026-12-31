package com.abdullah.snapgrab.core

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Plain file work, so no Robolectric. */
class MediaExporterTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `a free name is used as it is`() {
        val dir = folder.root
        assertEquals("clip.mp4", MediaExporter.uniqueTarget(dir, "clip.mp4").name)
    }

    /**
     * The Android 8-9 export used to copy with overwrite = true, so a second video with
     * the same title silently replaced the first one in the gallery.
     */
    @Test
    fun `a taken name gets a numbered suffix instead of overwriting`() {
        val dir = folder.root
        dir.resolve("clip.mp4").writeText("first")
        dir.resolve("clip (1).mp4").writeText("second")

        assertEquals("clip (2).mp4", MediaExporter.uniqueTarget(dir, "clip.mp4").name)
        assertEquals("first", dir.resolve("clip.mp4").readText())
    }

    @Test
    fun `only the last dot separates the extension`() {
        val dir = folder.root
        dir.resolve("Live at 9.30.mp3").writeText("x")

        assertEquals("Live at 9.30 (1).mp3", MediaExporter.uniqueTarget(dir, "Live at 9.30.mp3").name)
    }

    @Test
    fun `a name without an extension still gets a suffix`() {
        val dir = folder.root
        dir.resolve("clip").writeText("x")

        assertEquals("clip (1)", MediaExporter.uniqueTarget(dir, "clip").name)
    }
}
