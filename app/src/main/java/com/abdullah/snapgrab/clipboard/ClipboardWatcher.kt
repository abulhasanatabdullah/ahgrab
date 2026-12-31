package com.abdullah.snapgrab.clipboard

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.core.content.edit
import com.abdullah.snapgrab.browser.MediaDetector
import com.abdullah.snapgrab.core.LinkList
import com.abdullah.snapgrab.core.PlaylistSupport

/**
 * Spots a video link the user copied in another app.
 *
 * Two Android facts shape this:
 *
 * 1. Since Android 10 the clipboard can only be read by the focused app, so this has
 *    to run when the window gains focus — not from a background service.
 * 2. Since Android 12 reading the clipboard *contents* raises a system toast
 *    ("SnapGrab pasted from your clipboard"). Reading the *description* does not.
 *    So we compare `ClipDescription.timestamp` first and only touch the real data
 *    when the user has copied something new, which keeps that toast to once per copy
 *    rather than once per app open.
 */
object ClipboardWatcher {

    private const val FILE = "clipboard_prefs"
    private const val KEY_LAST_TIMESTAMP = "last_timestamp"
    private const val KEY_LAST_URL = "last_url"
    private const val KEY_OWN_COPY = "own_copy"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /**
     * Returns a downloadable link the user has copied since the last check, or null; several
     * links come back one per line (see [linkIn]).
     * Marks it as seen, so dismissing the prompt does not make it reappear.
     */
    fun peekNewLink(context: Context): String? {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
        val description = clipboard.primaryClipDescription ?: return null
        if (!description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)) return null

        val store = prefs(context)
        val timestamp = description.timestamp

        if (timestamp > 0L) {
            if (timestamp <= store.getLong(KEY_LAST_TIMESTAMP, 0L)) return null
        }

        val url = linkIn(readText(context, clipboard))

        // Record the timestamp even when the clip was not a link, so unrelated copies
        // are not re-examined every time the app is opened.
        if (timestamp > 0L) {
            store.edit().putLong(KEY_LAST_TIMESTAMP, timestamp).apply()
        }

        if (url == null) return null

        // The app's own copy: seen, and not offered.
        if (url == store.getString(KEY_OWN_COPY, null)) {
            store.edit {
                remove(KEY_OWN_COPY)
                putString(KEY_LAST_URL, url)
            }
            return null
        }

        // Fallback for devices that report no timestamp: fall back to comparing the URL.
        if (timestamp <= 0L && url == store.getString(KEY_LAST_URL, null)) return null
        store.edit().putString(KEY_LAST_URL, url).apply()

        return url
    }

    /**
     * SnapGrab itself just put [url] on the clipboard (Browse's "Copy link"): that copy is
     * not offered back as "a link was copied, download it?" when the app regains focus.
     * Kept by the link, not the clip's timestamp, which is not always readable yet this
     * soon after the copy.
     */
    fun markOwnCopy(context: Context, url: String) {
        prefs(context).edit { putString(KEY_OWN_COPY, url) }
    }

    /**
     * The downloadable link on the clipboard right now, whether or not it was seen
     * before — for when the user asked for it (the Quick Settings tile), rather than a
     * prompt the app raises by itself. Marks it as seen, so the prompt does not offer
     * the same copy again afterwards.
     *
     * Like [peekNewLink], only works while the app has focus.
     */
    fun currentLink(context: Context): String? {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
        val description = clipboard.primaryClipDescription ?: return null
        if (!description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)) return null

        val url = linkIn(readText(context, clipboard)) ?: return null
        prefs(context).edit {
            if (description.timestamp > 0L) putLong(KEY_LAST_TIMESTAMP, description.timestamp)
            putString(KEY_LAST_URL, url)
        }
        return url
    }

    /**
     * The links in [text] worth offering, one per line when there are several; null when
     * there are none. Pure, so what counts as a copied video link is unit-tested.
     */
    internal fun linkIn(text: String?): String? =
        LinkList.find(text.orEmpty()).links.filter(::isWorthOffering)
            .joinToString("\n")
            .ifEmpty { null }

    private fun readText(context: Context, clipboard: ClipboardManager): String =
        runCatching {
            clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
        }.getOrNull().orEmpty()

    /**
     * Only offer links we can plausibly download. Prompting on every copied URL would
     * mean a popup after copying a news article or a shopping link.
     */
    private fun isWorthOffering(url: String): Boolean =
        MediaDetector.isVideoPage(url) ||
            PlaylistSupport.isPlaylistUrl(url) ||
            MediaDetector.isDirectMedia(url)
}
