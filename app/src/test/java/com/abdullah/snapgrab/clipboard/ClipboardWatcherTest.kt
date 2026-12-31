package com.abdullah.snapgrab.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ClipboardWatcherTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun copy(text: String) {
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("copied", text))
    }

    @Before
    fun clearSeen() {
        context.getSharedPreferences("clipboard_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `a video link is picked out of shared text and its trailing punctuation dropped`() {
        assertEquals(
            "https://youtu.be/dQw4w9WgXcQ",
            ClipboardWatcher.linkIn("Watch this! https://youtu.be/dQw4w9WgXcQ."),
        )
        assertEquals(
            "https://www.youtube.com/shorts/abc123XYZ",
            ClipboardWatcher.linkIn("(https://www.youtube.com/shorts/abc123XYZ)"),
        )
    }

    @Test
    fun `text that is no downloadable link gives nothing`() {
        assertNull(ClipboardWatcher.linkIn(null))
        assertNull(ClipboardWatcher.linkIn(""))
        assertNull(ClipboardWatcher.linkIn("just some words"))
        // A site's feed is not a video.
        assertNull(ClipboardWatcher.linkIn("https://m.youtube.com/"))
    }

    @Test
    fun `the tile gets the copied link`() {
        copy("https://youtu.be/dQw4w9WgXcQ")

        assertEquals("https://youtu.be/dQw4w9WgXcQ", ClipboardWatcher.currentLink(context))
    }

    /**
     * Opening the app first offers the link once; dismissing that and then tapping the
     * tile is the user asking again, so the tile must still get it.
     */
    @Test
    fun `the tile gets a link the prompt already offered`() {
        copy("https://youtu.be/dQw4w9WgXcQ")
        assertEquals("https://youtu.be/dQw4w9WgXcQ", ClipboardWatcher.peekNewLink(context))
        assertNull(ClipboardWatcher.peekNewLink(context))

        assertEquals("https://youtu.be/dQw4w9WgXcQ", ClipboardWatcher.currentLink(context))
    }

    /** After the tile opened the sheet, the "download it?" prompt must not ask about it too. */
    @Test
    fun `a link the tile took is not offered again by the prompt`() {
        copy("https://youtu.be/dQw4w9WgXcQ")
        ClipboardWatcher.currentLink(context)

        assertNull(ClipboardWatcher.peekNewLink(context))
    }

    @Test
    fun `with no link copied the tile gets nothing`() {
        copy("a shopping list")
        assertNull(ClipboardWatcher.currentLink(context))

        copy("https://example.com/news/article")
        assertNull(ClipboardWatcher.currentLink(context))
    }

    @Test
    fun `an empty clipboard is not a crash`() {
        context.getSystemService(ClipboardManager::class.java).clearPrimaryClip()

        assertNull(ClipboardWatcher.currentLink(context))
    }

    @Test
    fun `several copied video links are all offered`() {
        copy("https://youtu.be/aaaaaaaaaaa\nhttps://youtu.be/bbbbbbbbbbb")

        assertEquals(
            "https://youtu.be/aaaaaaaaaaa\nhttps://youtu.be/bbbbbbbbbbb",
            ClipboardWatcher.currentLink(context),
        )
    }

    @Test
    fun `the video link is found behind a link that is not one`() {
        assertEquals(
            "https://youtu.be/aaaaaaaaaaa",
            ClipboardWatcher.linkIn("https://example.com/news and https://youtu.be/aaaaaaaaaaa"),
        )
    }

    @Test
    fun `a Bengali full stop is not part of the link`() {
        assertEquals("https://youtu.be/aaaaaaaaaaa", ClipboardWatcher.linkIn("https://youtu.be/aaaaaaaaaaa।"))
    }
}
