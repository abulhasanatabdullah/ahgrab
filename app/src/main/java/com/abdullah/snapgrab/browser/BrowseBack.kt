package com.abdullah.snapgrab.browser

/** What Back does on the Browse tab; see [browseBack]. */
enum class BrowseBack {
    /** Leave the address bar, putting the page's address back. */
    LeaveAddressBar,

    /** Close the tab list. */
    CloseTabs,

    /** Close the history list. */
    CloseHistory,

    /** Close "Find in page". */
    CloseFind,

    /** Back through the page's own history. */
    PageBack,

    /**
     * The page's first entry: the page is closed, and the tab is an empty one showing the
     * site list. The page stays in the history ("Recently viewed").
     */
    ClosePage,

    /** The user opened the site list over the page (grid or menu): back to the page. */
    ToPage,

    /** Not Browse's to handle: RootScreen leaves fullscreen or goes to Home. */
    Pass,
}

/**
 * Back on the Browse tab, as Chrome does it: the address bar first, then the page's
 * history, then the page is closed and the tab shows the site list, empty, and only from
 * there out of Browse.
 * A fullscreen video is left first, by RootScreen, so Browse lets that Back pass. Each
 * tab has its own page state, so this holds for every tab on its own.
 */
fun browseBack(
    videoFullscreen: Boolean,
    editing: Boolean,
    showingTabs: Boolean,
    showingHistory: Boolean,
    hasPage: Boolean,
    showingSites: Boolean,
    canGoBack: Boolean,
    findOpen: Boolean,
): BrowseBack = when {
    videoFullscreen -> BrowseBack.Pass
    editing -> BrowseBack.LeaveAddressBar
    showingTabs -> BrowseBack.CloseTabs
    showingHistory -> BrowseBack.CloseHistory
    !hasPage -> BrowseBack.Pass
    showingSites -> BrowseBack.ToPage
    findOpen -> BrowseBack.CloseFind
    canGoBack -> BrowseBack.PageBack
    else -> BrowseBack.ClosePage
}
