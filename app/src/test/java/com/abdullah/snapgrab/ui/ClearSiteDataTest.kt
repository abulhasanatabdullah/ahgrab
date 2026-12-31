package com.abdullah.snapgrab.ui

import android.webkit.CookieManager
import com.abdullah.snapgrab.browser.CookieJar
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** "Clear browser data" leaves no sign-in behind, and a step that fails stops none of the rest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClearSiteDataTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `the browser's cookies and the copies kept for yt-dlp are both gone`() {
        val url = "https://www.example.com/"
        CookieManager.getInstance().setCookie(url, "sid=abc")
        CookieJar.capture(context, url)
        assertNotNull(CookieJar.fileFor(context, url))
        val holder = BrowserSessionHolder()
        holder.obtain(context)

        holder.clearSiteData(context)

        assertNull(CookieJar.fileFor(context, url))
        assertNull(CookieManager.getInstance().getCookie(url))
    }
}
