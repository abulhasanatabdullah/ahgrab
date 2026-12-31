package com.abdullah.snapgrab.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.abdullah.snapgrab.core.MediaExporter
import com.abdullah.snapgrab.core.SaveFolder
import com.abdullah.snapgrab.player.PlayerActivity
import java.io.File
import java.io.FileNotFoundException

/**
 * Opens a download's saved file, checking first that it is still there.
 *
 * A row outlives its file: the user can delete or move it in the gallery or a file
 * manager at any time, and the stored uri then points at nothing. Opening that blindly
 * used to hand the player a dead uri; here it is a plain [Result.MISSING] the caller can
 * explain.
 */
internal object MediaOpener {

    /**
     * [NO_ACCESS]: the file is in a folder the user picked, and the app no longer holds
     * the grant to it. No other app could open it either; choosing the folder again in
     * Settings brings the grant back. [FOLDER_AWAY]: the file is in a picked folder that
     * is not there right now, most likely because the SD card is out; it may well come back.
     */
    enum class Result { OPENED, MISSING, NO_APP, NO_ACCESS, FOLDER_AWAY }

    /**
     * [NOT_READABLE]: the file is in the gallery but no longer the app's to read (after a
     * reinstall), so it cannot let another app read it either. The rest as in [Result].
     */
    enum class ShareResult { SHARED, MISSING, NO_ACCESS, FOLDER_AWAY, NOT_READABLE, FAILED }

    private const val TAG = "MediaOpener"

    fun open(context: Context, uriString: String?, title: String): Result {
        val uri = toContentUri(context, uriString) ?: return Result.MISSING
        return when (access(context, uri)) {
            Access.MISSING ->
                if (folderAway(context, uri)) Result.FOLDER_AWAY else Result.MISSING
            // Ours to read: the in-app player first, as the Downloads list always did.
            Access.READABLE ->
                if (runCatching { PlayerActivity.start(context, uri, title) }.isSuccess) {
                    Result.OPENED
                } else {
                    view(context, uri, grant = true)
                }
            // There, but not readable by this app. For a gallery entry that is typically
            // after a reinstall, which ends the app's ownership of the MediaStore entries
            // it created: a media player with its own permission can still open it, and
            // granting access we do not have would throw, so no grant is attached. A file
            // in a picked folder whose grant is gone can be opened by nobody.
            Access.FORBIDDEN ->
                if (DocumentsContract.isDocumentUri(context, uri)) {
                    Result.NO_ACCESS
                } else {
                    view(context, uri, grant = false)
                }
        }
    }

    /** Opens the share chooser with the saved file itself, readable by the app picked. */
    fun share(context: Context, uriString: String?, audioOnly: Boolean): ShareResult {
        val uri = toContentUri(context, uriString) ?: return ShareResult.MISSING
        return when (access(context, uri)) {
            Access.MISSING ->
                if (folderAway(context, uri)) ShareResult.FOLDER_AWAY else ShareResult.MISSING
            Access.FORBIDDEN ->
                if (DocumentsContract.isDocumentUri(context, uri)) {
                    ShareResult.NO_ACCESS
                } else {
                    ShareResult.NOT_READABLE
                }
            Access.READABLE -> send(context, uri, audioOnly)
        }
    }

    private fun send(context: Context, uri: Uri, audioOnly: Boolean): ShareResult {
        val reported = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = shareMime(reported, displayName(context, uri), audioOnly)
            putExtra(Intent.EXTRA_STREAM, uri)
            // The chooser passes the read grant on, and draws its preview, from the clip.
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, null).apply {
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(chooser)
            ShareResult.SHARED
        } catch (failed: RuntimeException) {
            // ActivityNotFoundException or SecurityException.
            Log.w(TAG, "cannot share saved file", failed)
            ShareResult.FAILED
        }
    }

    /**
     * What the file is, for the apps the chooser offers. The provider's answer is used when
     * it agrees with the row; a picked folder may call an unusual file a plain
     * "application/octet-stream", and a `.webm` of sound only is reported as video.
     */
    internal fun shareMime(reported: String?, fileName: String?, audioOnly: Boolean): String {
        val expected = if (audioOnly) "audio/" else "video/"
        if (reported != null && reported.startsWith(expected)) return reported
        return MediaExporter.mimeFor(fileName.orEmpty().substringAfterLast('.', ""), audioOnly)
    }

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    /**
     * MediaStore and FileProvider uris are used as they are. A `file://` uri (written by
     * older builds on Android 8–9) is turned into a FileProvider one, since a file uri may
     * not leave the app on Android 7+; if the file is gone there is nothing to open.
     */
    private fun toContentUri(context: Context, uriString: String?): Uri? {
        if (uriString.isNullOrBlank()) return null
        val uri = uriString.toUri()
        if (uri.scheme != "file") return uri
        val file = uri.path?.let(::File)?.takeIf { it.isFile } ?: return null
        return runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
    }

    private enum class Access { READABLE, MISSING, FORBIDDEN }

    /** A file in a picked folder whose folder cannot be reached: not gone, just away. */
    private fun folderAway(context: Context, uri: Uri): Boolean {
        if (!DocumentsContract.isDocumentUri(context, uri)) return false
        val tree = SaveFolder.treeOf(uri) ?: return false
        return !SaveFolder.isReachable(context, tree)
    }

    private fun access(context: Context, uri: Uri): Access =
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { Access.READABLE }
                ?: Access.MISSING
        } catch (_: FileNotFoundException) {
            Access.MISSING
        } catch (_: SecurityException) {
            Access.FORBIDDEN
        } catch (other: Exception) {
            // IllegalArgumentException for a uri no provider recognises, among others.
            Log.w(TAG, "cannot open saved file", other)
            Access.MISSING
        }

    private fun view(context: Context, uri: Uri, grant: Boolean): Result {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "video/*")
            if (grant) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            Result.OPENED
        } catch (_: ActivityNotFoundException) {
            Result.NO_APP
        } catch (_: SecurityException) {
            Result.NO_APP
        }
    }
}
