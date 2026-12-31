package com.abdullah.snapgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FacebookLinksTest {

    @Test
    fun `share and group links are looked up without the login`() {
        listOf(
            // The group post from the bug report.
            "https://www.facebook.com/share/v/19zTyeVfdJ/",
            "https://www.facebook.com/share/r/1AbCdEf/",
            "https://www.facebook.com/share/p/1AbCdEf/",
            "https://m.facebook.com/groups/1261545455218674/permalink/1932530371453509/",
            "https://www.facebook.com/groups/somegroup/posts/1932530371453509/",
            "https://m.facebook.com/story.php?story_fbid=1&id=2",
            "https://www.facebook.com/permalink.php?story_fbid=1&id=2",
            "https://www.facebook.com/someone/posts/pfbid0abc",
            "https://fb.watch/abcDEF123/",
        ).forEach { assertTrue(it, FacebookLinks.needsPublicLookup(it)) }
    }

    @Test
    fun `links that already name a video are left alone`() {
        listOf(
            "https://www.facebook.com/watch/?v=2342785043187939",
            "https://www.facebook.com/reel/1561090498251946",
            "https://www.facebook.com/someone/videos/1561090498251946/",
            "https://www.facebook.com/",
            "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
            "https://www.instagram.com/reel/abc/",
            "https://notfacebook.com/share/v/abc/",
            "not a link",
        ).forEach { assertFalse(it, FacebookLinks.needsPublicLookup(it)) }
    }

    @Test
    fun `only a numeric id makes a watch link`() {
        assertEquals(
            "https://www.facebook.com/watch/?v=2342785043187939",
            FacebookLinks.watchUrl("2342785043187939"),
        )
        assertNull(FacebookLinks.watchUrl("abc"))
        assertNull(FacebookLinks.watchUrl(""))
    }

    @Test
    fun `a title that says nothing is a placeholder`() {
        assertTrue(FacebookLinks.isPlaceholderTitle(null))
        assertTrue(FacebookLinks.isPlaceholderTitle(" "))
        assertTrue(FacebookLinks.isPlaceholderTitle("Facebook"))
        assertTrue(FacebookLinks.isPlaceholderTitle("2342785043187939"))
        assertFalse(FacebookLinks.isPlaceholderTitle("লোকটা হালকা কালা হলেও আসলে ভালো লোক"))
    }

    private fun json(
        id: String = "2342785043187939",
        title: String? = "আপনার অসহ্যকর মতামত | লোকটা হালকা কালা",
        extractor: String = "Facebook",
        type: String? = null,
    ): String = buildString {
        append("""{"id":"$id","extractor_key":"$extractor"""")
        if (title != null) append(""","title":"$title"""")
        if (type != null) append(""","_type":"$type"""")
        append(""","formats":[]}""")
    }

    /** What the anonymous lookup of the bug report's share link returned. */
    @Test
    fun `one public facebook video gives its own address and title`() {
        val video = FacebookLinks.parsePublicVideo(json() + "\n")!!

        assertEquals("https://www.facebook.com/watch/?v=2342785043187939", video.url)
        assertEquals("2342785043187939", video.id)
        assertEquals("আপনার অসহ্যকর মতামত | লোকটা হালকা কালা", video.title)
        assertFalse(video.withoutCookies)
    }

    @Test
    fun `a placeholder title is dropped`() {
        assertNull(FacebookLinks.parsePublicVideo(json(title = "Facebook"))!!.title)
        assertNull(FacebookLinks.parsePublicVideo(json(title = null))!!.title)
    }

    @Test
    fun `anything but exactly one facebook video falls back to the link`() {
        assertNull("nothing", FacebookLinks.parsePublicVideo(""))
        assertNull("not json", FacebookLinks.parsePublicVideo("ERROR: oops"))
        assertNull("two videos", FacebookLinks.parsePublicVideo(json() + "\n" + json(id = "2")))
        assertNull("a playlist", FacebookLinks.parsePublicVideo(json(type = "playlist")))
        assertNull("another site", FacebookLinks.parsePublicVideo(json(extractor = "Youtube")))
        assertNull("not a video id", FacebookLinks.parsePublicVideo(json(id = "pfbid0abc")))
    }

    @Test
    fun `the anonymous title replaces a placeholder one`() {
        val info = FacebookLinks.withTitle(json(title = "Facebook"), "লোকটা হালকা কালা")

        assertEquals("লোকটা হালকা কালা", info.title)
        assertEquals("লোকটা হালকা কালা", info.fulltitle)
        assertEquals("2342785043187939", info.id)
    }
}
