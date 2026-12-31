package com.abdullah.snapgrab.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The address bar tucks away while reading down a page, and comes back on the way up. */
class ChromeHidingTest {

    private val threshold = 50

    @Test
    fun `scrolling down past the threshold hides it, a wobble does not`() {
        val state = BrowserState()
        state.onPageScrolled(y = 30, oldY = 0, thresholdPx = threshold)
        assertFalse(state.chromeHidden)
        state.onPageScrolled(y = 90, oldY = 30, thresholdPx = threshold)
        assertTrue(state.chromeHidden)
    }

    @Test
    fun `scrolling back up past the threshold brings it back`() {
        val state = BrowserState()
        state.onPageScrolled(y = 400, oldY = 0, thresholdPx = threshold)
        assertTrue(state.chromeHidden)
        state.onPageScrolled(y = 380, oldY = 400, thresholdPx = threshold)
        assertTrue("a small move up is not enough", state.chromeHidden)
        state.onPageScrolled(y = 320, oldY = 380, thresholdPx = threshold)
        assertFalse(state.chromeHidden)
    }

    @Test
    fun `at the top of the page it is always there`() {
        val state = BrowserState()
        state.onPageScrolled(y = 400, oldY = 0, thresholdPx = threshold)
        state.onPageScrolled(y = 0, oldY = 400, thresholdPx = 10_000)
        assertFalse(state.chromeHidden)
    }

    @Test
    fun `closing the page brings it back`() {
        val state = BrowserState()
        state.onPageScrolled(y = 400, oldY = 0, thresholdPx = threshold)
        state.closePage()
        assertFalse(state.chromeHidden)
    }

    @Test
    fun `the scroll shift that follows a resize does not flip it back`() {
        val state = BrowserState()
        state.onPageScrolled(y = 400, oldY = 0, thresholdPx = threshold, nowMs = 1000)
        assertTrue(state.chromeHidden)
        // The page grows as the bar goes, and shifts its scroll up by far more than the
        // threshold: not a reader scrolling up.
        state.onPageResized(nowMs = 1002)
        state.onPageScrolled(y = 100, oldY = 400, thresholdPx = threshold, nowMs = 1012)
        assertTrue(state.chromeHidden)
    }

    @Test
    fun `a real scroll after the resize still counts`() {
        val state = BrowserState()
        state.onPageScrolled(y = 400, oldY = 0, thresholdPx = threshold, nowMs = 1000)
        state.onPageResized(nowMs = 1002)
        state.onPageScrolled(y = 100, oldY = 400, thresholdPx = threshold, nowMs = 1012)
        state.onPageScrolled(y = 40, oldY = 100, thresholdPx = threshold, nowMs = 1030)
        state.onPageScrolled(y = 0 + 1, oldY = 40, thresholdPx = threshold, nowMs = 1046)
        assertFalse(state.chromeHidden)
    }

    @Test
    fun `a resize with no shift after it does not swallow a later scroll`() {
        val state = BrowserState()
        state.onPageScrolled(y = 400, oldY = 0, thresholdPx = threshold, nowMs = 1000)
        state.onPageResized(nowMs = 1002)
        // Long after the resize: the reader scrolling up, not the shift.
        state.onPageScrolled(y = 300, oldY = 400, thresholdPx = threshold, nowMs = 2000)
        assertFalse(state.chromeHidden)
    }
}
