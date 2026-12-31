package com.abdullah.snapgrab.download

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.SnapGrabApp
import com.abdullah.snapgrab.ui.ACTION_OPEN_DOWNLOADS
import com.abdullah.snapgrab.ui.MainActivity

/**
 * The notifications [DownloadService] shows: its own foreground one, and one per row for
 * progress and outcome. [context] is the service itself, which the buttons' and the
 * open-the-file PendingIntents are created from.
 */
internal class DownloadNotifications(
    private val context: Context,
    private val sink: Sink = SystemSink(context),
) {

    /** Where notifications go: the system's manager, or a test's stand-in. */
    internal interface Sink {
        fun notify(tag: String, id: Int, notification: Notification)
        fun cancel(tag: String, id: Int)
    }

    private class SystemSink(context: Context) : Sink {
        private val manager by lazy { NotificationManagerCompat.from(context) }
        // Only reached through post(), which checks POST_NOTIFICATIONS first and
        // catches the SecurityException of a permission revoked in between.
        @SuppressLint("MissingPermission")
        override fun notify(tag: String, id: Int, notification: Notification) =
            manager.notify(tag, id, notification)
        override fun cancel(tag: String, id: Int) = manager.cancel(tag, id)
    }

    /** The foreground service's own notification, posted before anything else. */
    fun foreground(): Notification =
        NotificationCompat.Builder(context, SnapGrabApp.CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(context.getString(R.string.status_preparing))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openDownloads())
            .build()

    /** A tap on a download still under way opens the app on its Downloads tab. */
    private fun openDownloads(): PendingIntent =
        PendingIntent.getActivity(
            context, REQUEST_OPEN_DOWNLOADS,
            Intent(context, MainActivity::class.java)
                .setAction(ACTION_OPEN_DOWNLOADS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /**
     * A row's progress bar, with its Pause and Cancel buttons. An MP3 being made from a
     * saved video has nothing a pause could keep, so it shows Cancel alone ([canPause]).
     */
    fun showProgress(id: Long, title: String, percent: Int, status: String, canPause: Boolean = true) =
        post(DOWNLOAD_TAG, id, progress(id, title, percent, status, canPause))

    /**
     * A row's outcome. With [uri] (the saved file), a tap opens it. [silent] for a night
     * download: it still shows, without a sound in the middle of the night.
     */
    fun showDone(id: Long, title: String, message: String, uri: Uri?, silent: Boolean = false) {
        // The outcome is a notification of its own, never an update of the progress one.
        // Android sheds updates once an app posts more than about five a second, and a
        // playlist's parallel progress bars get there easily: the "done" update was
        // dropped and the row stayed at "Saving to gallery…" for good. A new
        // notification is never shed, and cancelling is never rate-limited.
        sink.cancel(DOWNLOAD_TAG, id.toInt())
        post(OUTCOME_TAG, id, completion(id, title, message, uri, silent))
    }

    /**
     * Takes away the outcome an earlier attempt left, as a Retry or Resume starts. Done
     * this early, the key is long gone by the time the new outcome is posted, so that
     * one is a new notification as well (see [showDone]).
     */
    fun clearOutcome(id: Long) = sink.cancel(OUTCOME_TAG, id.toInt())

    /** Takes a row's notifications away, as a pause or cancel does. */
    fun dismiss(id: Long) {
        sink.cancel(DOWNLOAD_TAG, id.toInt())
        sink.cancel(OUTCOME_TAG, id.toInt())
    }

    private fun completion(
        id: Long,
        title: String,
        message: String,
        uri: Uri?,
        silent: Boolean,
    ): Notification {
        val builder = NotificationCompat.Builder(context, SnapGrabApp.CHANNEL_DONE)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(silent)

        if (uri != null) {
            val open = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, context.contentResolver.getType(uri) ?: "video/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            builder.setContentIntent(
                PendingIntent.getActivity(
                    context, id.toInt(), open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            )
        } else {
            // Nothing saved (it failed): the Downloads tab is where Retry is.
            builder.setContentIntent(openDownloads())
        }
        return builder.build()
    }

    private fun progress(
        id: Long,
        title: String,
        percent: Int,
        status: String,
        canPause: Boolean,
    ): Notification {
        val builder = NotificationCompat.Builder(context, SnapGrabApp.CHANNEL_PROGRESS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(status)
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openDownloads())
        if (canPause) {
            builder.addAction(
                0, context.getString(R.string.action_pause),
                serviceAction(id, DownloadService.pauseIntent(context, id), 0),
            )
        }
        return builder
            .addAction(
                0, context.getString(R.string.action_cancel),
                serviceAction(id, DownloadService.cancelIntent(context, id), 1),
            )
            .build()
    }

    /**
     * Request codes are spread per row so two rows' buttons can never share a
     * PendingIntent and start acting on each other's download.
     */
    private fun serviceAction(id: Long, intent: Intent, slot: Int): PendingIntent =
        PendingIntent.getService(
            context, id.toInt() * 2 + slot, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun post(tag: String, id: Long, notification: Notification) {
        // POST_NOTIFICATIONS may have been denied on Android 13+; downloading should
        // still work, we just lose the progress UI. (The foreground notification is
        // exempt, so the service itself is unaffected.)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            sink.notify(tag, id.toInt(), notification)
        } catch (revoked: SecurityException) {
            // Revoked between the check and the call.
            Log.w(TAG, "notification $id suppressed", revoked)
        }
    }

    companion object {
        private const val TAG = "DownloadService"

        /** The foreground notification's id. It carries no tag. */
        const val FOREGROUND_ID = 1

        /**
         * The open-Downloads tap's request code. Negative, so it never meets a saved
         * file's open intent, whose request code is its row id.
         */
        private const val REQUEST_OPEN_DOWNLOADS = -1

        /**
         * Per-download notifications are keyed by (tag, row id). Row ids start at 1, so
         * without a tag row 1 shared an id with [FOREGROUND_ID] (and stopForeground took
         * its "saved" notification with it), and row 2 shared one with the app-update
         * notice. Notifications with different tags never replace each other.
         */
        const val DOWNLOAD_TAG = "download"

        /** A row's outcome, saved or failed. Kept apart from its progress: see [showDone]. */
        const val OUTCOME_TAG = "download-done"
    }
}
