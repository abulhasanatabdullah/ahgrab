package com.abdullah.snapgrab.browser

import android.app.DownloadManager
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** PDFs and other non-media files go to the system's download manager; the rules for them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FileDownloadTest {

    @Test
    fun `only web addresses can be queued`() {
        assertTrue(FileDownload.canQueue("https://a.com/x.pdf"))
        assertTrue(FileDownload.canQueue("http://a.com/x.pdf"))
        assertFalse(FileDownload.canQueue("blob:https://a.com/1234"))
        assertFalse(FileDownload.canQueue("data:application/pdf;base64,AAAA"))
        assertFalse(FileDownload.canQueue("file:///sdcard/x.pdf"))
    }

    @Test
    fun `the name comes from the server's Content-Disposition first`() {
        assertEquals(
            "report.pdf",
            FileDownload.fileName("https://a.com/get?id=7", "attachment; filename=\"report.pdf\"", "application/pdf"),
        )
        assertEquals("book.pdf", FileDownload.fileName("https://a.com/files/book.pdf", null, "application/pdf"))
        // A generic type must not turn the server's own ".pdf" into ".bin".
        assertEquals(
            "r.pdf",
            FileDownload.fileName("https://a.com/get?id=7", "attachment; filename=\"r.pdf\"", "application/octet-stream"),
        )
    }

    @Test
    fun `a name cannot leave the Downloads folder or hold characters a file system refuses`() {
        assertEquals("passwd", FileDownload.safeName("../../etc/passwd"))
        assertEquals("evil.pdf", FileDownload.safeName("..\\..\\evil.pdf"))
        assertEquals("ab.txt", FileDownload.safeName("a<b>?.txt"))
        assertEquals("download", FileDownload.safeName(""))
        assertEquals("download", FileDownload.safeName("..."))
        assertEquals("download", FileDownload.safeName(null))
        assertEquals("ab.pdf", FileDownload.safeName("a\u0000b.pdf"))
    }

    @Test
    fun `a very long name is shortened and keeps its extension`() {
        val name = FileDownload.safeName("x".repeat(400) + ".pdf")
        assertTrue(name.length <= 120)
        assertTrue(name.endsWith(".pdf"))
    }

    @Test
    fun `a generic type is replaced by the one the extension says`() {
        assertEquals("application/pdf", FileDownload.mimeFor("a.pdf", "application/octet-stream"))
        assertEquals("application/pdf", FileDownload.mimeFor("a.pdf", null))
        assertEquals("application/zip", FileDownload.mimeFor("a.bin", "application/zip; charset=x"))
        assertEquals("application/octet-stream", FileDownload.mimeFor("noext", null))
    }

    @Test
    fun `apps and programs are risky, documents are not`() {
        assertTrue(FileDownload.isRisky("app.apk", "application/octet-stream"))
        assertTrue(FileDownload.isRisky("APP.APK", null))
        assertTrue(FileDownload.isRisky("bundle.xapk", null))
        assertTrue(FileDownload.isRisky("setup.exe", null))
        // The server calls it an app whatever the name says.
        assertTrue(FileDownload.isRisky("download", "application/vnd.android.package-archive"))
        assertFalse(FileDownload.isRisky("book.pdf", "application/pdf"))
        assertFalse(FileDownload.isRisky("photos.zip", "application/zip"))
    }

    @Test
    fun `only a web page is sent as the referer`() {
        val file = FileDownload.forPage("https://a.com/x.pdf", "UA", null, "application/pdf", "about:blank")
        assertEquals("", file.referer)
        assertEquals("https://b.com/p", FileDownload.forPage("https://a.com/x.pdf", "UA", null, null, "https://b.com/p").referer)
    }

    @Test
    fun `the download manager gets the name, type, cookies and agent`() {
        val context = RuntimeEnvironment.getApplication()
        val file = FileDownload.forPage("https://a.com/get?id=7", "Agent/1", "attachment; filename=\"r.pdf\"", "application/octet-stream", "https://a.com/page")
        val result = FileDownload.enqueue(context, file, "sid=abc")
        assertEquals(FileDownload.Result.Started, result)

        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val queued = shadowOf(shadowOf(manager).getRequest(0))
        assertEquals("https://a.com/get?id=7", queued.uri.toString())
        assertEquals("application/pdf", queued.mimeType.toString())
        assertEquals("r.pdf", queued.title.toString())
        assertEquals(
            setOf("User-Agent" to "Agent/1", "Referer" to "https://a.com/page", "Cookie" to "sid=abc"),
            queued.requestHeaders.map { it.first to it.second }.toSet(),
        )
    }
}
