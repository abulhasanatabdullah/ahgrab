package com.abdullah.snapgrab.core

import com.abdullah.snapgrab.data.DownloadEntity
import com.abdullah.snapgrab.data.DownloadStatus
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
class AudioExtractionTest {

    private val source = "content://media/external_primary/video/media/42"

    // ---- the row ----

    @Test
    fun `the selector carries the source and is never a format expression`() {
        val selector = AudioExtraction.selectorFor(source)
        assertTrue(AudioExtraction.isExtraction(selector))
        assertEquals(source, AudioExtraction.sourceOf(selector))
        listOf("bv*+ba/b", "ba/b", "bv*[height<=720]+ba/b[height<=720]", "", null).forEach {
            assertFalse(it.toString(), AudioExtraction.isExtraction(it))
            assertNull(it.toString(), AudioExtraction.sourceOf(it))
        }
        assertNull("a prefix with no uri is no source", AudioExtraction.sourceOf(AudioExtraction.SELECTOR_PREFIX))
    }

    private fun row(status: DownloadStatus, audioOnly: Boolean = false, mediaUri: String? = source) = DownloadEntity(
        url = "https://example.test/v", title = "Video", selector = "bv*+ba/b", audioOnly = audioOnly,
        qualityLabel = "720p", status = status, mediaUri = mediaUri, createdAt = 0,
    )

    @Test
    fun `only a saved video with a file is offered Make MP3`() {
        assertTrue(AudioExtraction.canExtractFrom(row(DownloadStatus.COMPLETED)))
        assertFalse("already audio", AudioExtraction.canExtractFrom(row(DownloadStatus.COMPLETED, audioOnly = true)))
        assertFalse("no file", AudioExtraction.canExtractFrom(row(DownloadStatus.COMPLETED, mediaUri = null)))
        DownloadStatus.entries.filter { it != DownloadStatus.COMPLETED }.forEach {
            assertFalse(it.name, AudioExtraction.canExtractFrom(row(it)))
        }
    }

    // ---- the file name ----

    @Test
    fun `the file is named after the title`() {
        assertEquals("Real Title.mp3", AudioExtraction.fileName("Real Title"))
        assertEquals("বাংলা গান.mp3", AudioExtraction.fileName("বাংলা গান"))
    }

    @Test
    fun `characters a file system refuses are taken out`() {
        assertEquals("AC DC Back In Black.mp3", AudioExtraction.fileName("AC/DC: Back\\In|Black"))
        assertEquals("what now.mp3", AudioExtraction.fileName("what <now>?*\""))
        assertEquals("tab and newline.mp3", AudioExtraction.fileName("tab\tand\nnewline"))
    }

    @Test
    fun `no hidden file and no empty name`() {
        assertEquals("hidden.mp3", AudioExtraction.fileName("..hidden.."))
        assertEquals("audio.mp3", AudioExtraction.fileName("///"))
        assertEquals("audio.mp3", AudioExtraction.fileName("   "))
        assertEquals("Video.mp3", AudioExtraction.fileName("", fallback = "Video"))
    }

    @Test
    fun `a long title is cut to 100 bytes on a character boundary`() {
        val ascii = AudioExtraction.fileName("a".repeat(300))
        assertEquals("a".repeat(100) + ".mp3", ascii)

        // Bengali letters are three bytes each: 33 fit, the 34th would split.
        val bengali = AudioExtraction.fileName("ক".repeat(300))
        assertEquals("ক".repeat(33) + ".mp3", bengali)

        // A four-byte emoji is never cut in half.
        val emoji = AudioExtraction.fileName("a".repeat(98) + "😀😀")
        assertEquals("a".repeat(98) + ".mp3", emoji)
    }

    @Test
    fun `a bengali name is never cut between a consonant and its vowel sign`() {
        // কি is two code points, six bytes: 16 fit in 96 bytes; a 17th কি would need 102.
        // Cut by code point, the name ended on a bare ক (99 bytes), missing its ি.
        assertEquals("কি".repeat(16) + ".mp3", AudioExtraction.fileName("কি".repeat(40)))
    }

    // ---- the command ----

    @Test
    fun `the command takes the first audio stream, tags the title and writes an MP3`() {
        val cmd = AudioExtraction.command("/lib/libffmpeg.so", "/v/in.mp4", null, "/w/out.mp3.part", "My Song")
        assertEquals("/lib/libffmpeg.so", cmd.first())
        assertEquals("file:/v/in.mp4", cmd.after("-i"))
        assertEquals("0:a:0", cmd.after("-map"))
        assertEquals("0", cmd.after("-map_metadata"))
        assertEquals("libmp3lame", cmd.after("-c:a"))
        assertEquals(AudioExtraction.MP3_QUALITY, cmd.after("-q:a"))
        assertEquals("3", cmd.after("-id3v2_version"))
        assertEquals("title=My Song", cmd.after("-metadata"))
        assertEquals(listOf("-f", "mp3", "file:/w/out.mp3.part"), cmd.takeLast(3))
        assertEquals("pipe:1", cmd.after("-progress"))
        assertTrue("never waits on a terminal", "-nostdin" in cmd)
        assertTrue("overwrites its own scratch file", "-y" in cmd)
        assertEquals("no cover input", 1, cmd.count { it == "-i" })
        assertFalse("no picture stream without a cover", "1:v:0" in cmd)
    }

    @Test
    fun `a cover becomes the front cover picture`() {
        val cmd = AudioExtraction.command("ffmpeg", "/v/in.mp4", "/w/cover.jpg", "/w/out.mp3.part", "T")
        assertEquals(listOf("file:/v/in.mp4", "file:/w/cover.jpg"), cmd.allAfter("-i"))
        assertEquals(listOf("0:a:0", "1:v:0"), cmd.allAfter("-map"))
        assertEquals("copy", cmd.after("-c:v"))
        assertEquals("attached_pic", cmd.after("-disposition:v:0"))
        assertEquals(listOf("title=Album cover", "comment=Cover (front)"), cmd.allAfter("-metadata:s:v:0"))
    }

    @Test
    fun `a colon in a path is never read as a protocol, and the title goes in as it is`() {
        val title = "Part 2: live -y \"quoted\""
        val cmd = AudioExtraction.command("ffmpeg", "/v/Part 2: live.mp4", null, "/w/Part 2 live.mp3.part", title)
        assertEquals("file:/v/Part 2: live.mp4", cmd.after("-i"))
        assertEquals("one argument, no shell", "title=$title", cmd.after("-metadata"))
    }

    @Test
    fun `the cover frame is taken a tenth of the way in, seeking before the input`() {
        val cmd = AudioExtraction.coverCommand("ffmpeg", "/v/in: 1.mp4", "/w/cover.jpg", 19_000)
        assertEquals("1.900", cmd.after("-ss"))
        assertTrue("seek before -i, so it jumps", cmd.indexOf("-ss") < cmd.indexOf("-i"))
        assertEquals("file:/v/in: 1.mp4", cmd.after("-i"))
        assertEquals("0:v:0", cmd.after("-map"))
        assertEquals("1", cmd.after("-frames:v"))
        assertEquals("scale='min(${AudioExtraction.COVER_MAX_PX},iw)':-2", cmd.after("-vf"))
        assertEquals("file:/w/cover.jpg", cmd.last())
        assertFalse("an unknown length takes the first frame", "-ss" in AudioExtraction.coverCommand("f", "i", "c", 0))
    }

    private fun List<String>.after(flag: String): String = this[indexOf(flag) + 1]

    private fun List<String>.allAfter(flag: String): List<String> =
        indices.filter { this[it] == flag }.map { this[it + 1] }

    // ---- progress ----

    @Test
    fun `progress comes from ffmpeg's out_time in microseconds`() {
        assertEquals(50, AudioExtraction.progressPercent("out_time_us=30000000", 60_000))
        assertEquals("out_time_ms is microseconds too", 25, AudioExtraction.progressPercent("out_time_ms=15000000", 60_000))
        assertEquals(0, AudioExtraction.progressPercent("out_time_us=0", 60_000))
    }

    @Test
    fun `progress is never 100 before the file is in place, and unknown lines say nothing`() {
        assertEquals(99, AudioExtraction.progressPercent("out_time_us=61000000", 60_000))
        assertNull(AudioExtraction.progressPercent("out_time_us=N/A", 60_000))
        assertNull(AudioExtraction.progressPercent("out_time_us=-9223372036854775807", 60_000))
        assertNull(AudioExtraction.progressPercent("out_time=00:00:30.000000", 60_000))
        assertNull(AudioExtraction.progressPercent("progress=continue", 60_000))
        assertNull("unknown length", AudioExtraction.progressPercent("out_time_us=30000000", 0))
    }

    // ---- space ----

    @Test
    fun `room for the mp3 and the gallery's copy, plus a copy of the source when needed`() {
        val tenMinutes = AudioExtraction.bytesNeeded(600_000)
        assertTrue("at least two 190 kbit/s MP3s", tenMinutes > 2 * 600 * 24_000L)
        assertTrue("well under the size of the video", tenMinutes < 100L * 1024 * 1024)
        assertEquals(tenMinutes + 500, AudioExtraction.bytesNeeded(600_000, copyBytes = 500))
        assertTrue("an unknown length assumes an hour", AudioExtraction.bytesNeeded(0) > AudioExtraction.bytesNeeded(600_000))
    }

    // ---- failures ----

    @Test
    fun `ffmpeg's failures are told apart by its own words`() {
        assertEquals(
            AudioExtraction.Failure.NO_AUDIO,
            AudioExtraction.classify("Stream map '0:a:0' matches no streams.\nTo ignore this, add a trailing '?' to the map."),
        )
        assertEquals(
            AudioExtraction.Failure.NO_AUDIO,
            AudioExtraction.classify("Output file #0 does not contain any stream"),
        )
        assertEquals(
            AudioExtraction.Failure.NO_SPACE,
            AudioExtraction.classify("[mp3 @ 0x7b] Error writing trailer: No space left on device"),
        )
        assertEquals(
            AudioExtraction.Failure.SOURCE_MISSING,
            AudioExtraction.classify("file:/storage/emulated/0/Movies/SnapGrab/x.mp4: No such file or directory"),
        )
        assertEquals(
            AudioExtraction.Failure.FAILED,
            AudioExtraction.classify("Invalid data found when processing input"),
        )
    }

    @Test
    fun `the clue keeps ffmpeg's words but not the phone's file paths`() {
        assertEquals(
            "[file]: Invalid data found when processing input",
            AudioExtraction.clue("x\nfile:/storage/emulated/0/Android/data/com.abdullah.snapgrab/files/work/job_7/Song.mp3.part: Invalid data found when processing input"),
        )
        assertEquals(
            "Error opening input file [file]: Permission denied",
            AudioExtraction.clue("Error opening input file /data/user/0/com.abdullah.snapgrab/cache/x.mp4: Permission denied"),
        )
        assertEquals("Invalid argument", AudioExtraction.clue("Invalid argument"))
    }

    @Test
    fun `the last line of stderr is kept as the clue`() {
        assertEquals("Invalid data found", AudioExtraction.lastLine("first\n  Invalid data found  \n\n"))
        assertNull(AudioExtraction.lastLine(" \n"))
    }
}
