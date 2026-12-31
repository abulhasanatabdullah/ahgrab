package com.abdullah.snapgrab.update

import java.net.HttpURLConnection
import java.net.URL

/** HTTPS-only connection handling for update metadata and APK artifacts. */
internal object SecureUpdateConnection {

    private const val MAX_REDIRECTS = 5

    fun requireHttps(url: URL) {
        require(url.protocol.equals("https", ignoreCase = true)) {
            "Update resources must use HTTPS"
        }
    }

    /**
     * Opens a final successful response without allowing HttpURLConnection to silently
     * follow a redirect to HTTP. The caller owns and must disconnect the result.
     */
    fun openFollowingHttpsRedirects(
        initialUrl: URL,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        requestHeaders: Map<String, String> = emptyMap(),
        open: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    ): HttpURLConnection {
        var current = initialUrl
        repeat(MAX_REDIRECTS + 1) { attempt ->
            requireHttps(current)
            val connection = open(current).apply {
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                requestHeaders.forEach { (name, value) -> setRequestProperty(name, value) }
            }
            val code = connection.responseCode
            if (code in 200..299) {
                requireHttps(connection.url)
                return connection
            }
            if (code !in 300..399) {
                connection.disconnect()
                error("Update request returned HTTP $code")
            }

            val location = connection.getHeaderField("Location")
            connection.disconnect()
            require(!location.isNullOrBlank()) { "Update redirect has no location" }
            require(attempt < MAX_REDIRECTS) { "Too many update redirects" }
            current = URL(current, location)
        }
        error("Too many update redirects")
    }
}
