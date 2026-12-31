package com.abdullah.snapgrab.download

import com.abdullah.snapgrab.StartupTasks
import com.abdullah.snapgrab.browser.CookieJar
import com.abdullah.snapgrab.browser.PrivateCookies
import com.abdullah.snapgrab.data.DownloadStatus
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
import org.robolectric.annotation.Config

/**
 * A download from a private tab carries that tab's cookies, from memory, for that download
 * only: never written down, never mixed with the normal tabs' cookie file, let go after.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrivateCookiesDownloadTest {

    private lateinit var h: ServiceHarness

    @Before
    fun start() {
        runBlocking { StartupTasks.await() }
        PrivateCookies.releaseAll()
        h = ServiceHarness().create()
    }

    @After
    fun stop() {
        h.close()
        PrivateCookies.releaseAll()
    }

    private val secret = "c_user=1001; xs=private-session"

    @Test
    fun `the private tab's cookies go with its download as a header, and are let go after`() {
        PrivateCookies.hold(ServiceHarness.URL, secret)

        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()

        assertEquals("Cookie:$secret", headerIn(run.command))
        assertFalse("never the normal tabs' cookie file", run.command.contains("--cookies"))
        assertFalse("not on the row", h.find(id).httpHeaders.orEmpty().contains("private-session"))

        run.write("Clip.mp4").exit()
        h.awaitStop()
        assertEquals(DownloadStatus.COMPLETED, h.find(id).status)
        assertFalse("let go once the download is done", PrivateCookies.holds(ServiceHarness.URL))
    }

    @Test
    fun `a cancelled private download lets its cookies go too`() {
        PrivateCookies.hold(ServiceHarness.URL, secret)
        h.download()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        h.cancel(id)
        h.eventuallyStatus(id, DownloadStatus.CANCELLED)
        h.awaitStop()
        assertFalse(PrivateCookies.holds(ServiceHarness.URL))
    }

    @Test
    fun `a private tab without cookies for the site still never borrows the normal ones`() {
        // The normal tabs signed in to the site; the private tab did not.
        val cookieDir = java.io.File(h.app.filesDir, "cookies").apply { mkdirs() }
        assertTrue(cookieDir.isDirectory)
        PrivateCookies.hold(ServiceHarness.URL, "")

        h.download()
        val run = h.engine.awaitStarted()
        assertFalse(run.command.contains("--cookies"))
        assertFalse(run.command.any { it.startsWith("Cookie:") })
        run.exit()
        h.awaitStop()
    }

    @Test
    fun `a normal tab's download is as before`() {
        assertNull(PrivateCookies.headerFor(ServiceHarness.URL))
        h.download()
        val run = h.engine.awaitStarted()
        assertFalse(run.command.any { it.startsWith("Cookie:") })
        run.exit()
        h.awaitStop()
        // Nothing lent, nothing to let go: the normal cookie files are CookieJar's alone.
        assertEquals(0, PrivateCookies.held())
        assertNull(CookieJar.fileFor(h.app, "about:blank"))
    }

    @Test
    fun `the last private tab closing lets every lent cookie go`() {
        PrivateCookies.hold("https://a.example/", "a=1")
        PrivateCookies.hold("https://b.example/", "")
        PrivateCookies.releaseAll()
        assertEquals(0, PrivateCookies.held())
    }

    /** The value after the "--add-header" that carries the cookie. */
    private fun headerIn(command: List<String>): String? =
        command.withIndex().firstOrNull { (i, arg) -> arg == "--add-header" && command.getOrNull(i + 1)?.startsWith("Cookie:") == true }
            ?.let { command[it.index + 1] }
}
