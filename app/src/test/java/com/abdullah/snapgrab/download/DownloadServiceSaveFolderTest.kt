package com.abdullah.snapgrab.download

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.StartupTasks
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * What the user is told about where a finished file went: the picked folder by name, or —
 * when that folder could not be used — the default folder, why, and what to do. The
 * routing itself is [com.abdullah.snapgrab.core.SaveRouter]'s (see `SaveRouterTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadServiceSaveFolderTest {

    private lateinit var h: ServiceHarness

    @Before
    fun start() {
        runBlocking { StartupTasks.await() }
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        h = ServiceHarness().create()
    }

    @After
    fun stop() = h.close()

    private fun string(res: Int, vararg args: Any) = h.app.getString(res, *args)

    private fun notificationText(id: Long): String? =
        h.app.getSystemService(NotificationManager::class.java).activeNotifications
            .singleOrNull { (it.tag == "download" || it.tag == "download-done") && it.id == id.toInt() }
            ?.notification?.extras?.getString(Notification.EXTRA_TEXT)

    private fun finishOne(audioOnly: Boolean = false, file: String = "Clip.mp4", err: String = ""): Long {
        h.download(audioOnly = audioOnly)
        val run = h.engine.awaitStarted()
        run.write(file).exit(err = err)
        h.awaitStop()
        return run.processId.toLong()
    }

    @Test
    fun `a file saved in the picked folder names that folder`() {
        h.publisher.savedIn = SavedIn.Chosen("SD card › Movies")
        val id = finishOne()

        val row = h.find(id)
        assertEquals(DownloadStatus.COMPLETED, row.status)
        assertEquals("nothing to warn about on the row", "", row.statusLine)
        assertEquals(string(R.string.status_saved_to, "SD card › Movies"), notificationText(id))
        assertFalse("work directory kept after a save", h.workDir(id).exists())
    }

    @Test
    fun `a folder that is gone is said on the row, with where the file went instead`() {
        h.publisher.savedIn = SavedIn.DefaultInstead("SD card › Movies", FolderProblem.UNREACHABLE)
        val id = finishOne()

        val expected = string(R.string.status_folder_fallback_missing, "Movies/AHGrab", "SD card › Movies")
        val row = h.find(id)
        assertEquals(DownloadStatus.COMPLETED, row.status)
        assertEquals(expected, row.statusLine)
        assertEquals("the note already says where it went", expected, notificationText(id))
        assertFalse("a fallback save is a save: the work directory goes", h.workDir(id).exists())
    }

    @Test
    fun `a lost grant sends the user back to Settings, and an MP3 names the music folder`() {
        h.publisher.savedIn = SavedIn.DefaultInstead("Phone storage › Download", FolderProblem.PERMISSION_LOST)
        val id = finishOne(audioOnly = true, file = "Song.mp3")

        assertEquals(
            string(R.string.status_folder_fallback_permission, "Music/AHGrab", "Phone storage › Download"),
            h.find(id).statusLine,
        )
    }

    @Test
    fun `a file too big for the SD card says so`() {
        h.publisher.savedIn = SavedIn.DefaultInstead("SD card", FolderProblem.TOO_LARGE)
        val id = finishOne()
        assertEquals(
            string(R.string.status_folder_fallback_too_large, "Movies/AHGrab", "SD card"),
            h.find(id).statusLine,
        )
    }

    @Test
    fun `a failed folder with no storage access on Android 8-9 names both things to fix and keeps the file`() {
        h.publisher.notSaved = SaveOutcome.NotSaved("SD card", FolderProblem.TOO_LARGE, needsStoragePermission = true)
        val id = finishOne()

        val row = h.find(id)
        assertEquals(DownloadStatus.FAILED, row.status)
        assertEquals(
            string(R.string.error_folder_needs_permission, "SD card", string(R.string.folder_reason_too_large)),
            row.errorMessage,
        )
        assertTrue("kept for Retry", File(h.workDir(id), "Clip.mp4").exists())
    }

    @Test
    fun `a failed folder and a failed gallery are both named, and the file is kept`() {
        h.publisher.notSaved = SaveOutcome.NotSaved("SD card", FolderProblem.UNREACHABLE)
        val id = finishOne()

        assertEquals(
            string(R.string.error_folder_and_default, "SD card", string(R.string.folder_reason_missing)),
            h.find(id).errorMessage,
        )
        assertTrue("kept for Retry", File(h.workDir(id), "Clip.mp4").exists())
    }

    @Test
    fun `with no folder involved a failed save reads as before`() {
        h.publisher.notSaved = SaveOutcome.NotSaved(needsStoragePermission = true)
        assertEquals(string(R.string.error_storage_permission), h.find(finishOne()).errorMessage)
    }

    @Test
    fun `a full folder and failed subtitles are both noted`() {
        DownloadPrefs.setSubtitles(h.app, true)
        h.publisher.savedIn = SavedIn.DefaultInstead("SD card", FolderProblem.WRITE_FAILED)
        val id = finishOne(err = "WARNING: Unable to download video subtitles for 'en': HTTP Error 429")

        val folder = string(R.string.status_folder_fallback_write, "Movies/AHGrab", "SD card")
        val subtitles = string(R.string.status_subs_failed)
        assertEquals("$folder · $subtitles", h.find(id).statusLine)
        assertEquals("$folder · $subtitles", notificationText(id))
    }
}
