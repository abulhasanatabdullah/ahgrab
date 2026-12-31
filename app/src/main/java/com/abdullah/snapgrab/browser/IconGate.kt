package com.abdullah.snapgrab.browser

/**
 * Decides whether a site icon the WebView hands over belongs to the page now showing.
 *
 * The WebView's onReceivedIcon gives only the bitmap; the page it is for has to be read
 * off the WebView at that moment. Two things then go wrong when one site is left for
 * another (YouTube for Facebook): the old page's icon, still downloading, arrives after
 * the new address is in place, or the WebView hands the old icon over again for the new
 * page. Either way it was kept under the new site's name, and the Facebook tile showed
 * YouTube's logo. So an icon is taken only when
 *
 * - the navigation it arrives in has committed ([onCommitted]) to a page of the same
 *   site as the address it is reported for, and
 * - it is not the very icon last taken for a different site.
 *
 * One per WebView. [T] is the bitmap (generic, so the rules are tested without one);
 * [same] says whether two icons are the same picture.
 */
class IconGate<T>(private val same: (T, T) -> Boolean) {

    /** The site of the navigation under way, from its start. */
    private var site: String? = null

    /** That navigation has committed: the page on screen is the new one. */
    private var committed = false

    private var lastSite: String? = null
    private var lastIcon: T? = null

    /** A main-frame navigation began (onPageStarted); icons wait for it to commit. */
    fun onNavigationStarted(url: String) {
        site = FaviconStore.key(url)
        committed = false
    }

    /** The navigation committed (doUpdateVisitedHistory), or a page moved within itself. */
    fun onCommitted(url: String) {
        val committedSite = FaviconStore.key(url)
        if (committedSite != site) site = committedSite
        committed = site != null
    }

    /** Whether [icon], reported while the WebView showed [url], is that page's own. */
    fun accept(url: String, icon: T): Boolean {
        val iconSite = FaviconStore.key(url) ?: return false
        if (!committed || iconSite != site) return false
        val previous = lastIcon
        if (previous != null && lastSite != iconSite && same(previous, icon)) return false
        lastSite = iconSite
        lastIcon = icon
        return true
    }
}
