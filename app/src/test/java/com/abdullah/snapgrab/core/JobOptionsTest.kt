package com.abdullah.snapgrab.core

import com.abdullah.snapgrab.core.JobOptions.SubtitleOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure option building and output reading, so plain JUnit. */
class JobOptionsTest {

    @Test
    fun `no speed limit keeps parallel fragments and sets no rate`() {
        val options = JobOptions.transferOptions(0)
        assertEquals(listOf("--concurrent-fragments" to "8"), options)
    }

    /** yt-dlp's K is KiB, which is what Settings stores. */
    @Test
    fun `a speed limit becomes --limit-rate and one fragment at a time`() {
        val options = JobOptions.transferOptions(512).toMap()
        assertEquals("512K", options["--limit-rate"])
        // Parallel fragments would each get the rate and multiply it.
        assertEquals("1", options["--concurrent-fragments"])
    }

    @Test
    fun `subtitles are only for video`() {
        assertTrue(JobOptions.wantsSubtitles(subtitlesSetting = true, audioOnly = false))
        assertFalse(JobOptions.wantsSubtitles(subtitlesSetting = true, audioOnly = true))
        assertFalse(JobOptions.wantsSubtitles(subtitlesSetting = false, audioOnly = false))
    }

    /** The whole point of --ignore-errors: a subtitle failure must not fail the video. */
    @Test
    fun `subtitle options embed them and keep a subtitle failure from failing the job`() {
        val names = JobOptions.subtitleOptions().map { it.first }
        assertTrue("--write-subs" in names)
        assertTrue("--embed-subs" in names)
        assertTrue("--ignore-errors" in names)
        assertEquals("all,-live_chat", JobOptions.subtitleOptions().toMap()["--sub-langs"])
    }

    @Test
    fun `subtitle outcome is read from yt-dlp's output`() {
        assertEquals(
            SubtitleOutcome.NOT_REQUESTED,
            JobOptions.subtitleOutcome(requested = false, stdout = "", stderr = ""),
        )
        assertEquals(
            SubtitleOutcome.EMBEDDED,
            JobOptions.subtitleOutcome(
                requested = true,
                stdout = "[EmbedSubtitle] Embedding subtitles in \"/x/Clip.mp4\"",
                stderr = "",
            ),
        )
        assertEquals(
            SubtitleOutcome.NONE_AVAILABLE,
            JobOptions.subtitleOutcome(
                requested = true,
                stdout = "[info] There are no subtitles for the requested languages",
                stderr = "",
            ),
        )
        // The 429 that used to fail whole downloads, now only a warning.
        assertEquals(
            SubtitleOutcome.FAILED,
            JobOptions.subtitleOutcome(
                requested = true,
                stdout = "",
                stderr = "WARNING: Unable to download video subtitles for 'en': HTTP Error 429: Too Many Requests",
            ),
        )
    }

    @Test
    fun `asked for but silently not embedded counts as failed, not as none`() {
        assertEquals(
            SubtitleOutcome.FAILED,
            JobOptions.subtitleOutcome(requested = true, stdout = "[download] 100%", stderr = ""),
        )
    }

    @Test
    fun `separate video and audio streams left behind mean the merge failed`() {
        assertTrue(JobOptions.hasUnmergedStreams(listOf("Clip.f137.mp4", "Clip.f140.m4a")))
        assertTrue(JobOptions.hasUnmergedStreams(listOf("Clip.fhls-720.mp4", "Clip.fhls-audio.mp4")))
    }

    @Test
    fun `a merged file, or a title that only looks like a format id, is not flagged`() {
        assertFalse(JobOptions.hasUnmergedStreams(listOf("Clip.mp4")))
        assertFalse(JobOptions.hasUnmergedStreams(listOf("My.film.mp4")))
        assertFalse(JobOptions.hasUnmergedStreams(listOf("Clip.mp4", "Clip.f140.m4a.part")))
        assertFalse(JobOptions.hasUnmergedStreams(emptyList()))
    }

    @Test
    fun `subtitle files whose language code starts with f are not streams`() {
        // A TED talk with subtitles on: merged video plus many languages, e.g. French,
        // Persian, Finnish, Filipino. None of these is a format id.
        assertFalse(
            JobOptions.hasUnmergedStreams(
                listOf(
                    "Talk.mp4", "Talk.fr.vtt", "Talk.fa.vtt", "Talk.fi.vtt",
                    "Talk.fil.srt", "Talk.fr-CA.ass", "Talk.fo.VTT",
                ),
            ),
        )
    }

    @Test
    fun `streams left behind are still caught when subtitles sit next to them`() {
        assertTrue(
            JobOptions.hasUnmergedStreams(
                listOf("Talk.f137.mp4", "Talk.f140.m4a", "Talk.fr.vtt", "Talk.fa.vtt"),
            ),
        )
        assertTrue(JobOptions.hasUnmergedStreams(listOf("Talk.f123.webm", "Talk.f251.webm", "Talk.fi.srt")))
    }
}
