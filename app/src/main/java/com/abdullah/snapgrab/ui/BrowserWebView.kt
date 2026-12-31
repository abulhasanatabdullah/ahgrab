package com.abdullah.snapgrab.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewFeature
import com.abdullah.snapgrab.browser.BrowserPrefs
import com.abdullah.snapgrab.browser.BrowserState
import com.abdullah.snapgrab.browser.FrameDetectorScript
import com.abdullah.snapgrab.browser.FrameVideos
import com.abdullah.snapgrab.browser.PageTools

/**
 * What every WebView of the browser shares, a tab's page and a pop-up it opens alike, so
 * the two are one browser to the sites: the same profile, cookies and settings.
 *
 * Call it first, before anything else touches the WebView: a profile can only be chosen
 * on an untouched one.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun WebView.applyBrowserSettings(context: Context, incognito: Boolean) {
    if (incognito && WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        ProfileStore.getInstance().getOrCreateProfile(BrowserSessionHolder.INCOGNITO_PROFILE)
        WebViewCompat.setProfile(this, BrowserSessionHolder.INCOGNITO_PROFILE)
    }
    layoutParams = ViewGroup.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        loadWithOverviewMode = true
        useWideViewPort = true
        builtInZoomControls = true
        textZoom = BrowserPrefs.textZoom(context)
        displayZoomControls = false
        mediaPlaybackRequiresUserGesture = true
        // Web pages only. Neither is used, and a page has no business reading the
        // app's files or another app's content provider.
        allowFileAccess = false
        allowContentAccess = false
        // A page may open a window only from the user's own tap.
        javaScriptCanOpenWindowsAutomatically = false
    }
    hideWebViewMarks()
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
}

/**
 * Sites see an ordinary mobile browser, not a WebView inside a particular app.
 * (`navigator.userAgentData` is the WebView's own and still names it: it is left alone.)
 */
// RestrictedApi: androidx.webkit keeps the header's switch for itself now. Few WebViews
// still have it, and it is asked for first.
@SuppressLint("RestrictedApi")
private fun WebView.hideWebViewMarks() {
    settings.userAgentString?.let { settings.userAgentString = PageTools.browserUserAgent(it) }

    // No X-Requested-With header naming the app, where the WebView allows turning it off.
    if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
        WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
    }
}

/**
 * Runs the detector script in every frame of every page (see [FrameDetectorScript]) and
 * hands what it finds to [state].
 *
 * Why this channel, and not `addJavascriptInterface`: that puts a live Java object in
 * front of every page and every frame, whoever's they are. A `WebMessageListener` is a
 * one-way string pipe: the page can only post text, which [FrameVideos.parse] then
 * distrusts (size, shape, web addresses only), and no reply is ever sent. Any origin is
 * let in, because a video can be in any frame of any site; the script and the listener
 * give a page nothing it could not already do by writing text.
 *
 * On a WebView too old for either feature nothing is installed, and the browser keeps
 * what it had: the network sniffer and the scan when a page finishes.
 */
internal fun WebView.installFrameDetector(state: BrowserState, userAgent: String) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
        !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    ) return
    val anyOrigin = setOf("*")
    runCatching {
        WebViewCompat.addWebMessageListener(
            this,
            FrameDetectorScript.CHANNEL,
            anyOrigin,
        ) { _, message, _, isMainFrame, _ ->
            if (message.type != WebMessageCompat.TYPE_STRING) return@addWebMessageListener
            val found = FrameVideos.parse(message.data) ?: return@addWebMessageListener
            if (isMainFrame && FrameVideos.isFromAnotherPage(found.frameUrl, state.currentUrl)) {
                return@addWebMessageListener
            }
            found.sources.forEach {
                state.addSniffed(it, withPageContext(emptyMap(), found.frameUrl, userAgent))
            }
            if (found.hasVideo) state.markVideoOnPage()
        }
        WebViewCompat.addDocumentStartJavaScript(this, FrameDetectorScript.SOURCE, anyOrigin)
    }
}
