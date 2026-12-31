package com.abdullah.snapgrab.ui

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The colour behind a page decides whether a page with no background of its own can be
 * read: black text on the app's dark ink could not be, on a WebView too old to darken it.
 */
class BrowserPageBackgroundTest {

    private val ink = 0xFF101322.toInt()
    private val paper = 0xFFF7F7FB.toInt()

    @Test
    fun `dark theme keeps the app background when the WebView darkens pages`() {
        assertEquals(ink, browserPageBackground(ink, dark = true, darkeningSupported = true))
    }

    @Test
    fun `dark theme falls back to white when the WebView cannot darken pages`() {
        assertEquals(Color.WHITE, browserPageBackground(ink, dark = true, darkeningSupported = false))
    }

    @Test
    fun `light theme always keeps the app background`() {
        assertEquals(paper, browserPageBackground(paper, dark = false, darkeningSupported = true))
        assertEquals(paper, browserPageBackground(paper, dark = false, darkeningSupported = false))
    }
}
