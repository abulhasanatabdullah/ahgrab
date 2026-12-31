package com.abdullah.snapgrab.download

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * A download whose connection failed is tried again by itself, up to three times, from
 * its partial file. Anything else fails at once, and a Pause or Cancel while it waits
 * settles the row as it would a running job.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadServiceRetryTest {

    private lateinit var h: ServiceHarness

    @Before
    fun start() {
        runBlocking { StartupTasks.await() }
        h = ServiceHarness()
    }

    @After
    fun stop() = h.close()

    private fun create(vararg delaysMs: Long) {
        h.service.networkRetryDelaysMs = delaysMs.toList()
        h.create()
    }

    private fun retrying(n: Int) = h.app.getString(R.string.status_retrying_network, n, 3)

    private fun string(res: Int) = h.app.getString(res)

    private fun runs(id: Long) = h.engine.runsFor(id).size

    @Test
    fun `a dropped connection is tried again from the partial file, and then saves`() {
        create(400, 400, 400)
        h.download()
        val first = h.engine.awaitStarted()
        val id = first.processId.toLong()
        first.progress(40f).write("Clip.mp4.part", "half").fail(OFFLINE)

        h.eventually("the row never said it would try again") { h.find(id).statusLine == retrying(1) }
        val row = h.find(id)
        assertEquals(DownloadStatus.RUNNING, row.status)
        assertEquals("the bar stays where it got to", 40, row.progress)

        val second = h.engine.awaitRun(id, 1)
        assertEquals("the retry writes where the partial file is", first.workDir, second.workDir)
        assertTrue(File(second.workDir, "Clip.mp4.part").exists())
        assertTrue(second.command.contains("--continue"))
        second.write("Clip.mp4", "film").exit()
        h.awaitStop()

        assertEquals(DownloadStatus.COMPLETED, h.find(id).status)
        assertEquals(2, runs(id))
    }

    @Test
    fun `three retries, then it fails as before, partial file kept`() {
        create(10, 10, 10)
        h.download()
        val id = h.engine.awaitStarted().processId.toLong()
        h.engine.awaitRun(id, 0).write("Clip.mp4.part").fail(OFFLINE)
        h.engine.awaitRun(id, 1).fail(OFFLINE)
        h.engine.awaitRun(id, 2).fail(OFFLINE)
        h.engine.awaitRun(id, 3).fail(OFFLINE)
        h.awaitStop()

        val row = h.find(id)
        assertEquals(DownloadStatus.FAILED, row.status)
        assertEquals(string(R.string.error_offline), row.errorMessage)
        assertEquals("one run and three retries", 4, runs(id))
        assertTrue(File(h.workDir(id), "Clip.mp4.part").exists())
    }

    @Test
    fun `a failure that is not the connection is not tried again`() {
        create(10, 10, 10)
        listOf(
            "ERROR: unable to download video data: HTTP Error 403: Forbidden",
            "ERROR: [youtube] abc: Video unavailable",
            "ERROR: Sign in to confirm you're not a bot",
            "ERROR: unable to write data: [Errno 28] No space left on device",
            // Specific beats general: a 403 that also timed out is still a 403.
            "ERROR: HTTP Error 403: Forbidden (read timed out)",
        ).forEachIndexed { i, message ->
            h.download()
            val run = h.engine.awaitStarted(i)
            val id = run.processId.toLong()
            run.fail(message)
            h.eventuallyStatus(id, DownloadStatus.FAILED)
            h.runFor(100)
            assertEquals("retried: $message", 1, runs(id))
            assertEquals(DownloadError.describe(h.app, message), h.find(id).errorMessage)
        }
    }

    /** --ignore-errors (subtitles on) can end a dropped download in a clean exit and no file. */
    @Test
    fun `a clean exit with no file and a connection error in stderr is tried again too`() {
        DownloadPrefs.setSubtitles(h.app, true)
        create(10, 10, 10)
        h.download()
        val first = h.engine.awaitStarted()
        val id = first.processId.toLong()
        first.exit(err = OFFLINE)
        h.engine.awaitRun(id, 1).write("Clip.mp4", "film").exit()
        h.awaitStop()

        assertEquals(DownloadStatus.COMPLETED, h.find(id).status)
    }

    @Test
    fun `the service stays up while a job waits to try again`() {
        create(60_000, 60_000, 60_000)
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.fail(OFFLINE)
        h.eventually("never waited") { h.find(id).statusLine == retrying(1) }
        h.runFor(300)
        assertFalse("stopped while a job waited to retry", h.shadow.isStoppedBySelf)
        h.pause(id)
        h.awaitStop()
    }

    @Test
    fun `Pause while waiting keeps the partial file and stops trying`() {
        create(60_000, 60_000, 60_000)
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Clip.mp4.part", "half").fail(OFFLINE)
        h.eventually("never waited") { h.find(id).statusLine == retrying(1) }

        h.pause(id)
        h.awaitStop()

        val row = h.find(id)
        assertEquals(DownloadStatus.PAUSED, row.status)
        assertEquals(string(R.string.status_paused), row.statusLine)
        assertEquals(1, runs(id))
        assertEquals("half", File(h.workDir(id), "Clip.mp4.part").readText())
    }

    @Test
    fun `Cancel while waiting throws the partial file away and stops trying`() {
        create(60_000, 60_000, 60_000)
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Clip.mp4.part", "half").fail(OFFLINE)
        h.eventually("never waited") { h.find(id).statusLine == retrying(1) }

        h.cancel(id)
        h.awaitStop()

        assertEquals(DownloadStatus.CANCELLED, h.find(id).status)
        assertEquals(1, runs(id))
        assertFalse(h.workDir(id).exists())
    }

    @Test
    fun `a Retry by hand counts from zero again`() {
        create(10, 10, 10)
        h.download()
        val id = h.engine.awaitStarted().processId.toLong()
        repeat(4) { h.engine.awaitRun(id, it).fail(OFFLINE) }
        // Everything has unwound (not just the row written), so the job is no longer active.
        h.awaitStopRequested()
        assertEquals(DownloadStatus.FAILED, h.find(id).status)

        h.resume(id)
        // Three retries again, not none: four more runs.
        repeat(4) { h.engine.awaitRun(id, 4 + it).fail(OFFLINE) }
        h.eventuallyStatus(id, DownloadStatus.FAILED)
        h.runFor(100)
        assertEquals(8, runs(id))
    }

    @Test
    fun `the notification says it is trying again`() {
        shadowOf(h.app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        create(60_000, 60_000, 60_000)
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.fail(OFFLINE)
        h.eventually("never waited") { h.find(id).statusLine == retrying(1) }

        // The row is written just before the notification is posted, so wait for it too.
        val manager = h.app.getSystemService(NotificationManager::class.java)
        fun shownText() = manager.activeNotifications
            .singleOrNull { it.tag == "download" && it.id == id.toInt() }
            ?.notification?.extras?.getString(Notification.EXTRA_TEXT)
        h.eventually("notification never said it is retrying") { shownText() == retrying(1) }
        assertEquals(retrying(1), shownText())
        h.cancel(id)
        h.awaitStop()
    }

    private companion object {
        const val OFFLINE =
            "ERROR: unable to download video data: <urlopen error [Errno 101] Network is unreachable>"
    }
}
