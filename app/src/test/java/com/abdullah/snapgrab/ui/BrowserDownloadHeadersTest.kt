package com.abdullah.snapgrab.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** What a download started from the browser is asked for with. */
class BrowserDownloadHeadersTest {

    @Test
    fun `a page's own link goes with the browser's User-Agent and no referer`() {
        assertEquals(mapOf("User-Agent" to "Browser/1"), withPageContext(emptyMap(), "", "Browser/1"))
    }

    @Test
    fun `what the browser was seen sending is not replaced`() {
        val sent = mapOf("User-Agent" to "Player/2", "Referer" to "https://page.example/")
        assertEquals(sent, withPageContext(sent, "", "Browser/1"))
    }
}
