package com.abdullah.snapgrab.browser

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import com.abdullah.snapgrab.core.DownloadKey
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File

/**
 * Bridges the in-app browser's login session to yt-dlp.
 *
 * Without this, browsing to a video that requires being signed in (most of Facebook,
 * private Instagram accounts) shows fine in the WebView and then fails to download,
 * because yt-dlp runs as a separate process with no session. So whenever a page loads
 * we snapshot that site's cookies into the Netscape format yt-dlp understands, and the
 * downloader picks the file up again by site.
 *
 * "Site" means the registrable domain (eTLD+1), not the host. The browser shortcuts open
 * m.facebook.com, m.youtube.com and www.instagram.com, but yt-dlp's extractors talk to
 * www.facebook.com, www.youtube.com and i.instagram.com — a cookie scoped to the exact
 * host the page came from never domain-matches those, so it is silently not sent.
 *
 * These files hold live session tokens, so they stay in app-private storage.
 */
object CookieJar {

    private const val TAG = "CookieJar"
    private const val DIR = "cookies"

    /**
     * Present once the directory holds only registrable-domain files. Snapshots written
     * before that were scoped to the exact host and some share a name with the new ones
     * (`instagram.com.txt`), so they are wiped once rather than left to be read.
     */
    private const val FORMAT_MARKER = ".registrable-domain"

    @Volatile
    private var formatChecked = false

    @Synchronized
    private fun dir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, DIR).apply { mkdirs() }
        if (!formatChecked) {
            val marker = File(dir, FORMAT_MARKER)
            if (!marker.exists()) {
                runCatching {
                    dir.listFiles()?.forEach { it.delete() }
                    marker.createNewFile()
                }.onFailure { Log.w(TAG, "could not clear old cookie snapshots", it) }
            }
            formatChecked = true
        }
        return dir
    }

    /**
     * The site a URL's session belongs to: its registrable domain, per the Public Suffix
     * List, so `foo.bbc.co.uk` is `bbc.co.uk` rather than `co.uk`.
     *
     * The host is taken from [DownloadKey.normalize], which already folds a `youtu.be/<id>`
     * link onto `youtube.com`. youtu.be is a registrable domain of its own, so without
     * that a short link would look for a session the browser never has.
     *
     * Null for anything that is not an http(s) URL with a registrable domain (IP
     * addresses, `localhost`, `about:blank`).
     */
    internal fun siteKey(url: String): String? {
        if (url.trim().toHttpUrlOrNull() == null) return null
        val host = DownloadKey.normalize(url).substringBefore('/').substringBefore('?')
        if (host.isBlank()) return null
        return "https://$host/".toHttpUrlOrNull()?.topPrivateDomain()
    }

    /**
     * The Netscape cookie file for one page load, or null when nothing is left to keep.
     *
     * CookieManager hands out bare `name=value; name2=value2` strings with no domain, so
     * the scope is worked out by asking twice. [siteRaw] is what the bare site
     * (`https://facebook.com/`) gets: cookies set for the whole site, written as such
     * (`.facebook.com`, include-subdomains) so yt-dlp sends them to www., m. and the rest.
     * [raw] is what this page's own host gets; whatever it has beyond the site's cookies
     * belongs to this host only, and is written for it alone (`m.facebook.com`, no
     * subdomains) rather than widened to every host on the site.
     *
     * [existing] is the file so far. The site's cookies and this host's are replaced
     * outright (so a logout or a deleted cookie disappears); what other hosts of the site
     * recorded is kept, since visiting help.instagram.com must not drop the cookies only
     * www.instagram.com had.
     *
     * Every cookie is secure when the page was https, and a session cookie (expiry 0).
     */
    internal fun netscapeFile(
        url: String,
        raw: String?,
        siteRaw: String? = raw,
        existing: String? = null,
    ): String? {
        val site = siteKey(url) ?: return null
        val host = url.trim().toHttpUrlOrNull()?.host?.lowercase() ?: return null
        val secure = url.startsWith("https", ignoreCase = true)

        val siteCookies = parseCookies(siteRaw)
        // Same name and value as the site's: one of the site's cookies, not this host's.
        val hostCookies = parseCookies(raw).filter { (name, value) -> siteCookies[name] != value }

        val wideDomain = ".$site"
        val kept = existing.orEmpty().lines().filter { line ->
            if (line.isBlank() || line.startsWith("#")) return@filter false
            val domain = line.substringBefore('\t')
            domain != wideDomain && domain != host
        }
        val lines = siteCookies.map { (name, value) -> cookieLine(wideDomain, true, secure, name, value) } +
            hostCookies.map { (name, value) -> cookieLine(host, false, secure, name, value) } +
            kept
        if (lines.isEmpty()) return null

        return buildString {
            appendLine("# Netscape HTTP Cookie File")
            lines.forEach { appendLine(it) }
        }
    }

    /** `name=value; name2=value2` as an ordered map; blank names are skipped. */
    private fun parseCookies(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        val cookies = LinkedHashMap<String, String>()
        raw.split(';').forEach { pair ->
            val name = pair.substringBefore('=').trim()
            if (name.isNotEmpty()) cookies[name] = pair.substringAfter('=', "").trim()
        }
        return cookies
    }

    private fun cookieLine(domain: String, subdomains: Boolean, secure: Boolean, name: String, value: String) =
        listOf(
            domain,
            if (subdomains) "TRUE" else "FALSE",
            "/",
            if (secure) "TRUE" else "FALSE",
            "0",
            name,
            value,
        ).joinToString("\t")

    /** File name for a site. The key is a lowercase hostname, but keep it path-safe anyway. */
    private fun fileName(site: String): String =
        site.replace(Regex("[^A-Za-z0-9.-]"), "_") + ".txt"

    /**
     * Snapshots the current WebView cookies for this URL's site, merged into what other
     * hosts of the site recorded (see [netscapeFile]). Synchronized: it reads, merges and
     * rewrites the file, and two page loads may finish close together.
     */
    @Synchronized
    fun capture(context: Context, url: String) {
        val site = siteKey(url) ?: return
        val scheme = if (url.startsWith("https", ignoreCase = true)) "https" else "http"
        val cookies = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
        val raw = runCatching { cookies.getCookie(url) }.getOrNull()
        val siteRaw = runCatching { cookies.getCookie("$scheme://$site/") }.getOrNull()

        runCatching {
            val file = File(dir(context), fileName(site))
            val existing = file.takeIf { it.exists() }?.readText()
            when (val contents = netscapeFile(url, raw, siteRaw, existing)) {
                // Signed out everywhere on the site: nothing left worth handing yt-dlp.
                null -> file.delete()
                else -> file.writeText(contents)
            }
        }.onFailure { Log.w(TAG, "could not store cookies for $site", it) }
    }

    /** The cookie file for this URL's site, if the browser has ever visited it. */
    fun fileFor(context: Context, url: String): File? {
        val site = siteKey(url) ?: return null
        return File(dir(context), fileName(site)).takeIf { it.exists() }
    }

    private val flusher = java.util.concurrent.Executors.newSingleThreadExecutor()

    /**
     * Writes the WebView's cookies (and with them any sign-in) to disk now. The WebView
     * saves them by itself only every so often, so a sign-in just made could be lost if
     * the app is closed or killed before that. Off the calling thread: it blocks on I/O.
     */
    fun flushSoon() {
        runCatching { flusher.execute { runCatching { CookieManager.getInstance().flush() } } }
    }

    /** Deletes persisted cookie snapshots and the live WebView cookie jar on user request. */
    fun clear(context: Context, onComplete: () -> Unit = {}) {
        runCatching {
            dir(context).listFiles()?.filter { it.name != FORMAT_MARKER }?.forEach { it.delete() }
        }
        runCatching {
            CookieManager.getInstance().removeAllCookies {
                CookieManager.getInstance().flush()
                onComplete()
            }
        }.onFailure { onComplete() }
    }
}
