package com.abdullah.snapgrab.download

import com.abdullah.snapgrab.StartupTasks
import com.abdullah.snapgrab.core.DownloadTarget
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

/**
 * A Facebook share or group link downloads the video it points at. The swap is the
 * engine's; what the service owes is to run against the swapped URL and to keep the
 * user's link on the row.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadServiceTargetTest {

    private lateinit var h: ServiceHarness

    @Before
    fun start() {
        runBlocking { StartupTasks.await() }
        h = ServiceHarness().create()
    }

    @After
    fun stop() = h.close()

    private val share = "https://www.facebook.com/share/v/19zTyeVfdJ/"
    private val video = "https://www.facebook.com/watch/?v=2342785043187939"

    @Test
    fun `a page link is downloaded from the video it points at`() {
        h.engine.targets[share] = DownloadTarget(video, useCookies = true, title = "লোকটা ভালো লোক")

        h.download(url = share)
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()

        assertEquals(video, run.command.last())
        assertFalse(run.command.contains(share))
        assertEquals("লোকটা ভালো লোক:%(title)s", run.request.getOption("--parse-metadata"))

        run.write("Clip.mp4").exit()
        h.awaitStop()
        assertEquals(DownloadStatus.COMPLETED, h.find(id).status)
        assertEquals("the row keeps the link the user gave", share, h.find(id).url)
    }

    @Test
    fun `a video only found without the login is downloaded without cookies`() {
        h.engine.targets[share] = DownloadTarget(video, useCookies = false)

        h.download(url = share)
        val run = h.engine.awaitStarted()

        assertTrue(run.command.contains(video))
        assertFalse(run.command.contains("--cookies"))
        run.exit()
        h.awaitStop()
    }

    @Test
    fun `every other link runs as it is`() {
        h.download()
        val run = h.engine.awaitStarted()

        assertEquals(ServiceHarness.URL, run.command.last())
        run.exit()
        h.awaitStop()
    }
}
