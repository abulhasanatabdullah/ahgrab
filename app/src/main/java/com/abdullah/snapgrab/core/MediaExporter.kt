package com.abdullah.snapgrab.core

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * yt-dlp writes to a plain file path, but on Android 10+ the public Movies/Music
 * folders are only reachable through MediaStore. So we download into app-private
 * storage (no permission needed) and publish the finished file afterwards.
 */
object MediaExporter {

    private const val TAG = "MediaExporter"
    private const val ALBUM = "AHGrab"
    private const val SCAN_TIMEOUT_SECONDS = 15L

    fun export(context: Context, source: File, audioOnly: Boolean): Uri? {
        val mimeType = mimeFor(source.extension, audioOnly)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportViaMediaStore(context, source, audioOnly, mimeType)
        } else {
            exportViaFile(context, source, audioOnly, mimeType)
        }
    }

    private fun exportViaMediaStore(
        context: Context,
        source: File,
        audioOnly: Boolean,
        mimeType: String,
    ): Uri? {
        val collection = if (audioOnly) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val baseDir = if (audioOnly) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        val resolver = context.contentResolver

        val gallery = object : PendingEntries {
            override fun insert(name: String): Uri? = resolver.insert(
                collection,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "$baseDir/$ALBUM")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                },
            )

            override fun write(entry: Uri) {
                resolver.openOutputStream(entry)?.use { out ->
                    source.inputStream().use { it.copyTo(out) }
                } ?: throw IllegalStateException("openOutputStream returned null")
            }

            override fun publish(entry: Uri): Boolean = resolver.update(
                entry,
                ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                null,
                null,
            ) > 0

            override fun delete(entry: Uri) {
                resolver.delete(entry, null, null)
            }
        }
        return saveAsPending(gallery, source.name)
    }

    /** The MediaStore steps of one export, behind an interface so failures can be staged. */
    internal interface PendingEntries {
        /** A new pending entry named [name], or null when MediaStore made none. */
        fun insert(name: String): Uri?

        /** Copies the file in. Throws when that fails. */
        fun write(entry: Uri)

        /** Clears IS_PENDING so the gallery shows it. False when no row was updated. */
        fun publish(entry: Uri): Boolean
        fun delete(entry: Uri)
    }

    /** How many names [saveAsPending] tries before it gives up. */
    internal const val NAME_ATTEMPTS = 4

    /**
     * Inserts a pending entry, copies the file in and publishes it; the entry, or null
     * when it could not be saved. Never throws: an exception here used to escape the
     * service's coroutine and take the whole app down.
     *
     * Publishing (clearing IS_PENDING) can fail on its own. MediaStore picks a free name
     * by looking at the disk, so a stale row for the same path — left by an uninstall, or
     * by a file deleted behind MediaStore's back — makes the update hit
     * `UNIQUE constraint failed: files._data`. That is a naming problem, so the entry is
     * deleted and the file saved again as `name (1).ext`, `name (2).ext`... A failed copy
     * is not a naming problem (storage full, most likely), so it is not retried. Every
     * entry that did not make it is deleted, and the caller keeps the downloaded file for
     * Retry, so nothing is lost either way.
     */
    internal fun saveAsPending(gallery: PendingEntries, name: String): Uri? {
        for (attempt in 0 until NAME_ATTEMPTS) {
            val candidate = if (attempt == 0) name else numbered(name, attempt)
            val entry = runCatching { gallery.insert(candidate) }
                .onFailure { Log.w(TAG, "MediaStore refused the insert", it) }
                .getOrNull() ?: return null

            val copied = runCatching { gallery.write(entry) }
                .onFailure { Log.w(TAG, "could not copy into the gallery", it) }
            if (copied.isFailure) {
                discard(gallery, entry)
                return null
            }

            val published = runCatching { gallery.publish(entry) }
                .onFailure { Log.w(TAG, "could not publish \"$candidate\"; trying another name", it) }
                .getOrDefault(false)
            if (published) return entry
            discard(gallery, entry)
        }
        Log.w(TAG, "no name could be published after $NAME_ATTEMPTS tries")
        return null
    }

    private fun discard(gallery: PendingEntries, entry: Uri) {
        runCatching { gallery.delete(entry) }
            .onFailure { Log.w(TAG, "could not delete a pending gallery entry", it) }
    }

    /** `Clip (n).mp4`, as [uniqueTarget] and MediaStore itself number a taken name. */
    internal fun numbered(name: String, n: Int): String {
        val base = name.substringBeforeLast('.', name)
        val extension = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        return "$base ($n)$extension"
    }

    /**
     * True on Android 8-9 when the public Movies/Music folders cannot be written yet.
     * There is no MediaStore relative path before Android 10, so the export writes the
     * file directly, and that takes WRITE_EXTERNAL_STORAGE granted at runtime.
     */
    fun needsStoragePermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) != PackageManager.PERMISSION_GRANTED

    private fun exportViaFile(
        context: Context,
        source: File,
        audioOnly: Boolean,
        mimeType: String,
    ): Uri? {
        val baseDir = if (audioOnly) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        val dir = File(Environment.getExternalStoragePublicDirectory(baseDir), ALBUM)
        // Two videos with the same (truncated) title must not overwrite each other.
        val target = runCatching {
            dir.mkdirs()
            uniqueTarget(dir, source.name).also { source.copyTo(it) }
        }.getOrElse {
            Log.w(TAG, "could not copy into public storage", it)
            return null
        }

        // A file:// uri cannot leave the process on Android 7+: putting one in the
        // completion notification's PendingIntent throws FileUriExposedException. The
        // scanner hands back a content:// uri for the new gallery entry; FileProvider
        // covers the case where the scan does not answer.
        return scanForContentUri(context, target, mimeType)
            ?: runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
            }.getOrElse {
                Log.w(TAG, "no shareable uri for exported file", it)
                target.delete()
                null
            }
    }

    private fun scanForContentUri(context: Context, file: File, mimeType: String): Uri? {
        val done = CountDownLatch(1)
        var scanned: Uri? = null
        MediaScannerConnection.scanFile(
            context,
            arrayOf(file.absolutePath),
            arrayOf(mimeType),
        ) { _, uri ->
            scanned = uri
            done.countDown()
        }
        // Runs on Dispatchers.IO (see DownloadService), so blocking here is fine.
        done.await(SCAN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        return scanned
    }

    /**
     * [name] inside [dir], or `name (1).ext`, `name (2).ext`... when that is taken.
     * Mirrors what MediaStore does on its own from Android 10.
     */
    internal fun uniqueTarget(dir: File, name: String): File {
        val first = File(dir, name)
        if (!first.exists()) return first
        val base = name.substringBeforeLast('.', name)
        val extension = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        return generateSequence(1) { it + 1 }
            .map { File(dir, "$base ($it)$extension") }
            .first { !it.exists() }
    }

    internal fun mimeFor(extension: String, audioOnly: Boolean): String =
        when (extension.lowercase()) {
            "mp4" -> "video/mp4"
            "webm" -> if (audioOnly) "audio/webm" else "video/webm"
            "mkv" -> "video/x-matroska"
            "3gp" -> "video/3gpp"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "opus", "ogg" -> "audio/ogg"
            else -> if (audioOnly) "audio/*" else "video/*"
        }
}
