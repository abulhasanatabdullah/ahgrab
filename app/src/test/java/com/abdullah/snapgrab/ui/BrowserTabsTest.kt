package com.abdullah.snapgrab.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Browse's tabs: how many, which is showing, and what is kept between runs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrowserTabsTest {

    private val context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `opened anew, Browse starts on the home page and keeps last time's pages`() {
        val first = BrowserSessionHolder()
        first.obtain(context)
        first.newTab(context, "https://a.com/")

        val second = BrowserSessionHolder().apply { homeFirst = true }
        second.obtain(context)
        assertEquals("", second.current!!.url)
        assertTrue(second.tabs.any { it.url == "https://a.com/" })

        // Brought back by Android instead, the page that was showing is still showing.
        val third = BrowserSessionHolder()
        third.obtain(context)
        assertEquals("https://a.com/", third.current!!.url)
    }

    @Test
    fun `an empty tab already there is used for the home page`() {
        val first = BrowserSessionHolder()
        first.obtain(context)
        first.newTab(context, "https://a.com/")
        first.newTab(context, null)
        first.select(context, first.tabs.indexOfFirst { it.url == "https://a.com/" })
        val count = first.tabs.size

        val second = BrowserSessionHolder().apply { homeFirst = true }
        second.obtain(context)
        assertEquals("", second.current!!.url)
        assertEquals(count, second.tabs.size)
    }

    @Test
    fun `with every tab in use, the oldest makes room for the home page`() {
        val first = BrowserSessionHolder()
        first.obtain(context)
        repeat(BrowserSessionHolder.MAX_TABS - 1) { first.newTab(context, "https://site$it.com/") }
        first.close(context, 0) // the empty one it started with
        first.newTab(context, "https://last.com/")
        assertEquals(BrowserSessionHolder.MAX_TABS, first.tabs.size)

        val second = BrowserSessionHolder().apply { homeFirst = true }
        second.obtain(context)
        assertEquals(BrowserSessionHolder.MAX_TABS, second.tabs.size)
        assertEquals("", second.current!!.url)
        assertFalse(second.tabs.any { it.url == first.tabs.first().url })
        assertTrue(second.tabs.any { it.url == first.current!!.url })
    }

    @Test
    fun `a page asked for on opening takes the home tab`() {
        val first = BrowserSessionHolder()
        first.obtain(context)
        first.newTab(context, "https://a.com/")
        first.close(context, 0) // the empty one it started with
        val count = first.tabs.size

        val second = BrowserSessionHolder().apply { homeFirst = true }
        second.newTab(context, "https://b.com/")
        assertEquals("https://b.com/", second.current!!.url)
        assertEquals(count + 1, second.tabs.size)
    }

    @Test
    fun `open tabs' addresses are kept and read back`() {
        val json = BrowserSessionHolder.encodeTabs(listOf("https://a.com/", "", "https://b.com/x"), current = 2)
        assertEquals(listOf("https://a.com/", "", "https://b.com/x") to 2, BrowserSessionHolder.decodeTabs(json))
    }

    @Test
    fun `each tab's state file name is kept with its address`() {
        val json = BrowserSessionHolder.encodeTabs(listOf("https://a.com/", "https://b.com/"), current = 1, keys = listOf("k1", "k2"))
        assertEquals(listOf("k1", "k2"), BrowserSessionHolder.decodeTabKeys(json))
        // Tabs saved before the names existed have none.
        val old = BrowserSessionHolder.encodeTabs(listOf("https://a.com/"), current = 0)
        assertEquals(emptyList<String>(), BrowserSessionHolder.decodeTabKeys(old).filter { it.isNotBlank() })
        assertEquals(emptyList<String>(), BrowserSessionHolder.decodeTabKeys("not json"))
        assertEquals(emptyList<String>(), BrowserSessionHolder.decodeTabKeys(null))
    }

    @Test
    fun `a name stays with its address when another address is left out`() {
        val json = BrowserSessionHolder.encodeTabs(
            listOf("javascript:alert(1)", "https://ok.com/"),
            current = 0,
            keys = listOf("bad", "good"),
        )
        assertEquals(listOf("https://ok.com/"), BrowserSessionHolder.decodeTabs(json).first)
        assertEquals(listOf("good"), BrowserSessionHolder.decodeTabKeys(json))
    }

    @Test
    fun `a tab keeps its state file name across runs, and a closed tab's file goes`() {
        val first = BrowserSessionHolder()
        first.obtain(context)
        first.newTab(context, "https://a.com/")
        val key = first.current!!.stateKey
        val store = com.abdullah.snapgrab.browser.TabStateStore.of(context)
        store.write(key, byteArrayOf(1, 2, 3))

        // A new run (the process was ended): the same tab, with the same file.
        val second = BrowserSessionHolder()
        second.obtain(context)
        assertEquals(key, second.tabs.first { it.url == "https://a.com/" }.stateKey)
        assertTrue(store.read(key) != null)

        second.close(context, second.tabs.indexOfFirst { it.url == "https://a.com/" })
        assertEquals(null, store.read(key))
    }

    @Test
    fun `a file nobody owns any more is removed when the tabs are brought back`() {
        val store = com.abdullah.snapgrab.browser.TabStateStore.of(context)
        val stray = "00112233445566778899aabbccddeeff"
        store.write(stray, byteArrayOf(1))
        BrowserSessionHolder().obtain(context)
        assertEquals(null, store.read(stray))
    }

    @Test
    fun `a tab is called by its page's title, else its site`() {
        assertEquals("Cat - Wikipedia", BrowserTab.listTitle("Cat - Wikipedia", failed = false, url = "https://en.wikipedia.org/wiki/Cat"))
        // An address given as the title while the page redirects, a failed page, or no title.
        assertEquals("translate.google.com", BrowserTab.listTitle("https://en-wikipedia-org.translate.goog/wiki/Cat", false, "https://translate.google.com/translate?u=x"))
        assertEquals("example.com", BrowserTab.listTitle("Webpage not available", failed = true, url = "https://example.com/"))
        assertEquals("example.com", BrowserTab.listTitle(" ", failed = false, url = "https://example.com/"))
        assertEquals("", BrowserTab.listTitle(null, failed = false, url = ""))
    }

    @Test
    fun `nothing kept, or something broken, is no tabs`() {
        assertEquals(emptyList<String>() to 0, BrowserSessionHolder.decodeTabs(null))
        assertEquals(emptyList<String>() to 0, BrowserSessionHolder.decodeTabs("not json"))
        // Only web addresses come back.
        val json = BrowserSessionHolder.encodeTabs(listOf("javascript:alert(1)", "https://ok.com/"), current = 0)
        assertEquals(listOf("https://ok.com/"), BrowserSessionHolder.decodeTabs(json).first)
    }

    @Test
    fun `a new tab opens on screen, a background one behind the current`() {
        val holder = BrowserSessionHolder()
        holder.obtain(context)
        holder.newTab(context, "https://a.com/")
        assertEquals(1, holder.currentIndex)
        holder.newTab(context, "https://b.com/", show = false)
        assertEquals(listOf("", "https://a.com/", "https://b.com/"), holder.tabs.map { it.url })
        assertEquals(1, holder.currentIndex)
    }

    @Test
    fun `an empty tab a link opened for a download is closed, back to the tab the link was in`() {
        val holder = BrowserSessionHolder()
        holder.obtain(context)
        holder.newTab(context, "https://a.com/")
        val opener = holder.current!!
        holder.newTab(context, "https://a.com/file.pdf", from = opener)
        val linkTab = holder.obtain(context)
        assertEquals(3, holder.tabs.size)

        assertTrue(holder.closeDownloadTab(context, linkTab.state))
        assertEquals(2, holder.tabs.size)
        assertEquals(opener, holder.current)
    }

    @Test
    fun `a tab the user opened, or one whose opener is gone, stays`() {
        val holder = BrowserSessionHolder()
        holder.obtain(context)
        // Opened with the "+" button: no opener.
        holder.newTab(context, "https://a.com/file.pdf")
        val own = holder.obtain(context)
        assertFalse(holder.closeDownloadTab(context, own.state))
        assertEquals(2, holder.tabs.size)

        // Opened by a link, but the tab it came from was closed meanwhile.
        holder.newTab(context, "https://b.com/", from = holder.tabs.first())
        val linkTab = holder.obtain(context)
        holder.close(context, 0)
        assertFalse(holder.closeDownloadTab(context, linkTab.state))
        assertEquals(2, holder.tabs.size)
    }

    @Test
    fun `a history with a page in it is not blank`() {
        assertTrue(BrowserSessionHolder.isBlankHistory(0, null))
        assertTrue(BrowserSessionHolder.isBlankHistory(1, "about:blank"))
        assertTrue(BrowserSessionHolder.isBlankHistory(1, null))
        assertFalse(BrowserSessionHolder.isBlankHistory(1, "https://a.com/"))
        assertFalse(BrowserSessionHolder.isBlankHistory(2, "about:blank"))
    }

    @Test
    fun `tabs are capped`() {
        val holder = BrowserSessionHolder()
        holder.obtain(context)
        repeat(20) { holder.newTab(context, "https://x$it.com/", show = false) }
        assertEquals(BrowserSessionHolder.MAX_TABS, holder.tabs.size)
    }

    @Test
    fun `closing a tab keeps the right one on screen, and the last leaves an empty tab`() {
        val holder = BrowserSessionHolder()
        holder.obtain(context)
        holder.newTab(context, "https://a.com/")
        holder.newTab(context, "https://b.com/")
        holder.close(context, 0)
        assertEquals(1, holder.currentIndex)
        assertEquals("https://b.com/", holder.current?.url)
        repeat(3) { holder.close(context, 0) }
        assertEquals(1, holder.tabs.size)
        assertEquals("", holder.current?.url)
    }

    @Test
    fun `a new activity (theme or language change) gets the same pages, private tabs too`() {
        val model = BrowserModel()
        val first = android.content.ContextWrapper(context)
        val holder = model.tabs
        val normal = holder.obtain(first)
        holder.newTab(first, "https://example.com/")
        val second = holder.obtain(first)
        assertEquals(first, normal.contextHolder!!.baseContext)

        // The activity is made anew; the model, and with it every WebView, carries over.
        val recreated = android.content.ContextWrapper(context)
        holder.attach(recreated)
        assertTrue(holder.tabs[0].session === normal)
        assertTrue(holder.tabs[1].session === second)
        assertEquals(recreated, normal.contextHolder!!.baseContext)
        assertEquals(recreated, second.contextHolder!!.baseContext)
        assertTrue("the tab on screen is the same one", holder.obtain(recreated) === second)
    }

    /** A run of the app that opened [urls] in tabs, leaving them kept. */
    private fun earlierRun(vararg urls: String) {
        val holder = BrowserSessionHolder()
        holder.obtain(context)
        urls.forEach { holder.newTab(context, it, show = false) }
        holder.save(context)
        holder.destroy()
    }

    @Test
    fun `opening the app again brings every tab back, on the one last shown`() {
        val first = BrowserSessionHolder()
        first.obtain(context)
        first.newTab(context, "https://m.facebook.com/")
        first.obtain(context)
        first.newTab(context, "https://example.com/")
        first.obtain(context)
        first.select(context, 1)
        first.destroy()

        val holder = BrowserSessionHolder()
        val shown = holder.obtain(context)
        assertEquals(listOf("", "https://m.facebook.com/", "https://example.com/"), holder.tabs.map { it.url })
        assertEquals(1, holder.currentIndex)
        assertTrue(shown.state.hasPage)
    }

    @Test
    fun `a private tab is not brought back`() {
        val first = BrowserSessionHolder()
        first.obtain(context)
        first.newTab(context, "https://example.com/")
        // As the screen does, where the phone's WebView can keep a private tab apart.
        if (first.newTab(context, "https://secret.example/", incognito = true)) first.save(context)

        val holder = BrowserSessionHolder()
        holder.obtain(context)
        assertEquals(listOf("", "https://example.com/"), holder.tabs.map { it.url })
        assertTrue(holder.tabs.none { it.incognito })
    }

    @Test
    fun `a shortcut opening the app adds its page to the tabs from before`() {
        earlierRun("https://m.facebook.com/")
        val holder = BrowserSessionHolder()
        // As RootScreen does with the shortcut's link, before Browse is shown. The empty
        // tab on screen last time takes it.
        assertTrue(holder.newTab(context, "https://bdnews24.com/"))
        holder.obtain(context)
        assertEquals(listOf("https://bdnews24.com/", "https://m.facebook.com/"), holder.tabs.map { it.url })
        assertEquals("https://bdnews24.com/", holder.current?.url)
    }

    @Test
    fun `a shortcut's page does not replace a page brought back`() {
        val first = BrowserSessionHolder()
        first.obtain(context)
        first.newTab(context, "https://example.com/")

        val holder = BrowserSessionHolder()
        holder.newTab(context, "https://bdnews24.com/")
        assertEquals(listOf("", "https://example.com/", "https://bdnews24.com/"), holder.tabs.map { it.url })
        assertEquals(2, holder.currentIndex)
    }

    @Test
    fun `a page closed from elsewhere stays closed next time`() {
        val first = BrowserSessionHolder()
        first.obtain(context)
        first.newTab(context, "https://example.com/")
        first.obtain(context)
        first.closePage()

        val holder = BrowserSessionHolder()
        holder.obtain(context)
        assertEquals(listOf("", ""), holder.tabs.map { it.url })
    }

    /**
     * singleTop: a Home-screen shortcut or a notification reaches the screen already
     * there (onNewIntent), with its tabs, rather than replacing it.
     */
    @Test
    fun `the app's screen takes new intents instead of being made again`() {
        val info = context.packageManager.getActivityInfo(
            android.content.ComponentName(context, MainActivity::class.java),
            0,
        )
        assertEquals(android.content.pm.ActivityInfo.LAUNCH_SINGLE_TOP, info.launchMode)
    }

    @Test
    fun `Back closing a page empties only the tab on screen`() {
        val holder = BrowserSessionHolder()
        holder.obtain(context)
        holder.newTab(context, "https://a.com/")
        holder.obtain(context)
        holder.newTab(context, "https://b.com/")
        val shown = holder.obtain(context)
        assertTrue(shown.state.hasPage)
        shown.closePage()
        assertFalse(shown.state.hasPage)
        assertTrue(shown.state.showingSites)
        assertEquals(listOf("", "https://a.com/", ""), holder.tabs.map { it.url })
        assertEquals(3, holder.tabs.size)
    }

    @Test
    fun `only so many WebViews live at once, the others keep their address`() {
        val holder = BrowserSessionHolder()
        holder.obtain(context)
        repeat(6) {
            holder.newTab(context, "https://site$it.com/")
            holder.obtain(context)
        }
        assertEquals(BrowserSessionHolder.MAX_LIVE, holder.tabs.count { it.session != null })
        assertEquals(7, holder.tabs.size)
        assertEquals("https://site0.com/", holder.tabs[1].url)
    }

    @Test
    fun `desktop site stays on for a tab whose WebView was let go`() {
        val holder = BrowserSessionHolder()
        val first = holder.obtain(context)
        first.state.openPage()
        first.state.onNavigatedTo("https://desk.test/")
        first.setDesktopMode(true)
        repeat(BrowserSessionHolder.MAX_LIVE) {
            holder.newTab(context, "https://site$it.com/")
            holder.obtain(context)
        }
        assertNull(holder.tabs[0].session)

        holder.select(context, 0)
        val again = holder.obtain(context)

        assertTrue(again.state.desktopMode)
        assertTrue(again.webView.settings.userAgentString.contains("X11"))
    }
}
