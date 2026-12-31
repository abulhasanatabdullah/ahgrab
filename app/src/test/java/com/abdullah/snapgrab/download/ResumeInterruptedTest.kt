package com.abdullah.snapgrab.download

import android.content.Intent
import com.abdullah.snapgrab.StartupTasks
import com.abdullah.snapgrab.data.DownloadRepository
import com.abdullah.snapgrab.data.DownloadStatus
import com.abdullah.snapgrab.night.NightPrefs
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
 * Downloads the app's closing stopped start again by themselves when the app opens
 * ([DownloadService.resumeInterrupted]); every other pause stays the user's to lift.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResumeInterruptedTest {

    private val app = RuntimeEnvironment.getApplication()
    private val made = mutableListOf<Long>()

    @Before
    fun startup() = runBlocking { StartupTasks.await() }

    @After
    fun cleanUp() = runBlocking {
        val repository = DownloadRepository.get(app)
        made.forEach {
            repository.remove(it, alsoDeleteFile = false)
            NightPrefs.remove(app, it)
        }
    }

    /** A row in the app's own database, as an earlier run of the process left it. */
    private fun row(): Long = runBlocking {
        DownloadRepository.get(app)
            .create("https://example.test/v${made.size}", "Video", "b", false, "720p")
            .also { made += it }
    }

    /** Every Resume the app asked the service for, in order. */
    private fun resumed(): List<Long> = buildList {
        while (true) {
            val intent: Intent = shadowOf(app).nextStartedService ?: break
            if (intent.action == "com.abdullah.snapgrab.RESUME") add(intent.getLongExtra("extra_download_id", -1))
        }
    }

    @Test
    fun `only rows the app's closing paused start again, and not a night row`() = runBlocking {
        val repository = DownloadRepository.get(app)
        val stranded = row()
        val strandedRunning = row().also { repository.updateProgress(it, 40, "40%") }
        val userPaused = row().also { repository.markPaused(it, "Paused") }
        val waitingWifi = row().also { repository.markPaused(it, "Waiting for Wi-Fi") }
        val failed = row().also { repository.markFailed(it, "dropped") }
        val night = row().also { NightPrefs.add(app, it) }

        // What the startup repair does after the process was killed.
        repository.reconcileStranded("Paused when the app closed")
        resumed() // drop anything started before

        DownloadService.resumeInterrupted(app)
        val asked = resumed()

        assertTrue(stranded in asked)
        assertTrue(strandedRunning in asked)
        listOf(userPaused, waitingWifi, failed).forEach { assertFalse("row $it resumed", it in asked) }
        assertFalse("a night row follows the night's own start", night in asked)
        assertEquals(DownloadStatus.PAUSED, repository.find(night)!!.status)
    }

    @Test
    fun `nothing is resumed when nothing was interrupted`() = runBlocking {
        val repository = DownloadRepository.get(app)
        val paused = row().also { repository.markPaused(it, "Paused") }
        resumed()

        DownloadService.resumeInterrupted(app)

        assertFalse(paused in resumed())
    }
}

/** The Resume that [DownloadService.resumeInterrupted] sends, carried out by the service. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ResumeInterruptedServiceTest {

    private lateinit var h: ServiceHarness

    @Before
    fun start() {
        runBlocking { StartupTasks.await() }
        h = ServiceHarness().create()
    }

    @After
    fun stop() = h.close()

    @Test
    fun `an interrupted row carries on from its partial file, and loses the mark`() {
        val id = h.row(DownloadStatus.RUNNING, progress = 40)
        h.partial(id, "Clip.mp4.part")
        runBlocking { h.repository.reconcileStranded("Paused when the app closed") }
        assertTrue(h.find(id).interrupted)

        h.resume(id)
        val run = h.engine.awaitRun(id)
        assertEquals("the bar does not snap back", 40, h.find(id).progress)
        assertFalse("still marked while it runs", h.find(id).interrupted)
        assertTrue(run.command.contains("--continue"))
        assertTrue(File(run.workDir, "Clip.mp4.part").exists())
        run.write("Clip.mp4", "film").exit()
        h.awaitStop()

        assertEquals(DownloadStatus.COMPLETED, h.find(id).status)
        assertEquals(emptyList<Long>(), runBlocking { h.repository.interruptedIds() })
    }

    @Test
    fun `paused by the user while it runs again, it does not start by itself any more`() {
        val id = h.row(DownloadStatus.RUNNING, progress = 40)
        runBlocking { h.repository.reconcileStranded("Paused when the app closed") }

        h.resume(id)
        h.engine.awaitRun(id)
        h.pause(id)
        h.awaitStop()

        assertEquals(DownloadStatus.PAUSED, h.find(id).status)
        assertFalse(h.find(id).interrupted)
        assertEquals(emptyList<Long>(), runBlocking { h.repository.interruptedIds() })
    }
}
