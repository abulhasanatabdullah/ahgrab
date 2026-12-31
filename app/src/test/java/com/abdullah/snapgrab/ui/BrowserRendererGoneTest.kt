package com.abdullah.snapgrab.ui

import android.webkit.RenderProcessGoneDetail
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A WebView renderer that dies unhandled takes the whole app process with it, and every
 * running download along with it. These pin the handling: the callback claims the death,
 * the dead WebView is detached and destroyed, and the holder builds a fresh session that
 * offers the lost page again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrowserRendererGoneTest {

    private val context get() = RuntimeEnvironment.getApplication()

    private fun gone(crashed: Boolean) = object : RenderProcessGoneDetail() {
        override fun didCrash() = crashed
        override fun rendererPriorityAtExit() = 0
    }

    @Test
    fun `the callback reports the death as handled`() {
        val holder = BrowserSessionHolder()
        val webView = holder.obtain(context).webView

        val handled = webView.webViewClient.onRenderProcessGone(webView, gone(crashed = false))

        assertTrue("returning false lets the system kill the app process", handled)
    }

    @Test
    fun `the dead WebView is detached and destroyed`() {
        val holder = BrowserSessionHolder()
        val dead = holder.obtain(context)
        // What the screen holds is the WebView's pull-to-refresh container, not the
        // WebView itself.
        val parent = FrameLayout(context).apply { addView(dead.container) }

        dead.webView.webViewClient.onRenderProcessGone(dead.webView, gone(crashed = true))

        assertEquals(0, parent.childCount)
        assertNull(dead.webView.parent)
        assertTrue(shadowOf(dead.webView).wasDestroyCalled())
        assertTrue(dead.isDestroyed)
    }

    @Test
    fun `the next obtain builds a new session that offers the lost page`() {
        val holder = BrowserSessionHolder()
        val dead = holder.obtain(context)
        dead.state.openPage()
        dead.state.onNavigatedTo("https://m.youtube.com/watch?v=abc")

        dead.webView.webViewClient.onRenderProcessGone(dead.webView, gone(crashed = false))
        val fresh = holder.obtain(context)

        assertNotSame(dead, fresh)
        assertNotSame(dead.webView, fresh.webView)
        assertFalse(fresh.isDestroyed)
        assertEquals("https://m.youtube.com/watch?v=abc", fresh.state.pageGoneUrl)
        // The replacement starts on the site list, where the notice is shown.
        assertFalse(fresh.state.pageVisible)
        // Only one replacement: asking again returns the same live session.
        assertSame(fresh, holder.obtain(context))
    }

    @Test
    fun `reopening a page clears the notice`() {
        val holder = BrowserSessionHolder()
        val dead = holder.obtain(context)
        dead.state.openPage()
        dead.state.onNavigatedTo("https://example.test/video")
        dead.webView.webViewClient.onRenderProcessGone(dead.webView, gone(crashed = true))

        val fresh = holder.obtain(context)
        fresh.state.openPage()

        assertNull(fresh.state.pageGoneUrl)
    }

    @Test
    fun `a renderer that died behind the bare site list leaves no notice`() {
        val holder = BrowserSessionHolder()
        val dead = holder.obtain(context)

        dead.webView.webViewClient.onRenderProcessGone(dead.webView, gone(crashed = false))

        assertNull(holder.obtain(context).state.pageGoneUrl)
    }

    @Test
    fun `reload target needs an open page with a url`() {
        assertEquals("https://x.test/v", reloadTargetAfterRendererGone(true, "https://x.test/v"))
        assertNull(reloadTargetAfterRendererGone(false, "https://x.test/v"))
        assertNull(reloadTargetAfterRendererGone(true, ""))
        assertNull(reloadTargetAfterRendererGone(true, "   "))
    }

    @Test
    fun `the log line tells a crash from a kill`() {
        assertTrue(rendererGoneLogMessage(didCrash = true, url = "").contains("crashed"))
        assertTrue(rendererGoneLogMessage(didCrash = false, url = "").contains("killed by the system"))
    }

    @Test
    fun `the log line never carries the page url`() {
        val url = "https://cdn.example.test/v.m3u8?token=s3cret&sig=abc"

        val line = rendererGoneLogMessage(didCrash = true, url = url)

        assertFalse(line.contains("s3cret"))
        assertFalse(line.contains("cdn.example.test"))
        assertTrue(line.contains("<redacted-url>"))
    }

    @Test
    fun `tabs whose renderer died keep their addresses`() {
        val holder = BrowserSessionHolder()
        val first = holder.obtain(context)
        first.state.openPage()
        first.state.onNavigatedTo("https://one.test/")
        holder.newTab(context, "https://two.test/")
        val second = holder.obtain(context)
        second.state.onNavigatedTo("https://two.test/")

        first.webView.webViewClient.onRenderProcessGone(first.webView, gone(crashed = false))
        second.webView.webViewClient.onRenderProcessGone(second.webView, gone(crashed = false))

        assertEquals(listOf("https://one.test/", "https://two.test/"), holder.tabs.map { it.url })
        // Shown again, then kept: the address is still there for the next run.
        holder.obtain(context)
        assertEquals(listOf("https://one.test/", "https://two.test/"), holder.tabs.map { it.url })
    }
}
