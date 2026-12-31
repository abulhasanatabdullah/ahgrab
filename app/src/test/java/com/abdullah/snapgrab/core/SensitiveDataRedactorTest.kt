package com.abdullah.snapgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveDataRedactorTest {
    @Test fun `redacts private URLs and credential values`() {
        val result = SensitiveDataRedactor.redact("ERROR https://example.test/v?token=secret Cookie=SID=private")
        assertFalse(result.contains("secret"))
        assertFalse(result.contains("private"))
        assertFalse(result.contains("example.test"))
    }

    @Test fun `redacts header style credentials and bearer tokens`() {
        val result = SensitiveDataRedactor.redact("Authorization: Bearer abc.def-123 password: hunter2 sid=XYZ")
        assertFalse(result.contains("abc.def-123"))
        assertFalse(result.contains("hunter2"))
        assertFalse(result.contains("XYZ"))
    }

    @Test fun `every cookie of a Cookie header is redacted, not just the first`() {
        val result = SensitiveDataRedactor.redact("request failed. Cookie: c_user=1001; xs=SECRET2; datr=SECRET3")
        assertFalse(result, result.contains("SECRET2"))
        assertFalse(result, result.contains("SECRET3"))
        assertFalse(result, result.contains("1001"))
        assertTrue(result, result.startsWith("request failed."))
        assertTrue(result, result.contains("Cookie: <redacted>"))
    }

    @Test fun `a Cookie header ends where the message around it goes on`() {
        assertEquals(
            "fetch failed (Cookie: <redacted>), retrying",
            SensitiveDataRedactor.redact("fetch failed (Cookie: a=1; b=SECRET), retrying"),
        )
    }

    @Test fun `text that is already redacted is left as it is`() {
        listOf("Cookie: <redacted>", "token=<redacted>", "sid: <redacted-ip>").forEach {
            assertEquals(it, SensitiveDataRedactor.redact(it))
        }
    }

    /** As Python's network errors quote a request: path and query, no scheme or host. */
    @Test fun `the query of a URL quoted without its host is redacted`() {
        val result = SensitiveDataRedactor.redact(
            "Max retries exceeded with url: /videoplayback?expire=1&ip=203.0.113.7&lsig=AB12 (Caused by timeout)",
        )
        assertFalse(result, result.contains("203.0.113.7"))
        assertFalse(result, result.contains("expire"))
        assertFalse(result, result.contains("AB12"))
        assertTrue(result, result.contains("/videoplayback?<redacted>"))
        assertTrue(result, result.contains("(Caused by timeout)"))
    }

    @Test fun `a bare IP address is redacted, a version number is not`() {
        assertEquals("connect to <redacted-ip> failed", SensitiveDataRedactor.redact("connect to 192.168.1.20 failed"))
        assertEquals("yt-dlp 2026.10.26.1 is current", SensitiveDataRedactor.redact("yt-dlp 2026.10.26.1 is current"))
    }

    /**
     * These are shown to the user as the error message. Matching "sig" or "session" as a
     * bare word prefix used to turn YouTube's most common error into "sig=<redacted> in".
     */
    @Test fun `ordinary words that start like a credential name are left alone`() {
        listOf(
            "Sign in to confirm you're not a bot",
            "Sessions expired, please sign in again",
            "Signature extraction failed: Some formats may be missing",
            "Tokens are not available on this side of the site",
        ).forEach { message ->
            assertEquals(message, SensitiveDataRedactor.redact(message))
        }
    }
}
