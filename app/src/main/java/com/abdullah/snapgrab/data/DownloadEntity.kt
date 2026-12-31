package com.abdullah.snapgrab.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class DownloadStatus {
    QUEUED,
    RUNNING,

    /**
     * Stopped on purpose, with the partial file kept on disk so it can carry on from
     * where it stopped. Neither active nor finished — it is a resting state the user
     * leaves by tapping Resume.
     */
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED;

    val isFinished: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED

    /** Occupying (or waiting for) a download slot. Drives the Downloads tab badge. */
    val isActive: Boolean
        get() = this == QUEUED || this == RUNNING

    /**
     * Has work on disk worth keeping. FAILED counts because Retry resumes the same row
     * rather than starting over, so a network drop at 90% does not cost 90%.
     */
    val keepsPartialFile: Boolean
        get() = this == QUEUED || this == RUNNING || this == PAUSED || this == FAILED
}

/**
 * Indexed because the UI observes this table while progress is written to it several
 * times a second: `createdAt` serves the newest-first list and Home's few recent rows,
 * `(status, createdAt)` the badge count and Home's in-progress rows. Changing either needs
 * a migration that creates the same index under the same name ([SnapGrabDatabase]).
 */
@Entity(
    tableName = "downloads",
    indices = [Index("createdAt"), Index("status", "createdAt")],
)
data class DownloadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    /** yt-dlp format expression, kept so a failed download can be retried as-is. */
    val selector: String,
    val audioOnly: Boolean,
    val qualityLabel: String,
    val status: DownloadStatus,
    val progress: Int = 0,
    /** The raw yt-dlp progress line, e.g. "45.2% of 120MiB at 3.4MiB/s". */
    val statusLine: String = "",
    /**
     * Request headers to replay, JSON-encoded by
     * [com.abdullah.snapgrab.core.HttpHeaders]. Stored rather than held in memory
     * because Retry and Resume rebuild the yt-dlp request from this row alone — without
     * them, a stream that downloaded fine would fail the moment it was retried.
     */
    val httpHeaders: String = "",
    /** MediaStore uri of the published file, once it exists. */
    val mediaUri: String? = null,
    val errorMessage: String? = null,
    val createdAt: Long,
    val completedAt: Long? = null,
    /**
     * Paused only because the app's process died under it: set by the startup repair
     * ([DownloadDao.pauseStranded]) and cleared by every other status change. Such a row
     * starts again by itself the next time the app comes to the foreground. A pause by
     * the user, for Wi-Fi, for the night or by the time limit never sets it.
     */
    @ColumnInfo(defaultValue = "0")
    val interrupted: Boolean = false,
)
