package com.abdullah.snapgrab.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.abdullah.snapgrab.core.DownloadKey
import com.abdullah.snapgrab.core.SaveFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Single place the service and the UI agree on. The service writes progress here,
 * the downloads screen observes it, and nothing has to survive in memory.
 */
class DownloadRepository @VisibleForTesting internal constructor(
    private val context: Context,
    private val dao: DownloadDao,
) {

    /*
     * Room re-runs an observed query on every write to the table, and the service writes
     * each running job's progress twice a second. distinctUntilChanged drops a re-run that
     * found nothing new (a progress write seen by the badge count, say) before it reaches
     * the UI. Compose's collected State would also ignore an equal value, so this saves a
     * state write rather than a recomposition; the query itself still runs, which is why
     * each screen observes only what it shows.
     */

    fun observeAll(): Flow<List<DownloadEntity>> = dao.observeAll().distinctUntilChanged()

    /** Queued and running rows — the tab badge. PAUSED is not counted. */
    fun observeActiveCount(): Flow<Int> = dao.observeActiveCount().distinctUntilChanged()

    /** Home's in-progress rows: running first, then queued, at most [limit]. */
    fun observeActive(limit: Int): Flow<List<DownloadEntity>> =
        dao.observeActive(limit).distinctUntilChanged()

    /** Home's recent rows: the newest [limit] that are not queued or running. */
    fun observeRecentInactive(limit: Int): Flow<List<DownloadEntity>> =
        dao.observeRecentInactive(limit).distinctUntilChanged()

    suspend fun find(id: Long): DownloadEntity? = dao.find(id)

    /**
     * The most recent completed download of the same video, if there is one.
     *
     * Only COMPLETED counts: a paused or failed attempt means the user does *not* have the
     * file yet, so warning them about it would be wrong. [audioOnly] narrows it to MP3s
     * (true) or videos (false); "Make MP3" asks only about an MP3 already made, since the
     * video it is made from is always a match.
     */
    suspend fun findCompletedMatching(url: String, audioOnly: Boolean? = null): DownloadEntity? {
        val key = DownloadKey.normalize(url)
        if (key.isBlank()) return null
        return dao.completed().firstOrNull {
            (audioOnly == null || it.audioOnly == audioOnly) && DownloadKey.normalize(it.url) == key
        }
    }

    /**
     * Identities ([DownloadKey]) of everything already saved, and of everything queued,
     * downloading or paused — what a batch is checked against before it is queued. Audio
     * and video count apart, as for a single video: a saved video is no reason to skip its
     * MP3.
     */
    suspend fun knownKeys(audioOnly: Boolean): KnownKeys = KnownKeys(
        saved = dao.completed().filter { it.audioOnly == audioOnly }.keys(),
        inProgress = dao.inProgress().filter { it.audioOnly == audioOnly }.keys(),
    )

    private fun List<DownloadEntity>.keys(): Set<String> =
        mapNotNull { DownloadKey.normalize(it.url).ifBlank { null } }.toSet()

    data class KnownKeys(val saved: Set<String>, val inProgress: Set<String>)

    suspend fun create(
        url: String,
        title: String,
        selector: String,
        audioOnly: Boolean,
        qualityLabel: String,
        httpHeaders: String = "",
    ): Long = dao.insert(
        DownloadEntity(
            url = url,
            title = title,
            selector = selector,
            audioOnly = audioOnly,
            qualityLabel = qualityLabel,
            httpHeaders = httpHeaders,
            status = DownloadStatus.QUEUED,
            createdAt = System.currentTimeMillis(),
        )
    )

    suspend fun updateProgress(id: Long, progress: Int, statusLine: String) {
        dao.updateProgress(id, DownloadStatus.RUNNING, progress, statusLine)
    }

    /**
     * The picker lets people tap a quality before the link has finished resolving, so
     * the row can start life titled with the raw URL. yt-dlp names the file from the
     * real title, so once the file exists we can correct it.
     */
    suspend fun updateTitle(id: Long, title: String) {
        if (title.isNotBlank()) dao.updateTitle(id, title)
    }

    /** [note] is shown on the finished row, e.g. that its subtitles could not be fetched. */
    suspend fun markCompleted(id: Long, mediaUri: Uri, note: String = "") {
        dao.finish(
            id = id,
            status = DownloadStatus.COMPLETED,
            mediaUri = mediaUri.toString(),
            errorMessage = null,
            completedAt = System.currentTimeMillis(),
            progress = 100,
            statusLine = note,
        )
    }

    /**
     * Progress is deliberately left alone. The partial file survives a failure, so the
     * percentage still describes real bytes on disk and [requeue] resumes from it.
     */
    suspend fun markFailed(id: Long, message: String) {
        dao.fail(id, message, System.currentTimeMillis())
    }

    /** Cancelling throws the partial file away, so the progress goes back to zero. */
    suspend fun markCancelled(id: Long, message: String) {
        dao.finish(
            id = id,
            status = DownloadStatus.CANCELLED,
            mediaUri = null,
            errorMessage = message,
            completedAt = System.currentTimeMillis(),
            progress = 0,
            statusLine = "",
        )
    }

    suspend fun markPaused(id: Long, statusLine: String) {
        dao.pause(id, statusLine)
    }

    /** Puts a paused, failed or cancelled row back in the queue under its own id. */
    suspend fun requeue(id: Long, statusLine: String) {
        dao.requeue(id, statusLine)
    }

    /** Ids whose work directory holds a partial file worth keeping. */
    suspend fun idsWithPartialFiles(): List<Long> = dao.idsWithPartialFiles()

    /**
     * Removes the list entry and, when asked, the published file with it. False, and the
     * entry kept, when the file is in a picked folder that is not there right now (the SD
     * card is out): removing the entry would leave the file behind with nothing to find
     * it by.
     */
    suspend fun remove(id: Long, alsoDeleteFile: Boolean): Boolean {
        if (alsoDeleteFile) {
            dao.find(id)?.mediaUri?.let { uriString ->
                val uri = Uri.parse(uriString)
                val kept = withContext(Dispatchers.IO) {
                    val deleted = runCatching { deleteSavedFile(uri) }
                        .onFailure { Log.w(TAG, "could not delete media for $id", it) }
                        .isSuccess
                    !deleted && folderAway(uri)
                }
                if (kept) return false
            }
        }
        dao.delete(id)
        releaseUnusedFolders()
        return true
    }

    suspend fun clearFinished() {
        dao.clearFinished()
        releaseUnusedFolders()
    }

    /** Whether [uri] is a file in a picked folder that cannot be reached right now. */
    private fun folderAway(uri: Uri): Boolean {
        val tree = SaveFolder.treeOf(uri) ?: return false
        return !SaveFolder.isReachable(context, tree)
    }

    /** An old picked folder's grant goes once no row points into it any more. */
    private suspend fun releaseUnusedFolders() {
        runCatching { SaveFolder.releaseUnused(context, savedUris()) }
            .onFailure { Log.w(TAG, "could not release unused folders", it) }
    }

    /** Every saved file's uri, so a picked folder's grant is kept while files there need it. */
    suspend fun savedUris(): List<String?> = dao.completed().map { it.mediaUri }

    /**
     * A file in a picked folder is a document, which a DocumentsProvider deletes only
     * through [DocumentsContract.deleteDocument]; `ContentResolver.delete` is refused
     * there. Gallery entries (MediaStore, FileProvider) go the ordinary way.
     */
    private fun deleteSavedFile(uri: Uri) {
        if (DocumentsContract.isDocumentUri(context, uri)) {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        } else {
            context.contentResolver.delete(uri, null, null)
        }
    }

    /**
     * Startup repair. Rows left in QUEUED/RUNNING by a killed process become PAUSED
     * rather than failed — the partial file is still there, so this is a download
     * waiting to be resumed, not a download that went wrong.
     */
    suspend fun reconcileStranded(statusLine: String) {
        dao.pauseStranded(statusLine)
    }

    /** Rows [reconcileStranded] paused that nothing has touched since: they start again by themselves. */
    suspend fun interruptedIds(): List<Long> = dao.interruptedIds()

    companion object {
        private const val TAG = "DownloadRepository"

        @Volatile
        private var instance: DownloadRepository? = null

        fun get(context: Context): DownloadRepository =
            instance ?: synchronized(this) {
                instance ?: DownloadRepository(
                    context.applicationContext,
                    SnapGrabDatabase.get(context).downloadDao(),
                ).also { instance = it }
            }
    }
}
