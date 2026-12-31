package com.abdullah.snapgrab.browser

import java.util.concurrent.ConcurrentHashMap

/**
 * A private (incognito) tab's cookies, lent to the one download started from that tab, so
 * a video that needs the sign-in made in it can download.
 *
 * In this process's memory only, keyed by the address being downloaded:
 * - never in [CookieJar]'s cookie files (those are the normal tabs' sign-ins, kept for
 *   yt-dlp), never on the download's row in the database (whose captured headers leave
 *   cookies out on purpose), never in an Intent, never in a log;
 * - handed to yt-dlp as a `Cookie` request header (yt-dlp keeps such a header to the
 *   download address's own site), for the format lookup and for the download itself;
 * - let go when that download finishes, fails or is cancelled, when the last private tab
 *   closes, or with the process. A paused download keeps it while the app runs; resumed
 *   after the app was gone, it goes on without it.
 *
 * Holding an address at all, even with no cookies (""), marks the download as a private
 * tab's: the normal tabs' cookie file is then never used for it, so the two never mix.
 */
object PrivateCookies {

    private val byUrl = ConcurrentHashMap<String, String>()

    /** Lends [cookieHeader] (a `Cookie` header's value, possibly "") to the download of [url]. */
    fun hold(url: String, cookieHeader: String) {
        byUrl[url] = cookieHeader
    }

    /** Whether the download of [url] was started from a private tab. */
    fun holds(url: String): Boolean = byUrl.containsKey(url)

    /** The private tab's cookies for [url]'s download; null when there are none. */
    fun headerFor(url: String): String? = byUrl[url]?.takeIf { it.isNotBlank() }

    /** That download is over: its cookies are let go. */
    fun release(url: String) {
        byUrl.remove(url)
    }

    /** The last private tab closed: every private cookie lent out is let go. */
    fun releaseAll() {
        byUrl.clear()
    }

    /** How many downloads hold private cookies; for tests. */
    internal fun held(): Int = byUrl.size
}
