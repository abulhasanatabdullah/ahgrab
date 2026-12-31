package com.abdullah.snapgrab.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which windows a page asks for become new tabs, and which stay pop-ups over it. */
class PopupRulesTest {

    @Test
    fun `a tapped link that wants its own window is a new tab`() {
        assertTrue(PopupRules.opensAsTab("https://example.org/post", "https://example.org/post"))
        assertTrue(PopupRules.opensAsTab("https://example.org/#top", "https://example.org"))
    }

    @Test
    fun `a window from a button stays a pop-up`() {
        assertFalse(PopupRules.opensAsTab(null, "https://example.org/post"))
        // A link that only runs script opens somewhere else.
        assertFalse(PopupRules.opensAsTab("https://example.org/page#", "https://other.example/window"))
        assertFalse(PopupRules.opensAsTab("https://example.org/page", "about:blank"))
    }

    @Test
    fun `a sign-in stays a pop-up even from a real link`() {
        val google = "https://accounts.google.com/o/oauth2/v2/auth?client_id=x"
        assertFalse(PopupRules.opensAsTab(google, google))
        val own = "https://example.org/users/login?from=video"
        assertFalse(PopupRules.opensAsTab(own, own))
    }

    @Test
    fun `sign-in addresses are recognised`() {
        assertTrue(PopupRules.looksLikeSignIn("https://login.example.com/"))
        assertTrue(PopupRules.looksLikeSignIn("https://www.facebook.com/v19.0/dialog/oauth?app_id=1"))
        assertFalse(PopupRules.looksLikeSignIn("https://example.com/news/today"))
    }
}
