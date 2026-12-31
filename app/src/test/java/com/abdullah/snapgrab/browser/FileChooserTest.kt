package com.abdullah.snapgrab.browser

import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.ComponentActivity
import com.abdullah.snapgrab.ui.BrowserSessionHolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A page's "choose a file" is always answered once, whatever ends it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FileChooserTest {

    @Test
    fun `a chosen file is given to the page once`() {
        val hold = FileChooserHold<String>()
        val answers = mutableListOf<String?>()
        hold.begin { answers += it }
        hold.finish("a")
        hold.finish("b")
        hold.cancel()
        assertEquals(listOf<String?>("a"), answers)
        assertFalse(hold.isWaiting)
    }

    @Test
    fun `cancelling answers nothing, so the page's button works again`() {
        val hold = FileChooserHold<String>()
        val answers = mutableListOf<String?>()
        hold.begin { answers += it }
        hold.cancel()
        assertEquals(listOf<String?>(null), answers)
    }

    @Test
    fun `a newer request answers the older one with nothing`() {
        val hold = FileChooserHold<String>()
        val first = mutableListOf<String?>()
        val second = mutableListOf<String?>()
        hold.begin { first += it }
        hold.begin { second += it }
        hold.finish("x")
        assertEquals(listOf<String?>(null), first)
        assertEquals(listOf<String?>("x"), second)
    }

    private class Callback : ValueCallback<Array<Uri>> {
        val answers = mutableListOf<Array<Uri>?>()
        override fun onReceiveValue(value: Array<Uri>?) {
            answers += value
        }
    }

    private class Params : WebChromeClient.FileChooserParams() {
        override fun getMode() = MODE_OPEN_MULTIPLE
        override fun getAcceptTypes() = arrayOf("image/*")
        override fun isCaptureEnabled() = true
        override fun getTitle(): CharSequence? = null
        override fun getFilenameHint(): String? = null
        override fun createIntent() = android.content.Intent(android.content.Intent.ACTION_GET_CONTENT).setType("image/*")
    }

    @Test
    fun `closing the tab answers a waiting picker with nothing`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val session = BrowserSessionHolder().obtain(activity)
        val callback = Callback()
        val handled = session.webView.webChromeClient!!.onShowFileChooser(session.webView, callback, Params())
        assertTrue(handled)
        assertTrue(callback.answers.isEmpty())

        session.destroy()
        assertEquals(1, callback.answers.size)
        assertNull(callback.answers[0])
    }

    @Test
    fun `a new request while one waits answers the first with nothing`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val session = BrowserSessionHolder().obtain(activity)
        val first = Callback()
        val second = Callback()
        val client = session.webView.webChromeClient!!
        client.onShowFileChooser(session.webView, first, Params())
        client.onShowFileChooser(session.webView, second, Params())
        assertEquals(1, first.answers.size)
        assertNull(first.answers[0])
        assertTrue(second.answers.isEmpty())
        session.destroy()
    }

    @Test
    fun `without an activity the WebView is left to cancel it`() {
        val session = BrowserSessionHolder().obtain(org.robolectric.RuntimeEnvironment.getApplication())
        val callback = Callback()
        val handled = session.webView.webChromeClient!!.onShowFileChooser(session.webView, callback, Params())
        assertFalse(handled)
        session.destroy()
    }
}
