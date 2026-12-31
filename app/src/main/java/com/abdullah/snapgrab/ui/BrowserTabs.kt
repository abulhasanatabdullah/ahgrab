package com.abdullah.snapgrab.ui

import android.content.Context
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import com.abdullah.snapgrab.browser.AddressInput
import com.abdullah.snapgrab.browser.CookieJar
import com.abdullah.snapgrab.browser.PrivateCookies
import com.abdullah.snapgrab.browser.TabStateStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * One of Browse's tabs. Its WebView ([session]) is made when the tab is first shown,
 * and may be let go again to save memory, keeping only the page's address
 * ([pendingUrl]) to load when the tab is shown next.
 */
class BrowserTab internal constructor(
    val id: Long,
    /** Keeps no history, searches or cookies; see [BrowserSessionHolder.INCOGNITO_PROFILE]. */
    val incognito: Boolean,
    pendingUrl: String?,
    /** Names this tab's page-state file (see [TabStateStore]); kept with its address between runs. */
    internal val stateKey: String = TabStateStore.newKey(),
) {
    // Plain fields, not snapshot state: [BrowserSessionHolder.obtain] fills them in during
    // composition, and the holder's generation is what tells the screen they changed.
    internal var session: BrowserSession? = null

    /** The page to load when this tab's WebView is next made. */
    internal var pendingUrl: String? = pendingUrl

    /** "Desktop site", kept while the tab has no WebView to hold it. */
    internal var desktopMode = false

    /** The page to offer again after this tab's renderer died. */
    internal var reloadAfterGone: String? = null

    /**
     * The tab a tapped link opened this one from, to go back to if this tab only ever
     * served a file download and has no page of its own. Null for a tab the user opened
     * themselves (the "+" button, a typed address).
     */
    internal var returnTo: Long? = null

    /** When this tab was last shown, so the longest unseen WebView is the first let go. */
    internal var lastShown = 0L

    /** The tab's page address, live or remembered; blank for a new tab's site list. */
    val url: String
        get() = session?.state?.let { it.currentUrl.ifBlank { it.requestedUrl } }?.takeIf { it.isNotBlank() }
            // The renderer died: the address waits in the notice, or for the WebView to be made.
            ?: session?.state?.pageGoneUrl
            ?: reloadAfterGone
            ?: pendingUrl.orEmpty()

    /** What the tab list calls it: the page's title, else its site, else nothing. */
    val title: String
        get() {
            val live = session?.state
            return listTitle(live?.pageTitle, failed = live?.loadError != null, url = url)
        }

    internal companion object {
        /**
         * A page's own title, unless it failed or has none yet: while a page loads or
         * redirects, the WebView gives its address as the title, which says less than the site.
         */
        fun listTitle(pageTitle: String?, failed: Boolean, url: String): String {
            val own = pageTitle?.trim()?.takeUnless {
                failed || it.isEmpty() || it.startsWith("http://") || it.startsWith("https://")
            }
            return own ?: AddressInput.siteName(url).orEmpty()
        }
    }
}

/**
 * Browse's tabs, each with its own WebView and page state, kept for as long as the
 * activity lives rather than as long as the Browse tab is on screen (switching to Home
 * and back must not lose a page, its history or a half-finished sign-in), and across the
 * activity being made anew for a theme or language change: [BrowserModel] keeps it.
 *
 * - WebViews are made only when a tab is first shown: initialising one costs a
 *   noticeable moment on the main thread, and many visits never touch the browser.
 * - At most [MAX_TABS] tabs, and at most [MAX_LIVE] WebViews at once: past that, the
 *   longest unseen tab's WebView is let go and its address kept, to load again when it is
 *   shown. Only the tab on screen runs; the rest are paused.
 * - The open tabs' addresses are kept on the phone, so they are all there again however
 *   the app was left: stopped by Android, swiped away from Recents, the phone restarted.
 *   Private (incognito) tabs are never kept.
 * - When a WebView's renderer process dies, that tab's WebView is thrown away and the next
 *   [obtain] builds a fresh one. [obtain] reads snapshot state, so a screen showing the
 *   dead WebView recomposes and picks up the new one by itself.
 */
class BrowserSessionHolder {

    /** The tabs, in order. Never empty once [obtain] has run. */
    val tabs = mutableStateListOf<BrowserTab>()

    var currentIndex by mutableIntStateOf(0)
        private set

    private var nextId = 1L

    /** Bumped on every change a screen must see: read by [obtain]. */
    private var generation by mutableIntStateOf(0)
    private var restored = false

    /**
     * Set when the app is opened anew (not brought back by Android): the first visit to
     * Browse then starts on the home page, with last time's pages still in their tabs.
     */
    var homeFirst = false

    private var shownCounter = 0L

    val current: BrowserTab? get() = tabs.getOrNull(currentIndex)

    /** Whether this phone's WebView can keep a private tab's cookies and storage apart. */
    val incognitoSupported: Boolean
        get() = runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)

    /** The activity the tabs' WebViews now belong to; see [attach]. */
    private var attachedTo: java.lang.ref.WeakReference<Context>? = null

    /**
     * Hands every live WebView to [activity], which now shows them: the holder outlives
     * an activity recreated for a theme or language change (it lives in [BrowserModel]),
     * and so do its WebViews, their pages and their Back history, private tabs too.
     */
    fun attach(activity: Context) {
        if (attachedTo?.get() === activity) return
        attachedTo = java.lang.ref.WeakReference(activity)
        tabs.forEach { tab ->
            // A picker started from the old activity can no longer answer.
            tab.session?.cancelFileChoosers()
            tab.session?.contextHolder?.baseContext = activity
        }
    }

    /** The WebView of the tab on screen, made now if it has none. */
    fun obtain(context: Context): BrowserSession {
        // Read only so that callers in composition are invalidated when it changes.
        generation
        attach(context)
        if (!restored) restore(context)
        if (tabs.isEmpty()) tabs += newTabRecord(incognito = false, url = null)
        val tab = tabs[currentIndex.coerceIn(0, tabs.lastIndex)]
        tab.lastShown = ++shownCounter
        tab.session?.let { return it }
        val session = createBrowserSession(context, ::onRendererGone, incognito = tab.incognito)
        session.state.pageGoneUrl = tab.reloadAfterGone
        tab.reloadAfterGone = null
        // Before anything is loaded, so the page is asked for as the right kind of browser.
        session.setDesktopMode(tab.desktopMode)
        tab.pendingUrl?.let { url ->
            session.state.openPage()
            session.state.requestedUrl = url
            if (!restorePage(context, tab, session)) session.webView.loadUrl(url)
        }
        tab.pendingUrl = null
        tab.session = session
        trimLive()
        return session
    }

    /**
     * Opens a tab, showing [url] (or the site list for null); on screen at once when
     * [show], else behind the current one. False when [MAX_TABS] are already open.
     */
    fun newTab(
        context: Context,
        url: String?,
        incognito: Boolean = false,
        show: Boolean = true,
        from: BrowserTab? = null,
    ): Boolean {
        if (!restored) restore(context)
        // A page to show, and the tab on screen is an empty one never used this run (the
        // one brought back from last time): it takes the page, rather than staying behind.
        if (url != null && show && !incognito && fill(url)) {
            generation++
            save(context)
            return true
        }
        if (tabs.size >= MAX_TABS) return false
        if (incognito && !incognitoSupported) return false
        val tab = newTabRecord(incognito, url)
        tab.returnTo = from?.id
        val at = if (show) tabs.size else (currentIndex + 1).coerceAtMost(tabs.size)
        tabs.add(at, tab)
        if (show) {
            pauseCurrent()
            currentIndex = at
        } else if (at <= currentIndex) {
            currentIndex++
        }
        generation++
        save(context)
        return true
    }

    private fun fill(url: String): Boolean {
        val tab = current ?: return false
        val unused = !tab.incognito && tab.session == null && tab.pendingUrl == null && tab.reloadAfterGone == null
        if (unused) tab.pendingUrl = url
        return unused
    }

    /** Shows the tab at [index]; the one that was showing is paused. */
    fun select(context: Context, index: Int) {
        if (index !in tabs.indices || index == currentIndex) return
        pauseCurrent()
        currentIndex = index
        generation++
        save(context)
    }

    /** Closes the tab at [index] and its WebView. The last tab closed leaves a new, empty one. */
    fun close(context: Context, index: Int) {
        val tab = tabs.getOrNull(index) ?: return
        tab.session?.destroy()
        store(context).delete(tab.stateKey)
        tabs.removeAt(index)
        if (tabs.isEmpty()) tabs += newTabRecord(incognito = false, url = null)
        currentIndex = when {
            index < currentIndex -> currentIndex - 1
            else -> currentIndex.coerceAtMost(tabs.lastIndex)
        }
        if (tab.incognito && tabs.none { it.incognito }) forgetIncognito()
        generation++
        save(context)
    }

    /**
     * A file or video link opened in a tab of its own went to a download instead of a page,
     * and the tab was left empty: closes it and goes back to the tab the link was tapped in.
     * [state] names the tab. Nothing happens for a tab the user opened themselves, one with
     * a page of its own, or one whose opener is gone (the last tab never closes this way).
     */
    fun closeDownloadTab(context: Context, state: com.abdullah.snapgrab.browser.BrowserState): Boolean {
        val index = tabs.indexOfFirst { it.session?.state === state }
        val tab = tabs.getOrNull(index) ?: return false
        val openerId = tab.returnTo ?: return false
        if (tabs.none { it.id == openerId }) return false
        val history = tab.session?.webView?.takeUnless { tab.session?.isDestroyed == true }?.copyBackForwardList()
        if (history != null && !isBlankHistory(history.size, history.currentItem?.url)) return false
        val wasShowing = index == currentIndex
        close(context, index)
        if (wasShowing) tabs.indexOfFirst { it.id == openerId }.takeIf { it >= 0 }?.let { select(context, it) }
        return true
    }

    fun destroy() {
        tabs.forEach { it.session?.destroy(); it.session = null }
    }

    /** Closes the page of the tab on screen. See [BrowserSession.closePage]. */
    fun closePage() {
        val session = current?.session ?: return
        // A page the user left has no history worth bringing back.
        current?.let { store(session.webView.context).delete(it.stateKey) }
        session.closePage()
        // Kept at once: no screen of Browse may be there to do it.
        save(session.webView.context)
    }

    /**
     * Keeps the open tabs' addresses for next time, private ones left out. Called when
     * tabs open, close or move, and when the page on screen changes.
     */
    fun save(context: Context) {
        val kept = tabs.filterNot { it.incognito }
        val keptCurrent = kept.indexOf(current).coerceAtLeast(0)
        prefs(context).edit {
            putString(KEY_TABS, encodeTabs(kept.map { it.url }, keptCurrent, kept.map { it.stateKey }))
        }
    }

    /**
     * Keeps each open tab's page state (its history and scroll) in a file of its own, so it
     * can come back as it was when Android stops the app. Called when the activity stops:
     * after that the process may be killed at any time. Private tabs are left out.
     */
    fun saveStates(context: Context) {
        val store = store(context)
        tabs.forEach { tab -> if (!tab.incognito) saveState(store, tab) }
    }

    /** Writes [tab]'s state before its WebView goes, or when the app is leaving. */
    private fun saveState(store: TabStateStore, tab: BrowserTab) {
        val session = tab.session?.takeUnless { it.isDestroyed } ?: return
        if (!session.state.hasPage) {
            store.delete(tab.stateKey)
            return
        }
        // A WebView with nothing committed yet has no state to give: the old file stays.
        val bundle = Bundle()
        if (session.webView.saveState(bundle) == null) return
        val bytes = TabStateStore.toBytes(bundle)
        if (bytes == null) store.delete(tab.stateKey) else store.write(tab.stateKey, bytes)
    }

    /**
     * Brings back [tab]'s history and scroll into its new WebView. False, and the caller
     * loads the address as usual, when there is nothing kept or it cannot be read. What was
     * kept can be a page behind the address, if the app was killed before it could write
     * again; the history is worth more than that page being the very latest.
     */
    private fun restorePage(context: Context, tab: BrowserTab, session: BrowserSession): Boolean {
        if (tab.incognito) return false
        val bundle = store(context).read(tab.stateKey)?.let(TabStateStore::toBundle) ?: return false
        val restored = runCatching { session.webView.restoreState(bundle) }.getOrNull() ?: return false
        return restored.size > 0
    }

    private fun restore(context: Context) {
        restored = true
        // Anything a private tab left behind last time (the app killed with one open).
        forgetIncognito()
        val saved = prefs(context).getString(KEY_TABS, null)
        val (urls, current) = decodeTabs(saved)
        val keys = decodeTabKeys(saved)
        urls.take(MAX_TABS).forEachIndexed { i, url ->
            val key = keys.getOrNull(i)?.takeIf { TabStateStore.validKey(it) } ?: TabStateStore.newKey()
            tabs += BrowserTab(nextId++, incognito = false, pendingUrl = url.ifBlank { null }, stateKey = key)
        }
        currentIndex = current.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
        if (homeFirst) showHomeTab()
        homeFirst = false
        // Files of tabs that are no more (closed, or from an older run) are not kept.
        store(context).prune(tabs.map { it.stateKey }.toSet())
    }

    /**
     * Puts an empty tab, which shows the home page, on screen: one already there, else a
     * new one. With [MAX_TABS] pages open, the oldest but the last shown makes room.
     */
    private fun showHomeTab() {
        val last = current ?: return // No tabs yet: [obtain] makes an empty one.
        if (last.url.isBlank()) return
        val blank = tabs.indexOfFirst { it.url.isBlank() }
        if (blank >= 0) {
            currentIndex = blank
            return
        }
        if (tabs.size >= MAX_TABS) tabs.remove(tabs.first { it !== last })
        tabs += newTabRecord(incognito = false, url = null)
        currentIndex = tabs.lastIndex
    }

    private fun newTabRecord(incognito: Boolean, url: String?) = BrowserTab(nextId++, incognito, url)

    private fun pauseCurrent() {
        current?.session?.takeUnless { it.isDestroyed }?.let {
            it.cancelFileChoosers()
            it.webView.onPause()
        }
    }

    /** Lets the longest unseen tabs' WebViews go, past [MAX_LIVE], keeping their addresses. */
    private fun trimLive() {
        val live = tabs.filter { it.session != null }
        if (live.size <= MAX_LIVE) return
        live.filter { it !== current }
            .sortedBy { it.lastShown }
            .take(live.size - MAX_LIVE)
            .forEach { tab ->
                val session = tab.session ?: return@forEach
                val state = session.state
                tab.pendingUrl = state.currentUrl.ifBlank { state.requestedUrl }.takeIf { state.hasPage && it.isNotBlank() }
                // A page whose renderer died is still only offered again, not loaded.
                tab.reloadAfterGone = state.pageGoneUrl
                // Its history and scroll go to a file first: shown again, it picks up where it was.
                if (!tab.incognito && tab.pendingUrl != null) saveState(store(session.webView.context), tab)
                tab.desktopMode = state.desktopMode
                session.destroy()
                tab.session = null
            }
    }

    /**
     * "Clear browser data": everything the sites left in the browser. The sign-ins (and the
     * copies of them kept for yt-dlp), and what a page keeps in the browser besides cookies:
     * localStorage, IndexedDB, service workers, caches. Then the page cache, in every open
     * tab's profile, and what the private tabs hold. Each step on its own, so one that
     * fails does not leave the others undone. The history lists are the screen's to clear.
     */
    fun clearSiteData(context: Context) {
        CookieJar.clear(context)
        runCatching { WebStorage.getInstance().deleteAllData() }
            .onFailure { Log.w(TAG, "could not clear the sites' stored data", it) }
        tabs.forEach { tab ->
            val session = tab.session?.takeUnless { it.isDestroyed } ?: return@forEach
            // The cache belongs to the tab's profile, so each kind of tab clears its own.
            runCatching { session.webView.clearCache(true) }
        }
        wipeIncognitoProfile()
    }

    /** Deletes the private tabs' cookies and storage, once none is open. */
    private fun forgetIncognito() {
        // And any of their cookies still lent to a download that has not started.
        PrivateCookies.releaseAll()
        wipeIncognitoProfile()
        deleteIncognitoProfile(attempt = 0)
    }

    /**
     * At once, even while the profile is still in use: a WebView just destroyed lets go of
     * it only a moment later, and until the profile itself is deleted its cookies would
     * stay on the phone, and a new private tab would start with the old ones.
     */
    private fun wipeIncognitoProfile() {
        runCatching {
            // Checked inline: lint's RequiresFeature only recognises a check guarding the call.
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().getProfile(INCOGNITO_PROFILE)?.let { profile ->
                    profile.cookieManager.removeAllCookies(null)
                    profile.cookieManager.flush()
                    profile.webStorage.deleteAllData()
                }
            }
        }.onFailure { Log.w(TAG, "could not wipe the private tabs' cookies", it) }
    }

    /**
     * Deletes the private tabs' profile (cache and all), once the WebView that used it has
     * finished letting go of it: tried again a little later while it is still in use, and
     * given up if a private tab is opened meanwhile (it is wiped when that one closes).
     */
    private fun deleteIncognitoProfile(attempt: Int) {
        if (tabs.any { it.incognito }) return
        val deleted = runCatching {
            // Checked inline: lint's RequiresFeature only recognises a check guarding the call.
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().deleteProfile(INCOGNITO_PROFILE)
            }
        }
        if (deleted.isFailure) {
            if (attempt < PROFILE_DELETE_ATTEMPTS) {
                mainHandler.postDelayed({ deleteIncognitoProfile(attempt + 1) }, PROFILE_DELETE_RETRY_MS)
            } else {
                Log.w(TAG, "could not delete the private tabs' profile yet", deleted.exceptionOrNull())
            }
        }
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** Called from [WebViewClient.onRenderProcessGone], on the main thread. */
    internal fun onRendererGone(view: WebView, didCrash: Boolean) {
        val tab = tabs.firstOrNull { it.session?.webView === view }
        val dead = tab?.session
        val lastUrl = dead?.state?.currentUrl.orEmpty()
        Log.w(TAG, rendererGoneLogMessage(didCrash, lastUrl))
        if (tab == null || dead == null) {
            // Not ours to replace, but it is just as unusable.
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
            return
        }
        dead.discardAfterRendererGone()
        tab.desktopMode = dead.state.desktopMode
        tab.session = null
        tab.reloadAfterGone = reloadTargetAfterRendererGone(dead.state.hasPage, lastUrl)
        generation++
    }

    companion object {
        const val MAX_TABS = 10
        private const val PROFILE_DELETE_ATTEMPTS = 10
        private const val PROFILE_DELETE_RETRY_MS = 500L
        const val MAX_LIVE = 4

        /**
         * The WebView profile private tabs share: cookies, storage and cache of their own,
         * apart from the normal tabs', deleted when the last private tab closes.
         */
        const val INCOGNITO_PROFILE = "snapgrab-private"

        private const val TAG = "BrowserSession"
        private const val FILE = "browser_tabs"
        private const val KEY_TABS = "tabs"

        private fun store(context: Context) = TabStateStore.of(context)

        private fun prefs(context: Context) =
            context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

        /**
         * The private tabs' cookies for [url], as a Cookie header's value ("" for none),
         * read from their own WebView profile. For a download from a private tab; see
         * PrivateCookies. On the main thread.
         */
        fun privateCookiesFor(url: String): String =
            runCatching { privateCookieManager()?.getCookie(url) }.getOrNull().orEmpty()

        /**
         * The private tabs' own cookies, or null when there is no private profile. Asked
         * for on the main thread; the manager itself may then be read from any.
         */
        fun privateCookieManager(): CookieManager? = runCatching {
            // Checked inline: lint's RequiresFeature only recognises a check guarding the call.
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().getProfile(INCOGNITO_PROFILE)?.cookieManager
            } else {
                null
            }
        }.getOrNull()

        /** The tabs' addresses and which one was on screen, as kept between runs. */
        internal fun encodeTabs(urls: List<String>, current: Int, keys: List<String> = emptyList()): String =
            JSONObject().put("urls", JSONArray(urls)).put("current", current).put("keys", JSONArray(keys)).toString()

        /**
         * The tabs' page-state file names, one for each address [decodeTabs] gives back (the
         * ones it leaves out take their name with them); blank where none was kept.
         */
        internal fun decodeTabKeys(json: String?): List<String> = runCatching {
            val o = JSONObject(json ?: return@runCatching emptyList<String>())
            val urls = o.optJSONArray("urls") ?: JSONArray()
            val keys = o.optJSONArray("keys") ?: JSONArray()
            (0 until urls.length())
                .filter { isTabAddress(urls.optString(it)) }
                .map { keys.optString(it) }
        }.getOrDefault(emptyList())

        /** A WebView's history with no page in it: nothing, or only the empty page. */
        internal fun isBlankHistory(size: Int, currentUrl: String?): Boolean =
            size == 0 || (size == 1 && (currentUrl.isNullOrBlank() || currentUrl == "about:blank"))

        private fun isTabAddress(url: String) = url.isBlank() || url.startsWith("https://") || url.startsWith("http://")

        internal fun decodeTabs(json: String?): Pair<List<String>, Int> = runCatching {
            val o = JSONObject(json ?: return@runCatching emptyList<String>() to 0)
            val array = o.optJSONArray("urls") ?: JSONArray()
            val urls = (0 until array.length()).map { array.optString(it) }
                .filter(::isTabAddress)
            urls to o.optInt("current")
        }.getOrDefault(emptyList<String>() to 0)
    }
}
