package com.abdullah.snapgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** android.net.Uri does the checking inside, hence Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LinkListTest {

    private fun links(text: String) = LinkList.find(text).links

    @Test
    fun `one link per line`() {
        assertEquals(
            listOf("https://youtu.be/aaa", "https://youtu.be/bbb", "http://example.com/c.mp4"),
            links("https://youtu.be/aaa\nhttps://youtu.be/bbb\r\n\n  http://example.com/c.mp4  "),
        )
    }

    @Test
    fun `links mixed with words lose the sentence's punctuation`() {
        assertEquals(
            listOf(
                "https://youtu.be/aaa",
                "https://vimeo.com/1",
                "https://vimeo.com/2",
                "https://vimeo.com/3",
                "https://vimeo.com/4",
            ),
            links(
                "Watch https://youtu.be/aaa! Then (https://vimeo.com/1), \"https://vimeo.com/2\". " +
                    "এটা দেখো: https://vimeo.com/3। [https://vimeo.com/4]…"
            ),
        )
    }

    @Test
    fun `brackets a link opened itself are kept`() {
        assertEquals(
            listOf("https://en.wikipedia.org/wiki/Foo_(bar)", "https://youtu.be/aaa"),
            links("(https://en.wikipedia.org/wiki/Foo_(bar)) https://youtu.be/aaa"),
        )
    }

    @Test
    fun `links joined by commas are split, a link inside a query is not`() {
        assertEquals(
            listOf("https://vimeo.com/1", "https://vimeo.com/2"),
            links("https://vimeo.com/1,https://vimeo.com/2"),
        )
        assertEquals(
            listOf("https://example.com/go?to=https://vimeo.com/1"),
            links("https://example.com/go?to=https://vimeo.com/1"),
        )
    }

    @Test
    fun `the same video twice is listed once`() {
        val found = LinkList.find(
            "https://youtu.be/dQw4w9WgXcQ?si=x https://www.youtube.com/watch?v=dQw4w9WgXcQ " +
                "https://youtu.be/dQw4w9WgXcQ?si=y"
        )
        assertEquals(listOf("https://youtu.be/dQw4w9WgXcQ?si=x"), found.links)
        assertEquals(3, found.occurrences)
        assertFalse(found.isList)
    }

    @Test
    fun `one link or none is not a list`() {
        assertFalse(LinkList.find("Look: https://youtu.be/aaa").isList)
        assertEquals(emptyList<String>(), links("no links here, https:// alone, ftp://example.com/x"))
        assertTrue(LinkList.find("https://youtu.be/aaa https://youtu.be/bbb").isList)
    }

    @Test
    fun `the list is capped and says so`() {
        val max = PlaylistSupport.MAX_ENTRIES
        fun text(count: Int) = (1..count).joinToString("\n") { "https://vimeo.com/$it" }

        val full = LinkList.find(text(max))
        assertEquals(max, full.links.size)
        assertFalse(full.truncated)

        val over = LinkList.find(text(max + 1))
        assertEquals(max, over.links.size)
        assertEquals("https://vimeo.com/$max", over.links.last())
        assertTrue(over.truncated)
    }
}
