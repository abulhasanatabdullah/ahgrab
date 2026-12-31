package com.abdullah.snapgrab.core

import android.content.Context
import android.os.StatFs
import android.os.storage.StorageManager
import androidx.annotation.WorkerThread

/** Free space where downloads go, and whether a download is likely to fit in it. */
object StorageSpace {

    /**
     * Bytes a download can use on the volume it is written to by default: the app's
     * external files directory (`work/` lives there) — the phone's shared storage, where
     * MediaStore puts Movies and Music too. Null when it cannot be read.
     *
     * `getAllocatableBytes` also counts cache the system would clear to make room, which
     * is what decides whether a download fits; plain `StatFs` free space is the fallback.
     */
    @WorkerThread
    fun freeBytes(context: Context): Long? {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        return runCatching {
            val storage = context.getSystemService(StorageManager::class.java)
            storage.getAllocatableBytes(storage.getUuidForPath(dir))
        }.recoverCatching {
            StatFs(dir.path).availableBytes
        }.getOrNull()
    }

    /**
     * False only when both numbers are known and the download would not fit at its peak
     * ([DownloadSize.spaceNeeded]). An unknown size or unknown free space never warns.
     */
    fun fits(spaceNeeded: SizeEstimate?, freeBytes: Long?): Boolean {
        if (spaceNeeded == null || freeBytes == null) return true
        return spaceNeeded.bytes <= freeBytes
    }
}
