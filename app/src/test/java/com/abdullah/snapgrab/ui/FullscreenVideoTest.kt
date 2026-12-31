package com.abdullah.snapgrab.ui

import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A page's fullscreen button hands the WebView's video view over; it has to be shown,
 * and both ways out (the page, and Back) have to end it on both sides.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FullscreenVideoTest {

    private val context get() = RuntimeEnvironment.getApplication()

    private class Callback : WebChromeClient.CustomViewCallback {
        var hidden = 0
        override fun onCustomViewHidden() {
            hidden++
        }
    }

    @Test
    fun `the WebView's fullscreen request reaches the session`() {
        val session = BrowserSessionHolder().obtain(context)
        val video = View(context)
        val callback = Callback()

        session.webView.webChromeClient!!.onShowCustomView(video, callback)
        assertSame(video, session.fullscreen.view)

        session.webView.webChromeClient!!.onHideCustomView()
        assertNull(session.fullscreen.view)
        // The page ended it, so there is nobody to tell.
        assertEquals(0, callback.hidden)
    }

    @Test
    fun `leaving with Back tells the page`() {
        val fullscreen = FullscreenVideo()
        val callback = Callback()
        fullscreen.show(View(context), callback)

        fullscreen.exit()

        assertNull(fullscreen.view)
        assertEquals(1, callback.hidden)
        // A second Back has nothing left to end.
        fullscreen.exit()
        assertEquals(1, callback.hidden)
    }

    @Test
    fun `a second request while fullscreen is turned down`() {
        val fullscreen = FullscreenVideo()
        val first = View(context)
        fullscreen.show(first, Callback())
        val second = Callback()

        fullscreen.show(View(context), second)

        assertSame(first, fullscreen.view)
        assertEquals(1, second.hidden)
    }

    @Test
    fun `the video covers the window and is taken down again`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        val before = content.childCount
        val video = View(activity)

        val undo = showFullscreenVideo(activity, video)

        assertEquals(before + 1, content.childCount)
        val frame = content.getChildAt(content.childCount - 1) as ViewGroup
        assertSame(video, frame.getChildAt(0))
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, frame.layoutParams.width)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, frame.layoutParams.height)

        undo()

        assertEquals(before, content.childCount)
        // Detached, so the WebView can take it back.
        assertNull(video.parent)
    }
}
