package com.abdullah.snapgrab.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Back on the Browse tab: page history, then the page is closed, then out to Home. */
class BrowseBackTest {

    private fun back(
        state: BrowserState,
        editing: Boolean = false,
        fullscreen: Boolean = false,
        tabs: Boolean = false,
    ) = browseBack(
        videoFullscreen = fullscreen,
        editing = editing,
        showingTabs = tabs,
        showingHistory = state.showingHistory,
        hasPage = state.hasPage,
        showingSites = state.showingSites,
        canGoBack = state.canGoBack,
        findOpen = state.findOpen,
    )

    /** What the screen does with each answer, minus the WebView. */
    private fun press(state: BrowserState): BrowseBack {
        val step = back(state)
        when (step) {
            BrowseBack.PageBack -> state.canGoBack = false
            BrowseBack.ClosePage -> state.closePage()
            BrowseBack.ToPage -> state.showingSites = false
            BrowseBack.CloseHistory -> state.showingHistory = false
            else -> Unit
        }
        return step
    }

    @Test
    fun `with Find in page open, Back closes Find and stays on the page`() {
        val state = pageOpenedFromSites().apply {
            canGoBack = true
            findOpen = true
        }

        assertEquals(BrowseBack.CloseFind, back(state))
    }

    private fun pageOpenedFromSites() = BrowserState().apply {
        openPage()
        onNavigatedTo("https://m.facebook.com/")
    }

    /** The site list as the user comes back to it: empty, with no page to return to. */
    private fun assertCleanSiteList(state: BrowserState) {
        assertTrue(state.showingSites)
        assertFalse("no page behind the list, so no way back to it", state.hasPage)
        assertEquals("", state.currentUrl)
    }

    @Test
    fun `the first page goes Back to an empty site list, then Home`() {
        val state = pageOpenedFromSites()
        assertEquals(BrowseBack.ClosePage, press(state))
        assertCleanSiteList(state)
        assertEquals(BrowseBack.Pass, press(state))
    }

    @Test
    fun `pages visited first are gone back through, then the page closes, then Home`() {
        val state = pageOpenedFromSites().apply { canGoBack = true }
        assertEquals(BrowseBack.PageBack, press(state))
        assertEquals(BrowseBack.ClosePage, press(state))
        assertCleanSiteList(state)
        assertEquals(BrowseBack.Pass, press(state))
    }

    @Test
    fun `a search result or an error page is just a page`() {
        val state = pageOpenedFromSites().apply { loadError = PageError("https://no.such.site/", PageErrorKind.Unreachable) }
        assertEquals(BrowseBack.ClosePage, press(state))
        assertCleanSiteList(state)
        assertEquals(BrowseBack.Pass, press(state))
    }

    @Test
    fun `the site list opened over the page goes back to it`() {
        // The grid button or the menu's "Sites": the page stays behind, offered as the way back.
        val state = pageOpenedFromSites().apply { canGoBack = true }
        state.showingSites = true
        assertTrue(state.hasPage)
        assertEquals(BrowseBack.ToPage, press(state))
        assertFalse(state.showingSites)
        assertTrue(state.hasPage)
    }

    @Test
    fun `a private tab closes its page the same way`() {
        val state = BrowserState(incognito = true).apply {
            openPage()
            onNavigatedTo("https://example.com/")
        }
        assertEquals(BrowseBack.ClosePage, press(state))
        assertCleanSiteList(state)
    }

    @Test
    fun `with no page, Back is Home's`() {
        assertEquals(BrowseBack.Pass, back(BrowserState()))
    }

    @Test
    fun `the address bar and fullscreen come first, as before`() {
        val state = pageOpenedFromSites().apply { canGoBack = true }
        assertEquals(BrowseBack.LeaveAddressBar, back(state, editing = true))
        assertEquals(BrowseBack.Pass, back(state, fullscreen = true))
        state.showingHistory = true
        assertEquals(BrowseBack.CloseHistory, back(state))
    }

    @Test
    fun `the tab list closes before the page moves`() {
        val state = pageOpenedFromSites().apply { canGoBack = true }
        assertEquals(BrowseBack.CloseTabs, back(state, tabs = true))
        assertEquals(BrowseBack.PageBack, back(state))
    }
}
