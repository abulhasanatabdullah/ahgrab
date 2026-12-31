package com.abdullah.snapgrab.browser

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Site icons go to their own site only: YouTube's logo arriving late, or handed over
 * again, while Facebook opens is not kept as Facebook's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IconGateTest {

    private val youtube = "https://m.youtube.com/"
    private val facebook = "https://m.facebook.com/"

    /** Icons are strings here: the same text is the same picture. */
    private fun gate() = IconGate<String> { a, b -> a == b }

    private fun IconGate<String>.open(url: String) {
        onNavigationStarted(url)
        onCommitted(url)
    }

    @Test
    fun `a page's own icon is taken once its page is showing`() {
        val gate = gate()
        gate.onNavigationStarted(youtube)
        assertFalse("not before the page commits", gate.accept(youtube, "yt"))
        gate.onCommitted(youtube)
        assertTrue(gate.accept(youtube, "yt"))
    }

    @Test
    fun `the last site's icon arriving late is not kept for the new one`() {
        val gate = gate()
        gate.open(youtube)
        assertTrue(gate.accept(youtube, "yt"))
        // Facebook starts loading; YouTube's icon download finishes now, under Facebook's address.
        gate.onNavigationStarted(facebook)
        assertFalse(gate.accept(facebook, "yt"))
        gate.onCommitted(facebook)
        // Handed over again after Facebook is showing: still YouTube's picture.
        assertFalse(gate.accept(facebook, "yt"))
        assertTrue(gate.accept(facebook, "fb"))
    }

    @Test
    fun `back and forth between sites, each keeps its own`() {
        val gate = gate()
        gate.open(youtube)
        assertTrue(gate.accept(youtube, "yt"))
        repeat(3) {
            gate.open(facebook)
            assertFalse("YouTube's logo is not Facebook's", gate.accept(facebook, "yt"))
            assertTrue(gate.accept(facebook, "fb"))
            gate.open(youtube)
            assertFalse("Facebook's logo is not YouTube's", gate.accept(youtube, "fb"))
            assertTrue(gate.accept(youtube, "yt"))
        }
    }

    @Test
    fun `an icon reported for another site than the page's is not taken`() {
        val gate = gate()
        gate.open(facebook)
        assertFalse(gate.accept(youtube, "yt"))
        // A redirect within the site (m. to www.) is the same site.
        gate.open("https://www.facebook.com/login")
        assertTrue(gate.accept("https://www.facebook.com/login", "fb"))
    }

    @Test
    fun `a site's new icon replaces its old one`() {
        val gate = gate()
        gate.open(youtube)
        assertTrue(gate.accept(youtube, "yt-old"))
        assertTrue(gate.accept(youtube, "yt-new"))
        assertTrue(FaviconStore.needsWrite("youtube.com.png", 1))
        assertFalse("the same picture is not written twice", FaviconStore.needsWrite("youtube.com.png", 1))
        assertTrue("a new picture is", FaviconStore.needsWrite("youtube.com.png", 2))
    }

    @Test
    fun `nothing is taken for the blank page a closed page leaves`() {
        val gate = gate()
        gate.open("about:blank")
        assertFalse(gate.accept("about:blank", "x"))
    }

    @Test
    fun `icons kept by the earlier version are dropped`() {
        val context = RuntimeEnvironment.getApplication()
        val old = File(context.filesDir, "favicons").apply { mkdirs() }
        File(old, "facebook.com.png").writeText("YouTube's logo")
        FaviconStore.load(context, facebook)
        FaviconStore.awaitWrites()
        assertFalse(old.exists())
        assertEquals(null, FaviconStore.load(context, facebook))
    }
}
