package com.abdullah.snapgrab.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.core.graphics.scale
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The little site icons on Browse's site tiles.
 *
 * Only ever the icon the WebView itself was handed while showing that site's page
 * ([android.webkit.WebChromeClient.onReceivedIcon]): no favicon service is asked, so no
 * one outside learns which sites are in the list. Kept per site name ("youtube.com", so
 * m. and www. share one) in app-private storage, which backups leave out.
 */
object FaviconStore {

    private const val TAG = "FaviconStore"

    /**
     * "favicons2": the first folder could hold one site's icon under another's name (see
     * [IconGate]), so it is dropped once and the icons collected again.
     */
    private const val DIR = "favicons2"
    private const val OLD_DIR = "favicons"
    private const val SIZE_PX = 96

    private val io = Executors.newSingleThreadExecutor()
    private val oldDirGone = AtomicBoolean(false)

    /**
     * What was last written for each site in this process, by the picture's hash, so an
     * unchanged icon is not rewritten on every page but a new one replaces the old.
     */
    private val savedThisRun = mutableMapOf<String, Int>()

    private val _version = MutableStateFlow(0)

    /** Goes up whenever an icon is saved or the icons are cleared, for tiles to reload. */
    val version: StateFlow<Int> = _version

    /**
     * The file name an icon for [url]'s site is kept under, or null when the URL has no
     * site name or one with characters that do not belong in a host.
     */
    internal fun key(url: String): String? {
        val site = AddressInput.siteName(url) ?: return null
        if (!site.contains('.') || site.any { !(it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-') }) {
            return null
        }
        return "$site.png"
    }

    private fun dir(context: Context): File {
        val files = context.applicationContext.filesDir
        if (oldDirGone.compareAndSet(false, true)) {
            io.execute { runCatching { File(files, OLD_DIR).deleteRecursively() } }
        }
        return File(files, DIR)
    }

    /**
     * Whether an icon with picture hash [hash] for the site file [name] should be written:
     * not when the same picture was already written for it in this process.
     */
    internal fun needsWrite(name: String, hash: Int): Boolean = synchronized(savedThisRun) {
        if (savedThisRun[name] == hash) return false
        savedThisRun[name] = hash
        true
    }

    /**
     * Keeps [icon] as the icon of [pageUrl]'s site, replacing any earlier one. Called on the
     * main thread, only for icons [IconGate] took; writes off it.
     */
    fun save(context: Context, pageUrl: String, icon: Bitmap) {
        val name = key(pageUrl) ?: return
        val scaled = runCatching { icon.scale(SIZE_PX, SIZE_PX) }.getOrNull() ?: return
        val pixels = IntArray(SIZE_PX * SIZE_PX)
        runCatching { scaled.getPixels(pixels, 0, SIZE_PX, 0, 0, SIZE_PX, SIZE_PX) }
        if (!needsWrite(name, pixels.contentHashCode())) return
        val appContext = context.applicationContext
        val folder = dir(appContext)
        io.execute {
            runCatching {
                folder.mkdirs()
                File(folder, name).outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
                _version.value++
            }.onFailure { Log.w(TAG, "could not keep a site icon", it) }
        }
    }

    /** The kept icon of [siteUrl]'s site, if there is one. Reads a file: not on the main thread. */
    fun load(context: Context, siteUrl: String): Bitmap? {
        val name = key(siteUrl) ?: return null
        val file = File(dir(context), name).takeIf { it.isFile } ?: return null
        return runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
    }

    /** Deletes every kept icon, with the rest of the browser's data. */
    fun clear(context: Context) {
        synchronized(savedThisRun) { savedThisRun.clear() }
        val folder = dir(context)
        io.execute {
            runCatching { folder.deleteRecursively() }
            _version.value++
        }
    }

    /** For tests: waits for the file work asked for so far. */
    internal fun awaitWrites() {
        io.submit { }.get()
    }
}
