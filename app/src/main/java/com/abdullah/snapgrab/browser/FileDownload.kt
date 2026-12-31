package com.abdullah.snapgrab.browser

import android.Manifest
import android.app.DownloadManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.util.Log
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import androidx.core.content.ContextCompat
import androidx.core.net.toUri

/**
 * A file a page handed the browser that is not a video or audio (a PDF, a document, an
 * archive, an app). SnapGrab's own downloader is for videos, so these go to the system's
 * download manager, into Downloads, with its own notification.
 */
data class PageDownload(
    val url: String,
    /** The file's name, already made safe; see [FileDownload.fileName]. */
    val name: String,
    /** The type to save it as; see [FileDownload.mimeFor]. */
    val mimeType: String,
    val userAgent: String,
    /** The page the link was on, sent as the Referer; blank for none. */
    val referer: String,
)

object FileDownload {

    private const val TAG = "FileDownload"
    private const val MAX_NAME = 120

    /**
     * Files that install or run something. A phone full of APK sideloaders is exactly where
     * one is downloaded by mistake, so these ask first.
     */
    private val RISKY_EXTENSIONS = setOf(
        "apk", "apks", "xapk", "apkm", "aab", "dex", "jar",
        "exe", "msi", "bat", "cmd", "com", "scr", "vbs", "ps1", "sh",
    )

    private const val APK_TYPE = "application/vnd.android.package-archive"

    /** The download manager takes web addresses only: not `blob:`, `data:` or `file:`. */
    fun canQueue(url: String): Boolean {
        val uri = runCatching { url.trim().toUri() }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase()
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }

    /**
     * The name to save under: the server's (Content-Disposition), else the address's, as
     * the platform guesses it, then stripped of anything that could point outside Downloads
     * or that a file system refuses. Never blank.
     */
    fun fileName(url: String, contentDisposition: String?, mimeType: String?): String =
        // A generic type is left out: given "octet-stream" the platform renames "r.pdf" to "r.bin".
        safeName(URLUtil.guessFileName(url, contentDisposition, mimeType.takeUnless { isGeneric(it) }))

    private fun isGeneric(mimeType: String?): Boolean {
        val type = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return type.isEmpty() || type == "application/octet-stream" || type == "binary/octet-stream"
    }

    internal fun safeName(raw: String?): String {
        var name = raw.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        name = name.filter { it >= ' ' && it != '\u007f' && it !in "<>:\"|?*" }
        name = name.trim().trim('.').trim()
        if (name.length > MAX_NAME) {
            val ext = name.substringAfterLast('.', "").takeIf { it.length in 1..10 }
            name = if (ext == null) name.take(MAX_NAME) else name.take(MAX_NAME - ext.length - 1) + "." + ext
        }
        return name.ifBlank { "download" }
    }

    /**
     * The type to give the file: the server's, unless it said nothing useful (a generic
     * "octet-stream" is common), in which case the name's extension decides.
     */
    fun mimeFor(name: String, mimeType: String?): String {
        val given = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (!isGeneric(given)) return given
        val ext = name.substringAfterLast('.', "").lowercase()
        val guessed = ext.takeIf { it.isNotEmpty() }?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
        return guessed ?: given.ifEmpty { "application/octet-stream" }
    }

    /** Whether the file installs or runs something, by its name or the type it says it is. */
    fun isRisky(name: String, mimeType: String?): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext in RISKY_EXTENSIONS) return true
        return mimeType?.substringBefore(';')?.trim()?.equals(APK_TYPE, ignoreCase = true) == true
    }

    fun forPage(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?,
        referer: String,
    ): PageDownload {
        val name = fileName(url, contentDisposition, mimeType)
        return PageDownload(
            url = url,
            name = name,
            mimeType = mimeFor(name, mimeType),
            userAgent = userAgent.orEmpty(),
            referer = referer.takeIf { canQueue(it) }.orEmpty(),
        )
    }

    enum class Result { Started, NeedsStorageAccess, Failed }

    /**
     * Hands [file] to the download manager. [cookies] is a Cookie header's value ("" for
     * none): the caller reads them from the right place (a private tab's own, never the
     * normal tabs'), since this cannot tell which tab it is for.
     */
    fun enqueue(context: Context, file: PageDownload, cookies: String): Result {
        // Before Android 10, saving into the public Downloads folder needs this permission.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) return Result.NeedsStorageAccess
        return try {
            val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val request = DownloadManager.Request(file.url.toUri()).apply {
                setTitle(file.name)
                setMimeType(file.mimeType)
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, file.name)
                if (file.userAgent.isNotBlank()) addRequestHeader("User-Agent", file.userAgent)
                if (file.referer.isNotBlank()) addRequestHeader("Referer", file.referer)
                if (cookies.isNotBlank()) addRequestHeader("Cookie", cookies)
            }
            manager.enqueue(request)
            Result.Started
        } catch (e: Exception) {
            Log.w(TAG, "could not queue the download", e)
            Result.Failed
        }
    }
}
