package com.abdullah.snapgrab.download

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.SnapGrabApp
import com.abdullah.snapgrab.StartupTasks
import com.abdullah.snapgrab.data.DownloadStatus
import com.abdullah.snapgrab.ui.ACTION_OPEN_DOWNLOADS
import com.abdullah.snapgrab.ui.MainActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Characterization: the notifications a job posts — tag, id, channel, buttons and where
 * a tap goes — and that a denied POST_NOTIFICATIONS costs only the progress UI.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadServiceNotificationTest {

    private lateinit var h: ServiceHarness

    @Before
    fun start() {
        runBlocking { StartupTasks.await() }
        h = ServiceHarness()
    }

    @After
    fun stop() = h.close()

    private val manager get() = h.app.getSystemService(NotificationManager::class.java)

    private fun grant() = shadowOf(h.app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    /** The row's own notification: tag "download", id = row id, never the foreground id. */
    private fun forRow(id: Long): Notification? =
        manager.activeNotifications.singleOrNull { (it.tag == "download" || it.tag == "download-done") && it.id == id.toInt() }?.notification

    private fun string(res: Int, vararg args: Any) = h.app.getString(res, *args)

    @Test
    fun `the service runs in the foreground under its own id, before anything else`() {
        h.create()
        assertEquals(1, h.shadow.lastForegroundNotificationId)
        val foreground = h.shadow.lastForegroundNotification
        assertEquals(SnapGrabApp.CHANNEL_PROGRESS, foreground.channelId)
        assertEquals(string(R.string.app_name), foreground.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(string(R.string.status_preparing), foreground.extras.getString(Notification.EXTRA_TEXT))
        assertTrue(foreground.flags and Notification.FLAG_ONGOING_EVENT != 0)
    }

    @Test
    fun `a running job shows its progress with Pause and Cancel buttons for that row`() {
        grant()
        h.create()
        h.download(title = "Clip")
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.progress(42f, "[download]  42.0% of 10.00MiB at 1.00MiB/s")
        h.eventually("no progress notification") {
            forRow(id)?.extras?.getInt(Notification.EXTRA_PROGRESS) == 42
        }

        val notification = forRow(id)!!
        assertEquals(SnapGrabApp.CHANNEL_PROGRESS, notification.channelId)
        assertEquals("Clip", notification.extras.getString(Notification.EXTRA_TITLE))
        // yt-dlp's line, in the app's words and digits (see ProgressTextTest).
        assertEquals("42% of 10.0 MB · 1.0 MB/⁠s", notification.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(100, notification.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        // A tap opens the app on its Downloads tab.
        assertEquals(ACTION_OPEN_DOWNLOADS, shadowOf(notification.contentIntent).savedIntent.action)

        val actions = notification.actions.toList()
        assertEquals(listOf(string(R.string.action_pause), string(R.string.action_cancel)), actions.map { it.title.toString() })
        val pause = shadowOf(actions[0].actionIntent)
        val cancel = shadowOf(actions[1].actionIntent)
        assertTrue(pause.isServiceIntent || pause.isForegroundServiceIntent)
        assertEquals("com.abdullah.snapgrab.PAUSE", pause.savedIntent.action)
        assertEquals("com.abdullah.snapgrab.CANCEL", cancel.savedIntent.action)
        assertEquals(id, pause.savedIntent.getLongExtra("extra_download_id", -1))
        assertEquals(id, cancel.savedIntent.getLongExtra("extra_download_id", -1))
        // Spread per row, so two rows' buttons never share a PendingIntent.
        assertEquals(id.toInt() * 2, pause.requestCode)
        assertEquals(id.toInt() * 2 + 1, cancel.requestCode)

        run.write("Clip.mp4").exit()
        h.awaitStop()
    }

    @Test
    fun `a saved download leaves a notification that opens the file`() {
        grant()
        h.create()
        h.download(title = "Clip")
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Clip.mp4").exit()
        h.awaitStop()

        val notification = forRow(id)!!
        assertEquals(SnapGrabApp.CHANNEL_DONE, notification.channelId)
        assertEquals("Clip", notification.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(string(R.string.status_saved_to, "Movies/AHGrab"), notification.extras.getString(Notification.EXTRA_TEXT))
        assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertFalse(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)

        val open = shadowOf(notification.contentIntent)
        assertTrue(open.isActivityIntent)
        assertEquals(id.toInt(), open.requestCode)
        assertEquals(Intent.ACTION_VIEW, open.savedIntent.action)
        assertEquals(h.find(id).mediaUri, open.savedIntent.data.toString())
        assertTrue(open.savedIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals("the service's own notification goes with it", null,
            manager.activeNotifications.firstOrNull { it.tag == null && it.id == 1 })
    }

    @Test
    fun `a job queued with its link as the title finishes under the name the row shows`() {
        // A quality tapped before the sheet resolved queues the link as the title; the
        // finished notification once kept showing it while the row had the real name.
        grant()
        h.create()
        h.download(title = ServiceHarness.URL)
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Rick Astley - Never Gonna Give You Up.mp4").exit()
        h.awaitStop()

        assertEquals("Rick Astley - Never Gonna Give You Up", h.find(id).title)
        assertEquals(h.find(id).title, forRow(id)!!.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test
    fun `a file that could not be saved is reported under the name the row shows`() {
        grant()
        h.create()
        h.publisher.fails = true
        h.download(title = ServiceHarness.URL)
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Me at the zoo.mp4").exit()
        h.awaitStop()

        assertEquals(DownloadStatus.FAILED, h.find(id).status)
        assertEquals("Me at the zoo", h.find(id).title)
        assertEquals(h.find(id).title, forRow(id)!!.extras.getString(Notification.EXTRA_TITLE))
    }

    @Test
    fun `a failed download says why, and a tap opens the Downloads tab`() {
        grant()
        h.create()
        h.publisher.fails = true
        h.download(title = "Clip")
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Clip.mp4").exit()
        h.awaitStop()

        val notification = forRow(id)!!
        assertEquals(SnapGrabApp.CHANNEL_DONE, notification.channelId)
        assertEquals(string(R.string.error_save), notification.extras.getString(Notification.EXTRA_TEXT))
        val open = shadowOf(notification.contentIntent).savedIntent
        assertEquals(ACTION_OPEN_DOWNLOADS, open.action)
        assertEquals(MainActivity::class.java.name, open.component?.className)
    }

    @Test
    fun `pausing or cancelling takes the row's notification away`() {
        grant()
        h.create()
        h.download(title = "A")
        val a = h.engine.awaitStarted()
        h.download(title = "B")
        val b = h.engine.awaitStarted(1)
        val idA = a.processId.toLong()
        val idB = b.processId.toLong()
        h.eventually("no progress notifications") { forRow(idA) != null && forRow(idB) != null }

        h.pause(idA)
        h.cancel(idB)
        h.awaitStop()
        assertEquals(DownloadStatus.PAUSED, h.find(idA).status)
        assertNull(forRow(idA))
        assertNull(forRow(idB))
    }

    @Test
    fun `without notification permission the download still runs`() {
        h.create()
        h.download(title = "Clip")
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.progress(50f).write("Clip.mp4").exit()
        h.awaitStop()

        assertEquals(DownloadStatus.COMPLETED, h.find(id).status)
        assertNull(forRow(id))
    }
}
