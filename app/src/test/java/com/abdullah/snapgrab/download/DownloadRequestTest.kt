package com.abdullah.snapgrab.download

import com.abdullah.snapgrab.core.YtDlp
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Which yt-dlp option goes in when. Pure, so plain JUnit. */
class DownloadRequestTest {

    private val workDir = File("work", "job_7")

    private fun spec(
        audioOnly: Boolean = false,
        speedLimitKib: Int = 0,
        wantsSubtitles: Boolean = false,
        headers: Map<String, String> = emptyMap(),
        cookieFile: File? = null,
    ) = DownloadSpec(
        url = URL,
        selector = "bv*[height<=720]+ba/b",
        audioOnly = audioOnly,
        workDir = workDir,
        speedLimitKib = speedLimitKib,
        wantsSubtitles = wantsSubtitles,
        headers = headers,
        cookieFile = cookieFile,
    )

    private fun build(spec: DownloadSpec): YoutubeDLRequest = DownloadRequest.build(spec)

    private fun YoutubeDLRequest.has(option: String) = buildCommand().contains(option)

    @Test
    fun `every download resumes into its own work directory with the row's format expression`() {
        val request = build(spec())
        assertTrue(request.has("--no-playlist"))
        assertTrue("a post with many videos gives one", request.has("--playlist-items"))
        assertTrue("--continue is what resumes a partial file", request.has("--continue"))
        assertTrue("--no-mtime keeps the newest-file pick meaningful", request.has("--no-mtime"))
        assertEquals("bv*[height<=720]+ba/b", request.getOption("-f"))
        assertEquals(File(workDir, "%(title).100B.%(ext)s").absolutePath, request.getOption("-o"))
        assertEquals("10", request.getOption("--retries"))
        assertEquals("10", request.getOption("--fragment-retries"))
        assertEquals("30", request.getOption("--socket-timeout"))
        assertTrue(request.has("--embed-metadata"))
        assertEquals("the URL comes last", URL, request.buildCommand().last())
    }

    @Test
    fun `a missing fragment fails the download instead of leaving a hole`() {
        listOf(spec(), spec(audioOnly = true), spec(speedLimitKib = 500), spec(wantsSubtitles = true))
            .forEach { assertTrue(build(it).has("--abort-on-unavailable-fragments")) }
    }

    @Test
    fun `a video is merged to mp4 with chapters`() {
        val request = build(spec())
        assertEquals("mp4", request.getOption("--merge-output-format"))
        assertTrue(request.has("--embed-chapters"))
        assertFalse(request.has("-x"))
        assertFalse(request.has("--embed-thumbnail"))
    }

    /** ID3 cannot carry webp; without the conversion the track silently gets no art. */
    @Test
    fun `audio is extracted to mp3 with cover art converted to jpg`() {
        val request = build(spec(audioOnly = true))
        assertTrue(request.has("-x"))
        assertEquals("mp3", request.getOption("--audio-format"))
        assertTrue(request.has("--embed-thumbnail"))
        assertEquals("jpg", request.getOption("--convert-thumbnails"))
        assertFalse(request.has("--merge-output-format"))
        assertFalse(request.has("--embed-chapters"))
    }

    @Test
    fun `without subtitles warnings are off and errors are not ignored`() {
        val request = build(spec())
        assertTrue(request.has("--no-warnings"))
        assertFalse(request.has("--write-subs"))
        assertFalse("--ignore-errors swallows real failures", request.has("--ignore-errors"))
    }

    /** Warnings stay on, because that is how the subtitle outcome is read back. */
    @Test
    fun `subtitles are fetched, embedded and kept from failing the video`() {
        val request = build(spec(wantsSubtitles = true))
        assertTrue(request.has("--write-subs"))
        assertEquals("all,-live_chat", request.getOption("--sub-langs"))
        assertTrue(request.has("--embed-subs"))
        assertTrue(request.has("--ignore-errors"))
        assertFalse(request.has("--no-warnings"))
    }

    /** The service never asks for this (JobOptions.wantsSubtitles), but the builder holds anyway. */
    @Test
    fun `audio never gets subtitle options`() {
        val request = build(spec(audioOnly = true, wantsSubtitles = true))
        assertFalse(request.has("--write-subs"))
        assertFalse(request.has("--ignore-errors"))
    }

    @Test
    fun `unlimited downloads fetch fragments in parallel`() {
        val request = build(spec())
        assertEquals("8", request.getOption("--concurrent-fragments"))
        assertFalse(request.has("--limit-rate"))
    }

    /** One fragment at a time, so parallel fragments cannot multiply the limit. */
    @Test
    fun `a speed limit is the total`() {
        val request = build(spec(speedLimitKib = 512))
        assertEquals("512K", request.getOption("--limit-rate"))
        assertEquals("1", request.getOption("--concurrent-fragments"))
    }

    @Test
    fun `captured headers are replayed`() {
        val request = build(
            spec(
                headers = mapOf(
                    "Referer" to "https://page.test/",
                    "User-Agent" to "UA/1",
                    "Origin" to "https://page.test",
                    "Accept-Language" to "bn",
                ),
            ),
        )
        assertEquals("https://page.test/", request.getOption("--referer"))
        assertEquals("UA/1", request.getOption("--user-agent"))
        assertEquals(
            listOf("Origin:https://page.test", "Accept-Language:bn"),
            request.getArguments("--add-header"),
        )
    }

    @Test
    fun `no headers adds no header options`() {
        val request = build(spec())
        assertNull(request.getOption("--referer"))
        assertNull(request.getOption("--user-agent"))
        assertFalse(request.has("--add-header"))
    }

    @Test
    fun `the browser's cookie snapshot is handed over when there is one`() {
        val cookies = File("cookies", "example.test.txt")
        assertEquals(cookies.absolutePath, build(spec(cookieFile = cookies)).getOption("--cookies"))
        assertFalse(build(spec()).has("--cookies"))
    }

    /** The bundled aria2c cannot start; wiring it up fails every download. */
    @Test
    fun `no external downloader is ever asked for`() {
        listOf(spec(), spec(audioOnly = true), spec(speedLimitKib = 256, wantsSubtitles = true)).forEach {
            assertFalse(build(it).has("--downloader"))
        }
    }

    /** A Facebook video's own address is titled "Facebook"; the page's title is given instead. */
    @Test
    fun `a given title is set before the file is named`() {
        val request = build(spec().copy(title = "লোকটা ভালো লোক"))

        assertEquals("লোকটা ভালো লোক:%(title)s", request.getOption("--parse-metadata"))
    }

    @Test
    fun `without a given title yt-dlp names the file`() {
        assertFalse(build(spec()).has("--parse-metadata"))
    }

    /** Checked against yt-dlp: this sets title and file name to `a: 100% b | c`. */
    @Test
    fun `colons and percent signs in a title are escaped for yt-dlp`() {
        assertEquals("a\\: 100%% b | c:%(title)s", DownloadRequest.titleOverride("a: 100% b | c"))
    }

    @Test
    fun `a title yt-dlp would misread is not given`() {
        assertEquals("line one line two:%(title)s", DownloadRequest.titleOverride(" line one\nline two "))
        assertNull("a bare ASCII word reads as a field name", DownloadRequest.titleOverride("Facebook"))
        assertNull(DownloadRequest.titleOverride("  "))
        assertNull(DownloadRequest.titleOverride(null))
    }

    /**
     * youtubedl-android puts the link straight after the options. Without the end-of-options
     * marker, a "link" that starts with `-` (a web page can hand one over) is read by yt-dlp
     * as one more option.
     */
    @Test
    fun `the link comes after an end-of-options marker, last`() {
        listOf(spec(), spec(audioOnly = true), spec(wantsSubtitles = true, speedLimitKib = 64)).forEach {
            val command = build(it).buildCommand()
            assertEquals(listOf("--", URL), command.takeLast(2))
            assertEquals(1, command.count { arg -> arg == "--" })
        }
    }

    @Test
    fun `a link that looks like an option is still only a link`() {
        val hostile = "--not-a-link=x.m3u8"
        val command = build(spec().copy(url = hostile)).buildCommand()
        assertEquals(listOf("--", hostile), command.takeLast(2))
        assertFalse(command.dropLast(1).contains(hostile))
    }

    /** The resolves (picker, playlist, Facebook lookup) build their requests the same way. */
    @Test
    fun `every request ends its options before the link`() {
        val command = YtDlp.requestFor("-x").apply { addOption("--dump-json") }.buildCommand()
        assertEquals(listOf("--dump-json", "--", "-x"), command)
    }

    private companion object {
        const val URL = "https://example.test/watch?v=abc"
    }
}
