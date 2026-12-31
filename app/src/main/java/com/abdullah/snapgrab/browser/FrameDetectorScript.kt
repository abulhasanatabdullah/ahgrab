package com.abdullah.snapgrab.browser

/**
 * The script that runs in every frame of every page from the moment the document is
 * created, and tells the app about the videos in it. It reaches the app through
 * [CHANNEL], a `WebMessageListener`: strings go out, nothing comes in, and no Java
 * object is handed to the page (which is what `addJavascriptInterface` would do).
 *
 * It looks where the network sniffer and the one-off scan at page end cannot: into
 * iframes (each frame runs its own copy), into shadow DOM (open roots by walking, closed
 * ones because `attachShadow` is wrapped before the page's own scripts run), and at
 * videos a page adds after it has loaded. What it learns is reported again whenever it
 * changes, never more than about twice a second.
 */
object FrameDetectorScript {

    /** The name of the object the page posts to; see [FrameVideos.parse] for the format. */
    const val CHANNEL = "snapgrabFrames"

    val SOURCE = """
        (function() {
          if (window.__snapgrabDetector) return;
          try { Object.defineProperty(window, '__snapgrabDetector', { value: true }); } catch (e) { return; }
          var port = window.$CHANNEL;
          if (!port || typeof port.postMessage !== 'function') return;

          var roots = [];
          var watched = [];
          var timer = 0;
          var last = '';
          var MEDIA_EVENTS = ['loadstart', 'loadedmetadata', 'durationchange', 'play', 'playing'];

          function schedule() {
            if (timer) return;
            timer = setTimeout(report, 500);
          }

          function watch(root) {
            if (watched.indexOf(root) >= 0 || watched.length > 300) return;
            watched.push(root);
            MEDIA_EVENTS.forEach(function(ev) { root.addEventListener(ev, schedule, true); });
            try {
              new MutationObserver(schedule).observe(root, {
                childList: true, subtree: true, attributes: true, attributeFilter: ['src']
              });
            } catch (e) {}
          }

          // Closed shadow roots cannot be reached afterwards, so they are caught being made.
          try {
            var attach = Element.prototype.attachShadow;
            Element.prototype.attachShadow = function() {
              var root = attach.apply(this, arguments);
              try { if (roots.length < 300) roots.push(root); watch(root); schedule(); } catch (e) {}
              return root;
            };
          } catch (e) {}

          function collect(root, into, depth) {
            if (!root || depth > 6 || !root.querySelectorAll) return;
            var vids = root.querySelectorAll('video');
            for (var i = 0; i < vids.length; i++) if (into.indexOf(vids[i]) < 0) into.push(vids[i]);
            var all = root.querySelectorAll('*');
            for (var j = 0; j < all.length; j++) {
              var sr = all[j].shadowRoot;
              if (sr) { watch(sr); collect(sr, into, depth + 1); }
            }
          }

          function web(u) { return typeof u === 'string' && /^https?:/i.test(u); }

          function describe(v) {
            var sources = [];
            function add(u) { if (web(u) && sources.indexOf(u) < 0 && sources.length < 10) sources.push(u); }
            add(v.currentSrc); add(v.src);
            var tags = v.querySelectorAll('source');
            for (var k = 0; k < tags.length; k++) add(tags[k].src);
            return {
              sources: sources,
              started: !v.paused || v.currentTime > 0,
              // Something to play: an address, a stream (a blob: player) or a source tag.
              has: !!(v.currentSrc || v.src || v.srcObject || tags.length)
            };
          }

          // What the page itself says it has: og:video and a JSON-LD VideoObject.
          function declared() {
            var out = [];
            function add(u) {
              try { u = new URL(u, location.href).href; } catch (e) { return; }
              if (web(u) && out.indexOf(u) < 0 && out.length < 10) out.push(u);
            }
            var metas = document.querySelectorAll(
              'meta[property="og:video"],meta[property="og:video:url"],meta[property="og:video:secure_url"]');
            for (var i = 0; i < metas.length; i++) if (metas[i].content) add(metas[i].content);
            var blocks = document.querySelectorAll('script[type="application/ld+json"]');
            for (var b = 0; b < blocks.length && b < 5; b++) {
              var text = blocks[b].textContent || '';
              if (text.length > 200000) continue;
              try { walk(JSON.parse(text), 0); } catch (e) {}
            }
            function walk(node, depth) {
              if (!node || depth > 4) return;
              if (Array.isArray(node)) { node.forEach(function(n) { walk(n, depth + 1); }); return; }
              if (typeof node !== 'object') return;
              var type = node['@type'];
              if ((type === 'VideoObject' || (Array.isArray(type) && type.indexOf('VideoObject') >= 0)) &&
                  typeof node.contentUrl === 'string') add(node.contentUrl);
              if (node['@graph']) walk(node['@graph'], depth + 1);
            }
            return out;
          }

          function report() {
            timer = 0;
            try {
              var found = [];
              collect(document, found, 0);
              roots.forEach(function(r) { collect(r, found, 1); });
              var videos = found.slice(0, 30).map(describe);
              var decl = window === window.top ? declared() : [];
              if (!videos.length && !decl.length) return;
              var msg = JSON.stringify({ frame: location.href, videos: videos, declared: decl });
              if (msg === last || msg.length > 60000) return;
              last = msg;
              port.postMessage(msg);
            } catch (e) {}
          }

          watch(document);
          window.addEventListener('load', schedule);
          document.addEventListener('DOMContentLoaded', schedule);
          // A page that builds its player late, in a way no event above announces.
          var again = 0;
          var poll = setInterval(function() { schedule(); if (++again >= 20) clearInterval(poll); }, 3000);
          schedule();
        })();
    """.trimIndent()
}
