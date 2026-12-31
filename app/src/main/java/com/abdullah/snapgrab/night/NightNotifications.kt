package com.abdullah.snapgrab.night

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.DateFormat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.download.DownloadService
import com.abdullah.snapgrab.ui.MainActivity
import java.time.LocalTime
import java.time.ZoneId
import java.util.Date

/**
 * One quiet notification for the night: "started", then replaced by "finished" (or by
 * "waiting for a tap" when Android would not let the downloads start by themselves).
 * Its channel is low importance and every post is silent — this happens at 1 AM, and a
 * download finishing is not worth waking anyone for.
 */
object NightNotifications {

    const val CHANNEL = "night_downloads"
    private const val TAG = "night"
    private const val ID = 1
    private const val REQUEST_START = 7201
    private const val REQUEST_OPEN = 7202

    /** Night downloads started at the start time. */
    fun showStarted(context: Context, count: Int) = post(
        context,
        title = context.getString(R.string.night_notify_started_title),
        text = context.resources.getQuantityString(R.plurals.night_notify_started_text, count, count),
    )

    /**
     * The night is over for the downloads this run started: how many were saved, how many
     * failed and how many carry on next night.
     */
    fun showFinished(context: Context, saved: Int, failed: Int, waiting: Int) {
        val parts = buildList {
            if (saved > 0) add(context.resources.getQuantityString(R.plurals.night_notify_saved, saved, saved))
            if (failed > 0) add(context.resources.getQuantityString(R.plurals.night_notify_failed, failed, failed))
            if (waiting > 0) {
                add(
                    context.resources.getQuantityString(
                        R.plurals.night_notify_waiting, waiting, waiting,
                        time(context, NightPrefs.window(context).startMinute),
                    )
                )
            }
        }
        if (parts.isEmpty()) return
        post(
            context,
            title = context.getString(R.string.night_notify_finished_title),
            text = parts.joinToString(context.getString(R.string.night_notify_separator)),
        )
    }

    /**
     * The start alarm fired, but Android would not let the download service start from the
     * background (inexact alarm, battery optimisation on). Tapping this is a user action,
     * which may start it.
     */
    fun showReady(context: Context) {
        val start = PendingIntent.getForegroundService(
            context, REQUEST_START,
            DownloadService.nightStartIntent(context, announce = true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        post(
            context,
            title = context.getString(R.string.night_notify_ready_title),
            text = context.getString(R.string.night_notify_ready_text),
            tap = start,
        )
    }

    /**
     * Android 15+'s daily allowance for dataSync foreground services is used up, so the
     * night downloads cannot run until the app is opened again (which resets it). A tap
     * opens the app, whose start picks the waiting rows up during the night.
     */
    fun showLimited(context: Context) = post(
        context,
        title = context.getString(R.string.night_notify_limited_title),
        text = context.getString(R.string.night_notify_limited_text),
    )

    fun dismiss(context: Context) = NotificationManagerCompat.from(context).cancel(TAG, ID)

    private fun post(context: Context, title: String, text: String, tap: PendingIntent? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel(context)
        val open = tap ?: PendingIntent.getActivity(
            context, REQUEST_OPEN,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_night)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(TAG, ID, notification)
        } catch (revoked: SecurityException) {
            Log.w("NightNotifications", "night notification suppressed", revoked)
        }
    }

    /** Created on first use; creating an existing channel again changes nothing. */
    private fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_night), NotificationManager.IMPORTANCE_LOW)
        )
    }

    /** A minute of the day as the phone shows times: "1:00 AM", "01:00", or in Bengali digits. */
    fun time(context: Context, minute: Int): String {
        val local = LocalTime.of(minute / 60, minute % 60)
        val instant = local.atDate(java.time.LocalDate.now()).atZone(ZoneId.systemDefault()).toInstant()
        return DateFormat.getTimeFormat(context).format(Date.from(instant))
    }
}
