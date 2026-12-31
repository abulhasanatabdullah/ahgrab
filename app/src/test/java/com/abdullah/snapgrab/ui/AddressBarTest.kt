package com.abdullah.snapgrab.ui

import com.abdullah.snapgrab.browser.AddressInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The address bar over an open page: all of it for the site's name, cut with "…" if long. */
class AddressBarTest {

    /** Every character 10 pixels wide. */
    private val width: (String) -> Int = { it.length * 10 }

    @Test
    fun `voice search shows while typing and on the site list, never over a page`() {
        assertFalse(voiceShown(hasVoice = true, editing = false, pageButtons = true))
        assertTrue(voiceShown(hasVoice = true, editing = true, pageButtons = false))
        assertTrue(voiceShown(hasVoice = true, editing = false, pageButtons = false))
        assertFalse("no recognizer on the phone", voiceShown(hasVoice = false, editing = true, pageButtons = false))
    }

    @Test
    fun `a name that fits is shown whole`() {
        assertEquals("facebook.com", AddressInput.ellipsized("facebook.com", room = 120, width = width))
        assertEquals("", AddressInput.ellipsized("", room = 0, width = width))
    }

    @Test
    fun `a longer name shows from its start, ending in an ellipsis`() {
        val shown = AddressInput.ellipsized("en-wikipedia-org.translate.goog", room = 120, width = width)
        assertEquals("en-wikipedi…", shown)
        assertTrue(width(shown) <= 120)
    }

    @Test
    fun `with no room at all, only the ellipsis`() {
        assertEquals("…", AddressInput.ellipsized("facebook.com", room = 5, width = width))
    }
}
