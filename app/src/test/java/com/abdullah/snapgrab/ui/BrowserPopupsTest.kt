package com.abdullah.snapgrab.ui

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.ComponentActivity
import com.abdullah.snapgrab.browser.BrowserState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** A pop-up downloads and uploads files as the page behind it does. */
@RunWith(RobolectricTestRunner::class)
class BrowserPopupsTest {

    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
    private val state = BrowserState(incognito = false)
    private val popups = BrowserPopups(activity, state)

    private fun openPopup(): WebView {
        val opener = WebView(activity)
        val message = Handler(Looper.getMainLooper()).obtainMessage().apply { obj = opener.WebViewTransport() }
        assertTrue(popups.open(opener, true, message))
        return popups.shown!!
    }

    private fun download(view: WebView, url: String, mimeType: String) {
        val listener = shadowOf(view).downloadListener
        assertNotNull(listener)
        listener.onDownloadStart(url, "Browser/1", null, mimeType, 10)
    }

    private val params = object : WebChromeClient.FileChooserParams() {
        override fun getMode() = MODE_OPEN
        override fun getAcceptTypes() = arrayOf<String>()
        override fun isCaptureEnabled() = false
        override fun getTitle(): CharSequence? = null
        override fun getFilenameHint(): String? = null
        override fun createIntent() = android.content.Intent(android.content.Intent.ACTION_GET_CONTENT)
    }

    @Test
    fun `a video link in a pop-up goes to the quality sheet`() {
        download(openPopup(), "https://files.example/clip.mp4", "video/mp4")
        assertEquals("https://files.example/clip.mp4", state.fileDownload?.url)
    }

    @Test
    fun `a risky file in a pop-up is asked about first`() {
        download(openPopup(), "https://files.example/app.apk", "application/vnd.android.package-archive")
        assertEquals("app.apk", state.riskyFile?.name)
    }

    @Test
    fun `a file picker still open when the pop-up closes is answered with nothing`() {
        val popup = openPopup()
        val answers = mutableListOf<Array<Uri>?>()
        val shown = shadowOf(popup).webChromeClient!!
            .onShowFileChooser(popup, ValueCallback<Array<Uri>> { answers += it }, params)
        assertTrue(shown)
        assertEquals(0, answers.size)

        popups.close()

        assertEquals(1, answers.size)
        assertNull(answers.single())
    }
}
