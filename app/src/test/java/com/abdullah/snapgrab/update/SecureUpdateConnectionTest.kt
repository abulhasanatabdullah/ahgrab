package com.abdullah.snapgrab.update

import java.net.HttpURLConnection
import java.net.URL
import org.junit.Assert.assertThrows
import org.junit.Test

class SecureUpdateConnectionTest {
    @Test fun `rejects a redirect from HTTPS to HTTP`() {
        assertThrows(IllegalArgumentException::class.java) {
            SecureUpdateConnection.openFollowingHttpsRedirects(
                initialUrl = URL("https://updates.test/manifest.json"),
                connectTimeoutMs = 1,
                readTimeoutMs = 1,
                open = { FakeConnection(it, 302, "http://updates.test/manifest.json") },
            )
        }
    }

    private class FakeConnection(url: URL, private val code: Int, private val location: String) :
        HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = code
        override fun getHeaderField(name: String?) = if (name == "Location") location else null
    }
}
