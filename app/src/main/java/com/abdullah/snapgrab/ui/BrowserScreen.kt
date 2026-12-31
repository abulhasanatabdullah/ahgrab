package com.abdullah.snapgrab.ui

import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.platform.LocalConfiguration
import com.abdullah.snapgrab.browser.Bookmark
import com.abdullah.snapgrab.browser.BrowserPrefs
import com.abdullah.snapgrab.browser.HistoryEntry
import com.abdullah.snapgrab.browser.Suggestions
import kotlinx.coroutines.delay
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.produceState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import com.abdullah.snapgrab.browser.AddressInput
import com.abdullah.snapgrab.clipboard.ClipboardWatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.net.Uri
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.widget.Toast
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.core.net.toUri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.browser.BrowserState
import com.abdullah.snapgrab.browser.CandidateKind
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.abdullah.snapgrab.browser.BrowseBack
import com.abdullah.snapgrab.browser.BrowserHistory
import com.abdullah.snapgrab.browser.browseBack
import com.abdullah.snapgrab.browser.CookieJar
import com.abdullah.snapgrab.browser.PageTools
import com.abdullah.snapgrab.browser.FaviconStore
import com.abdullah.snapgrab.browser.FileChooser
import com.abdullah.snapgrab.browser.FileDownload
import com.abdullah.snapgrab.browser.IconGate
import com.abdullah.snapgrab.browser.PageError
import com.abdullah.snapgrab.browser.PageErrorKind
import com.abdullah.snapgrab.browser.PageDownload
import com.abdullah.snapgrab.browser.PageFile
import com.abdullah.snapgrab.browser.pageErrorKind
import com.abdullah.snapgrab.browser.LinkTarget
import com.abdullah.snapgrab.browser.linkTarget
import com.abdullah.snapgrab.browser.mayLoadFallback
import com.abdullah.snapgrab.browser.mayOpenOtherApp
import com.abdullah.snapgrab.browser.openInOtherApp
import com.abdullah.snapgrab.browser.MediaCandidate
import com.abdullah.snapgrab.browser.MediaDetector
import com.abdullah.snapgrab.browser.SniffedMedia
import com.abdullah.snapgrab.browser.ManifestProbe
import com.abdullah.snapgrab.browser.PageVideo
import com.abdullah.snapgrab.browser.PageVideos
import com.abdullah.snapgrab.browser.DEFAULT_SITES
import com.abdullah.snapgrab.browser.FabPlacement
import com.abdullah.snapgrab.browser.PrivateCookies
import com.abdullah.snapgrab.browser.SiteShortcut
import com.abdullah.snapgrab.browser.SiteStore
import com.abdullah.snapgrab.core.HttpHeaders
import com.abdullah.snapgrab.core.LinkCheck
import com.abdullah.snapgrab.core.SensitiveDataRedactor
import kotlin.math.roundToInt

/**
 * The browser's page, history and sniffed media.
 *
 * Kept for as long as the activity lives rather than as long as the Browse tab is on
 * screen. When the WebView belonged to [BrowserScreen], switching to Home or Downloads
 * and back destroyed it, and with it the page, the back stack and any half-finished
 * sign-in.
 */
class BrowserSession internal constructor(
    val state: BrowserState,
    val webView: WebView,
    /** A page's video playing fullscreen, if one is. */
    val fullscreen: FullscreenVideo = FullscreenVideo(),
    /**
     * What goes on screen: the WebView inside a pull-to-refresh layout. A WebView does
     * not take part in Compose's nested scrolling, so Compose's own pull-to-refresh
     * never learns where the page is; this layout asks the WebView itself.
     */
    val container: SwipeRefreshLayout = SwipeRefreshLayout(webView.context).apply { addView(webView) },
    /** The WebView's own User-Agent, for turning "Desktop site" off again. */
    private val mobileUserAgent: String = "",
    /**
     * The context the WebView was made with, re-pointed at each new activity that shows
     * it (see [BrowserSessionHolder.attach]). Null only in tests that make a bare session.
     */
    internal val contextHolder: MutableContextWrapper? = null,
    /** The window the page opened from a tap, if one is up. */
    internal val popups: BrowserPopups = BrowserPopups(webView.context, state),
    /** The page's open "choose a file" request, if any; answered "nothing" whenever the page goes. */
    internal val fileChooser: FileChooser = FileChooser { webView.context },
) {
    /** The page's and its pop-up's open "choose a file" requests are answered "nothing". */
    internal fun cancelFileChoosers() {
        fileChooser.cancel()
        popups.cancelFileChooser()
    }

    /** Switches "Desktop site" and reloads the page as the other kind of browser. */
    fun setDesktopMode(on: Boolean) {
        if (isDestroyed || state.desktopMode == on) return
        state.desktopMode = on
        webView.settings.userAgentString = if (on) PageTools.desktopUserAgent(mobileUserAgent) else mobileUserAgent
        if (state.hasPage) webView.reload()
    }

    /** Once true, [webView] must not be called into again. */
    var isDestroyed = false
        private set

    internal fun destroy() {
        if (isDestroyed) return
        isDestroyed = true
        popups.close()
        fileChooser.cancel()
        webView.stopLoading()
        webView.destroy()
    }

    /**
     * Closes the page, keeping the WebView (and its cookies). A blank document replaces
     * it so nothing on it — a video, a feed's scripts — keeps running out of sight; the
     * back stack goes when the next real page loads (see [BrowserState.historyResetPending]).
     */
    internal fun closePage() {
        if (isDestroyed) return
        popups.close()
        fileChooser.cancel()
        webView.stopLoading()
        webView.loadUrl(BLANK_PAGE)
        state.closePage()
    }

    /**
     * A WebView whose renderer has gone cannot be used for anything, not even
     * stopLoading: it is taken out of the view tree and destroyed, and that is all.
     */
    internal fun discardAfterRendererGone() {
        if (isDestroyed) return
        isDestroyed = true
        popups.close()
        fileChooser.cancel()
        (webView.parent as? ViewGroup)?.removeView(webView)
        (container.parent as? ViewGroup)?.removeView(container)
        webView.destroy()
    }
}

/**
 * What the replacement session offers to reopen: the page that was open, if there was
 * one. A renderer that died behind the bare site list lost nothing worth a notice.
 */
internal fun reloadTargetAfterRendererGone(hadPage: Boolean, currentUrl: String): String? =
    currentUrl.takeIf { hadPage && it.isNotBlank() }

/**
 * The colour behind a page, which is what shows wherever the page paints no background of
 * its own.
 *
 * In the dark theme that is the app's dark background only when the WebView can darken
 * pages too. An older WebView (before algorithmic darkening; seen with 83 on Android 11)
 * renders pages as authored, so a page with no background of its own put its default black
 * text on the app's dark navy and could not be read. White is what such a page was written for.
 */
internal fun browserPageBackground(appBackground: Int, dark: Boolean, darkeningSupported: Boolean): Int =
    if (dark && !darkeningSupported) android.graphics.Color.WHITE else appBackground

/**
 * Starts a file that is not a video or audio in the system's download manager, with the
 * cookies of the tab it came from: a private tab's own, never the normal tabs'. Says what
 * happened, since the download itself shows only in the notification shade.
 */
internal fun startFileDownload(context: Context, file: PageDownload, incognito: Boolean) {
    val cookies = if (incognito) {
        BrowserSessionHolder.privateCookiesFor(file.url)
    } else {
        runCatching { CookieManager.getInstance().getCookie(file.url) }.getOrNull().orEmpty()
    }
    val message = when (FileDownload.enqueue(context, file, cookies)) {
        FileDownload.Result.Started -> context.getString(R.string.browser_file_downloading, file.name)
        FileDownload.Result.NeedsStorageAccess -> context.getString(R.string.browser_file_needs_storage)
        FileDownload.Result.Failed -> context.getString(R.string.browser_file_cannot)
    }
    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
}

/**
 * A link straight to a file, which a WebView cannot show: a tab's page and a pop-up hand
 * theirs here. A video or audio goes to the quality sheet, with the same Referer,
 * User-Agent and cookies as everything else the browser hands to a download; anything
 * else goes to the system's download manager. [pageUrl] is the page the link was on.
 */
internal fun handlePageDownload(
    context: Context,
    state: BrowserState,
    url: String,
    userAgent: String?,
    contentDisposition: String?,
    mimeType: String?,
    pageUrl: String,
) {
    val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
    if (LinkCheck.isDownloadable(url) && PageFile.isMedia(url, mimeType, name)) {
        if (!state.incognito) CookieJar.capture(context, url)
        state.fileDownload = MediaCandidate(
            url = url,
            label = name,
            detail = url.toUri().host.orEmpty(),
            kind = CandidateKind.DIRECT,
            headers = withPageContext(emptyMap(), pageUrl, userAgent.orEmpty()),
        )
    } else if (!FileDownload.canQueue(url)) {
        // A blob: or data: address only the page itself can read.
        Toast.makeText(context, R.string.browser_file_cannot, Toast.LENGTH_LONG).show()
    } else {
        val file = FileDownload.forPage(url, userAgent, contentDisposition, mimeType, pageUrl)
        if (FileDownload.isRisky(file.name, file.mimeType)) {
            state.riskyFile = file
        } else {
            startFileDownload(context, file, state.incognito)
        }
    }
}

/** The URL goes through [SensitiveDataRedactor]: page URLs carry tokens and signatures. */
internal fun rendererGoneLogMessage(didCrash: Boolean, url: String): String {
    val cause = if (didCrash) "crashed" else "was killed by the system (likely low memory)"
    val page = SensitiveDataRedactor.redact(url).ifEmpty { "no page" }
    return "WebView renderer $cause on $page; replacing the browser session"
}

@SuppressLint("SetJavaScriptEnabled")
internal fun createBrowserSession(
    activityContext: Context,
    onRendererGone: (view: WebView, didCrash: Boolean) -> Unit,
    incognito: Boolean = false,
): BrowserSession {
    // The WebView outlives the activity it was made in (a theme or language change makes
    // a new one; see BrowserSessionHolder), so it, and everything here that keeps a
    // context, holds this wrapper, pointed at whichever activity now shows it. Holding the
    // first activity itself would keep that dead activity alive, and dialogs the page
    // opens, or links handed to other apps, would go to a window that is gone.
    val context = MutableContextWrapper(activityContext)
    val state = BrowserState(incognito)
    val fullscreen = FullscreenVideo()
    // A private tab keeps nothing: not the history, not its searches, not its sites'
    // icons, and none of its cookies are copied out for downloads. What it remembers
    // while open lives in a WebView profile of its own (see BrowserSessionHolder).
    val keeps = !incognito
    // Which site icons are this WebView's pages' own; see IconGate.
    val iconGate = IconGate<Bitmap> { a, b -> a.sameAs(b) }
    // Where the download button may sit without hiding the page; see FabRoom.
    val fabCheck = FabRoomCheck(state)
    val popups = BrowserPopups(context, state)
    val fileChooser = FileChooser { context }
    val webView = WebView(context).apply {
        // First, before anything else touches this WebView.
        applyBrowserSettings(context, incognito)
        settings.setSupportMultipleWindows(true)

        // Read here on the main thread: shouldInterceptRequest runs on the WebView's
        // worker threads, where touching settings is not safe.
        val userAgent = settings.userAgentString.orEmpty()

        // Videos in frames and shadow DOM, and the ones a page adds late.
        installFrameDetector(state, userAgent)

        webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                // A "choose a file" the old page was waiting on has nobody to answer to now.
                fileChooser.cancel()
                iconGate.onNavigationStarted(url)
                // The blank page a closed page is replaced with is not a page of its own.
                if (url == BLANK_PAGE) return
                state.onNavigatedTo(url)
                state.requestedUrl = url
                state.loading = true
                state.loadError = null
                state.canGoBack = view.canGoBack()
                state.canGoForward = view.canGoForward()
            }

            /**
             * YouTube, Instagram and TikTok are single-page apps: opening a video
             * calls history.pushState instead of loading a document, so
             * onPageStarted/onPageFinished never fire and the URL we hand yt-dlp
             * would stay stuck on the feed. This callback does fire for those.
             */
            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                iconGate.onCommitted(url)
                if (url == BLANK_PAGE) return
                if (url != state.currentUrl) {
                    state.onNavigatedTo(url)
                    if (keeps) CookieJar.capture(context, url)
                    state.pageTitle = view.title.orEmpty()
                    // A single-page app moving on (YouTube's next video) is a visit too.
                    if (keeps && state.loadError == null) BrowserHistory.record(context, url, state.pageTitle)
                    checkDocumentScrolls(view, state)
                    fabCheck.schedule(view, again = true)
                }
                state.canGoBack = view.canGoBack()
                state.canGoForward = view.canGoForward()
            }

            /**
             * Web pages stay in the WebView; any other scheme (intent://, market://,
             * tel:, mailto:, whatsapp://) goes to the app that handles it, or the page
             * would end on ERR_UNKNOWN_URL_SCHEME. See [linkTarget] for what keeps
             * that safe.
             */
            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean = when (val target = linkTarget(request.url.toString(), view.context.packageName)) {
                LinkTarget.InWebView -> {
                    if (request.isForMainFrame) state.requestedUrl = request.url.toString()
                    false
                }
                LinkTarget.Dropped -> true
                is LinkTarget.OtherApp -> {
                    // Cancelled either way; only a link the user asked for is opened.
                    if (mayOpenOtherApp(request.hasGesture(), request.isRedirect, request.isForMainFrame)) {
                        val fallback = openInOtherApp(view.context, target)
                        if (mayLoadFallback(request.isForMainFrame)) fallback?.let(view::loadUrl)
                    }
                    true
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (url == BLANK_PAGE) return
                // The first page after a close: drop everything before it, so Back from
                // here leaves the browser instead of reopening what was closed.
                if (state.historyResetPending) {
                    view.clearHistory()
                    state.historyResetPending = false
                }
                state.currentUrl = url
                state.pageTitle = view.title.orEmpty()
                state.canGoBack = view.canGoBack()
                state.canGoForward = view.canGoForward()
                state.loading = false
                (view.parent as? SwipeRefreshLayout)?.isRefreshing = false
                // A page that failed shows the WebView's error page under the same address:
                // not a visit worth keeping.
                if (keeps && state.loadError == null) BrowserHistory.record(context, url, state.pageTitle)
                // A search made in Google's own box is the user's search too.
                if (keeps) AddressInput.searchQuery(url)?.let { BrowserHistory.recordSearch(context, it) }
                checkDocumentScrolls(view, state)
                fabCheck.schedule(view, again = true)
                // Snapshot the session so yt-dlp can reuse this login.
                if (keeps) CookieJar.capture(context, url)
                // And write the WebView's own cookies to disk now, so a sign-in survives the
                // app being closed or killed rather than waiting for the WebView's own save.
                if (keeps) CookieJar.flushSoon()
                // A URL scraped out of the DOM never had a request behind it, so
                // there are no real headers to keep -- the page it came from is the
                // best referer available.
                view.evaluateJavascript(DOM_SCAN) { result ->
                    val scraped = withPageContext(emptyMap(), url, userAgent)
                    parseJsUrls(result).forEach { state.addSniffed(it, scraped) }
                }
            }

            /**
             * A page that did not open. Only the page itself counts: a missing image or
             * a blocked tracker is the page's business. Our own message covers the
             * WebView's English error page.
             */
            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (!request.isForMainFrame) return
                (view.parent as? SwipeRefreshLayout)?.isRefreshing = false
                state.loadError = PageError(request.url.toString(), pageErrorKind(error.errorCode))
            }

            /**
             * A certificate that is not valid. Always cancelled — never proceed, that is
             * what a man in the middle would want — and, when it was the page itself,
             * said so, instead of leaving a blank page.
             */
            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                if (isPageItself(error.url, state.requestedUrl, state.currentUrl)) {
                    state.loading = false
                    state.loadError = PageError(error.url, PageErrorKind.Insecure)
                }
            }

            // Runs on the WebView's own worker threads. Returning null lets the
            // request proceed untouched; we are only watching what goes past.
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? {
                val url = request.url.toString()
                if (!MediaDetector.isDirectMedia(url)) {
                    // Not worth offering, but it says a video is playing here.
                    if (MediaDetector.isStreamPiece(url)) state.markVideoPlaying()
                    return null
                }

                // Only the *request* is visible here, never the response, so the
                // headers the browser was about to send are the whole prize.
                // Classifying by content-type would mean fetching the URL ourselves
                // and handing the body back to the page, which risks breaking the
                // very playback we are watching -- so the URL shape decides instead.
                val sent = HttpHeaders.sanitize(request.requestHeaders.orEmpty())
                state.addSniffed(url, withPageContext(sent, state.currentUrl, userAgent))
                return null
            }

            /**
             * Without this override, a dead renderer makes the system kill the whole
             * app process -- and DownloadService, with every running download, lives in
             * that process. Returning true says the app has dealt with it.
             */
            override fun onRenderProcessGone(
                view: WebView,
                detail: RenderProcessGoneDetail,
            ): Boolean {
                onRendererGone(view, detail.didCrash())
                return true
            }
        }

        webChromeClient = object : WebChromeClient() {
            // A page asks for a window: a sign-in pop-up, or a link for a new tab.
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message) =
                popups.open(view, isUserGesture, resultMsg)

            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (view.url == BLANK_PAGE) return
                state.progress = newProgress
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                if (view.url == BLANK_PAGE) return
                state.pageTitle = title.orEmpty()
                if (keeps && state.loadError == null) view.url?.let { BrowserHistory.updateTitle(context, it, state.pageTitle) }
            }

            // "Choose a file" on a page: the system's picker, with the page's accepted types.
            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams,
            ): Boolean = fileChooser.show(callback, params)

            // The site's own icon, which the WebView fetched anyway, kept for its tile.
            override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
                val url = view.url ?: return
                if (icon == null || url == BLANK_PAGE || !keeps) return
                // Only the page's own icon: not the last site's, arriving late. See IconGate.
                if (iconGate.accept(url, icon)) FaviconStore.save(context, url, icon)
            }

            // A player's fullscreen button. Without these the WebView has nowhere to put
            // the video and the button does nothing; BrowserScreen shows the view.
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                fullscreen.show(view, callback)
            }

            override fun onHideCustomView() {
                fullscreen.onHidden()
            }
        }
    }

    // A link straight to a file, which the WebView cannot show: see handlePageDownload.
    webView.setDownloadListener { url, agent, contentDisposition, mimeType, _ ->
        // A tab a link opened for this file alone has no page: see closeDownloadTab.
        webView.copyBackForwardList().let {
            if (BrowserSessionHolder.isBlankHistory(it.size, it.currentItem?.url)) state.downloadOnBlankTab = true
        }
        handlePageDownload(context, state, url, agent, contentDisposition, mimeType, state.currentUrl)
    }

    // Touch and hold on a link: its menu (download, copy, open). Anything else held —
    // text, a picture with no link — keeps the WebView's own behaviour.
    webView.setOnLongClickListener { view ->
        val hit = (view as WebView).hitTestResult
        when (hit.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> {
                val link = hit.extra?.takeIf { LinkCheck.isDownloadable(it) } ?: return@setOnLongClickListener false
                state.heldLink = link
                true
            }
            // A picture inside a link: the hit names the picture, so the page is asked
            // for the link around it.
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                val reply = Handler(Looper.getMainLooper()) { message ->
                    message.data.getString("url")?.takeIf { LinkCheck.isDownloadable(it) }?.let { state.heldLink = it }
                    true
                }.obtainMessage()
                view.requestFocusNodeHref(reply)
                true
            }
            else -> false
        }
    }

    // Reading down the page tucks the address bar away; reading up brings it back.
    val hideAfterPx = (48 * context.resources.displayMetrics.density).toInt()
    webView.setOnScrollChangeListener { _, _, y, _, oldY ->
        state.onPageScrolled(y, oldY, hideAfterPx, SystemClock.uptimeMillis())
        // Once the scrolling settles: is this the page's end, is a bar pinned at the bottom?
        fabCheck.schedule(webView, FAB_CHECK_AFTER_SCROLL_MS)
    }
    // A page that scrolls inside an element of its own never tells the WebView it moved: a
    // finger lifting (and a fling running out after it) is the cue to ask instead. Only
    // watched, never taken: the page gets every touch as before.
    webView.onFingerLifted { fabCheck.schedule(webView, FAB_CHECK_AFTER_TOUCH_MS, again = true) }
    // The address bar and the tab bar tucking away or coming back change the page's height.
    webView.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop) state.onPageResized(SystemClock.uptimeMillis())
        if (bottom - top != oldBottom - oldTop) fabCheck.schedule(webView, FAB_CHECK_AFTER_SCROLL_MS)
    }

    // Find in page: how many matches, and which one is lit.
    webView.setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
        state.findMatches = numberOfMatches
        state.findCurrent = if (numberOfMatches > 0) activeMatchOrdinal + 1 else 0
    }

    val session = BrowserSession(
        state,
        webView,
        fullscreen,
        mobileUserAgent = webView.settings.userAgentString.orEmpty(),
        contextHolder = context,
        popups = popups,
        fileChooser = fileChooser,
    )
    session.container.apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        // Pulling reloads only from the very top of a page that scrolls as a document;
        // never on a feed of videos, where pulling down is the page's own gesture.
        setOnChildScrollUpCallback { _, _ ->
            webView.canScrollVertically(-1) || !state.documentScrolls || PageTools.isSwipeFeed(state.currentUrl)
        }
        setOnRefreshListener {
            val failed = state.loadError
            if (failed != null) {
                state.loadError = null
                webView.loadUrl(failed.url)
            } else {
                webView.reload()
            }
        }
    }
    return session
}

/**
 * Whether the page scrolls as a whole document, for pull-to-refresh (see
 * [BrowserState.documentScrolls]). Asked again a moment later: a single-page app sets
 * its layout after the address changes.
 */
/**
 * Asks the page, a moment after it settles, where the download button may sit: away at
 * the page's end, above a bar pinned to the bottom. See [FabRoom]. One per WebView.
 */
private class FabRoomCheck(private val state: BrowserState) {
    private var view: WebView? = null
    private val soon = Runnable { ask() }
    private val later = Runnable { ask() }

    /** Asks after [delayMs], and once more a little later when [again] (a fling, a slow page). */
    fun schedule(view: WebView, delayMs: Long = FAB_CHECK_AFTER_SCROLL_MS, again: Boolean = false) {
        this.view = view
        view.removeCallbacks(soon)
        view.postDelayed(soon, delayMs)
        if (again) {
            view.removeCallbacks(later)
            view.postDelayed(later, delayMs + FAB_CHECK_AGAIN_MS)
        }
    }

    private fun ask() {
        val view = view ?: return
        if (!state.hasPage) return
        val widthDp = (view.width / view.resources.displayMetrics.density).roundToInt()
        if (widthDp <= 0) return
        // A WebView let go meanwhile (closed tab, dead renderer) has nothing to answer.
        runCatching {
            view.evaluateJavascript(FabPlacement.probe(widthDp, state.fabGapDp)) { result ->
                FabPlacement.parse(result, state.fabGapDp)?.let { state.fabRoom = it }
            }
        }
    }
}

/**
 * Calls [action] whenever a finger leaves the page. Only watches: the listener returns
 * false, so every touch still reaches the WebView, its clicks and TalkBack's included,
 * which is what lint's ClickableViewAccessibility check is there to protect.
 */
@SuppressLint("ClickableViewAccessibility")
private fun WebView.onFingerLifted(action: () -> Unit) {
    setOnTouchListener { _, event ->
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) action()
        false
    }
}

private const val FAB_CHECK_AFTER_SCROLL_MS = 250L
private const val FAB_CHECK_AFTER_TOUCH_MS = 400L
private const val FAB_CHECK_AGAIN_MS = 900L

private fun checkDocumentScrolls(view: WebView, state: BrowserState) {
    val ask = Runnable {
        view.evaluateJavascript(DOCUMENT_SCROLLS) { result -> state.documentScrolls = result != "\"no\"" }
    }
    ask.run()
    view.postDelayed(ask, 1_000)
}

private val DOCUMENT_SCROLLS = """
    (function() {
      try {
        var h = getComputedStyle(document.documentElement).overflowY;
        var b = document.body ? getComputedStyle(document.body).overflowY : '';
        return (h == 'hidden' || b == 'hidden') ? 'no' : 'yes';
      } catch (e) { return 'yes'; }
    })();
""".trimIndent()

/**
 * Whether a certificate error for [errorUrl] is about the page being opened rather than
 * something on it: the address asked for ([requestedUrl]) or shown ([currentUrl]),
 * ignoring any #fragment.
 */
internal fun isPageItself(errorUrl: String, requestedUrl: String, currentUrl: String): Boolean {
    fun bare(url: String) = url.substringBefore('#').trimEnd('/')
    val target = bare(errorUrl)
    return target.isNotEmpty() && (target == bare(requestedUrl) || target == bare(currentUrl))
}

/**
 * [onFullscreenChange] hands RootScreen the page's fullscreen video while one is showing,
 * and null once it is gone, since Back then belongs to RootScreen's BackStep.
 * [onChromeHiddenChange] says when the page is being read downwards, so the tab bar can
 * tuck away with the address bar.
 */
@Composable
fun BrowserScreen(
    contentPadding: PaddingValues,
    session: BrowserSession,
    tabs: BrowserSessionHolder,
    onFullscreenChange: (FullscreenVideo?) -> Unit,
    onChromeHiddenChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    // Read when a callback runs, so it must follow a language change: a Context captured
    // here would not.
    val resources = LocalResources.current
    val state = session.state
    val sniffed by state.sniffed.collectAsStateWithLifecycle()
    val videoPlaying by state.videoPlaying.collectAsStateWithLifecycle()
    val videoOnPage by state.videoOnPage.collectAsStateWithLifecycle()

    // The in-page lookup for a PLAYING candidate found no link to the video.
    var playingNotFound by remember { mutableStateOf(false) }
    // The page's videos, when it has more than one to choose between. Belongs to the page
    // it was found on.
    var videoChoices by remember(state.currentUrl) { mutableStateOf<List<PageVideo>?>(null) }
    // The whole candidate, not just its URL: the captured headers have to reach the
    // download, and a bare stream URL without them is usually rejected by the CDN.
    // Saveable, so a theme or language change brings the sheet back: otherwise it
    // vanished while its resolve, kept for the recreated sheet, ran on unseen.
    var pendingDownload by rememberSaveable(stateSaver = PendingDownloadSaver) {
        mutableStateOf<MediaCandidate?>(null)
    }
    var showAddSite by remember { mutableStateOf(false) }
    var siteToRemove by remember { mutableStateOf<SiteShortcut?>(null) }
    var confirmClearData by remember { mutableStateOf(false) }
    var showingTabs by remember { mutableStateOf(false) }
    // The history page opened on its saved pages (from the menu or the site list).
    var historyOnSaved by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    var showTextSize by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    SiteStore.ensureLoaded(context)
    val customSites by SiteStore.customSites.collectAsStateWithLifecycle()
    val allSites = remember(customSites) { DEFAULT_SITES + customSites }
    BrowserHistory.ensureLoaded(context)
    val history by BrowserHistory.history.collectAsStateWithLifecycle()
    val bookmarks by BrowserHistory.bookmarks.collectAsStateWithLifecycle()
    val searches by BrowserHistory.searches.collectAsStateWithLifecycle()

    val webView = session.webView

    // Saving and letting go of a page each say so, with a way back: "see all" after
    // saving (so the list is found), "undo" after removing.
    val savedMessage = stringResource(R.string.browser_saved_added)
    val removedMessage = stringResource(R.string.browser_saved_removed)
    val seeAllLabel = stringResource(R.string.browser_see_all)
    val undoLabel = stringResource(R.string.browser_saved_undo)
    val showSavedPages = {
        historyOnSaved = true
        state.showingHistory = true
    }
    val removeSaved: (String) -> Unit = { url ->
        BrowserHistory.removeBookmark(context, url)?.let { removal ->
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(removedMessage, actionLabel = undoLabel, duration = SnackbarDuration.Short)
                if (result == SnackbarResult.ActionPerformed) BrowserHistory.restoreBookmark(context, removal)
            }
        }
    }
    val addSaved: (String, String) -> Unit = { url, title ->
        if (BrowserHistory.addBookmark(context, url, title)) {
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                val result = snackbar.showSnackbar(savedMessage, actionLabel = seeAllLabel, duration = SnackbarDuration.Short)
                if (result == SnackbarResult.ActionPerformed) showSavedPages()
            }
        }
    }

    // A tapped link that asked for a window of its own: a new tab.
    LaunchedEffect(state.newTabLink) {
        val link = state.newTabLink ?: return@LaunchedEffect
        state.newTabLink = null
        if (!tabs.newTab(context, link, incognito = state.incognito, from = tabs.current)) {
            state.requestedUrl = link
            session.webView.loadUrl(link)
        }
    }

    // The open tabs' addresses are kept for next time as pages change.
    LaunchedEffect(state.currentUrl) { tabs.save(context) }
    val private = state.incognito
    val showTooManyTabs = {
        Toast.makeText(context, R.string.browser_too_many_tabs, Toast.LENGTH_SHORT).show()
    }

    // A direct video or audio file the page offered: to the quality sheet.
    LaunchedEffect(state.fileDownload) {
        state.fileDownload?.let {
            pendingDownload = it
            state.fileDownload = null
        }
    }

    // The file or video the link led to is on its way (or was turned down), and the tab the
    // link opened has no page: back to the tab it came from.
    LaunchedEffect(state.downloadOnBlankTab, state.riskyFile, state.fileDownload, pendingDownload) {
        if (state.downloadOnBlankTab && state.riskyFile == null && state.fileDownload == null && pendingDownload == null) {
            state.downloadOnBlankTab = false
            tabs.closeDownloadTab(context, state)
        }
    }

    // The WebView outlives this screen (see BrowserSession), so leaving the tab — or
    // going to the site list — only pauses it: a video left playing in Browse should not
    // keep going behind Home.
    val pageVisible = state.pageVisible
    DisposableEffect(webView, pageVisible) {
        if (pageVisible) webView.onResume()
        // A dead renderer's WebView is already destroyed by the time this runs.
        onDispose { if (pageVisible && !session.isDestroyed) webView.onPause() }
    }

    // A fullscreen video goes over the whole window, tab bar and system bars included.
    // Keyed on the session too, so a session replaced while fullscreen takes its view
    // down with it.
    val fullscreenVideo = session.fullscreen.view
    val activity = context as? Activity
    DisposableEffect(session, fullscreenVideo, activity) {
        val undo = if (fullscreenVideo != null && activity != null) {
            showFullscreenVideo(activity, fullscreenVideo)
        } else {
            null
        }
        onFullscreenChange(if (undo != null) session.fullscreen else null)
        onDispose {
            undo?.invoke()
            if (undo != null) onFullscreenChange(null)
        }
    }

    // Pages follow the app's theme. A site with its own dark style uses it; any other is
    // darkened by the WebView itself, where the WebView on the phone can do that. The
    // background is what shows before a page has painted anything.
    val dark = MaterialTheme.isDark
    val appBackground = MaterialTheme.colorScheme.background.toArgb()
    val refreshArrow = MaterialTheme.colorScheme.primary.toArgb()
    val refreshDisc = MaterialTheme.colorScheme.surfaceContainerLow.toArgb()
    LaunchedEffect(webView, dark, appBackground) {
        val darkening = WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
        webView.setBackgroundColor(browserPageBackground(appBackground, dark, darkening))
        session.container.setColorSchemeColors(refreshArrow)
        session.container.setProgressBackgroundColorSchemeColor(refreshDisc)
        // The check is repeated inline, not read from `darkening`: lint's RequiresFeature
        // check only recognises an isFeatureSupported call guarding the setter directly.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(webView.settings, dark)
        }
    }

    // The address bar. At rest it shows the site's name (or a Google search's words);
    // while the user is in it, the whole address, and nothing the page does — YouTube
    // moving on to the next video, say — changes what they are typing.
    var address by remember { mutableStateOf(TextFieldValue("")) }
    var editing by remember { mutableStateOf(false) }
    // Set when the bar has just selected everything on the way in: the tap that focused
    // it may still place its own cursor afterwards, and that one move is ignored.
    var keepSelectAll by remember { mutableStateOf(false) }
    var clipboardLink by remember { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // On the site list the bar is always empty, even with a page behind the list: it is
    // for a new address there, not for the page's.
    val sitesShowing = state.showingSites
    LaunchedEffect(state.currentUrl, editing, sitesShowing) {
        if (!editing) {
            val shown = if (sitesShowing) "" else AddressInput.displayText(state.currentUrl, editing = false)
            address = TextFieldValue(shown)
        }
    }
    // On the way in: the whole address, all selected, so typing replaces it. Set a frame
    // after focus arrives: the tap that focused the field hands back the text it saw
    // (the short site name) with its own cursor, which would undo anything set sooner.
    // A link on the clipboard is offered at the top, as Chrome does.
    LaunchedEffect(editing) {
        if (editing) {
            clipboardLink = clipboardWebLink(context)
            withFrameNanos { }
            withFrameNanos { }
            // A typed, unsent search stays as it is.
            val pageAddress = if (state.showingSites) "" else AddressInput.displayText(state.currentUrl, editing = true)
            val text = pageAddress.ifEmpty { address.text }
            address = TextFieldValue(text, TextRange(0, text.length))
            keepSelectAll = true
            delay(SELECT_ALL_GUARD_MS)
            keepSelectAll = false
        }
    }
    val leaveAddressBar = {
        keyboard?.hide()
        focusManager.clearFocus()
    }
    // Registered after RootScreen's handler, so asked first; what it does is browseBack's
    // to decide. Back while in the bar (the keyboard already down) only leaves the bar;
    // on the page's first entry it closes the page, and only from the empty site list
    // does RootScreen take Browse back to Home.
    val back = browseBack(
        videoFullscreen = fullscreenVideo != null,
        editing = editing,
        showingTabs = showingTabs,
        showingHistory = state.showingHistory,
        hasPage = state.hasPage,
        showingSites = state.showingSites,
        canGoBack = state.canGoBack,
        findOpen = state.findOpen,
    )
    val closeFind = {
        webView.clearMatches()
        state.findOpen = false
        state.findMatches = 0
        state.findCurrent = 0
    }
    BackHandler(enabled = back != BrowseBack.Pass) {
        when (back) {
            BrowseBack.LeaveAddressBar -> leaveAddressBar()
            BrowseBack.CloseTabs -> showingTabs = false
            BrowseBack.CloseHistory -> state.showingHistory = false
            BrowseBack.CloseFind -> closeFind()
            BrowseBack.PageBack -> webView.goBack()
            // This tab only, a private one too: its page is closed and the tab is empty.
            BrowseBack.ClosePage -> session.closePage()
            BrowseBack.ToPage -> state.showingSites = false
            BrowseBack.Pass -> Unit
        }
    }

    // Suggestions while typing: the user's own first, then Google's (if allowed), asked
    // a moment after typing pauses and never about an address.
    val language = LocalConfiguration.current.locales[0].language
    var remote by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(address.text, editing, state.incognito) {
        val text = address.text
        if (!editing || !BrowserPrefs.searchSuggestions(context) || !Suggestions.wantsRemote(text, state.incognito)) {
            remote = emptyList()
            return@LaunchedEffect
        }
        delay(SUGGEST_DELAY_MS)
        remote = Suggestions.fetchRemote(text, language)
    }
    val suggestions = remember(address.text, history, bookmarks, searches, remote) {
        Suggestions.merge(Suggestions.local(address.text, history, bookmarks, searches), remote, address.text)
    }

    val openUrl: (String) -> Unit = { url ->
        leaveAddressBar()
        state.openPage()
        state.loadError = null
        state.showingHistory = false
        state.chromeHidden = false
        state.requestedUrl = url
        webView.loadUrl(url)
        // Focus goes to the page, as in Chrome. Left with nowhere to be, it came straight
        // back to the bar after a hardware Enter (which leaves touch mode, where Compose
        // hands focus to the first thing that takes it). Posted: coming from the site
        // list, the WebView is only attached on the next frame.
        webView.post { if (!session.isDestroyed) webView.requestFocus() }
    }
    // What the user typed, pasted or picked: a video's address is offered for download too.
    val openTyped: (String) -> Unit = { url ->
        // Kept by its words straight away, whether or not Google's page then opens.
        // A private tab's searches are not kept.
        if (!state.incognito) AddressInput.searchQuery(url)?.let { BrowserHistory.recordSearch(context, it) }
        openUrl(url)
        state.videoPrompt = url.takeIf { MediaDetector.isDownloadableLink(it) || MediaDetector.isDirectMedia(it) }
    }
    LaunchedEffect(state.videoPrompt) {
        if (state.videoPrompt != null) {
            delay(VIDEO_PROMPT_MS)
            state.videoPrompt = null
        }
    }
    // Voice search through the phone's own recogniser, in the app's language first and
    // the other one besides. No recogniser on the phone: no microphone button.
    val voiceIntent = remember(language) { voiceSearchIntent(context, language) }
    val voiceAvailable = remember(voiceIntent) {
        context.packageManager.queryIntentActivities(voiceIntent, 0).isNotEmpty()
    }
    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) AddressInput.toUrl(spoken)?.let(openTyped)
    }
    val onVoice: (() -> Unit)? = if (voiceAvailable) {
        {
            leaveAddressBar()
            runCatching { voiceLauncher.launch(voiceIntent) }
        }
    } else {
        null
    }

    val retry: (PageError) -> Unit = { failed ->
        state.loadError = null
        retryPage(webView, state, failed.url)
    }

    // Never on a Google results page: it is not itself anything to download, and the
    // little previews it plays must not light the button up.
    val best = MediaDetector.best(state.currentUrl, state.pageTitle, sniffed, videoPlaying, videoOnPage)
        .takeUnless { AddressInput.searchQuery(state.currentUrl) != null }

    // The best candidate goes straight to the quality sheet, as a shared link does.
    // "The video playing here" has no address of its own yet: the page is asked which
    // link belongs to that video first.
    val startDownload: (MediaCandidate) -> Unit = { candidate ->
        if (candidate.kind == CandidateKind.PLAYING) {
            webView.evaluateJavascript(FIND_PLAYING_VIDEO_LINK) { result ->
                val link = parseJsUrls(result) { MediaDetector.isDownloadableLink(it) }.firstOrNull()
                if (link == null) {
                    playingNotFound = true
                } else {
                    pendingDownload = MediaCandidate(
                        url = link,
                        label = state.pageTitle,
                        detail = link.toUri().host.orEmpty(),
                        kind = CandidateKind.PAGE,
                    )
                }
            }
        } else {
            pendingDownload = candidate
        }
    }
    // Never a list of raw stream URLs: "master.m3u8" beside "clip.mp4" beside the page
    // asked the user to pick the real video out of names that all mean nothing. On a page
    // with several videos, the list is of the videos themselves, by the names the page
    // gives them (PageVideos); with one, or on a known site, the quality sheet is the
    // only choice shown, the same one a shared or pasted link gets.
    // [sniffed] is what the page fetched, less the single-quality playlists of a master.
    val offerPageVideos: (List<SniffedMedia>, MediaCandidate) -> Unit = { sniffed, fallback ->
        webView.evaluateJavascript(LIST_PAGE_VIDEOS) { result ->
            val pageUrl = state.currentUrl
            val pageName = state.pageTitle.ifBlank { pageUrl.toUri().host.orEmpty() }
            val videos = PageVideos.list(
                elements = PageVideos.parse(result),
                sniffed = sniffed,
                fallbackHeaders = withPageContext(emptyMap(), pageUrl, webView.settings.userAgentString.orEmpty()),
                fallbackName = { number -> resources.getString(R.string.browser_video_numbered, pageName, number) },
            )
            if (videos.size >= 2) {
                videoChoices = videos
            } else {
                startDownload(MediaDetector.best(pageUrl, state.pageTitle, sniffed, videoPlaying, videoOnPage) ?: fallback)
            }
        }
    }
    // A second tap while the first is still looking does nothing.
    var lookingForMaster by remember(session) { mutableStateOf(false) }
    val shownSession by rememberUpdatedState(session)
    val onDownload = {
        when {
            best == null -> Toast.makeText(context, R.string.browser_download_hint, Toast.LENGTH_SHORT).show()
            !MediaDetector.mayListVideos(state.currentUrl) -> startDownload(best)
            !lookingForMaster -> {
                lookingForMaster = true
                val pageUrl = state.currentUrl
                // The private profile is found here, on the main thread.
                val cookies = if (state.incognito) {
                    BrowserSessionHolder.privateCookieManager()
                } else {
                    CookieManager.getInstance()
                }
                scope.launch {
                    try {
                        val sniffed = ManifestProbe.preferMasters(state.sniffed.value) { cookies?.getCookie(it).orEmpty() }
                        // Unless the user has gone elsewhere while it looked.
                        if (shownSession === session && !session.isDestroyed && state.currentUrl == pageUrl) {
                            offerPageVideos(sniffed, best)
                        }
                    } finally {
                        lookingForMaster = false
                    }
                }
            }
        }
    }
    val downloadLink: (String) -> Unit = { link ->
        leaveAddressBar()
        pendingDownload = MediaCandidate(
            url = link,
            label = "",
            detail = link.toUri().host.orEmpty(),
            kind = CandidateKind.PAGE,
            headers = withPageContext(emptyMap(), state.currentUrl, webView.settings.userAgentString.orEmpty()),
        )
    }

    // Back online with our "couldn't reach" message showing: try once more by itself.
    // Only when the phone was offline as the page failed: with a working connection the
    // site itself is the trouble, and asking again on its own would never end.
    val failure = state.loadError
    DisposableEffect(failure) {
        if (failure?.kind != PageErrorKind.Unreachable || isOnline(context)) return@DisposableEffect onDispose { }
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var tried = false
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                if (tried || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) return
                tried = true
                webView.post { if (state.loadError === failure && !session.isDestroyed) retry(failure) }
            }
        }
        runCatching { connectivity?.registerDefaultNetworkCallback(callback) }
        onDispose { runCatching { connectivity?.unregisterNetworkCallback(callback) } }
    }

    // Reading down a page tucks the address bar (and the tab bar) away. Never while typing,
    // finding, or looking at an error.
    val chromeHidden = state.chromeHidden && pageVisible && !editing && !state.findOpen &&
        state.loadError == null && !state.showingHistory
    LaunchedEffect(chromeHidden) { onChromeHiddenChange(chromeHidden) }
    DisposableEffect(Unit) { onDispose { onChromeHiddenChange(false) } }
    // With the tab bar gone the page still stops short of the system's navigation bar.
    val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottom = FabPlacement.pageBottom(contentPadding.calculateBottomPadding(), navigationBar)
    // Where the download button sits: above the tab bar, and kept there while the tab bar
    // is tucked away on scroll, so the button never moves.
    var fabBottom by remember { mutableStateOf(bottom) }
    if (!chromeHidden) fabBottom = bottom
    // Told to the page check, so it knows how much of a pinned bar the button would cover.
    val fabGap = fabBottom - bottom + FabPlacement.MARGIN_DP.dp
    SideEffect { state.fabGapDp = fabGap.value.roundToInt() }
    // Above a bar the page pins to the bottom (YouTube's tabs), and away at the page's end.
    val fabLift by animateDpAsState(state.fabRoom.liftDp.dp, label = "fabLift")

    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = contentPadding.calculateTopPadding(), bottom = bottom),
        ) {
            // The heading folds away when a page opens or the user starts typing, rather
            // than vanishing in one step.
            AnimatedVisibility(
                visible = !pageVisible && !editing && !state.showingHistory,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.tab_browse),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.browser_shortcuts_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            // Tucks away over the page: the page below changes size once, not on every frame.
            BarSlide(visible = !chromeHidden, fromTop = true) {
                Column {
                    if (state.findOpen && pageVisible) {
                        FindBar(
                            matches = state.findMatches,
                            current = state.findCurrent,
                            onQuery = { webView.findAllAsync(it) },
                            onPrevious = { webView.findNext(false) },
                            onNext = { webView.findNext(true) },
                            onClose = closeFind,
                        )
                    } else {
                        AddressRow(
                            value = address,
                            onValueChange = { new ->
                                val cursorOnly = new.text == address.text && new.selection.collapsed
                                if (!(keepSelectAll && cursorOnly)) address = new
                                keepSelectAll = false
                            },
                            editing = editing,
                            onFocusChange = { editing = it },
                            onVoice = onVoice,
                            pageButtons = pageVisible && !editing,
                            onGo = {
                                // An empty bar opens nothing.
                                AddressInput.toUrl(address.text)?.let(openTyped)
                            },
                            tabCount = tabs.tabs.size,
                            onShowTabs = {
                                leaveAddressBar()
                                showingTabs = true
                            },
                            canGoBack = state.canGoBack,
                            loading = state.loading,
                            onBack = { webView.goBack() },
                            onReload = {
                                val failed = state.loadError
                                if (failed != null) retry(failed) else webView.reload()
                            },
                            onStop = {
                                webView.stopLoading()
                                state.loading = false
                            },
                            menu = PageMenuActions(
                                onSites = {
                                    state.showingHistory = false
                                    state.showingSites = true
                                },
                                onTextSize = { showTextSize = true },
                                onTranslate = { openUrl(PageTools.translateUrl(state.currentUrl)) },
                                onAddToHome = {
                                    val url = state.currentUrl
                                    val title = state.pageTitle
                                    scope.launch {
                                        val icon = withContext(Dispatchers.IO) { FaviconStore.load(context, url) }
                                        if (!addToHomeScreen(context, url, title, icon)) {
                                            Toast.makeText(context, R.string.browser_add_to_home_unsupported, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                canGoForward = state.canGoForward,
                                canSave = !private,
                                saved = BrowserHistory.isSaved(bookmarks, state.currentUrl),
                                desktop = state.desktopMode,
                                onForward = { webView.goForward() },
                                onToggleSaved = {
                                    val url = state.currentUrl
                                    if (BrowserHistory.isSaved(bookmarks, url)) {
                                        removeSaved(url)
                                    } else {
                                        addSaved(url, state.pageTitle.ifBlank { AddressInput.siteName(url).orEmpty() })
                                    }
                                },
                                onHistory = {
                                    historyOnSaved = false
                                    state.showingHistory = true
                                },
                                onSavedPages = showSavedPages,
                                onShare = { sharePage(context, state.currentUrl, state.pageTitle) },
                                onCopyLink = { copyLink(context, state.currentUrl) },
                                onFind = { state.findOpen = true },
                                onDesktop = { session.setDesktopMode(!state.desktopMode) },
                                onOpenElsewhere = { openInOtherBrowser(context, state.currentUrl) },
                            ),
                        )
                    }
                    if (pageVisible) ProgressLine(loading = state.loading, progress = state.progress)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                if (pageVisible) {
                    // Keyed on the WebView: after a renderer death the holder hands out a new
                    // one, and an AndroidView never re-runs its factory on its own.
                    key(webView) {
                        AndroidView(
                            // The same WebView (in its pull-to-refresh layout) comes back each
                            // time the tab is opened, still parented to the previous
                            // AndroidView's holder. A view can only have one parent, so detach
                            // it before handing it over.
                            factory = {
                                (session.container.parent as? ViewGroup)?.removeView(session.container)
                                session.container
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    // All of the page's room, so the WebView's own error page never shows.
                    state.loadError?.let { error -> PageErrorView(error = error, onRetry = { retry(error) }) }
                } else {
                    Column {
                        if (private) PrivateTabNote(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp))
                        state.pageGoneUrl?.let { lostUrl ->
                            PageGoneNotice(onReload = { openUrl(lostUrl) })
                        }
                        ShortcutGrid(
                            sites = allSites,
                            // The page the list is covering, offered as the way back to it.
                            // After an error the page's "title" is the WebView's English error
                            // page's, so the site's name stands in.
                            openPageTitle = if (state.hasPage) {
                                val site = AddressInput.siteName(state.currentUrl) ?: state.currentUrl
                                if (state.loadError != null) site else state.pageTitle.ifBlank { site }
                            } else {
                                null
                            },
                            onBackToPage = { state.showingSites = false },
                            onOpen = openUrl,
                            onAddSite = { showAddSite = true },
                            onRemoveSite = { siteToRemove = it },
                            // A private tab shows nothing of the user's own past.
                            savedPages = if (private) emptyList() else bookmarks,
                            recent = if (private) emptyList() else history.take(RECENT_SHOWN),
                            mostVisited = if (private) {
                                emptyList()
                            } else {
                                remember(history, allSites) {
                                    BrowserHistory.mostVisited(
                                        history,
                                        leaveOut = allSites.mapNotNull { AddressInput.siteName(it.url) }.toSet(),
                                    )
                                }
                            },
                            onShowHistory = {
                                historyOnSaved = false
                                state.showingHistory = true
                            },
                            onShowSaved = showSavedPages,
                            onRemoveSaved = { removeSaved(it.url) },
                            // It signs the user out everywhere, so it asks first.
                            onClearBrowserData = { confirmClearData = true },
                        )
                    }
                }
                if (state.showingHistory) {
                    HistoryPage(
                        history = history,
                        bookmarks = bookmarks,
                        onOpen = openUrl,
                        onRemove = { BrowserHistory.remove(context, it.url) },
                        onRemoveSaved = { removeSaved(it.url) },
                        onClose = { state.showingHistory = false },
                        startOnSaved = historyOnSaved,
                    )
                }
                if (showingTabs) {
                    TabsPage(
                        tabs = tabs.tabs,
                        currentIndex = tabs.currentIndex,
                        privateSupported = tabs.incognitoSupported,
                        onSelect = { index ->
                            showingTabs = false
                            tabs.select(context, index)
                        },
                        onClose = { index -> tabs.close(context, index) },
                        onNewTab = {
                            showingTabs = false
                            if (!tabs.newTab(context, null)) showTooManyTabs()
                        },
                        onNewPrivateTab = {
                            showingTabs = false
                            if (!tabs.newTab(context, null, incognito = true)) showTooManyTabs()
                        },
                        onBack = { showingTabs = false },
                    )
                }
                if (editing) {
                    SuggestionList(
                        clipboardLink = clipboardLink,
                        clipboardIsVideo = clipboardLink?.let {
                            MediaDetector.isDownloadableLink(it) || MediaDetector.isDirectMedia(it)
                        } == true,
                        suggestions = suggestions,
                        onOpen = openTyped,
                        onSearch = { openTyped(AddressInput.searchUrl(it)) },
                        onRemoveSearch = { BrowserHistory.removeSearch(context, it) },
                        onFill = { address = TextFieldValue(it, TextRange(it.length)) },
                        onDownloadLink = downloadLink,
                    )
                }
            }
        }

        // Download, fixed in the bottom corner over the page, once the page has a video to
        // offer: a known video page, something media-shaped it fetched, or a video the
        // page's own script saw. Not over the tab list, the history or suggestions, and
        // not while the typed-link prompt (which has its own Download) holds that spot.
        if (best != null && pageVisible && !editing && !showingTabs && !state.showingHistory && state.videoPrompt == null) {
            // At the page's end it slides down out of the way, so the last lines (a footer,
            // "Log out") are free to read and tap; scrolling up brings it back. So too on a
            // short page crowded with tappable things and no video (a sign-in form).
            AnimatedVisibility(
                visible = !state.fabRoom.away,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = fabBottom + FabPlacement.MARGIN_DP.dp + fabLift),
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
            ) {
                DownloadFab(onClick = onDownload)
            }
        }

        // A typed or pasted video address: offered for download, for a few seconds.
        AnimatedVisibility(
            visible = state.videoPrompt != null && pageVisible && !editing,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 16.dp, end = 16.dp, bottom = bottom + 12.dp),
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            VideoPrompt(
                onDownload = {
                    state.videoPrompt?.let(downloadLink)
                    state.videoPrompt = null
                },
                onClose = { state.videoPrompt = null },
            )
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = bottom + 8.dp),
        )

        // A sign-in window the page opened, over everything of the page's.
        if (pageVisible) {
            PopupOverlay(session.popups, Modifier.padding(top = contentPadding.calculateTopPadding(), bottom = bottom))
        }
    }

    state.heldLink?.let { link ->
        HeldLinkMenu(
            link = link,
            onDownload = {
                state.heldLink = null
                downloadLink(link)
            },
            onCopy = {
                state.heldLink = null
                copyLink(context, link)
            },
            onOpenInNewTab = {
                state.heldLink = null
                if (tabs.newTab(context, link, incognito = private, show = false, from = tabs.current)) {
                    Toast.makeText(context, R.string.browser_opened_in_new_tab, Toast.LENGTH_SHORT).show()
                } else {
                    showTooManyTabs()
                }
            },
            onOpen = {
                state.heldLink = null
                openUrl(link)
            },
            onDismiss = { state.heldLink = null },
        )
    }

    if (showTextSize) {
        TextSizeDialog(
            current = BrowserPrefs.textZoom(context),
            onPick = { zoom ->
                BrowserPrefs.setTextZoom(context, zoom)
                tabs.tabs.forEach { it.session?.webView?.settings?.textZoom = zoom }
                showTextSize = false
            },
            onDismiss = { showTextSize = false },
        )
    }

    videoChoices?.let { videos ->
        VideoPicker(
            videos = videos,
            onPick = {
                videoChoices = null
                pendingDownload = it.candidate
            },
            onDismiss = { videoChoices = null },
        )
    }

    if (playingNotFound) {
        AlertDialog(
            onDismissRequest = { playingNotFound = false },
            title = { Text(stringResource(R.string.browser_playing_not_found_title)) },
            text = { Text(stringResource(R.string.browser_playing_not_found_message)) },
            confirmButton = {
                TextButton(onClick = { playingNotFound = false }) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    }

    pendingDownload?.let { candidate ->
        // From a private tab: the download gets that tab's own cookies, lent in memory for
        // this download only (PrivateCookies). Here in composition, once per link, rather
        // than in an effect: the sheet's model starts looking the link up as it is made.
        if (state.incognito) {
            remember(candidate.url) {
                BrowserSessionHolder.privateCookiesFor(candidate.url).also { PrivateCookies.hold(candidate.url, it) }
            }
        } else {
            // The cookies as they are now: the page may have signed in, or been handed a
            // token for the video, since it finished loading.
            remember(candidate.url) { captureForDownload(context, state.currentUrl, candidate.url) }
        }
        ShareSheet(
            url = candidate.url,
            // As the same browser, a page's own link too: no Referer added, only that.
            headers = withPageContext(candidate.headers, "", webView.settings.userAgentString.orEmpty()),
            onDismiss = { pendingDownload = null },
        )
    }

    state.riskyFile?.let { file ->
        AlertDialog(
            onDismissRequest = { state.riskyFile = null },
            title = { Text(stringResource(R.string.browser_file_risky_title)) },
            text = { Text(stringResource(R.string.browser_file_risky_message, file.name)) },
            confirmButton = {
                TextButton(onClick = {
                    state.riskyFile = null
                    startFileDownload(context, file, state.incognito)
                }) {
                    Text(stringResource(R.string.browser_file_risky_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { state.riskyFile = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (confirmClearData) {
        AlertDialog(
            onDismissRequest = { confirmClearData = false },
            title = { Text(stringResource(R.string.browser_clear_data_title)) },
            text = { Text(stringResource(R.string.browser_clear_data_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearData = false
                    // Sign-ins, what sites stored in the browser, and the cache.
                    tabs.clearSiteData(context)
                    // The tab is left empty, and its Back history goes with the next page
                    // (clearHistory() alone keeps the page that is on screen).
                    tabs.closePage()
                    FaviconStore.clear(context)
                    BrowserHistory.clear(context)
                    tabs.save(context)
                }) {
                    Text(stringResource(R.string.browser_clear_data_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearData = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    if (showAddSite) {
        AddSiteDialog(
            onDismiss = { showAddSite = false },
            onAdd = { name, url -> SiteStore.add(context, name, url) },
        )
    }

    siteToRemove?.let { site ->
        AlertDialog(
            onDismissRequest = { siteToRemove = null },
            title = { Text(stringResource(R.string.browser_remove_site_title, site.name)) },
            confirmButton = {
                TextButton(onClick = {
                    SiteStore.remove(context, site)
                    siteToRemove = null
                }) {
                    Text(stringResource(R.string.action_remove))
                }
            },
            dismissButton = {
                TextButton(onClick = { siteToRemove = null }) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    }
}

private const val SUGGEST_DELAY_MS = 250L
private const val SELECT_ALL_GUARD_MS = 600L
private const val VIDEO_PROMPT_MS = 8_000L
private const val RECENT_SHOWN = 5

/**
 * Asks the phone's speech recogniser for a web search, in Bengali or English: the app's
 * own language first, the other as a second language where Android takes one (13+).
 */
private fun voiceSearchIntent(context: Context, appLanguage: String): Intent {
    val primary = if (appLanguage == "bn") "bn-BD" else "en-US"
    val second = if (appLanguage == "bn") "en-US" else "bn-BD"
    return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, primary)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, primary)
        putExtra(RecognizerIntent.EXTRA_PROMPT, context.getString(R.string.browser_voice_prompt))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            putExtra(EXTRA_ADDITIONAL_LANGUAGES, arrayOf(second))
        }
    }
}

/** RecognizerIntent.EXTRA_EXTRA_ADDITIONAL_LANGUAGES, written out: the constant is newer than the compile-time stubs some builds use. */
private const val EXTRA_ADDITIONAL_LANGUAGES = "android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES"

/** Whether the phone has a working internet connection right now. */
private fun isOnline(context: Context): Boolean {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return true
    val network = connectivity.activeNetwork ?: return false
    return connectivity.getNetworkCapabilities(network)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
}

/** Shown in place of a page whose renderer died, with a way back to it. */
@Composable
private fun PageGoneNotice(onReload: () -> Unit) {
    SectionCard(
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
    ) {
        Text(
            text = stringResource(R.string.browser_page_gone),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(end = 8.dp),
        )
        TextButton(onClick = onReload, modifier = Modifier.align(Alignment.End)) {
            Text(stringResource(R.string.browser_page_gone_reload))
        }
    }
}

/**
 * Our own message in place of a page that did not open (the WebView's would be in
 * English), with a way to try again.
 */
@Composable
private fun PageErrorView(error: PageError, onRetry: () -> Unit) {
    val (icon, title, message) = when (error.kind) {
        PageErrorKind.Unreachable -> Triple(
            R.drawable.ic_wifi,
            R.string.browser_error_unreachable_title,
            R.string.browser_error_unreachable_message,
        )
        PageErrorKind.Insecure -> Triple(
            R.drawable.ic_error,
            R.string.browser_error_insecure_title,
            R.string.browser_error_insecure_message,
        )
        PageErrorKind.Other -> Triple(
            R.drawable.ic_error,
            R.string.browser_error_other_title,
            R.string.browser_error_other_message,
        )
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        IconTile(icon = icon, style = TileStyle.Blue, size = 72.dp, iconSize = 34.dp)
        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = AddressInput.siteName(error.url) ?: error.url,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(24.dp))
        VoltButton(
            text = stringResource(R.string.browser_retry),
            onClick = onRetry,
            icon = R.drawable.ic_refresh,
        )
    }
}

/** What can be done with a link the user touched and held on a page. */
@Composable
private fun HeldLinkMenu(
    link: String,
    onDownload: () -> Unit,
    onCopy: () -> Unit,
    onOpenInNewTab: () -> Unit,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = link,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column {
                MenuRow(R.drawable.ic_tab_downloads, R.string.browser_link_download, onDownload)
                MenuRow(R.drawable.ic_link, R.string.browser_link_copy, onCopy)
                MenuRow(R.drawable.ic_add, R.string.browser_open_in_new_tab, onOpenInNewTab)
                MenuRow(R.drawable.ic_tab_browse, R.string.action_open, onOpen)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}

@Composable
private fun MenuRow(icon: Int, label: Int, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(16.dp))
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
    }
}

/** Puts [link] on the clipboard. Android 13 and later say so themselves. */
private fun copyLink(context: Context, link: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(link, link))
    // Not offered back as "a link was copied, download it?" when the app regains focus.
    ClipboardWatcher.markOwnCopy(context, link)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        Toast.makeText(context, R.string.browser_link_copied, Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun AddSiteDialog(
    onDismiss: () -> Unit,
    onAdd: (name: String, url: String) -> SiteStore.AddResult,
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browser_add_site_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    label = { Text(stringResource(R.string.browser_site_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; error = null },
                    label = { Text(stringResource(R.string.browser_site_url)) },
                    placeholder = { Text(stringResource(R.string.browser_site_url_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                error?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(it),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = url.isNotBlank(),
                onClick = {
                    when (onAdd(name, url)) {
                        SiteStore.AddResult.Added -> onDismiss()
                        SiteStore.AddResult.InvalidUrl -> error = R.string.browser_site_invalid
                        SiteStore.AddResult.Duplicate -> error = R.string.browser_site_duplicate
                    }
                },
            ) {
                Text(stringResource(R.string.browser_add_site))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShortcutGrid(
    sites: List<SiteShortcut>,
    openPageTitle: String?,
    onBackToPage: () -> Unit,
    onOpen: (String) -> Unit,
    onAddSite: () -> Unit,
    onRemoveSite: (SiteShortcut) -> Unit,
    savedPages: List<Bookmark>,
    recent: List<HistoryEntry>,
    mostVisited: List<Pair<String, String>>,
    onShowHistory: () -> Unit,
    onShowSaved: () -> Unit,
    onRemoveSaved: (Bookmark) -> Unit,
    onClearBrowserData: () -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
        if (openPageTitle != null) {
            SectionCard(
                onClick = onBackToPage,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.browser_back_to_page),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = openPageTitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        painterResource(R.drawable.ic_chevron_right),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        val removeLabel = stringResource(R.string.action_remove)
        val faviconVersion by FaviconStore.version.collectAsStateWithLifecycle()
        // The app's three tile looks in turn (sky gradient, pale blue, pale turquoise),
        // so neighbouring sites are told apart without borrowing anyone's logo colours.
        val extra = MaterialTheme.extraColors
        val tiles = listOf(
            extra.tile to extra.onHero,
            SolidColor(MaterialTheme.colorScheme.primaryContainer) to MaterialTheme.colorScheme.onPrimaryContainer,
            SolidColor(extra.turquoiseContainer) to extra.onTurquoiseContainer,
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // The user's own most visited sites, beside the built-in ones.
            if (mostVisited.isNotEmpty()) {
                item(key = "most-visited", span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        SectionLabel(stringResource(R.string.browser_most_visited))
                        Spacer(Modifier.height(4.dp))
                        MostVisitedRow(mostVisited, onOpen)
                    }
                }
            }
            item(key = "sites-label", span = { GridItemSpan(maxLineSpan) }) {
                SectionLabel(stringResource(R.string.browser_sites))
            }
            itemsIndexed(sites, key = { _, site -> site.url }) { index, site ->
                val (tile, onTile) = tiles[index % tiles.size]
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .height(104.dp)
                        .cardSurface()
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        // Long-press removes a site the user added (the hint below the
                        // grid says so); built-ins have no long-press at all.
                        .combinedClickable(
                            onClick = { onOpen(site.url) },
                            onLongClickLabel = if (site.custom) removeLabel else null,
                            onLongClick = if (site.custom) {
                                { onRemoveSite(site) }
                            } else {
                                null
                            },
                        )
                        .padding(8.dp),
                ) {
                    val icon = rememberFavicon(site.url, faviconVersion)
                    if (icon != null) {
                        // The site's name is written under it.
                        LogoTile(icon)
                    } else {
                        Box(
                            modifier = Modifier
                                .size(LOGO_TILE)
                                .clip(MaterialTheme.shapes.medium)
                                .background(tile),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = site.symbol,
                                style = MaterialTheme.typography.titleLarge,
                                color = onTile,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = site.name,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            item(key = "add-site") {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .height(104.dp)
                        .clip(MaterialTheme.shapes.large)
                        .border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large)
                        .clickable(onClick = onAddSite)
                        .padding(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_add),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.browser_add_site),
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Removing is a long-press, which nothing on screen would otherwise hint at.
            if (sites.any { it.custom }) {
                item(key = "remove-hint", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        text = stringResource(R.string.browser_remove_site_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            if (savedPages.isNotEmpty()) {
                item(key = "saved", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(top = 16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SectionLabel(stringResource(R.string.browser_saved_pages), modifier = Modifier.weight(1f))
                            TextButton(onClick = onShowSaved) { Text(stringResource(R.string.browser_see_all)) }
                        }
                        SectionCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                            savedPages.take(SAVED_SHOWN).forEach { page ->
                                PageRow(
                                    title = page.title,
                                    url = page.url,
                                    onClick = { onOpen(page.url) },
                                    icon = R.drawable.ic_star,
                                    onRemove = { onRemoveSaved(page) },
                                )
                            }
                        }
                    }
                }
            }

            if (recent.isNotEmpty()) {
                item(key = "recent", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(top = 16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SectionLabel(stringResource(R.string.browser_recent), modifier = Modifier.weight(1f))
                            TextButton(onClick = onShowHistory) { Text(stringResource(R.string.browser_all_history)) }
                        }
                        SectionCard(contentPadding = PaddingValues(vertical = 4.dp)) {
                            recent.forEach { page ->
                                PageRow(title = page.title, url = page.url, onClick = { onOpen(page.url) }, icon = R.drawable.ic_history)
                            }
                        }
                    }
                }
            }

            item(key = "clear-data", span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.padding(top = 12.dp), contentAlignment = Alignment.Center) {
                    TextButton(
                        onClick = onClearBrowserData,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        ),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_delete),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.browser_clear_data))
                    }
                }
            }
        }
    }
}

/**
 * The icon the browser kept for [siteUrl]'s site, read off the main thread; null until it
 * is read, or when there is none. [version] changes when icons are saved or cleared.
 */
private const val SAVED_SHOWN = 5

/**
 * Asks for [url] again after it failed: the user's "Try again", Reload on an error, or
 * the connection coming back. A plain loadUrl of the very address showing the WebView's
 * error page did not always reach the network again, so the error page is left first.
 */
internal fun retryPage(webView: WebView, state: BrowserState, url: String) {
    state.requestedUrl = url
    webView.stopLoading()
    webView.loadUrl(url)
}

@Composable
private fun rememberFavicon(siteUrl: String, version: Int): ImageBitmap? {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, siteUrl, version) {
        value = withContext(Dispatchers.IO) { FaviconStore.load(context, siteUrl)?.asImageBitmap() }
    }
    return icon
}

/**
 * The page's videos to choose from: one row each, by the name the page gives it and its
 * length when known. Never a stream's address or file name (PageVideos sees to that).
 */
@Composable
private fun VideoPicker(
    videos: List<PageVideo>,
    onPick: (PageVideo) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browser_videos_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                videos.forEach { video ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onPick(video) }
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = video.name,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        video.durationSeconds?.let { seconds ->
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = formatDuration(seconds, currentLocale),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}

/**
 * Every `<video>` on the page (and in frames of the same site, which a script may read),
 * each with the nearest words that name it, its length and its sources, for
 * [PageVideos.parse].
 *
 * The name is looked for nearest first: the element's own title or label, its figure's
 * caption, then up through the boxes around it — a heading, a caption, something marked as
 * its title — but only while a box holds no other video, so the heading over a whole
 * gallery is never taken for one clip's name. A video not drawn at all is still listed:
 * many pages keep the player hidden under a picture until it is tapped (Wikipedia does).
 */
private val LIST_PAGE_VIDEOS = """
    (function() {
      function clean(t) { return (t || '').replace(/\s+/g, ' ').trim(); }
      function videosIn(el) { return el.querySelectorAll ? el.querySelectorAll('video').length : 0; }
      var docs = [document];
      var frames = document.querySelectorAll('iframe');
      for (var f = 0; f < frames.length; f++) {
        try { var fd = frames[f].contentDocument; if (fd) docs.push(fd); } catch (e) {}
      }
      var named = 'h1,h2,h3,h4,h5,h6,figcaption,[itemprop="name"],[class*="title" i]';
      function nameOf(v) {
        var t = clean(v.getAttribute('title') || v.getAttribute('aria-label'));
        var by = v.getAttribute('aria-labelledby');
        if (!t && by) {
          var l = v.ownerDocument.getElementById(by.split(' ')[0]);
          if (l) t = clean(l.textContent);
        }
        if (t) return t;
        var fig = v.closest && v.closest('figure');
        if (fig && videosIn(fig) === 1) {
          var cap = fig.querySelector('figcaption');
          if (cap && clean(cap.textContent)) return clean(cap.textContent);
        }
        var el = v.parentElement;
        for (var d = 0; el && d < 8; d++, el = el.parentElement) {
          if (el.tagName === 'BODY' || el.tagName === 'HTML' || videosIn(el) > 1) break;
          var own = clean(el.getAttribute('data-title') || el.getAttribute('aria-label'));
          if (own) return own;
          var h = el.querySelector(named);
          if (h && clean(h.textContent)) return clean(h.textContent);
          // A heading just before the box, as long as what holds both has no other
          // video: a gallery's heading sits before its first clip too.
          var prev = el.previousElementSibling;
          if (prev && /^H[1-6]$/.test(prev.tagName) && clean(prev.textContent) &&
              el.parentElement && videosIn(el.parentElement) === 1) return clean(prev.textContent);
        }
        return '';
      }
      // A player that has not loaded yet does not know its length; some pages write it on
      // the tag (Wikipedia's data-durationhint). Plain seconds only: "3:25" is not 3.
      function hintedLength(v) {
        var h = v.getAttribute('data-durationhint') || v.getAttribute('data-duration') || '';
        return /^\d+(\.\d+)?$/.test(h.trim()) ? parseFloat(h) : null;
      }
      var out = [];
      docs.forEach(function(doc) {
        var vids = doc.querySelectorAll('video');
        for (var i = 0; i < vids.length; i++) {
          var v = vids[i];
          var started = !v.paused || v.currentTime > 0 || (v.played && v.played.length > 0);
          var sources = [];
          function add(s) { if (s && sources.indexOf(s) < 0) sources.push(s); }
          add(v.currentSrc); add(v.src);
          var tags = v.querySelectorAll('source');
          for (var j = 0; j < tags.length; j++) add(tags[j].src);
          out.push({
            name: nameOf(v).slice(0, 300),
            duration: (isFinite(v.duration) && v.duration > 0) ? v.duration : hintedLength(v),
            sources: sources,
            started: started
          });
        }
      });
      return JSON.stringify(out);
    })();
""".trimIndent()

/** What a closed page is replaced with. Never treated as a page of the user's. */
private const val BLANK_PAGE = "about:blank"

/** Finds `<video>` sources and og:video tags that the network sniffer would miss. */
private val DOM_SCAN = """
    (function() {
      var out = [];
      var vids = document.querySelectorAll('video');
      for (var i = 0; i < vids.length; i++) {
        if (vids[i].src) out.push(vids[i].src);
        var srcs = vids[i].querySelectorAll('source');
        for (var j = 0; j < srcs.length; j++) if (srcs[j].src) out.push(srcs[j].src);
      }
      var metas = document.querySelectorAll('meta[property="og:video"], meta[property="og:video:url"], meta[property="og:video:secure_url"]');
      // A tag's text is not resolved by the browser: "/v.mp4" and "//cdn/v.mp4" are made
      // whole against the page here, and Kotlin still keeps only real web addresses.
      for (var k = 0; k < metas.length; k++) {
        var c = metas[k].content;
        if (!c) continue;
        try { out.push(new URL(c, location.href).href); } catch (e) {}
      }
      return JSON.stringify(out);
    })();
""".trimIndent()

/**
 * The address of the video playing on a feed, profile or group page, where the page's own
 * URL does not name it (Facebook and Instagram play videos in place).
 *
 * The video playing is taken first, otherwise the one most on screen. From it the script
 * climbs to the nearest container that links to a post, reel or video and returns those
 * links, nearest first; Facebook's `data-video-id` / `data-store` "videoID" are turned into a
 * watch link as well. Kotlin keeps only what [MediaDetector.isDownloadableLink] accepts.
 */
private val FIND_PLAYING_VIDEO_LINK = """
    (function() {
      var out = [];
      function add(h) { if (h && out.indexOf(h) < 0) out.push(h); }
      var vh = window.innerHeight || 0;
      function onScreen(v) {
        var r = v.getBoundingClientRect();
        return Math.max(0, Math.min(r.bottom, vh) - Math.max(r.top, 0));
      }
      var vids = Array.prototype.slice.call(document.querySelectorAll('video'));
      vids.sort(function(a, b) {
        return ((b.paused ? 0 : 1e6) + onScreen(b)) - ((a.paused ? 0 : 1e6) + onScreen(a));
      });
      var link = /\/(reel|reels|videos|share\/[rv]|posts|permalink)\/|\/watch\/?\?|story\.php|permalink\.php/;
      if (vids.length) {
        var el = vids[0];
        for (var d = 0; el && d < 30 && !out.length; d++, el = el.parentElement) {
          if (!el.getAttribute) continue;
          var id = el.getAttribute('data-video-id');
          if (id && /^\d+$/.test(id)) add(location.origin + '/watch/?v=' + id);
          var store = el.getAttribute('data-store');
          var m = store && store.match(/"videoID"\s*:\s*"?(\d+)/);
          if (m) add(location.origin + '/watch/?v=' + m[1]);
          var anchors = el.querySelectorAll('a[href]');
          for (var j = 0; j < anchors.length; j++) {
            if (link.test(anchors[j].href)) add(anchors[j].href);
          }
        }
      }
      return JSON.stringify(out);
    })();
""".trimIndent()

/**
 * The URLs in a JSON array handed back by `evaluateJavascript`, keeping those [keep]
 * accepts (by default, media worth offering).
 */
internal fun parseJsUrls(
    result: String?,
    keep: (String) -> Boolean = MediaDetector::isDirectMedia,
): List<String> {
    if (result.isNullOrBlank() || result == "null") return emptyList()
    // evaluateJavascript hands back a JSON-encoded string, so the array arrives quoted.
    val unwrapped = runCatching { org.json.JSONTokener(result).nextValue() }.getOrNull()
    val array = when (unwrapped) {
        is String -> runCatching { org.json.JSONArray(unwrapped) }.getOrNull()
        is org.json.JSONArray -> unwrapped
        else -> null
    } ?: return emptyList()

    return buildList {
        for (i in 0 until array.length()) {
            val value = array.optString(i).trim()
            // The page wrote these, so each must at least be a real web address
            // before [keep] looks at its shape.
            if (LinkCheck.isDownloadable(value) && keep(value)) add(value)
        }
    }
}

/**
 * Fills in what the browser did not send explicitly.
 *
 * A same-origin fetch often carries no `Referer` at all, and a DOM-scraped URL has no
 * request behind it whatsoever — but yt-dlp fetches from outside the page entirely,
 * which is exactly the case a CDN's hotlink check is looking for. Supplying the page as
 * referer is what makes those requests look legitimate.
 */
internal fun withPageContext(
    headers: Map<String, String>,
    pageUrl: String,
    userAgent: String,
): Map<String, String> = buildMap {
    putAll(headers)
    if (!containsKey("Referer") && pageUrl.isNotBlank()) put("Referer", pageUrl)
    if (!containsKey("User-Agent") && userAgent.isNotBlank()) put("User-Agent", userAgent)
}

/** Copies the cookies of the page and of what is downloaded from it, for yt-dlp. */
private fun captureForDownload(context: Context, pageUrl: String, mediaUrl: String): Boolean {
    CookieJar.capture(context, pageUrl)
    if (mediaUrl != pageUrl) CookieJar.capture(context, mediaUrl)
    return true
}

/**
 * Saves the sheet's [MediaCandidate] as plain bundle values. The headers go as a HashMap,
 * which a Bundle keeps as Serializable.
 */
internal val PendingDownloadSaver = Saver<MediaCandidate?, ArrayList<Any>>(
    save = { candidate ->
        candidate?.let {
            arrayListOf(it.url, it.label, it.detail, it.kind.name, HashMap(it.headers))
        }
    },
    restore = { saved ->
        @Suppress("UNCHECKED_CAST")
        MediaCandidate(
            url = saved[0] as String,
            label = saved[1] as String,
            detail = saved[2] as String,
            kind = CandidateKind.valueOf(saved[3] as String),
            headers = saved[4] as Map<String, String>,
        )
    },
)
