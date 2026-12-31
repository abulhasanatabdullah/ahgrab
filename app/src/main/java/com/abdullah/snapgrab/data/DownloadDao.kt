package com.abdullah.snapgrab.data

import androidx.room.Dao
import com.abdullah.snapgrab.core.AudioExtraction
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadDao {

    /** The Downloads screen's full list. Everything else observes one of the narrower queries below. */
    @Query("SELECT * FROM downloads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<DownloadEntity>>

    /**
     * How many rows are [DownloadStatus.isActive] — the tab badge. PAUSED is left out on
     * purpose: nothing is working on a paused row, so it must not hold a badge up.
     */
    @Query("SELECT COUNT(*) FROM downloads WHERE status IN ('QUEUED', 'RUNNING')")
    fun observeActiveCount(): Flow<Int>

    /**
     * The first [limit] active rows in the order Home lists them: the ones actually
     * transferring first, then those waiting their turn, each group newest first.
     * Otherwise a few freshly queued links would fill the card and push the one that is
     * moving out of sight. PAUSED is not active and is not here.
     */
    @Query(
        """
        SELECT * FROM downloads WHERE status IN ('QUEUED', 'RUNNING')
        ORDER BY CASE status WHEN 'RUNNING' THEN 0 ELSE 1 END, createdAt DESC
        LIMIT :limit
        """
    )
    fun observeActive(limit: Int): Flow<List<DownloadEntity>>

    /**
     * The newest [limit] rows that are *not* active — finished ones and PAUSED alike, the
     * complement of [observeActive], so a row is never listed on Home twice or not at all.
     */
    @Query(
        """
        SELECT * FROM downloads WHERE status NOT IN ('QUEUED', 'RUNNING')
        ORDER BY createdAt DESC LIMIT :limit
        """
    )
    fun observeRecentInactive(limit: Int): Flow<List<DownloadEntity>>

    @Query("SELECT * FROM downloads WHERE id = :id")
    suspend fun find(id: Long): DownloadEntity?

    /**
     * Newest first, so the caller's first match is the most recent save.
     *
     * Matching happens in memory rather than in SQL because two links to one video are
     * rarely the same string — see [com.abdullah.snapgrab.core.DownloadKey]. A history of
     * completed downloads is small enough that scanning it costs nothing.
     */
    @Query("SELECT * FROM downloads WHERE status = 'COMPLETED' ORDER BY completedAt DESC")
    suspend fun completed(): List<DownloadEntity>

    /**
     * Rows that are queued, downloading, or paused with a partial file — the "already
     * downloading" side of the playlist duplicate check. A paused row counts: starting a
     * second copy would strand its partial file instead of resuming it.
     */
    @Query("SELECT * FROM downloads WHERE status IN ('QUEUED', 'RUNNING', 'PAUSED')")
    suspend fun inProgress(): List<DownloadEntity>

    @Insert
    suspend fun insert(entity: DownloadEntity): Long

    /**
     * Only a row that is still in flight moves. Progress writes are fire-and-forget, so
     * one can land *after* the job was paused, cancelled, failed or saved; without the
     * status guard it flipped that row back to RUNNING with nothing behind it, and the
     * bar sat there until the next app start settled it.
     */
    @Query(
        """
        UPDATE downloads SET status = :status, progress = :progress, statusLine = :statusLine
        WHERE id = :id AND status IN ('QUEUED', 'RUNNING')
        """
    )
    suspend fun updateProgress(id: Long, status: DownloadStatus, progress: Int, statusLine: String)

    @Query(
        """
        UPDATE downloads
        SET status = :status, mediaUri = :mediaUri, errorMessage = :errorMessage,
            completedAt = :completedAt, progress = :progress, statusLine = :statusLine,
            interrupted = 0
        WHERE id = :id
        """
    )
    suspend fun finish(
        id: Long,
        status: DownloadStatus,
        mediaUri: String?,
        errorMessage: String?,
        completedAt: Long,
        progress: Int,
        /**
         * Replaces the last progress line ("Saving to gallery…"), which would otherwise
         * linger on a finished row. Empty, or a note such as missing subtitles.
         */
        statusLine: String,
    )

    /**
     * Failure keeps [DownloadEntity.progress] rather than zeroing it: the partial file
     * stays on disk, so the percentage still reflects real bytes and Retry picks up
     * from there.
     */
    @Query(
        """
        UPDATE downloads
        SET status = 'FAILED', errorMessage = :errorMessage, completedAt = :completedAt,
            interrupted = 0
        WHERE id = :id
        """
    )
    suspend fun fail(id: Long, errorMessage: String, completedAt: Long)

    /**
     * Paused by the user or by the system. Progress is kept so the bar stays where it
     * stopped. A finished row is never pulled back into PAUSED: a stop that races a
     * successful save must not hide the saved file behind a Resume button.
     *
     * Any pause through here has a reason of its own, so a row the app's closing had
     * paused ([DownloadEntity.interrupted]) no longer starts by itself.
     */
    @Query(
        """
        UPDATE downloads SET status = 'PAUSED', statusLine = :statusLine, interrupted = 0
        WHERE id = :id AND status IN ('QUEUED', 'RUNNING', 'PAUSED')
        """
    )
    suspend fun pause(id: Long, statusLine: String)

    /** Resume and Retry both come back through here, without creating a second row. */
    @Query(
        """
        UPDATE downloads
        SET status = 'QUEUED', errorMessage = NULL, completedAt = NULL, statusLine = :statusLine,
            interrupted = 0
        WHERE id = :id
        """
    )
    suspend fun requeue(id: Long, statusLine: String)

    @Query("UPDATE downloads SET title = :title WHERE id = :id")
    suspend fun updateTitle(id: Long, title: String)

    @Query("DELETE FROM downloads WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM downloads WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun clearFinished()

    /**
     * If the process was killed mid-download, rows are left stranded in QUEUED/RUNNING
     * with no job behind them. Called on startup: they become PAUSED rather than failed,
     * because the partial file is still on disk and Resume will carry on from it.
     * They are marked [DownloadEntity.interrupted], so the app starts them again by
     * itself once it is in the foreground ([interruptedIds]).
     */
    @Query(
        """
        UPDATE downloads
        SET status = 'PAUSED', statusLine = :statusLine, interrupted = 1
        WHERE status IN ('QUEUED', 'RUNNING')
        """
    )
    suspend fun pauseStranded(statusLine: String)

    /**
     * Rows paused only because the app closed under them, and touched by nothing since,
     * oldest first. See [DownloadEntity.interrupted].
     */
    @Query("SELECT id FROM downloads WHERE status = 'PAUSED' AND interrupted = 1 ORDER BY createdAt, id")
    suspend fun interruptedIds(): List<Long>

    /**
     * Rows whose half-finished file is still worth keeping. Anything in the work
     * directory that is *not* one of these is an orphan and can be deleted.
     *
     * An MP3 being made from a saved video is never one: it cannot carry on from a piece,
     * so whatever the app closing left of it goes at the next start.
     */
    @Query(
        "SELECT id FROM downloads WHERE status IN ('QUEUED', 'RUNNING', 'PAUSED', 'FAILED') " +
            "AND selector NOT LIKE '${AudioExtraction.SELECTOR_PREFIX}%'"
    )
    suspend fun idsWithPartialFiles(): List<Long>
}
