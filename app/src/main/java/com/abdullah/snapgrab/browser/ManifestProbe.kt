package com.abdullah.snapgrab.browser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Fetches the playlists the page's player was seen fetching, as the browser did (same
 * headers and cookies), to find which are masters (see [HlsPlaylists]). Only when the
 * user taps Download, and only when there is more than one to choose between.
 *
 * Best effort: whatever cannot be fetched in time is left as it was, and so is the
 * choice made from the list.
 */
object ManifestProbe {

    private const val MAX_PLAYLISTS = 12
    private const val MAX_BYTES = 512 * 1024
    private const val MAX_REDIRECTS = 5
    private const val CONNECT_MS = 3_000
    private const val WAIT_MS = 5_000L

    // Apart from the caller: a blocked read cannot be cancelled, and must not hold the
    // user past WAIT_MS. It ends by its own timeouts.
    private val fetches = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * [sniffed] without the single-quality playlists of any master in it. [cookieFor]
     * gives an address's `Cookie` header ("" for none), and is called off the main thread.
     */
    suspend fun preferMasters(sniffed: List<SniffedMedia>, cookieFor: (String) -> String): List<SniffedMedia> {
        val playlists = sniffed.filter { HlsPlaylists.isHls(it.url) && MediaDetector.isManifest(it.url) }
            .takeLast(MAX_PLAYLISTS)
        if (playlists.size < 2) return sniffed

        val reading = playlists.map { media ->
            media.url to fetches.async {
                runCatching { childrenOf(media, cookieFor) }.getOrNull()
            }
        }
        val masters = mutableMapOf<String, Set<String>>()
        withTimeoutOrNull(WAIT_MS) {
            reading.forEach { (url, children) -> children.await()?.let { masters[url] = it } }
        }
        return HlsPlaylists.withoutVariants(sniffed, masters)
    }

    /** What [media] lists, if it is a master. Redirects are followed by hand, so each
     *  address gets its own cookies and no other's. */
    internal fun childrenOf(media: SniffedMedia, cookieFor: (String) -> String): Set<String>? {
        var url = URL(media.url)
        repeat(MAX_REDIRECTS + 1) {
            if (url.protocol != "http" && url.protocol != "https") return null
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = CONNECT_MS
                connection.readTimeout = CONNECT_MS
                media.headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
                cookieFor(url.toString()).takeIf { it.isNotBlank() }
                    ?.let { connection.setRequestProperty("Cookie", it) }

                val status = connection.responseCode
                if (status in 300..399) {
                    url = URL(url, connection.getHeaderField("Location") ?: return null)
                    return@repeat
                }
                if (status != HttpURLConnection.HTTP_OK) return null
                val text = connection.inputStream.use { stream ->
                    val bytes = ByteArrayOutputStream()
                    val buffer = ByteArray(8 * 1024)
                    val deadline = System.nanoTime() + WAIT_MS * 1_000_000
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        bytes.write(buffer, 0, read)
                        // Far larger than any master, or trickling: not worth waiting for.
                        if (bytes.size() > MAX_BYTES || System.nanoTime() > deadline) return null
                    }
                    bytes.toString("UTF-8")
                }
                return HlsPlaylists.childrenOfMaster(url.toString(), text)
            } finally {
                connection.disconnect()
            }
        }
        return null
    }
}
