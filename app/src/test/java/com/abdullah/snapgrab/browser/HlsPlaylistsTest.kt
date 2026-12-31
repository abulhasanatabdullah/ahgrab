package com.abdullah.snapgrab.browser

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class HlsPlaylistsTest {

    private val master = """
        #EXTM3U
        #EXT-X-VERSION:3
        #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="a",NAME="en",URI="audio/en.m3u8"
        #EXT-X-STREAM-INF:BANDWIDTH=246440,RESOLUTION=320x184,AUDIO="a"
        low/index.m3u8
        #EXT-X-STREAM-INF:BANDWIDTH=6221600,RESOLUTION=1920x1080,AUDIO="a"
        https://cdn.example.net/high.m3u8?token=1
        #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=86000,URI="/frames.m3u8"
    """.trimIndent()

    private val rendition = """
        #EXTM3U
        #EXT-X-TARGETDURATION:10
        #EXTINF:10.0,
        seg0.ts
        #EXT-X-ENDLIST
    """.trimIndent()

    private fun media(url: String) = SniffedMedia(url)

    @Test
    fun `a master lists its qualities and its separate sound`() {
        assertEquals(
            setOf(
                "https://example.com/v/audio/en.m3u8",
                "https://example.com/v/low/index.m3u8",
                "https://cdn.example.net/high.m3u8?token=1",
                "https://example.com/frames.m3u8",
            ),
            HlsPlaylists.childrenOfMaster("https://example.com/v/master.m3u8", master),
        )
    }

    @Test
    fun `a single quality, or no playlist at all, is not a master`() {
        assertNull(HlsPlaylists.childrenOfMaster("https://example.com/a.m3u8", rendition))
        assertNull(HlsPlaylists.childrenOfMaster("https://example.com/a.m3u8", "<html>#EXT-X-STREAM-INF:</html>"))
    }

    @Test
    fun `what the master lists is dropped, the rest keeps its order`() {
        val url = "https://example.com/v/master.m3u8"
        val masters = mapOf(url to HlsPlaylists.childrenOfMaster(url, master)!!)
        val sniffed = listOf(
            media(url),
            media("https://example.com/v/low/index.m3u8?_HLS_msn=4"),
            media("https://example.com/clip.mp4"),
            media("https://example.com/v/audio/en.m3u8"),
            media("https://other.example.org/ad.m3u8"),
        )

        assertEquals(
            listOf(url, "https://example.com/clip.mp4", "https://other.example.org/ad.m3u8"),
            HlsPlaylists.withoutVariants(sniffed, masters).map { it.url },
        )
        // Which makes the master the stream Download starts on.
        assertEquals(
            url,
            MediaDetector.best("", "", HlsPlaylists.withoutVariants(sniffed.dropLast(1), masters))?.url,
        )
    }

    @Test
    fun `the master is found by fetching, with each address's own cookies`() {
        TinyServer { path ->
            when (path) {
                "/start.m3u8" -> "HTTP/1.1 302 Found\r\nLocation: /v/master.m3u8\r\n" to ""
                "/v/master.m3u8" -> "HTTP/1.1 200 OK\r\n" to master
                "/v/low/index.m3u8" -> "HTTP/1.1 200 OK\r\n" to rendition
                else -> "HTTP/1.1 404 Not Found\r\n" to ""
            }
        }.use { server ->
            val start = SniffedMedia("${server.base}/start.m3u8", mapOf("Referer" to "https://page.example/"))
            val sniffed = listOf(start, media("${server.base}/v/low/index.m3u8"))

            val result = runBlocking {
                ManifestProbe.preferMasters(sniffed) { address -> "at=${address.substringAfterLast('/')}" }
            }

            assertEquals(listOf(start), result)
            val first = server.requests.first { it.startsWith("GET /start.m3u8") }
            val second = server.requests.first { it.startsWith("GET /v/master.m3u8") }
            assert("Cookie: at=start.m3u8" in first && "Referer: https://page.example/" in first) { first }
            assert("Cookie: at=master.m3u8" in second) { second }
        }
    }

    @Test
    fun `when nothing can be fetched the list is left as it was`() {
        val sniffed = listOf(media("http://127.0.0.1:1/a.m3u8"), media("http://127.0.0.1:1/b.m3u8"))
        assertEquals(sniffed, runBlocking { ManifestProbe.preferMasters(sniffed) { "" } })
    }

    /** Just enough of an HTTP server: one answer per connection. */
    private class TinyServer(private val answer: (path: String) -> Pair<String, String>) : AutoCloseable {
        private val socket = ServerSocket(0)
        val base = "http://127.0.0.1:${socket.localPort}"
        val requests = CopyOnWriteArrayList<String>()

        init {
            thread(isDaemon = true) {
                while (!socket.isClosed) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    client.use {
                        val reader = it.getInputStream().bufferedReader()
                        val head = generateSequence { reader.readLine()?.takeIf(String::isNotEmpty) }.toList()
                        requests += head.joinToString("\n")
                        val (status, body) = answer(head.first().split(' ')[1])
                        val bytes = body.toByteArray()
                        it.getOutputStream().apply {
                            write("${status}Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(bytes)
                            flush()
                        }
                    }
                }
            }
        }

        override fun close() = socket.close()
    }
}
