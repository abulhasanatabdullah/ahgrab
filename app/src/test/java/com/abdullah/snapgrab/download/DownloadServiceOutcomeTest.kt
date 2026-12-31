package com.abdullah.snapgrab.download

import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.StartupTasks
import com.abdullah.snapgrab.core.DownloadError
import com.abdullah.snapgrab.core.DownloadPrefs
import com.abdullah.snapgrab.data.DownloadStatus
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Characterization: how one job ends — saved, failed, or failed in a way that keeps its
 * bytes for Retry. Written against the service as it was before the refactor, so any
 * change here is a change in behaviour.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadServiceOutcomeTest {

    private lateinit var h: ServiceHarness

    @Before
    fun start() {
        runBlocking { StartupTasks.await() }
        h = ServiceHarness().create()
    }

    @After
    fun stop() = h.close()

    private fun string(res: Int) = h.app.getString(res)

    @Test
    fun `a finished download is published and its work directory goes`() {
        h.download(title = "Queued title")
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()

        run.progress(42f)
        h.eventually("progress never reached the row") { h.find(id).progress == 42 }
        assertEquals(DownloadStatus.RUNNING, h.find(id).status)

        run.write("Real Title.mp4", "film").exit()
        h.awaitStop()

        val row = h.find(id)
        assertEquals(DownloadStatus.COMPLETED, row.status)
        assertEquals("content://media/external/video/media/1", row.mediaUri)
        assertEquals("yt-dlp's name for the file replaces the queued title", "Real Title", row.title)
        assertEquals(100, row.progress)
        assertEquals(listOf("Real Title.mp4" to "film"), h.publisher.exported.toList())
        assertFalse("work directory kept after a save", h.workDir(id).exists())
    }

    @Test
    fun `a failed export keeps the finished file for Retry`() {
        h.publisher.fails = true
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Clip.mp4", "film").exit()
        h.awaitStop()

        val row = h.find(id)
        assertEquals(DownloadStatus.FAILED, row.status)
        assertEquals(string(R.string.error_save), row.errorMessage)
        assertEquals("film", File(h.workDir(id), "Clip.mp4").readText())
    }

    /**
     * MediaStore threw `UNIQUE constraint failed` while publishing on a phone with a stale
     * row; uncaught, it crashed the app. The harness fails the test on any uncaught throw.
     */
    @Test
    fun `a save that throws fails the row and keeps the file, without crashing`() {
        h.publisher.throws = android.database.sqlite.SQLiteConstraintException("UNIQUE constraint failed: files._data")
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Clip.mp4", "film").exit()
        h.awaitStop()

        val row = h.find(id)
        assertEquals(DownloadStatus.FAILED, row.status)
        assertEquals(string(R.string.error_save), row.errorMessage)
        assertEquals("film", File(h.workDir(id), "Clip.mp4").readText())
    }

    @Test
    fun `missing storage permission fails before saving and keeps the file`() {
        h.publisher.needsPermission = true
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Clip.mp4").exit()
        h.awaitStop()

        assertEquals(string(R.string.error_storage_permission), h.find(id).errorMessage)
        assertTrue(h.publisher.exported.isEmpty())
        assertTrue(File(h.workDir(id), "Clip.mp4").exists())
    }

    /** Resume leaves older streams behind; sidecars can be written after the video. */
    @Test
    fun `the newest real file is published, not a leftover stream or a sidecar`() {
        val id = h.row(DownloadStatus.FAILED)
        File(h.workDir(id).apply { mkdirs() }, "Clip.f137.mp4").apply {
            writeText("a much larger stale video-only stream")
            setLastModified(System.currentTimeMillis() - 60_000)
        }
        h.resume(id)
        h.engine.awaitRun(id)
            .write("Clip.mp4", "film")
            .write("Clip.en.vtt", "subtitles")
            .write("Clip.webp", "thumbnail")
            .write("Clip.mp4.part", "")
            .exit()
        h.awaitStop()

        assertEquals(listOf("Clip.mp4" to "film"), h.publisher.exported.toList())
    }

    @Test
    fun `a failing process fails the row and keeps the partial file`() {
        val message = "ERROR: unable to download video data: HTTP Error 404: Not Found"
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Clip.mp4.part").fail(message)
        h.awaitStop()

        val row = h.find(id)
        assertEquals(DownloadStatus.FAILED, row.status)
        assertEquals(DownloadError.describe(h.app, message), row.errorMessage)
        assertTrue("partial file thrown away on a failure", File(h.workDir(id), "Clip.mp4.part").exists())
    }

    @Test
    fun `an engine that cannot start fails the row without running anything`() {
        h.engine.ready = Result.failure(IllegalStateException("no python"))
        h.download()
        h.awaitStop()

        val row = h.rows().single()
        assertEquals(DownloadStatus.FAILED, row.status)
        assertEquals(string(R.string.error_engine), row.errorMessage)
        assertTrue(h.engine.started.isEmpty())
    }

    @Test
    fun `no file and no reason reads as no file`() {
        h.download()
        val run = h.engine.awaitStarted()
        run.exit(err = "WARNING: something minor")
        h.awaitStop()

        assertEquals(string(R.string.error_no_file), h.find(run.processId.toLong()).errorMessage)
    }

    /**
     * Subtitles add `--ignore-errors`, which lets a failed merge exit 0 with the two
     * streams side by side. That must still be a failure, streams kept for Retry.
     */
    @Test
    fun `with --ignore-errors a failed merge is still a failure`() {
        DownloadPrefs.setSubtitles(h.app, true)
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        assertTrue(run.command.contains("--ignore-errors"))

        run.write("Clip.f137.mp4", "video").write("Clip.f140.m4a", "audio").exit()
        h.awaitStop()

        val row = h.find(id)
        assertEquals(DownloadStatus.FAILED, row.status)
        assertEquals(string(R.string.error_convert_failed), row.errorMessage)
        assertTrue(h.publisher.exported.isEmpty())
        assertTrue(File(h.workDir(id), "Clip.f137.mp4").exists())
        assertTrue(File(h.workDir(id), "Clip.f140.m4a").exists())
    }

    @Test
    fun `with --ignore-errors yt-dlp's own error is reported when no file came out`() {
        DownloadPrefs.setSubtitles(h.app, true)
        val err = "ERROR: [youtube] abc: Video unavailable"
        h.download()
        val run = h.engine.awaitStarted()
        run.exit(err = err)
        h.awaitStop()

        assertEquals(DownloadError.describe(h.app, err), h.find(run.processId.toLong()).errorMessage)
    }

    @Test
    fun `subtitles that could not be fetched are noted on the saved row`() {
        DownloadPrefs.setSubtitles(h.app, true)
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Clip.mp4").exit(err = "WARNING: Unable to download video subtitles for 'en': HTTP Error 429")
        h.awaitStop()

        val row = h.find(id)
        assertEquals(DownloadStatus.COMPLETED, row.status)
        assertEquals(string(R.string.status_subs_failed), row.statusLine)
    }

    @Test
    fun `audio-only extracts mp3 and never asks for subtitles`() {
        DownloadPrefs.setSubtitles(h.app, true)
        h.download(audioOnly = true)
        val run = h.engine.awaitStarted()
        val command = run.command
        assertTrue(command.contains("-x"))
        assertFalse(command.contains("--ignore-errors"))
        assertFalse(command.contains("--write-subs"))
        assertTrue("warnings are off when subtitles are not read back", command.contains("--no-warnings"))
        run.write("Song.mp3").exit()
        h.awaitStop()
        assertEquals(DownloadStatus.COMPLETED, h.find(run.processId.toLong()).status)
    }
}
