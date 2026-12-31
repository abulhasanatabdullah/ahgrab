package com.abdullah.snapgrab.download

import android.content.Intent
import android.os.Looper
import com.abdullah.snapgrab.StartupTasks
import com.abdullah.snapgrab.data.DownloadRepository
import com.abdullah.snapgrab.data.DownloadStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowService
import kotlin.concurrent.thread

/**
 * The service's two startup/shutdown races, driven through Robolectric's ServiceController.
 *
 * What Robolectric cannot show: it has no ActivityManager, so `stopSelfResult` always
 * succeeds and a start that the system accepted but has not delivered cannot be staged.
 * These tests pin down the parts that make that work on a device — the idle check runs on
 * the main thread, and the stop names the newest startId.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadServiceStopTest {

    private val app = RuntimeEnvironment.getApplication()
    private lateinit var gate: CompletableDeferred<Unit>

    @Before
    fun holdJobsAtStartup() {
        // Let this process's real startup chores finish first, so they cannot touch the
        // rows below, then close the gate again to hold the service's jobs at it.
        runBlocking { StartupTasks.await() }
        gate = StartupTasks.closeGateForTest()
    }

    @After
    fun openGate() {
        gate.complete(Unit)
    }

    /** The intent the public helper would send, captured rather than delivered. */
    private fun captured(send: () -> Unit): Intent {
        send()
        return shadowOf(app).nextStartedService
    }

    private fun resumeIntent(id: Long) = captured { DownloadService.resume(app, id) }

    private fun pauseIntent(id: Long) = captured { DownloadService.pause(app, id) }

    private fun onWorkerThread(block: () -> Unit) = thread { block() }.join()

    private fun awaitStop(shadow: ShadowService) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!shadow.isStoppedBySelf && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertTrue("service never stopped", shadow.isStoppedBySelf)
    }

    private fun status(id: Long) = runBlocking { DownloadRepository.get(app).find(id)!!.status }

    @Test
    fun `a start that lands before the idle check keeps the service`() {
        val controller = Robolectric.buildService(DownloadService::class.java).create()
        val shadow = shadowOf(controller.get())

        // A job ending on a worker thread asks to stop, with nothing else going on. The
        // check must not run there, where a start could slip in before the stop.
        onWorkerThread { controller.get().stopIfIdle() }
        assertFalse(shadow.isStoppedBySelf)

        // A new request arrives first. startCommand runs the posted check right after
        // onStartCommand, and the job is held at the startup gate, so it is still busy.
        controller.withIntent(resumeIntent(NO_SUCH_ROW)).startCommand(0, 1)
        assertFalse("stopped under a job that had just been accepted", shadow.isStoppedBySelf)
        controller.withIntent(resumeIntent(NO_SUCH_ROW + 1)).startCommand(0, 2)
        assertFalse(shadow.isStoppedBySelf)

        // Once both jobs are over, the stop names the newest start.
        gate.complete(Unit)
        awaitStop(shadow)
        assertEquals(2, shadow.stopSelfResultId)
    }

    @Test
    fun `a stop check that runs after onDestroy does nothing`() {
        val controller = Robolectric.buildService(DownloadService::class.java).create()
        val shadow = shadowOf(controller.get())
        controller.destroy()

        onWorkerThread { controller.get().stopIfIdle() }
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(shadow.isStoppedBySelf)
    }

    @Test
    fun `a resume waits for the startup chores, and a pause meanwhile still lands`() {
        val repository = DownloadRepository.get(app)
        val id = runBlocking {
            repository.create(
                url = "https://example.test/v",
                title = "Video",
                selector = "b",
                audioOnly = false,
                qualityLabel = "720p",
                httpHeaders = "",
            ).also { repository.markFailed(it, "dropped") }
        }
        val controller = Robolectric.buildService(DownloadService::class.java).create()

        controller.withIntent(resumeIntent(id)).startCommand(0, 1)
        Thread.sleep(200)
        // The message too, not just the status: a job let through early fails again
        // here (there is no engine under Robolectric), under a different message.
        val held = runBlocking { repository.find(id)!! }
        assertEquals("requeued before startup was done", DownloadStatus.FAILED, held.status)
        assertEquals("requeued before startup was done", "dropped", held.errorMessage)

        // The job is active but has no process yet; the pause has to be caught when the
        // job gets past the gate, not lost.
        controller.withIntent(pauseIntent(id)).startCommand(0, 2)
        gate.complete(Unit)
        awaitStop(shadowOf(controller.get()))
        assertEquals(DownloadStatus.PAUSED, status(id))
    }

    /**
     * A job cancelled while it still waited for a slot never ran, so no process unwind
     * deletes its directory. The partial file from an earlier attempt has to go anyway:
     * a Retry would otherwise hand yt-dlp's --continue the old bytes of a row whose
     * progress says it starts from zero.
     */
    @Test
    fun `a job cancelled before it started loses its partial file`() {
        val repository = DownloadRepository.get(app)
        val id = runBlocking {
            repository.create(
                url = "https://example.test/v",
                title = "Video",
                selector = "b",
                audioOnly = false,
                qualityLabel = "720p",
                httpHeaders = "",
            ).also { repository.markPaused(it, "paused") }
        }
        val workDir = DownloadService.workDirFor(app, id).apply { mkdirs() }
        java.io.File(workDir, "video.mp4.part").writeText("old bytes")
        val controller = Robolectric.buildService(DownloadService::class.java).create()

        // Resume is held at the startup gate, so the job is active but has not started;
        // the cancel reaches it through stoppedBeforeStart once the gate opens.
        controller.withIntent(resumeIntent(id)).startCommand(0, 1)
        controller.withIntent(captured { DownloadService.cancel(app, id) }).startCommand(0, 2)
        gate.complete(Unit)
        awaitStop(shadowOf(controller.get()))

        assertEquals(DownloadStatus.CANCELLED, status(id))
        assertFalse("partial file kept after a cancel", workDir.exists())
    }

    private companion object {
        const val NO_SUCH_ROW = 9_000_000L
    }
}
