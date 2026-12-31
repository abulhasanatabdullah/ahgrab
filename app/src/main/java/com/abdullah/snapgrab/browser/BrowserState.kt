package com.abdullah.snapgrab.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** How soon after a resize the page's own scroll shift counts as part of it (ms). */
private const val RESIZE_JUMP_MS = 120L

class BrowserState(
    /** A private (incognito) tab's page: nothing of it is kept. */
    val incognito: Boolean = false,
) {

    var currentUrl by mutableStateOf("")
    var pageTitle by mutableStateOf("")
    var progress by mutableIntStateOf(0)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)

    /** A document is loading (from onPageStarted to onPageFinished): Reload becomes Stop. */
    var loading by mutableStateOf(false)

    /**
     * Why the page just asked for did not open, shown over the WebView's own (English)
     * error page; null while all is well. Cleared when the next page starts.
     */
    var loadError by mutableStateOf<PageError?>(null)

    /**
     * A video or audio file a page offered to download (a direct file link), waiting to
     * be handed to the quality sheet. Set by the WebView's download listener.
     */
    var fileDownload by mutableStateOf<MediaCandidate?>(null)

    /**
     * A file that is not a video or audio, which installs or runs something (an APK), waiting
     * for the user to say they want it. Set by the WebView's download listener.
     */
    var riskyFile by mutableStateOf<PageDownload?>(null)

    /**
     * A file download began while this tab had no page yet: the tab may have been opened for
     * that link alone, and is closed once the download's sheet or question is answered.
     */
    var downloadOnBlankTab by mutableStateOf(false)

    /** A tapped `target=_blank` link, waiting for the screen to open it in a new tab. */
    var newTabLink by mutableStateOf<String?>(null)

    /**
     * The address last asked for in the page itself (typed, a tile, a followed link), so
     * a certificate error can be told apart from one on something the page loads. Main
     * thread only.
     */
    var requestedUrl = ""

    /**
     * The address bar (and the app's tab bar) are tucked away while the page is being
     * read downwards, as in Chrome, and come back on the way up. See [onPageScrolled].
     */
    var chromeHidden by mutableStateOf(false)

    /** Scrolled distance in the current direction; its sign is the direction. */
    private var scrollRun = 0

    /** When the page last changed height, and whether its scroll jump is still to come. */
    private var resizedAt = 0L
    private var resizeJumpPending = false

    /**
     * The page got taller or shorter, as the chrome hid or came back. The page then
     * shifts its scroll position by the same amount to keep what is on screen where it
     * is, and that shift is not the reader scrolling: counted as such it flips the chrome
     * straight back, which resizes the page again, and so on every frame.
     */
    fun onPageResized(nowMs: Long) {
        resizedAt = nowMs
        resizeJumpPending = true
    }

    /**
     * The page scrolled from [oldY] to [y] (pixels). Past [thresholdPx] of travel one way
     * the chrome hides, past it the other way it returns; at the very top it is always
     * there. A shorter wobble changes nothing. [nowMs] is the time of the event, used to
     * tell the jump that follows a resize ([onPageResized]) from a reader's scroll.
     */
    fun onPageScrolled(y: Int, oldY: Int, thresholdPx: Int, nowMs: Long = 0L) {
        if (resizeJumpPending) {
            resizeJumpPending = false
            if (nowMs - resizedAt <= RESIZE_JUMP_MS) return
        }
        if (y <= 0) {
            chromeHidden = false
            scrollRun = 0
            return
        }
        val dy = y - oldY
        if (dy == 0) return
        if ((dy > 0) != (scrollRun > 0)) scrollRun = 0
        scrollRun += dy
        if (scrollRun > thresholdPx) chromeHidden = true
        if (scrollRun < -thresholdPx) chromeHidden = false
    }

    /** Find in page: open, and how many matches (and which one is current). */
    var findOpen by mutableStateOf(false)
    var findMatches by mutableIntStateOf(0)
    var findCurrent by mutableIntStateOf(0)

    /** "Desktop site": the WebView says it is a desktop browser. */
    var desktopMode by mutableStateOf(false)

    /**
     * The page scrolls as a whole document, so pulling down at its top means reload. False
     * for app-like pages that scroll inside themselves (YouTube Shorts sets the document
     * itself to `overflow: hidden`), where the pull belongs to the page. Set by a check
     * the WebView runs on each page.
     */
    @Volatile
    var documentScrolls = true

    /** Where the download button may sit over this page; see [FabRoom]. */
    var fabRoom by mutableStateOf(FabRoom())

    /** How far the button's bottom edge is above the page's, as last laid out (dp). */
    var fabGapDp = FabPlacement.MARGIN_DP

    /** History and saved pages cover the tab's content. */
    var showingHistory by mutableStateOf(false)

    /**
     * A video address the user just typed or pasted and opened: offered for download
     * straight away, under the page, for a few seconds.
     */
    var videoPrompt by mutableStateOf<String?>(null)

    /** The web link the user touched and held on the page, for its menu. */
    var heldLink by mutableStateOf<String?>(null)

    /** The WebView has a page loaded (and so a history worth keeping). */
    var hasPage by mutableStateOf(false)

    /**
     * The site list is on screen. With [hasPage] the user opened it over the page (grid
     * or menu): the WebView, its page and its history stay as they were behind it, and
     * the list offers the way back. Back never leaves a page behind the list: it closes it.
     */
    var showingSites by mutableStateOf(true)

    /** The page, not the site list, is what is showing. */
    val pageVisible: Boolean get() = hasPage && !showingSites

    /**
     * The page the previous WebView was showing when its renderer process died. Set only
     * on the replacement session, where it offers that page again; opening any page
     * supersedes it.
     */
    var pageGoneUrl by mutableStateOf<String?>(null)

    fun openPage() {
        hasPage = true
        showingSites = false
        pageGoneUrl = null
    }

    /**
     * Written from `shouldInterceptRequest`, which the WebView calls on its own
     * background threads, so this is a StateFlow rather than a snapshot list.
     */
    private val _sniffed = MutableStateFlow<List<SniffedMedia>>(emptyList())
    val sniffed: StateFlow<List<SniffedMedia>> = _sniffed

    /**
     * Headers are kept from the *first* sighting of a URL. A player often re-requests
     * the same manifest later with a thinner header set, and overwriting good headers
     * with worse ones is how a download that used to work stops working.
     */
    fun addSniffed(url: String, headers: Map<String, String> = emptyMap()) {
        _sniffed.update { existing ->
            if (existing.any { it.url == url }) existing
            else (existing + SniffedMedia(url, headers)).takeLast(30)
        }
    }

    /**
     * A video is playing on this page, seen from the slices its player fetches. Written
     * from the same background threads as [sniffed].
     */
    private val _videoPlaying = MutableStateFlow(false)
    val videoPlaying: StateFlow<Boolean> = _videoPlaying

    fun markVideoPlaying() {
        if (!_videoPlaying.value) _videoPlaying.value = true
    }

    /**
     * The page, or a frame of it, has a video on it: told by the detector script, whether
     * or not that video's address is known. Written on the main thread, read like the rest.
     */
    private val _videoOnPage = MutableStateFlow(false)
    val videoOnPage: StateFlow<Boolean> = _videoOnPage

    fun markVideoOnPage() {
        if (!_videoOnPage.value) _videoOnPage.value = true
    }

    /**
     * The page was closed, so the next one loaded must wipe the WebView's back stack:
     * otherwise Back from that new page would lead straight into what was closed. Read
     * and cleared by the WebViewClient, on the main thread.
     */
    var historyResetPending = false

    /**
     * Back out of the browser: the user is done with this page. Coming back shows the site
     * list and an empty address bar rather than the old page. Cookies, and with them any
     * sign-in, are untouched. (Switching tabs does not come through here: that keeps the
     * page, so a look at Downloads does not lose it.)
     */
    fun closePage() {
        onNavigatedTo("")
        pageTitle = ""
        progress = 0
        hasPage = false
        showingSites = true
        canGoBack = false
        canGoForward = false
        loading = false
        loadError = null
        heldLink = null
        chromeHidden = false
        findOpen = false
        videoPrompt = null
        requestedUrl = ""
        pageGoneUrl = null
        historyResetPending = true
    }

    /** Sniffed media belongs to one page; carrying it across navigations is wrong. */
    fun onNavigatedTo(url: String) {
        currentUrl = url
        fabRoom = FabRoom()
        _sniffed.value = emptyList()
        _videoPlaying.value = false
        _videoOnPage.value = false
    }
}

/** A page that did not open: which one, and why, for the message shown instead of it. */
data class PageError(val url: String, val kind: PageErrorKind)

enum class PageErrorKind {
    /** No connection, or the site's name or server could not be reached. */
    Unreachable,

    /** The site's security certificate is not valid; the page was not opened. */
    Insecure,

    /** Anything else. */
    Other,
}

/** The kind of a main-frame load error, from the WebView's error code. Pure, so it is unit-tested. */
fun pageErrorKind(errorCode: Int): PageErrorKind = when (errorCode) {
    android.webkit.WebViewClient.ERROR_HOST_LOOKUP,
    android.webkit.WebViewClient.ERROR_CONNECT,
    android.webkit.WebViewClient.ERROR_TIMEOUT,
    android.webkit.WebViewClient.ERROR_PROXY_AUTHENTICATION,
    -> PageErrorKind.Unreachable
    android.webkit.WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> PageErrorKind.Insecure
    else -> PageErrorKind.Other
}

data class SiteShortcut(
    val name: String,
    val url: String,
    val symbol: String,
    /** Added by the user, so it can be removed again. Built-ins cannot. */
    val custom: Boolean = false,
)

val DEFAULT_SITES = listOf(
    SiteShortcut("YouTube", "https://m.youtube.com", "▶"),
    SiteShortcut("Facebook", "https://m.facebook.com", "f"),
    SiteShortcut("Instagram", "https://www.instagram.com", "◎"),
    SiteShortcut("TikTok", "https://www.tiktok.com", "♪"),
    SiteShortcut("X", "https://x.com", "✕"),
    SiteShortcut("Dailymotion", "https://www.dailymotion.com", "◆"),
    SiteShortcut("Vimeo", "https://vimeo.com", "◇"),
    SiteShortcut("Reddit", "https://www.reddit.com", "◉"),
)
