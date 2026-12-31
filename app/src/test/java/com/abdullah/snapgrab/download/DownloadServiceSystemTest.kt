package com.abdullah.snapgrab.download

import android.content.pm.ServiceInfo
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.StartupTasks
import com.abdullah.snapgrab.core.DownloadPrefs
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Characterization: what the system does to jobs — Wi-Fi coming and going, the
 * foreground time limit, the startup gate — and how the service stops afterwards.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadServiceSystemTest {

    private lateinit var h: ServiceHarness
    private var closedGate: CompletableDeferred<Unit>? = null

    @Before
    fun start() {
        runBlocking { StartupTasks.await() }
        h = ServiceHarness()
    }

    @After
    fun stop() {
        closedGate?.complete(Unit)
        h.close()
    }

    private fun string(res: Int) = h.app.getString(res)

    private fun closeGate() {
        closedGate = StartupTasks.closeGateForTest()
    }

    private fun openGate() = closedGate!!.complete(Unit)

    // ---- Wi-Fi only ----

    /**
     * Robolectric never destroys a service that stopped itself, so the service is still
     * there when Wi-Fi returns; on a phone that is the case while anything else keeps it
     * up, and the app's own [DownloadService.resumeWaitingForWifi] covers the rest.
     */
    @Test
    fun `losing Wi-Fi pauses running jobs, and only those start again when it is back`() {
        DownloadPrefs.setWifiOnly(h.app, true)
        h.setOnWifi(true)
        h.create()

        val userPaused = h.row(DownloadStatus.PAUSED)
        // Waited for Wi-Fi once, then was cancelled: must not come back by itself.
        val cancelledSince = h.row(DownloadStatus.CANCELLED)
        DownloadPrefs.markWaitingForWifi(h.app, cancelledSince)

        val running = h.row(DownloadStatus.FAILED)
        h.resume(running)
        h.engine.awaitRun(running).write("Clip.mp4.part")

        h.setOnWifi(false)
        h.networkChanged()
        h.eventuallyStatus(running, DownloadStatus.PAUSED)
        assertEquals(string(R.string.status_waiting_wifi), h.find(running).statusLine)
        assertTrue(File(h.workDir(running), "Clip.mp4.part").exists())
        assertEquals(setOf(cancelledSince, running), DownloadPrefs.waitingForWifi(h.app))

        h.setOnWifi(true)
        h.networkChanged()
        h.engine.awaitRun(running, index = 1).write("Clip.mp4").exit()
        h.eventuallyStatus(running, DownloadStatus.COMPLETED)

        assertTrue(h.engine.runsFor(userPaused).isEmpty())
        assertTrue(h.engine.runsFor(cancelledSince).isEmpty())
        assertEquals(DownloadStatus.PAUSED, h.find(userPaused).status)
        assertEquals(DownloadStatus.CANCELLED, h.find(cancelledSince).status)
        assertEquals(emptySet<Long>(), DownloadPrefs.waitingForWifi(h.app))
    }

    @Test
    fun `a job the user paused is left alone when Wi-Fi goes`() {
        DownloadPrefs.setWifiOnly(h.app, true)
        h.setOnWifi(true)
        h.create()
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        h.pause(id)
        h.setOnWifi(false)
        h.networkChanged()
        h.eventuallyStatus(id, DownloadStatus.PAUSED)
        h.runFor(100)

        assertEquals(string(R.string.status_paused), h.find(id).statusLine)
        assertEquals(emptySet<Long>(), DownloadPrefs.waitingForWifi(h.app))
    }

    @Test
    fun `a job that would start off Wi-Fi waits for it instead`() {
        DownloadPrefs.setWifiOnly(h.app, true)
        h.setOnWifi(false)
        h.create()
        val id = h.row(DownloadStatus.FAILED)
        h.resume(id)
        h.awaitStop()

        assertEquals(DownloadStatus.PAUSED, h.find(id).status)
        assertEquals(string(R.string.status_waiting_wifi), h.find(id).statusLine)
        assertEquals(setOf(id), DownloadPrefs.waitingForWifi(h.app))
        assertTrue(h.engine.started.isEmpty())
    }

    @Test
    fun `a resume or a cancel clears the waiting-for-Wi-Fi record`() {
        h.create()
        val resumed = h.row(DownloadStatus.PAUSED)
        val cancelled = h.row(DownloadStatus.PAUSED)
        DownloadPrefs.markWaitingForWifi(h.app, resumed)
        DownloadPrefs.markWaitingForWifi(h.app, cancelled)

        h.resume(resumed)
        h.cancel(cancelled)
        h.engine.awaitRun(resumed).write("Clip.mp4").exit()
        h.awaitStop()
        assertEquals(emptySet<Long>(), DownloadPrefs.waitingForWifi(h.app))
    }

    // ---- the foreground time limit ----

    private fun timeOut() =
        h.service.onTimeout(h.lastStartId, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

    /**
     * The database is held while the limit hits, so the requests below are in hand —
     * counted as busy by onStartCommand — before anything settles; otherwise the stop
     * could legitimately win and they would meet a fresh service instead.
     */
    @Test
    fun `the time limit pauses the running job, parks new requests, and stops`() {
        h.create()
        h.download()
        val run = h.engine.awaitStarted()
        val running = run.processId.toLong()
        run.write("Clip.mp4.part")
        h.eventually("partial file never written") { File(h.workDir(running), "Clip.mp4.part").exists() }
        val paused = h.row(DownloadStatus.PAUSED)
        val failed = h.row(DownloadStatus.FAILED)

        h.dbExecutor.hold()
        timeOut()
        h.download(title = "After the limit")
        h.resume(paused)
        h.resume(failed)
        h.runFor(200)
        assertFalse("stopped before the rows were settled", h.shadow.isStoppedBySelf)
        h.dbExecutor.release()
        h.awaitStop()

        val timeLimit = string(R.string.status_paused_time_limit)
        assertEquals(DownloadStatus.PAUSED, h.find(running).status)
        assertEquals(timeLimit, h.find(running).statusLine)
        assertTrue(File(h.workDir(running), "Clip.mp4.part").exists())

        val parked = h.rows().single { it.title == "After the limit" }
        assertEquals(DownloadStatus.PAUSED, parked.status)
        assertEquals(timeLimit, parked.statusLine)
        assertEquals(DownloadStatus.PAUSED, h.find(paused).status)
        assertEquals(timeLimit, h.find(paused).statusLine)
        // Parking writes PAUSED, which the database refuses for a finished row: a Retry
        // tapped after the limit leaves the failed row as it was.
        assertEquals(DownloadStatus.FAILED, h.find(failed).status)
        assertEquals("dropped", h.find(failed).errorMessage)

        assertEquals("nothing new may start after the limit", 1, h.engine.started.size)
    }

    /**
     * A download whose row is still being created when the limit hits is work in hand:
     * the stop waits for it, and the job, never flagged, is caught by the limit itself.
     */
    @Test
    fun `the time limit lets a request in hand finish, then stops`() {
        h.create()
        closeGate()
        h.download(title = "In hand")
        timeOut()
        h.runFor(300)
        assertFalse("stopped under a request still being written", h.shadow.isStoppedBySelf)

        openGate()
        h.awaitStop()
        val row = h.rows().single()
        assertEquals("In hand", row.title)
        assertEquals(DownloadStatus.PAUSED, row.status)
        assertEquals(string(R.string.status_paused_time_limit), row.statusLine)
        assertTrue(h.engine.started.isEmpty())
    }

    @Test
    fun `the time limit stops the service within its bound even if work never finishes`() {
        h.create()
        closeGate()
        h.download()
        val startedAt = System.currentTimeMillis()
        timeOut()
        h.runFor(500)
        assertFalse(h.shadow.isStoppedBySelf)

        h.awaitStop(timeoutMs = 5_000)
        val took = System.currentTimeMillis() - startedAt
        assertTrue("stopped after $took ms", took in 1_500..5_000)
    }

    @Test
    fun `a service refused the foreground parks a download instead of running it`() {
        h.shadow.setThrowInStartForeground(IllegalStateException("time limit spent"))
        h.create()
        h.download(title = "Refused")
        h.awaitStop()

        val row = h.rows().single()
        assertEquals(DownloadStatus.PAUSED, row.status)
        assertEquals(string(R.string.status_paused_time_limit), row.statusLine)
        assertTrue(h.engine.started.isEmpty())
    }

    /** Once the limit has stopped a service, the next tap meets a fresh one, refused too. */
    @Test
    fun `cancel still works while the foreground is refused`() {
        h.shadow.setThrowInStartForeground(IllegalStateException("time limit spent"))
        h.create()
        val paused = h.row(DownloadStatus.PAUSED)
        h.partial(paused)
        h.cancel(paused)
        h.awaitStop()
        assertEquals(DownloadStatus.CANCELLED, h.find(paused).status)
        assertFalse(h.workDir(paused).exists())
    }

    @Test
    fun `pause still works while the foreground is refused`() {
        h.shadow.setThrowInStartForeground(IllegalStateException("time limit spent"))
        h.create()
        val waiting = h.row(DownloadStatus.PAUSED)
        h.pause(waiting)
        h.awaitStop()
        assertEquals(string(R.string.status_paused), h.find(waiting).statusLine)
    }

    // ---- the startup gate ----

    @Test
    fun `no job creates, requeues or runs a row before the startup chores are done`() {
        h.create()
        val failed = h.row(DownloadStatus.FAILED)
        closeGate()
        h.download(title = "New")
        h.resume(failed)
        h.runFor(200)

        assertEquals("a row was created before startup was done", 1, h.rows().size)
        assertEquals(DownloadStatus.FAILED, h.find(failed).status)
        assertEquals("dropped", h.find(failed).errorMessage)
        assertTrue(h.engine.started.isEmpty())
        assertFalse(h.shadow.isStoppedBySelf)

        openGate()
        h.engine.awaitRun(failed).write("Clip.mp4").exit()
        // The two start in either order.
        h.engine.awaitStarted(1)
        h.engine.started.single { it.processId != failed.toString() }.write("New.mp4").exit()
        h.awaitStop()
        assertTrue(h.rows().all { it.status == DownloadStatus.COMPLETED })
        assertEquals(2, h.rows().size)
    }

    // ---- stopping ----

    @Test
    fun `after the last job the stop names the newest start`() {
        h.create()
        h.download()
        h.download()
        val first = h.engine.awaitStarted(0)
        val second = h.engine.awaitStarted(1)
        h.pause(NO_SUCH_ROW)
        first.write("A.mp4").exit()
        h.runFor(100)
        assertFalse("stopped while a job was still running", h.shadow.isStoppedBySelf)
        second.write("B.mp4").exit()
        h.awaitStop()
        assertEquals(3, h.shadow.stopSelfResultId)
    }

    @Test
    fun `an intent with nothing to do stops the service`() {
        h.create()
        h.resume(NO_SUCH_ROW)
        h.awaitStop()
        assertTrue(h.rows().isEmpty())
    }

    private companion object {
        const val NO_SUCH_ROW = 9_000_000L
    }
}
