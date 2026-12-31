package com.abdullah.snapgrab.browser

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.webkit.WebResourceRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import com.abdullah.snapgrab.ui.BrowserSessionHolder

/**
 * Links the WebView cannot load go to other apps, and a page must not be able to use
 * that to reach into this app or to grant anything.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExternalLinkTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val own get() = app.packageName

    private fun otherApp(url: String) = linkTarget(url, own) as LinkTarget.OtherApp

    /** Makes startActivity throw ActivityNotFoundException for an intent nothing handles, as on a phone. */
    @Before
    fun failUnresolvedStarts() {
        shadowOf(app).checkActivities(true)
    }

    @Test
    fun `web pages stay in the WebView`() {
        listOf(
            "https://www.youtube.com/watch?v=abc",
            "http://example.test/",
            "HTTPS://EXAMPLE.TEST/",
            "about:blank",
            "data:text/html,hi",
            "blob:https://example.test/1234",
        ).forEach { assertEquals(it, LinkTarget.InWebView, linkTarget(it, own)) }
    }

    @Test
    fun `other schemes open another app`() {
        listOf(
            "market://details?id=com.whatsapp",
            "tel:+8801700000000",
            "mailto:someone@example.test",
            "whatsapp://send?text=hi",
        ).forEach { url ->
            val intent = otherApp(url).intent
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(Uri.parse(url), intent.data)
            assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        }
    }

    @Test
    fun `an intent link is parsed and keeps its package`() {
        val target = otherApp(
            "intent://send?text=hi#Intent;scheme=whatsapp;package=com.whatsapp;end",
        )
        assertEquals(Uri.parse("whatsapp://send?text=hi"), target.intent.data)
        assertEquals("com.whatsapp", target.intent.`package`)
        assertTrue(target.intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertNull(target.fallbackUrl)
    }

    @Test
    fun `an intent link loses its component, selector and flags`() {
        val target = otherApp(
            "intent://x#Intent;scheme=foo;component=com.other/.Secret;" +
                "SEL;component=com.other/.Hidden;end;" +
                "launchFlags=0x43;end",
        )
        assertNull(target.intent.component)
        assertNull(target.intent.selector)
        assertEquals(0, target.intent.flags)
    }

    @Test
    fun `a selector cannot smuggle this app back in`() {
        val target = otherApp(
            "intent://x#Intent;scheme=foo;SEL;component=$own/.download.DownloadService;end;end",
        )
        assertNull(target.intent.selector)
        assertNull(target.intent.component)
    }

    @Test
    fun `an intent link addressed to this app is dropped`() {
        assertEquals(
            LinkTarget.Dropped,
            linkTarget("intent://x#Intent;scheme=foo;package=$own;end", own),
        )
        assertEquals(
            LinkTarget.Dropped,
            linkTarget("intent:#Intent;component=$own/.ui.MainActivity;package=$own;end", own),
        )
    }

    @Test
    fun `local files and providers are never handed out`() {
        assertEquals(LinkTarget.Dropped, linkTarget("file:///sdcard/a.mp4", own))
        assertEquals(LinkTarget.Dropped, linkTarget("content://media/external/1", own))
        assertEquals(
            LinkTarget.Dropped,
            linkTarget("intent://media/external/1#Intent;scheme=content;end", own),
        )
    }

    @Test
    fun `a malformed intent link is dropped`() {
        assertEquals(LinkTarget.Dropped, linkTarget("intent://x#Intent;S.oops", own))
    }

    @Test
    fun `only a web fallback url is kept`() {
        val web = otherApp(
            "intent://x#Intent;scheme=foo;" +
                "S.browser_fallback_url=https%3A%2F%2Fexample.test%2Fapp;end",
        )
        assertEquals("https://example.test/app", web.fallbackUrl)

        val script = otherApp(
            "intent://x#Intent;scheme=foo;S.browser_fallback_url=javascript%3Aalert(1);end",
        )
        assertNull(script.fallbackUrl)
    }

    @Test
    fun `with no app to open it the fallback page is returned`() {
        val target = otherApp(
            "intent://x#Intent;scheme=nobodyhandles;" +
                "S.browser_fallback_url=https%3A%2F%2Fexample.test%2Ffallback;end",
        )
        assertEquals("https://example.test/fallback", openInOtherApp(app, target))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `with no app and no fallback nothing happens`() {
        assertNull(openInOtherApp(app, otherApp("nobodyhandles://x")))
    }

    @Test
    fun `an app that handles it is started`() {
        val handler = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = "com.whatsapp"
                name = "com.whatsapp.Main"
                exported = true
                applicationInfo = ApplicationInfo().apply { packageName = "com.whatsapp" }
            }
        }
        val target = otherApp("whatsapp://send?text=hi")
        shadowOf(app.packageManager).addResolveInfoForIntent(target.intent, handler)

        assertNull(openInOtherApp(app, target))

        val started = shadowOf(app).nextStartedActivity
        assertEquals(Uri.parse("whatsapp://send?text=hi"), started.data)
        assertTrue(started.hasCategory(Intent.CATEGORY_BROWSABLE))
    }

    @Test
    fun `a link that resolves to this app is not started`() {
        val ours = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = own
                name = "$own.ui.MainActivity"
                applicationInfo = ApplicationInfo().apply { packageName = own }
            }
        }
        val target = otherApp("snapgrabtest://x")
        shadowOf(app.packageManager).addResolveInfoForIntent(target.intent, ours)

        assertNull(openInOtherApp(app, target))
        assertNull(shadowOf(app).nextStartedActivity)
    }

    private fun request(
        url: String,
        gesture: Boolean = true,
        mainFrame: Boolean = true,
        redirect: Boolean = false,
    ) = object : WebResourceRequest {
        override fun getUrl() = Uri.parse(url)
        override fun isForMainFrame() = mainFrame
        override fun isRedirect() = redirect
        override fun hasGesture() = gesture
        override fun getMethod() = "GET"
        override fun getRequestHeaders() = emptyMap<String, String>()
    }

    /** The WebView client wiring: true means the WebView does not try to load it. */
    @Test
    fun `the browser keeps web links and takes over the rest`() {
        val webView = BrowserSessionHolder().obtain(app).webView
        fun overrides(url: String) = webView.webViewClient.shouldOverrideUrlLoading(webView, request(url))

        assertEquals(false, overrides("https://example.test/"))
        assertEquals(true, overrides("market://details?id=com.whatsapp"))
        assertEquals(true, overrides("file:///sdcard/a.mp4"))
    }

    @Test
    fun `only a tap or a redirect of the page itself may leave for another app`() {
        assertTrue(mayOpenOtherApp(hasGesture = true, isRedirect = false, isForMainFrame = true))
        assertTrue(mayOpenOtherApp(hasGesture = true, isRedirect = false, isForMainFrame = false))
        assertTrue(mayOpenOtherApp(hasGesture = false, isRedirect = true, isForMainFrame = true))
        // A script navigating on load, and anything an iframe does on its own.
        assertEquals(false, mayOpenOtherApp(hasGesture = false, isRedirect = false, isForMainFrame = true))
        assertEquals(false, mayOpenOtherApp(hasGesture = false, isRedirect = false, isForMainFrame = false))
        assertEquals(false, mayOpenOtherApp(hasGesture = false, isRedirect = true, isForMainFrame = false))
    }

    /** A page cannot throw the user into the Play Store (or anywhere) without a tap. */
    @Test
    fun `a link with no tap behind it opens nothing`() {
        val webView = BrowserSessionHolder().obtain(app).webView
        val handler = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = "com.android.vending"
                name = "com.android.vending.Store"
                exported = true
                applicationInfo = ApplicationInfo().apply { packageName = "com.android.vending" }
            }
        }
        val url = "market://details?id=com.whatsapp"
        shadowOf(app.packageManager).addResolveInfoForIntent(otherApp(url).intent, handler)

        val handled = webView.webViewClient.shouldOverrideUrlLoading(webView, request(url, gesture = false))

        assertEquals(true, handled)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    /**
     * An ad iframe sends an intent link no app handles, hoping its fallback page replaces
     * the whole page. Even with a tap, the fallback is only honoured for the main frame.
     */
    @Test
    fun `an iframe cannot use a fallback page to navigate the top page`() {
        val webView = BrowserSessionHolder().obtain(app).webView
        val url = "intent://x#Intent;scheme=nobodyhandles;S.browser_fallback_url=https%3A%2F%2Fevil.test%2F;end"

        webView.webViewClient.shouldOverrideUrlLoading(webView, request(url, mainFrame = false))
        assertNull(shadowOf(webView).lastLoadedUrl)

        webView.webViewClient.shouldOverrideUrlLoading(webView, request(url, mainFrame = true))
        assertEquals("https://evil.test/", shadowOf(webView).lastLoadedUrl)
    }
}
