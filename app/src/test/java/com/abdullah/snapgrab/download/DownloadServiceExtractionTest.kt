package com.abdullah.snapgrab.download

import android.Manifest
import android.app.Notification
import android.app.LocaleManager
import android.app.NotificationManager
import android.net.Uri
import android.os.LocaleList
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.StartupTasks
import com.abdullah.snapgrab.core.AudioExtraction
import com.abdullah.snapgrab.core.DownloadPrefs
import com.abdullah.snapgrab.core.FolderProblem
import com.abdullah.snapgrab.core.SaveOutcome
import com.abdullah.snapgrab.core.SavedIn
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * "Make MP3" from a saved video: a row run by the service like a download, with ffmpeg
 * (a [FakeConverter]) in place of yt-dlp, and nothing half-made ever kept.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadServiceExtractionTest {

    private lateinit var h: ServiceHarness

    @Before
    fun start() {
        runBlocking { StartupTasks.await() }
        h = ServiceHarness().create()
    }

    @After
    fun stop() = h.close()

    private fun string(res: Int, vararg args: Any) = h.app.getString(res, *args)

    /** A saved video, and the MP3 job asked of it, running. */
    private fun started(): Pair<Long, FakeConverter.Run> {
        val video = h.row(DownloadStatus.COMPLETED)
        h.makeMp3(video)
        val run = h.converter.awaitStarted()
        return video to run
    }

    @Test
    fun `an mp3 is made from the saved video and saved to Music as a new row`() {
        val (video, run) = started()
        val id = run.processId.toLong()
        assertTrue("a row of its own", id != video)

        val row = h.find(id)
        assertEquals(h.find(video).url, row.url)
        assertEquals("Video", row.title)
        assertTrue(row.audioOnly)
        assertEquals(AudioExtraction.QUALITY_LABEL, row.qualityLabel)
        assertEquals("content://media/old/$video", AudioExtraction.sourceOf(row.selector))
        assertEquals(Uri.parse("content://media/old/$video"), run.job.source)
        assertEquals("the ID3 title is the video's name", "Video", run.job.title)
        assertEquals(h.workDir(id), run.job.workDir)

        run.progress(40)
        h.eventually("progress never reached the row") { h.find(id).progress == 40 }
        assertEquals(string(R.string.status_making_mp3_percent, 40), h.find(id).statusLine)

        run.finish("Video.mp3", "mp3 bytes")
        h.awaitStop()

        val done = h.find(id)
        assertEquals(DownloadStatus.COMPLETED, done.status)
        assertEquals(listOf("Video.mp3" to "mp3 bytes"), h.publisher.exported.toList())
        assertEquals("published as audio, to Music", listOf(true), h.publisher.exportedAsAudio.toList())
        assertFalse("work directory kept after a save", h.workDir(id).exists())
        assertTrue("yt-dlp is never run", h.engine.started.isEmpty())
        assertEquals("the video row is untouched", DownloadStatus.COMPLETED, h.find(video).status)
    }

    @Test
    fun `an mp3 goes to the picked folder like an mp3 download, and the row says where`() {
        h.publisher.savedIn = SavedIn.Chosen("SD card › Music")
        val (_, run) = started()
        val id = run.processId.toLong()
        run.finish("Video.mp3", "mp3 bytes")
        h.awaitStop()

        val row = h.find(id)
        assertEquals(DownloadStatus.COMPLETED, row.status)
        assertEquals("nothing to warn about on the row", "", row.statusLine)
        assertEquals(listOf(true), h.publisher.exportedAsAudio.toList())
    }

    @Test
    fun `an mp3 whose picked folder is gone is saved to Music, and the row says why`() {
        h.publisher.savedIn = SavedIn.DefaultInstead("SD card › Music", FolderProblem.UNREACHABLE)
        val (_, run) = started()
        val id = run.processId.toLong()
        run.finish()
        h.awaitStop()

        assertEquals(DownloadStatus.COMPLETED, h.find(id).status)
        assertEquals(
            string(R.string.status_folder_fallback_missing, "Music/AHGrab", "SD card › Music"),
            h.find(id).statusLine,
        )
    }

    @Test
    fun `an mp3 that fits neither the picked folder nor Music names the folder and why`() {
        h.publisher.notSaved = SaveOutcome.NotSaved("SD card › Music", FolderProblem.WRITE_FAILED)
        val (_, run) = started()
        val id = run.processId.toLong()
        run.finish()
        h.awaitStop()

        assertEquals(DownloadStatus.FAILED, h.find(id).status)
        assertEquals(
            string(R.string.error_mp3_folder_and_default, "SD card › Music", string(R.string.folder_reason_write)),
            h.find(id).errorMessage,
        )
        assertFalse(h.workDir(id).exists())
    }

    @Test
    fun `a save that throws fails the mp3 row instead of crashing the app`() {
        h.publisher.throws = IllegalStateException("UNIQUE constraint failed: files._data")
        val (_, run) = started()
        val id = run.processId.toLong()
        run.finish()
        h.awaitStop()

        assertEquals(DownloadStatus.FAILED, h.find(id).status)
        assertEquals(string(R.string.error_mp3_save), h.find(id).errorMessage)
        assertFalse(h.workDir(id).exists())
    }

    @Test
    fun `a cancelled mp3 leaves no half-made file behind`() {
        val (_, run) = started()
        val id = run.processId.toLong()
        run.write("Video.mp3.part")
        h.eventually("half file never written") { File(h.workDir(id), "Video.mp3.part").exists() }

        h.cancel(id)
        h.awaitStop()

        assertEquals(DownloadStatus.CANCELLED, h.find(id).status)
        assertTrue("ffmpeg was killed by the row id", id.toString() in h.converter.cancels)
        assertFalse("half-made MP3 kept", h.workDir(id).exists())
        assertTrue("nothing reached the gallery", h.publisher.exported.isEmpty())
    }

    @Test
    fun `a paused mp3 keeps nothing either, and Resume makes it again from the start`() {
        val (_, run) = started()
        val id = run.processId.toLong()
        run.write("Video.mp3.part").progress(60)
        h.eventually("progress never reached the row") { h.find(id).progress == 60 }

        h.pause(id)
        h.eventuallyStatus(id, DownloadStatus.PAUSED)
        h.awaitStopRequested()
        assertFalse("half-made MP3 kept on pause", h.workDir(id).exists())

        h.resume(id)
        val again = h.converter.awaitStarted(1)
        assertEquals(id.toString(), again.processId)
        assertTrue("starts with an empty work directory", h.workDir(id).list().orEmpty().isEmpty())
        again.finish()
        h.eventuallyStatus(id, DownloadStatus.COMPLETED)
        assertEquals("still one row for the MP3", 2, h.rows().size)
    }

    @Test
    fun `a piece left by an earlier run is cleared before ffmpeg starts`() {
        val video = h.row(DownloadStatus.COMPLETED)
        h.makeMp3(video)
        val run = h.converter.awaitStarted()
        val id = run.processId.toLong()
        run.fail(AudioExtraction.Failure.FAILED, "boom")
        h.eventuallyStatus(id, DownloadStatus.FAILED)
        h.awaitStopRequested()

        // As if the app had closed mid-run and left a piece behind.
        h.partial(id, "Video.mp3.part")
        h.resume(id)
        val again = h.converter.awaitStarted(1)
        assertTrue(again.job.workDir.list().orEmpty().isEmpty())
        again.finish()
        h.eventuallyStatus(id, DownloadStatus.COMPLETED)
    }

    @Test
    fun `a video with no sound says so, and keeps nothing`() {
        val (_, run) = started()
        val id = run.processId.toLong()
        run.write("Video.mp3.part").fail(AudioExtraction.Failure.NO_AUDIO, "Stream map '0:a:0' matches no streams.")
        h.awaitStop()

        val row = h.find(id)
        assertEquals(DownloadStatus.FAILED, row.status)
        assertEquals(string(R.string.error_mp3_no_audio), row.errorMessage)
        assertFalse(h.workDir(id).exists())
        assertTrue(h.publisher.exported.isEmpty())
    }

    @Test
    fun `a video that was moved or deleted says so`() {
        val (_, run) = started()
        val id = run.processId.toLong()
        run.fail(AudioExtraction.Failure.SOURCE_MISSING)
        h.awaitStop()
        assertEquals(string(R.string.error_mp3_source_missing), h.find(id).errorMessage)
        assertFalse(h.workDir(id).exists())
    }

    @Test
    fun `a full storage says so, and keeps nothing`() {
        val (_, run) = started()
        val id = run.processId.toLong()
        run.write("Video.mp3.part").fail(AudioExtraction.Failure.NO_SPACE, "No space left on device")
        h.awaitStop()
        assertEquals(string(R.string.error_mp3_no_space), h.find(id).errorMessage)
        assertFalse(h.workDir(id).exists())
    }

    @Test
    fun `any other ffmpeg failure keeps its own words`() {
        val (_, run) = started()
        val id = run.processId.toLong()
        run.fail(AudioExtraction.Failure.FAILED, "Invalid data found when processing input")
        h.awaitStop()
        assertEquals(
            string(R.string.error_mp3_failed_detail, "Invalid data found when processing input"),
            h.find(id).errorMessage,
        )
    }

    @Test
    fun `a gallery that refuses the mp3 fails the row without keeping the file`() {
        h.publisher.fails = true
        val (_, run) = started()
        val id = run.processId.toLong()
        run.finish()
        h.awaitStop()
        assertEquals(DownloadStatus.FAILED, h.find(id).status)
        assertEquals(string(R.string.error_mp3_save), h.find(id).errorMessage)
        assertFalse(h.workDir(id).exists())
    }

    @Test
    fun `without the storage permission nothing runs, and the row says what to allow`() {
        h.publisher.needsPermission = true
        val video = h.row(DownloadStatus.COMPLETED)
        h.makeMp3(video)
        h.awaitStop()

        val id = h.rows().first { it.id != video }.id
        assertEquals(DownloadStatus.FAILED, h.find(id).status)
        assertEquals(string(R.string.error_storage_permission), h.find(id).errorMessage)
        assertTrue("ffmpeg never ran", h.converter.started.isEmpty())
    }

    @Test
    fun `a failure's message never carries the phone's file paths`() {
        val (_, run) = started()
        val id = run.processId.toLong()
        run.fail(AudioExtraction.Failure.FAILED, "file:/storage/emulated/0/Android/data/x/files/work/job_$id/V.mp3.part: Invalid argument")
        h.awaitStop()
        assertEquals(string(R.string.error_mp3_failed_detail, "[file]: Invalid argument"), h.find(id).errorMessage)
    }

    @Test
    fun `its progress is written in the language picked for the app, with its digits`() {
        val locales = h.app.getSystemService(LocaleManager::class.java)
        locales.applicationLocales = LocaleList.forLanguageTags("bn")
        try {
            val (_, run) = started()
            val id = run.processId.toLong()
            run.progress(40)
            h.eventually("progress never reached the row") { h.find(id).progress == 40 }
            assertEquals("MP3 বানানো হচ্ছে… ৪০%", h.find(id).statusLine)
            run.finish()
            h.eventuallyStatus(id, DownloadStatus.COMPLETED)
        } finally {
            locales.applicationLocales = LocaleList.getEmptyLocaleList()
        }
    }

    @Test
    fun `retry makes the mp3 again on the same row`() {
        val (_, run) = started()
        val id = run.processId.toLong()
        run.fail(AudioExtraction.Failure.FAILED, "boom")
        h.eventuallyStatus(id, DownloadStatus.FAILED)
        h.awaitStopRequested()

        h.resume(id)
        h.converter.awaitStarted(1).finish()
        h.eventuallyStatus(id, DownloadStatus.COMPLETED)
        assertEquals(2, h.rows().size)
    }

    @Test
    fun `wi-fi only does not hold back an mp3, which uses no network`() {
        DownloadPrefs.setWifiOnly(h.app, true)
        h.setOnWifi(false)
        val (_, run) = started()
        val id = run.processId.toLong()

        // Losing Wi-Fi mid-run pauses downloads, not this.
        h.networkChanged()
        h.runFor(100)
        assertFalse(id.toString() in h.converter.cancels)

        run.finish()
        h.eventuallyStatus(id, DownloadStatus.COMPLETED)
        assertEquals(emptySet<Long>(), DownloadPrefs.waitingForWifi(h.app))
    }

    @Test
    fun `its notification offers Cancel but not Pause`() {
        shadowOf(h.app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val (_, run) = started()
        val id = run.processId.toLong()
        val manager = h.app.getSystemService(NotificationManager::class.java)
        fun notification(): Notification? =
            manager.activeNotifications.singleOrNull { (it.tag == "download" || it.tag == "download-done") && it.id == id.toInt() }?.notification

        h.eventually("no progress notification") { notification() != null }
        assertEquals(
            listOf(string(R.string.action_cancel)),
            notification()!!.actions.map { it.title.toString() },
        )
        run.finish()
        h.eventuallyStatus(id, DownloadStatus.COMPLETED)
    }

    @Test
    fun `the startup sweep never keeps an mp3's leftovers`() = runBlocking {
        val video = h.row(DownloadStatus.COMPLETED)
        val download = h.row(DownloadStatus.PAUSED)
        val mp3 = h.repository.create(
            "https://example.test/v", "Video", AudioExtraction.selectorFor("content://media/old/$video"), true, "MP3",
        )
        h.repository.markPaused(mp3, "paused")
        val keep = h.repository.idsWithPartialFiles()
        assertTrue("a paused download keeps its partial file", download in keep)
        assertFalse("a paused MP3 has nothing worth keeping", mp3 in keep)
    }
}
