package com.abdullah.snapgrab.ui

import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.net.Uri
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.browser.AddressInput
import com.abdullah.snapgrab.browser.BrowserState
import com.abdullah.snapgrab.browser.CookieJar
import com.abdullah.snapgrab.browser.FileChooser
import com.abdullah.snapgrab.browser.FileDownload
import com.abdullah.snapgrab.browser.LinkTarget
import com.abdullah.snapgrab.browser.PopupRules
import com.abdullah.snapgrab.browser.linkTarget
import com.abdullah.snapgrab.browser.mayOpenOtherApp
import com.abdullah.snapgrab.browser.openInOtherApp

/**
 * The window a page opened from a tap (`window.open`: "Continue with Google" and the
 * like), shown over the page. The page behind stays alive as its `window.opener`, so the
 * sign-in can report back to it, and the two share one profile and its cookies.
 *
 * At most one at a time per tab, and only ever from the user's own tap. A tapped
 * `target=_blank` link is not a pop-up: it goes to a new tab (see [PopupRules]).
 * Main thread only.
 */
internal class BrowserPopups(
    /** The tab's own context wrapper, so a pop-up follows a recreated activity too. */
    private val context: Context,
    private val state: BrowserState,
) {
    /** The pop-up on screen, or null. */
    var shown: WebView? by mutableStateOf(null)
        private set

    /** The address the pop-up is at, so the user can see whose page asks for a password. */
    var address by mutableStateOf("")
        private set

    private var window: WebView? = null
    private var opener: WebView? = null
    private val handler = Handler(Looper.getMainLooper())

    // The pop-up's own, apart from the page's: the page behind moving on must not answer it.
    private val fileChooser = FileChooser { context }

    /** `onCreateWindow`: true when a window was handed to the page. */
    fun open(from: WebView, userGesture: Boolean, resultMsg: Message): Boolean {
        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
        if (!userGesture) return false
        close()

        // The link under the finger, if the tap was on one: it decides tab or pop-up.
        var tappedLink: String? = null
        val hit = from.hitTestResult
        val onLink = hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
            hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
        if (hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE) tappedLink = hit.extra
        if (hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
            // The hit names the picture, so the page is asked for the link around it.
            from.requestFocusNodeHref(
                Handler(Looper.getMainLooper()) { message ->
                    tappedLink = message.data.getString("url")
                    true
                }.obtainMessage(),
            )
        }

        val child = WebView(context)
        child.applyBrowserSettings(context, state.incognito)
        child.settings.userAgentString = from.settings.userAgentString
        window = child
        opener = from

        var decided = !onLink
        child.webViewClient = object : WebViewClient() {
            // The one place that sees the address first asked for, before any redirect.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (request.isForMainFrame) {
                    val url = request.url.toString()
                    handler.post {
                        if (decided || window !== view) return@post
                        decided = true
                        if (PopupRules.opensAsTab(tappedLink, url)) {
                            close()
                            state.newTabLink = url
                        } else {
                            show(view)
                        }
                    }
                }
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                when (val target = linkTarget(request.url.toString(), view.context.packageName)) {
                    LinkTarget.InWebView -> false
                    LinkTarget.Dropped -> true
                    is LinkTarget.OtherApp -> {
                        if (mayOpenOtherApp(request.hasGesture(), request.isRedirect, request.isForMainFrame)) {
                            openInOtherApp(view.context, target)?.let(view::loadUrl)
                        }
                        true
                    }
                }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (window !== view) return
                // A "choose a file" the old page was waiting on has nobody to answer to now.
                fileChooser.cancel()
                address = url
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (window === view) address = url
            }

            override fun onPageFinished(view: WebView, url: String) {
                keep(url)
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (window === view) close()
                return true
            }
        }
        child.webChromeClient = object : WebChromeClient() {
            // The sign-in closes itself once done.
            override fun onCloseWindow(view: WebView) {
                if (window === view) close()
            }

            // "Choose a file", the same as on the page behind.
            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams,
            ): Boolean = window === view && fileChooser.show(callback, params)
        }
        child.setDownloadListener { url, agent, contentDisposition, mimeType, _ ->
            if (window === child) download(child, url, agent, contentDisposition, mimeType)
        }

        transport.webView = child
        resultMsg.sendToTarget()

        // A window asked for by a button is up at once. One from a link waits to see where
        // it is going, but not for ever: a script may fill it without loading anything.
        if (decided) {
            show(child)
        } else {
            handler.postDelayed(
                {
                    if (!decided && window === child) {
                        decided = true
                        show(child)
                    }
                },
                SHOW_ANYWAY_MS,
            )
        }
        return true
    }

    private fun download(view: WebView, url: String, agent: String?, contentDisposition: String?, mimeType: String?) {
        val history = view.copyBackForwardList()
        val page = history.currentItem?.url?.takeIf { FileDownload.canQueue(it) }
        handlePageDownload(context, state, url, agent, contentDisposition, mimeType, page ?: opener?.url.orEmpty())
        // A window opened for this file alone would be left up, blank. One a script wrote
        // into has no address either, so the page is asked whether there is anything on it.
        if (BrowserSessionHolder.isBlankHistory(history.size, history.currentItem?.url)) {
            view.evaluateJavascript("document.body ? document.body.childElementCount : 0") { count ->
                if (window === view && (count?.toIntOrNull() ?: 0) == 0) close()
            }
        }
    }

    /** The screen was replaced or the tab left: the pop-up's picker answers nothing. */
    fun cancelFileChooser() = fileChooser.cancel()

    private fun show(view: WebView) {
        shown = view
        view.requestFocus()
    }

    /** A page in the pop-up is in: a sign-in's cookies go to disk and to the downloads. */
    private fun keep(url: String) {
        if (state.incognito) return
        CookieJar.capture(context, url)
        CookieJar.flushSoon()
    }

    fun close() {
        val closing = window ?: return
        window = null
        shown = null
        address = ""
        fileChooser.cancel()
        // What the sign-in set for the page behind, copied out and written now.
        opener?.url?.let(::keep)
        opener = null
        (closing.parent as? ViewGroup)?.removeView(closing)
        // Posted: this may run inside the window's own callback.
        handler.post { closing.destroy() }
    }

    private companion object {
        const val SHOW_ANYWAY_MS = 600L
    }
}

/** The pop-up over the page, with a close button; Back closes it too. */
@Composable
internal fun PopupOverlay(popups: BrowserPopups, modifier: Modifier = Modifier) {
    val window = popups.shown ?: return
    BackHandler { popups.close() }
    Surface(modifier.fillMaxSize()) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { popups.close() }) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.browser_popup_close),
                    )
                }
                Text(
                    text = AddressInput.siteName(popups.address).orEmpty(),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 4.dp, end = 12.dp),
                )
            }
            key(window) {
                // Clipped: a WebView draws outside its bounds, over the close button.
                AndroidView({ window }, Modifier.fillMaxWidth().weight(1f).clipToBounds())
            }
        }
    }
}
