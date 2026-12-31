package com.abdullah.snapgrab.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Backing out of the browser closes the page: coming back must start from the site list,
 * not from whatever was open before.
 */
class BrowserStateTest {

    private fun stateWithAPageOpen() = BrowserState().apply {
        openPage()
        onNavigatedTo("https://m.facebook.com/")
        pageTitle = "Facebook"
        canGoBack = true
        addSniffed("https://x.test/master.m3u8")
        markVideoPlaying()
    }

    @Test
    fun `closing the page brings back the site list with nothing of the old page`() {
        val state = stateWithAPageOpen()

        state.closePage()

        assertFalse(state.hasPage)
        assertTrue(state.showingSites)
        assertFalse(state.pageVisible)
        assertEquals("", state.currentUrl)
        assertEquals("", state.pageTitle)
        assertFalse(state.canGoBack)
        assertTrue(state.sniffed.value.isEmpty())
        assertFalse(state.videoPlaying.value)
        assertNull(state.pageGoneUrl)
    }

    /** Otherwise Back from the next page would walk straight into the closed one. */
    @Test
    fun `closing the page asks for the back stack to be wiped on the next load`() {
        val state = stateWithAPageOpen()
        assertFalse(state.historyResetPending)

        state.closePage()

        assertTrue(state.historyResetPending)
    }

    @Test
    fun `opening a new page after closing shows it again`() {
        val state = stateWithAPageOpen()
        state.closePage()

        state.openPage()

        assertTrue(state.pageVisible)
    }
}
