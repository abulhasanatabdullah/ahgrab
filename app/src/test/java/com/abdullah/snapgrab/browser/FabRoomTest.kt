package com.abdullah.snapgrab.browser

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Nothing of a page stays hidden: it ends where the tab bar begins, and the floating
 * download button steps aside at the page's end and sits above a bar the page pins down.
 */
class FabRoomTest {

    @Test
    fun `the page's bottom gap is the tab bar's height while it shows`() {
        // The floating tab bar (with the system's navigation bar under it) is 92dp tall.
        assertEquals(92.dp, FabPlacement.pageBottom(tabBar = 92.dp, navigationBar = 24.dp))
    }

    @Test
    fun `with the tab bar tucked away, the page still stops at the system's bar`() {
        assertEquals(24.dp, FabPlacement.pageBottom(tabBar = 0.dp, navigationBar = 24.dp))
        assertEquals(0.dp, FabPlacement.pageBottom(tabBar = 0.dp, navigationBar = 0.dp))
    }

    @Test
    fun `the button sits above a bar pinned to the bottom, clear of it`() {
        // YouTube's 48dp tab bar, the button's bottom 16dp above the page's: lifted 40dp,
        // so its bottom is 8dp above the bar.
        assertEquals(40, FabPlacement.lift(barDp = 48, gapDp = 16))
        // The tab bar tucked away leaves the button higher up, already clear of the bar.
        assertEquals(0, FabPlacement.lift(barDp = 48, gapDp = 108))
        assertEquals(0, FabPlacement.lift(barDp = 0, gapDp = 16))
    }

    @Test
    fun `the page's answer is read, anything else is ignored`() {
        assertEquals(FabRoom(liftDp = 40, pageEnd = false), FabPlacement.parse("\"48,0,0\"", gapDp = 16))
        assertEquals(FabRoom(liftDp = 0, pageEnd = true), FabPlacement.parse("\"0,1,0\"", gapDp = 16))
        assertNull(FabPlacement.parse("\"\"", gapDp = 16))
        assertNull(FabPlacement.parse("null", gapDp = 16))
        assertNull(FabPlacement.parse(null, gapDp = 16))
        assertNull(FabPlacement.parse("\"12,yes,0\"", gapDp = 16))
        assertNull("an answer from before the third part", FabPlacement.parse("\"0,1\"", gapDp = 16))
    }

    @Test
    fun `on a short page, the button climbs off what it would cover`() {
        // Facebook's "Create new account" under the button: its bottom must sit 96dp up.
        assertEquals(80, FabPlacement.liftTo(clearDp = 96, gapDp = 16))
        assertEquals(FabRoom(liftDp = 80), FabPlacement.parse("\"0,0,96\"", gapDp = 16))
        // Nothing tappable there, or too far to climb (the page said 0): it stays.
        assertEquals(0, FabPlacement.liftTo(clearDp = 0, gapDp = 16))
        // Clear of both a pinned bar and a link: the higher of the two.
        assertEquals(FabRoom(liftDp = 80), FabPlacement.parse("\"48,0,96\"", gapDp = 16))
    }

    @Test
    fun `with no free spot on a short page without video, the button steps aside`() {
        // A sign-in form, full width all the way up the button's corner.
        val crowded = FabPlacement.parse("\"0,0,-1\"", gapDp = 16)!!
        assertTrue(crowded.crowded)
        assertTrue(crowded.away)
        assertEquals(0, crowded.liftDp)
        // The page says 0 when it has a video: the button stays, wherever things are.
        assertFalse(FabPlacement.parse("\"0,0,0\"", gapDp = 16)!!.away)
        assertTrue("at the end it is away as before", FabPlacement.parse("\"0,1,0\"", gapDp = 16)!!.away)
    }

    @Test
    fun `the probe keeps a video's button`() {
        val probe = FabPlacement.probe(412, gapDp = 16)
        assertTrue(probe.contains("document.querySelectorAll('video,iframe,embed,object')"))
        assertTrue("only a player big enough to watch", probe.contains("pr.width >= 120 && pr.height >= 80"))
        assertTrue(probe.contains("clear = video ? 0 : -1;"))
    }

    @Test
    fun `the probe is asked in the WebView's own width, from the button's own place`() {
        val probe = FabPlacement.probe(412, gapDp = 16)
        assertTrue(probe.contains("var s = w / 412;"))
        assertTrue(probe.contains("bottom = 16;"))
        assertTrue(probe.contains("reach = 0.45 * h / s"))
        assertTrue("short pages only, an inner scroller's own height too", probe.contains("if (all <= seen * 1.5)"))
    }

    @Test
    fun `a new page starts with the button in its usual place`() {
        val state = BrowserState()
        state.fabRoom = FabRoom(liftDp = 40, pageEnd = true)
        state.onNavigatedTo("https://example.com/")
        assertEquals(FabRoom(), state.fabRoom)
    }
}
