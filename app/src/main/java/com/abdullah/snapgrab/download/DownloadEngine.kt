package com.abdullah.snapgrab.download

import android.content.Context
import com.abdullah.snapgrab.core.DocumentFolderAccess
import com.abdullah.snapgrab.core.DownloadTarget
import com.abdullah.snapgrab.core.EngineFreshness
import com.abdullah.snapgrab.core.MediaExporter
import com.abdullah.snapgrab.core.SaveFolder
import com.abdullah.snapgrab.core.SaveOutcome
import com.abdullah.snapgrab.core.SaveRouter
import com.abdullah.snapgrab.core.YtDlp
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLResponse
import java.io.File

/**
 * What [DownloadService] needs from yt-dlp. An interface so the service's job handling
 * can be exercised on the JVM with a fake instead of a real subprocess.
 */
internal interface DownloadEngine {

    suspend fun ensureReady(context: Context): Result<Unit>

    /**
     * What a download of [url] runs against. Usually the link itself; a Facebook share or
     * group link is swapped for the video it points at (see `FacebookLinks`).
     */
    suspend fun target(context: Context, url: String): DownloadTarget = DownloadTarget(url, useCookies = true)

    /**
     * Runs one download, blocking until the process exits. [processId] is the row id, and
     * it is what [cancel] kills by. Throws when the process fails or is killed.
     */
    fun execute(
        request: YoutubeDLRequest,
        processId: String,
        onProgress: (progress: Float, etaSeconds: Long, line: String) -> Unit,
    ): YoutubeDLResponse

    /** Kills the process started under [processId], if one is running. */
    fun cancel(processId: String): Boolean
}

/** The real engine. Every call runs under [YtDlp.usingEngine], as all yt-dlp calls must. */
internal object YtDlpEngine : DownloadEngine {

    override suspend fun ensureReady(context: Context): Result<Unit> =
        YtDlp.ensureReady(context).onSuccess { EngineFreshness.refreshIfStale(context) }

    override suspend fun target(context: Context, url: String): DownloadTarget = YtDlp.downloadTarget(context, url)

    override fun execute(
        request: YoutubeDLRequest,
        processId: String,
        onProgress: (progress: Float, etaSeconds: Long, line: String) -> Unit,
    ): YoutubeDLResponse = YtDlp.usingEngine {
        YoutubeDL.execute(request, processId) { progress, eta, line -> onProgress(progress, eta, line) }
    }

    override fun cancel(processId: String): Boolean = YtDlp.cancel(processId)
}

/** Where a finished file goes. An interface for the same reason as [DownloadEngine]. */
internal interface MediaPublisher {

    fun needsStoragePermission(context: Context): Boolean

    /** Where [source] was saved, or why it was not. */
    fun export(context: Context, source: File, audioOnly: Boolean): SaveOutcome
}

/**
 * The real destination: the folder the user picked ([SaveFolder]) when it works, the
 * gallery through [MediaExporter] otherwise.
 */
internal object GalleryPublisher : MediaPublisher {

    /**
     * Only the default folders need it (Android 8-9 write them directly). A picked folder
     * is reached through the picker's own grant, so it needs no storage permission.
     */
    override fun needsStoragePermission(context: Context): Boolean =
        MediaExporter.needsStoragePermission(context) &&
            !SaveRouter.usable(SaveFolder.current(context), DocumentFolderAccess(context))

    override fun export(context: Context, source: File, audioOnly: Boolean): SaveOutcome {
        val folder = DocumentFolderAccess(context, source, MediaExporter.mimeFor(source.extension, audioOnly))
        return SaveRouter.publish(
            chosen = SaveFolder.current(context),
            folder = folder,
            // Android 8-9 without storage access: the default folders would fail too.
            defaultNeedsPermission = MediaExporter.needsStoragePermission(context),
        ) {
            MediaExporter.export(context, source, audioOnly)
        }
    }
}
