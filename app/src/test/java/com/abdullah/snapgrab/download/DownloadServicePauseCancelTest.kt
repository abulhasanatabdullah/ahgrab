package com.abdullah.snapgrab.download

import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.StartupTasks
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
 * Characterization: Pause, Cancel, Resume and Retry, wherever the job happens to be —
 * running, waiting for a slot or the speed-limited lane, or not running at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadServicePauseCancelTest {

    private lateinit var h: ServiceHarness

    @Before
    fun start() {
        runBlocking { StartupTasks.await() }
        h = ServiceHarness().create()
    }

    @After
    fun stop() = h.close()

    private fun string(res: Int) = h.app.getString(res)

    // ---- a running job ----

    @Test
    fun `pausing a running job keeps its partial file`() {
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Clip.mp4.part")
        h.eventually("partial file never written") { File(h.workDir(id), "Clip.mp4.part").exists() }

        h.pause(id)
        h.awaitStop()

        val row = h.find(id)
        assertEquals(DownloadStatus.PAUSED, row.status)
        assertEquals(string(R.string.status_paused), row.statusLine)
        assertTrue(File(h.workDir(id), "Clip.mp4.part").exists())
        assertEquals(listOf(id.toString()), h.engine.cancels.toList())
    }

    @Test
    fun `cancelling a running job deletes its work directory`() {
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        run.write("Clip.mp4.part")
        h.eventually("partial file never written") { File(h.workDir(id), "Clip.mp4.part").exists() }

        h.cancel(id)
        h.awaitStop()

        val row = h.find(id)
        assertEquals(DownloadStatus.CANCELLED, row.status)
        assertEquals(0, row.progress)
        assertFalse(h.workDir(id).exists())
    }

    // ---- a job still waiting to start ----

    /** Three slots, all taken by jobs the test holds open; returns their ids. */
    private fun fillSlots(): List<Long> = List(3) {
        val id = h.row(DownloadStatus.FAILED)
        h.resume(id)
        h.engine.awaitRun(id)
        id
    }

    /** A paused row with a partial file, resumed while every slot is taken. */
    private fun waitingForSlot(): Pair<Long, List<Long>> {
        val busy = fillSlots()
        val id = h.row(DownloadStatus.PAUSED, progress = 30)
        h.partial(id)
        h.resume(id)
        h.eventuallyStatus(id, DownloadStatus.QUEUED)
        h.runFor(100)
        assertTrue("a fourth job started with three slots taken", h.engine.runsFor(id).isEmpty())
        return id to busy
    }

    private fun freeOneSlot(busy: List<Long>) = h.engine.awaitRun(busy.first()).write("Done.mp4").exit()

    @Test
    fun `a job cancelled while waiting for a slot never runs and loses its partial file`() {
        val (id, busy) = waitingForSlot()
        h.cancel(id)
        freeOneSlot(busy)

        h.eventuallyStatus(id, DownloadStatus.CANCELLED)
        h.runFor(100)
        assertTrue(h.engine.runsFor(id).isEmpty())
        assertFalse("partial file kept after a cancel", h.workDir(id).exists())
    }

    @Test
    fun `a job paused while waiting for a slot never runs and keeps its partial file`() {
        val (id, busy) = waitingForSlot()
        h.pause(id)
        freeOneSlot(busy)

        h.eventuallyStatus(id, DownloadStatus.PAUSED)
        h.runFor(100)
        assertTrue(h.engine.runsFor(id).isEmpty())
        assertEquals(string(R.string.status_paused), h.find(id).statusLine)
        assertEquals(30, h.find(id).progress)
        assertTrue(File(h.workDir(id), "video.mp4.part").exists())
    }

    /** With a speed limit, limited jobs run one at a time; the second waits for the lane. */
    private fun waitingForLane(): Pair<Long, Long> {
        DownloadPrefs.setSpeedLimitKib(h.app, 256)
        val first = h.row(DownloadStatus.FAILED)
        h.resume(first)
        assertTrue(h.engine.awaitRun(first).command.contains("--limit-rate"))
        val second = h.row(DownloadStatus.PAUSED)
        h.partial(second)
        h.resume(second)
        h.eventuallyStatus(second, DownloadStatus.QUEUED)
        h.runFor(100)
        assertTrue("two limited jobs ran at once", h.engine.runsFor(second).isEmpty())
        return first to second
    }

    @Test
    fun `a job cancelled while waiting for the speed-limited lane never runs and loses its partial file`() {
        val (first, second) = waitingForLane()
        h.cancel(second)
        h.engine.awaitRun(first).write("Done.mp4").exit()
        h.awaitStop()

        assertEquals(DownloadStatus.CANCELLED, h.find(second).status)
        assertTrue(h.engine.runsFor(second).isEmpty())
        assertFalse(h.workDir(second).exists())
    }

    @Test
    fun `a job paused while waiting for the speed-limited lane never runs and keeps its partial file`() {
        val (first, second) = waitingForLane()
        h.pause(second)
        h.engine.awaitRun(first).write("Done.mp4").exit()
        h.awaitStop()

        assertEquals(DownloadStatus.PAUSED, h.find(second).status)
        assertTrue(h.engine.runsFor(second).isEmpty())
        assertTrue(File(h.workDir(second), "video.mp4.part").exists())
    }

    // ---- a row with nothing running ----

    /**
     * The service may have been started by this very tap. It has to stay up until the
     * row is written: stopping first would cancel the write along with the scope.
     */
    private fun whileTheWriteIsHeld(tap: () -> Unit) {
        h.dbExecutor.hold()
        tap()
        h.runFor(200)
        assertFalse("stopped before the row was written", h.shadow.isStoppedBySelf)
        h.dbExecutor.release()
        h.awaitStop()
    }

    @Test
    fun `cancelling a paused row deletes its partial file before the service stops`() {
        val id = h.row(DownloadStatus.PAUSED, progress = 40)
        h.partial(id)
        whileTheWriteIsHeld { h.cancel(id) }

        val row = h.find(id)
        assertEquals(DownloadStatus.CANCELLED, row.status)
        assertEquals(string(R.string.status_cancelled), row.errorMessage)
        assertFalse(h.workDir(id).exists())
    }

    @Test
    fun `pausing a paused row rewrites it as paused by the user before the service stops`() {
        val id = h.row(DownloadStatus.PAUSED, progress = 40)
        h.partial(id)
        whileTheWriteIsHeld { h.pause(id) }

        val row = h.find(id)
        assertEquals(DownloadStatus.PAUSED, row.status)
        assertEquals(string(R.string.status_paused), row.statusLine)
        assertTrue(h.workDir(id).exists())
    }

    /** FAILED is a finished status: Cancel leaves it, and its partial file, alone. */
    @Test
    fun `cancelling a failed row changes nothing`() {
        val id = h.row(DownloadStatus.FAILED, progress = 40)
        h.partial(id)
        whileTheWriteIsHeld { h.cancel(id) }

        assertEquals(DownloadStatus.FAILED, h.find(id).status)
        assertEquals("dropped", h.find(id).errorMessage)
        assertTrue(h.workDir(id).exists())
    }

    @Test
    fun `pausing a failed row changes nothing`() {
        val id = h.row(DownloadStatus.FAILED, progress = 40)
        h.partial(id)
        whileTheWriteIsHeld { h.pause(id) }

        assertEquals(DownloadStatus.FAILED, h.find(id).status)
        assertEquals("dropped", h.find(id).errorMessage)
        assertTrue(h.workDir(id).exists())
    }

    /** A notification outlives its job by a moment; a late tap must not reopen a saved row. */
    @Test
    fun `a late cancel or pause on a saved row changes nothing`() {
        val saved = h.row(DownloadStatus.COMPLETED)
        h.cancel(saved)
        h.pause(saved)
        h.awaitStop()

        val row = h.find(saved)
        assertEquals(DownloadStatus.COMPLETED, row.status)
        assertEquals("content://media/old/$saved", row.mediaUri)
    }

    // ---- resume and retry ----

    @Test
    fun `retry runs the same row under its own id, in its own work directory`() {
        val id = h.row(DownloadStatus.FAILED, progress = 55)
        val partial = h.partial(id)
        h.resume(id)

        val run = h.engine.awaitRun(id)
        assertEquals(id.toString(), run.processId)
        assertEquals(h.workDir(id).absoluteFile, run.workDir.absoluteFile)
        assertTrue(run.command.contains("--continue"))
        assertTrue("the partial file is what --continue resumes", partial.exists())
        h.eventually("progress did not stay where it stopped") {
            h.find(id).let { it.status == DownloadStatus.RUNNING && it.progress == 55 }
        }

        run.write("Clip.mp4").exit()
        h.awaitStop()
        assertEquals(DownloadStatus.COMPLETED, h.find(id).status)
        assertEquals("no second row for a retry", 1, h.rows().size)
    }

    @Test
    fun `resume after a cancel on a row with nothing running is not cancelled by a stale flag`() {
        val id = h.row(DownloadStatus.PAUSED)
        h.cancel(id)
        h.eventuallyStatus(id, DownloadStatus.CANCELLED)
        h.runFor(50)

        h.resume(id)
        h.engine.awaitRun(id).write("Clip.mp4").exit()
        h.eventuallyStatus(id, DownloadStatus.COMPLETED)
    }

    @Test
    fun `resume after a pause on a row with nothing running is not paused by a stale flag`() {
        val id = h.row(DownloadStatus.PAUSED)
        h.pause(id)
        h.runFor(100)

        h.resume(id)
        h.engine.awaitRun(id).write("Clip.mp4").exit()
        h.eventuallyStatus(id, DownloadStatus.COMPLETED)
    }

    @Test
    fun `a job paused while running resumes under the same id and finishes`() {
        h.download()
        val first = h.engine.awaitStarted()
        val id = first.processId.toLong()
        first.write("Clip.mp4.part")
        h.pause(id)
        h.eventuallyStatus(id, DownloadStatus.PAUSED)
        // The row says PAUSED a moment before the job has let go of its id; a Resume in
        // that moment is ignored as "already running". Wait for the unwind to finish.
        h.awaitStopRequested()

        h.resume(id)
        h.engine.awaitRun(id, index = 1).write("Clip.mp4").exit()
        h.eventuallyStatus(id, DownloadStatus.COMPLETED)
        assertEquals(2, h.engine.runsFor(id).size)
        assertEquals(1, h.rows().size)
    }

    @Test
    fun `a resume for a row that is already running is ignored`() {
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        h.resume(id)
        h.runFor(100)
        assertEquals(1, h.engine.runsFor(id).size)
        run.write("Clip.mp4").exit()
        h.awaitStop()
    }
}
