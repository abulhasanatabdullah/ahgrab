package com.abdullah.snapgrab.browser

import java.net.URI

/**
 * What a window a page asks for becomes. A tapped link that only wanted a window of its
 * own (`target=_blank`) is an ordinary new tab. Anything else (`window.open` from a
 * button, "Continue with Google") stays a pop-up over the page, which keeps
 * `window.opener` and so lets the sign-in report back.
 */
object PopupRules {

    private val SIGN_IN_HOSTS = listOf("accounts.", "login.", "auth.", "sso.", "appleid.")
    private val SIGN_IN_PATHS = listOf("oauth", "openid", "/signin", "/sign-in", "/login", "/auth")

    /**
     * Whether the new window, asking first for [url], is just the link the user tapped
     * ([tappedLink], null when the tap was not on a link). A sign-in address stays a
     * pop-up even then: some sites put it on a real link and open it from script too.
     */
    fun opensAsTab(tappedLink: String?, url: String): Boolean {
        if (tappedLink == null || !isWeb(url)) return false
        return sameAddress(tappedLink, url) && !looksLikeSignIn(url)
    }

    fun looksLikeSignIn(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull()
        val host = uri?.host?.lowercase().orEmpty()
        val rest = (uri?.rawPath.orEmpty() + "?" + uri?.rawQuery.orEmpty()).lowercase()
        return SIGN_IN_HOSTS.any { host.startsWith(it) } || SIGN_IN_PATHS.any { it in rest }
    }

    private fun isWeb(url: String) =
        url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

    /** The same page: the #fragment, which is never sent, and a bare final slash aside. */
    private fun sameAddress(a: String, b: String): Boolean =
        a.substringBefore('#').removeSuffix("/") == b.substringBefore('#').removeSuffix("/")
}
