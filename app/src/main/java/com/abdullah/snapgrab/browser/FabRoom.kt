package com.abdullah.snapgrab.browser

import androidx.compose.ui.unit.Dp
import kotlin.math.max

/**
 * How the floating download button keeps out of the page's way.
 *
 * The button floats over the page's bottom corner, so two things there could end up under
 * it for good: the page's own last lines (a footer, Facebook's "Log out"), which cannot
 * scroll any higher, and a bar the page pins to the bottom of the screen (YouTube's tab
 * bar, a cookie notice). So the button steps aside at the page's end ([pageEnd]), and sits
 * above a pinned bar ([liftDp]) instead of on it. On a short page (one that scrolls little
 * or not at all, [FabPlacement.SHORT_PAGE]), little can move out from under it, so it also
 * sits above a link, button or field it would cover (Facebook's "Create new account"), as
 * far as [FabPlacement.MAX_LIFT_SHARE] of the page. Where no spot within that is free (a
 * sign-in form, full width all the way up), it slides away ([crowded]), unless the page has
 * a video on it: a video's page always keeps its button. Not on a long page or a feed,
 * where the things under it change with every scroll and the button would hop about.
 * Its look never changes.
 */
data class FabRoom(
    /** How far above its usual spot the button sits, clear of a bar pinned to the bottom. */
    val liftDp: Int = 0,
    /** The page is scrolled to its very end: the button slides away until it is scrolled up. */
    val pageEnd: Boolean = false,
    /**
     * A short page with tappable things all the way up the button's corner (a sign-in form)
     * and no video on it: no spot is free, so the button slides away there too.
     */
    val crowded: Boolean = false,
) {
    /** The button is out of the way for now. */
    val away: Boolean get() = pageEnd || crowded
}

object FabPlacement {

    /** The button's room from the page's bottom edge: its margin, and space over a pinned bar. */
    const val MARGIN_DP = 16
    private const val CLEARANCE_DP = 8

    /** The most of the page's height the button may climb to stay off something tappable. */
    const val MAX_LIFT_SHARE = 0.45

    /** A page at most this many screens tall counts as short: see [FabRoom]. */
    const val SHORT_PAGE = 1.5

    /**
     * The page's bottom padding: the tab bar's height while it shows, else the system's
     * navigation bar, so the page ends where they begin and nothing of it is under them.
     */
    fun pageBottom(tabBar: Dp, navigationBar: Dp): Dp = maxOf(tabBar, navigationBar)

    /**
     * How far to lift the button over a bar [barDp] tall pinned to the page's bottom, when
     * the button's bottom edge is [gapDp] above the page's bottom edge.
     */
    fun lift(barDp: Int, gapDp: Int): Int = if (barDp <= 0) 0 else max(0, barDp + CLEARANCE_DP - gapDp)

    /**
     * How far to lift the button so its bottom edge sits at [clearDp] above the page's
     * bottom edge (clear of something tappable, gap included), from [gapDp]; 0 for none.
     */
    fun liftTo(clearDp: Int, gapDp: Int): Int = if (clearDp <= 0) 0 else max(0, clearDp - gapDp)

    /** [probe]'s "clear" when no spot within reach is free on a page without video. */
    private const val NO_FREE_SPOT = -1

    /** Reads [probe]'s answer ("bar,end,clear", as a JSON string); null for anything else. */
    fun parse(result: String?, gapDp: Int): FabRoom? {
        val parts = result?.trim()?.removeSurrounding("\"")?.split(',') ?: return null
        if (parts.size != 3) return null
        val bar = parts[0].toIntOrNull() ?: return null
        val end = when (parts[1]) {
            "1" -> true
            "0" -> false
            else -> return null
        }
        val clear = parts[2].toIntOrNull() ?: return null
        return FabRoom(
            liftDp = max(lift(bar, gapDp), liftTo(clear, gapDp)),
            pageEnd = end,
            crowded = clear == NO_FREE_SPOT,
        )
    }

    /**
     * Asks the page, for a WebView [viewWidthDp] wide (CSS pixels and dp differ when the
     * page is zoomed), two things:
     * - the height in dp of an element pinned (fixed or sticky) to the bottom of the screen
     *   in the button's column, if one is there and it is not most of the screen, and
     * - whether the page is scrolled to its very end: the document, or for a page that
     *   scrolls inside an element instead (an app-like page), that element. A page too short
     *   to scroll has no end to make room for, and
     * - for a short page (at most [SHORT_PAGE] screens tall, whether it scrolls as a
     *   document or inside an element of its own), how high (dp above the page's bottom)
     *   the button's bottom edge must sit, [gapDp] being where it is now, to be off any link,
     *   button or field under it or within 4dp of it; 0 when nothing is there, and when
     *   getting clear would take it above [MAX_LIFT_SHARE] of the page, -1 (step aside), or
     *   0 (stay) if the page has a video, which must keep its button.
     */
    fun probe(viewWidthDp: Int, gapDp: Int): String = PROBE
        .replace("VIEW_WIDTH_DP", viewWidthDp.toString())
        .replace("GAP_DP", gapDp.toString())
        .replace("MAX_LIFT_SHARE", MAX_LIFT_SHARE.toString())
        .replace("SHORT_PAGE", SHORT_PAGE.toString())

    private val PROBE = """
        (function() {
          try {
            var w = window.innerWidth, h = window.innerHeight;
            if (!w || !h) return '';
            var s = w / VIEW_WIDTH_DP;
            var x = w - 44 * s;
            function pinned(el) {
              for (var e = el; e && e.nodeType === 1; e = e.parentElement) {
                var p = getComputedStyle(e).position;
                if (p === 'fixed' || p === 'sticky') return e;
              }
              return null;
            }
            var bar = 0;
            [2, 20, 40].forEach(function(dy) {
              var el = document.elementFromPoint(x, h - dy * s);
              var f = el && pinned(el);
              if (!f) return;
              var r = f.getBoundingClientRect();
              if (r.bottom >= h - 2 * s && r.top > h * 0.4) bar = Math.max(bar, (h - r.top) / s);
            });
            function atEnd(top, seen, all) { return all > seen + 4 && top + seen >= all - 4; }
            var d = document.scrollingElement || document.documentElement;
            var end = false;
            // How tall the page is against what shows of it: the document's, or for a page
            // that scrolls inside an element of its own (Facebook, app-like pages), that one's.
            var all = d.scrollHeight, seen = h;
            if (d.scrollHeight > h + 4) {
              end = atEnd(d.scrollTop, h, d.scrollHeight);
            } else {
              for (var e = document.elementFromPoint(w / 2, h / 2); e && e.nodeType === 1 && e !== d; e = e.parentElement) {
                var o = getComputedStyle(e).overflowY;
                if ((o === 'auto' || o === 'scroll') && e.scrollHeight > e.clientHeight + 4) {
                  all = e.scrollHeight;
                  seen = e.clientHeight;
                  end = atEnd(e.scrollTop, e.clientHeight, e.scrollHeight);
                  break;
                }
              }
            }
            // A short page: little or nothing moves out from under the button, so it climbs
            // off whatever tappable thing it covers, round by round, within reach.
            var clear = 0;
            if (all <= seen * SHORT_PAGE) {
              var tappable = 'a,button,input,select,textarea,label,[role=button],[onclick]';
              var size = 56, pad = 4, reach = MAX_LIFT_SHARE * h / s, bottom = GAP_DP;
              var stuck = false;
              for (var round = 0; round < 6; round++) {
                var hit = null;
                for (var cx = 0; cx < 3 && !hit; cx++) {
                  for (var cy = 0; cy < 4 && !hit; cy++) {
                    var right = 16 - pad + cx * (size + 2 * pad) / 2;
                    var up = bottom - pad + cy * (size + 2 * pad) / 3;
                    var el = document.elementFromPoint(w - right * s, h - up * s);
                    hit = el && el.closest ? el.closest(tappable) : null;
                  }
                }
                if (!hit) break;
                var need = (h - hit.getBoundingClientRect().top) / s + 8;
                if (need > reach || need <= bottom) { stuck = true; break; }
                bottom = need;
                if (round === 5) stuck = true;
              }
              if (stuck) {
                // A video, or a player in a frame, big enough to watch: never step aside on
                // its page. Hidden and tiny frames (sign-in helpers, trackers) do not count.
                var video = false;
                var players = document.querySelectorAll('video,iframe,embed,object');
                for (var i = 0; i < players.length && !video; i++) {
                  var pr = players[i].getBoundingClientRect();
                  video = pr.width >= 120 && pr.height >= 80;
                }
                clear = video ? 0 : -1;
              } else if (bottom > GAP_DP) {
                clear = Math.ceil(bottom);
              }
            }
            return Math.ceil(bar) + ',' + (end ? 1 : 0) + ',' + clear;
          } catch (err) {
            return '';
          }
        })()
    """.trimIndent()
}
