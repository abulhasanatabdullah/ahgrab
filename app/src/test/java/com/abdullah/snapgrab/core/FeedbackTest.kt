package com.abdullah.snapgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

class FeedbackTest {

    private val device = DeviceFacts(appVersion = "0.2.0 (3)", android = "15 (API 35)", phone = "realme RMX3710")

    private fun fields(feedback: Feedback) = FeedbackForm.fields(feedback, device).toMap()

    @Test
    fun `an opinion fills its own questions and the phone's`() {
        val f = fields(
            Feedback(FeedbackKind.Opinion, 4, " খুব ভালো\nঅ্যাপ ", "01700000000"),
        )

        assertEquals("মতামত", f[FeedbackForm.Entry.KIND])
        assertEquals("the rating goes as a bare number the Sheet can average", "4", f[FeedbackForm.Entry.RATING])
        assertEquals("multi-line messages go to the paragraph as they are", "খুব ভালো\nঅ্যাপ", f[FeedbackForm.Entry.MESSAGE])
        assertEquals("01700000000", f[FeedbackForm.Entry.CONTACT])
        assertEquals("0.2.0 (3)", f[FeedbackForm.Entry.APP_VERSION])
        assertEquals("15 (API 35)", f[FeedbackForm.Entry.ANDROID])
        assertEquals("realme RMX3710", f[FeedbackForm.Entry.PHONE])
        assertFalse(f.containsKey(FeedbackForm.Entry.ERROR))
    }

    @Test
    fun `a rating is one to five stars`() {
        assertEquals("1", fields(Feedback(FeedbackKind.Opinion, stars = 1))[FeedbackForm.Entry.RATING])
        assertEquals("5", fields(Feedback(FeedbackKind.Opinion, stars = 5))[FeedbackForm.Entry.RATING])
        for (bad in listOf(0, 6, -1)) {
            assertTrue(
                "$bad stars is refused",
                runCatching { Feedback(FeedbackKind.Opinion, stars = bad) }.exceptionOrNull() is IllegalArgumentException,
            )
        }
    }

    @Test
    fun `empty answers are left out`() {
        val f = fields(Feedback(FeedbackKind.Crash, error = "boom", message = "  ", contact = ""))

        assertEquals(
            setOf(
                FeedbackForm.Entry.KIND, FeedbackForm.Entry.APP_VERSION, FeedbackForm.Entry.ANDROID,
                FeedbackForm.Entry.PHONE, FeedbackForm.Entry.ERROR,
            ),
            f.keys,
        )
        assertEquals("crash", f[FeedbackForm.Entry.KIND])
    }

    @Test
    fun `every answer is cut to what a sheet cell holds`() {
        val f = fields(Feedback(FeedbackKind.Opinion, message = "x".repeat(FeedbackForm.MAX_CHARS + 50)))

        assertEquals(FeedbackForm.MAX_CHARS, f.getValue(FeedbackForm.Entry.MESSAGE).length)
    }

    @Test
    fun `the body is url-encoded and decodes back to the answers`() {
        val sent = listOf(FeedbackForm.Entry.KIND to "সমস্যা", FeedbackForm.Entry.MESSAGE to "a&b=c | ⏎")
        val body = FeedbackForm.body(sent)

        assertFalse("no raw separators inside a value", body.contains("a&b"))
        val decoded = body.split("&").map { part ->
            val (k, v) = part.split("=", limit = 2)
            k to URLDecoder.decode(v, "UTF-8")
        }
        assertEquals(sent, decoded)
    }

    /** A connection that records the request and answers [code]. */
    private class FakeConnection(private val code: Int, private val failWrite: Boolean = false) :
        HttpURLConnection(URL(FeedbackForm.SUBMIT_URL)) {
        val written = ByteArrayOutputStream()
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() {
            disconnected = true
        }
        override fun usingProxy() = false
        override fun getOutputStream(): OutputStream {
            if (failWrite) throw IOException("offline")
            return written
        }
        override fun getResponseCode() = code
    }

    @Test
    fun `a 200 from the form is a send, and the answers go in the body`() {
        val connection = FakeConnection(200)
        val sent = FeedbackForm.send(listOf(FeedbackForm.Entry.KIND to "মতামত")) { connection }

        assertTrue(sent)
        assertEquals("POST", connection.requestMethod)
        assertFalse("a redirect must not be followed to a sign-in page", connection.instanceFollowRedirects)
        assertEquals(FeedbackForm.body(listOf(FeedbackForm.Entry.KIND to "মতামত")), connection.written.toString("UTF-8"))
        assertTrue(connection.disconnected)
    }

    @Test
    fun `a redirect or an error is not a send`() {
        assertFalse(FeedbackForm.send(emptyList()) { FakeConnection(302) })
        assertFalse(FeedbackForm.send(emptyList()) { FakeConnection(401) })
        assertFalse(FeedbackForm.send(emptyList()) { FakeConnection(200, failWrite = true) })
    }

    @Test
    fun `a problem report names the site, never the link`() {
        val report = problemReport(
            errorMessage = "Failed at https://video.fbcdn.net/v/abc?token=secret",
            url = "https://www.facebook.com/share/v/19zTyeVfdJ/",
            qualityLabel = "720p",
        )

        assertFalse(report, report.contains("19zTyeVfdJ"))
        assertFalse(report, report.contains("fbcdn.net/v/abc"))
        assertTrue(report, report.contains("সাইট: facebook.com"))
        assertTrue(report, report.contains("quality: 720p"))
    }

    @Test
    fun `a crash report is redacted line by line and kept short`() {
        val error = IllegalStateException("could not open https://example.test/watch?v=private")
        val text = CrashLog.format("main", error)

        assertTrue(text.startsWith("thread: main"))
        assertTrue(text, text.contains("IllegalStateException"))
        assertFalse(text, text.contains("v=private"))
        assertTrue(text.lines().size <= 42)
    }
}
