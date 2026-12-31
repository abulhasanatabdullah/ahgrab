package com.abdullah.snapgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HttpHeadersTest {

    @Test
    fun `keeps only the headers yt-dlp needs to replay a request`() {
        val sanitized = HttpHeaders.sanitize(
            mapOf(
                "Referer" to "https://x.test/watch",
                "User-Agent" to "test-ua",
                "Origin" to "https://x.test",
                "Accept-Encoding" to "gzip",
                "Sec-Fetch-Mode" to "cors",
            )
        )

        assertEquals(
            mapOf(
                "Referer" to "https://x.test/watch",
                "User-Agent" to "test-ua",
                "Origin" to "https://x.test",
            ),
            sanitized,
        )
    }

    /**
     * Cookies are CookieJar's job. Letting them in here would also copy live session
     * tokens into the downloads database, which is not somewhere they belong.
     */
    @Test
    fun `never forwards cookies`() {
        val sanitized = HttpHeaders.sanitize(
            mapOf("Cookie" to "SID=secret", "cookie" to "SID=secret", "Referer" to "https://x.test/")
        )

        assertFalse(sanitized.keys.any { it.equals("Cookie", ignoreCase = true) })
        assertTrue(sanitized.values.none { it.contains("secret") })
    }

    /** The WebView's capitalisation varies, so the same header must not appear twice. */
    @Test
    fun `header names are normalised`() {
        val sanitized = HttpHeaders.sanitize(
            mapOf("referer" to "https://x.test/", "user-agent" to "test-ua")
        )

        assertEquals(setOf("Referer", "User-Agent"), sanitized.keys)
    }

    @Test
    fun `blank values are dropped`() {
        assertTrue(HttpHeaders.sanitize(mapOf("Referer" to "")).isEmpty())
    }

    @Test
    fun `survives a round trip through storage`() {
        val headers = mapOf("Referer" to "https://x.test/a?b=c&d=e", "User-Agent" to "ua/1.0 (test)")

        assertEquals(headers, HttpHeaders.decode(HttpHeaders.encode(headers)))
    }

    @Test
    fun `empty headers encode to an empty string`() {
        assertEquals("", HttpHeaders.encode(emptyMap()))
    }

    /** Old rows predate the column, so decode has to tolerate empty and broken input. */
    @Test
    fun `decoding missing or malformed data yields no headers`() {
        assertTrue(HttpHeaders.decode(null).isEmpty())
        assertTrue(HttpHeaders.decode("").isEmpty())
        assertTrue(HttpHeaders.decode("not json at all").isEmpty())
    }
}
