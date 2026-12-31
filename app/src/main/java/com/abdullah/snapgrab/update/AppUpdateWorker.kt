package com.abdullah.snapgrab.update

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.SnapGrabApp
import com.abdullah.snapgrab.core.AppLocale
import com.abdullah.snapgrab.core.SensitiveDataRedactor
import java.util.concurrent.TimeUnit

/**
 * Quietly looks for a newer APK and tells the user when one exists.
 *
 * It deliberately only *notifies*. Downloading hundreds of megabytes and launching a
 * package installer is not something to do behind someone's back — tapping the
 * notification opens the app, where the update is an explicit choice.
 */
class AppUpdateWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val outcome = UpdateChecker.check()
        val manifest = outcome.getOrElse {
            Log.w(TAG, "app update check failed: ${SensitiveDataRedactor.redact(it.message)}")
            return if (runAttemptCount < 3) Result.retry() else Result.failure()
        }

        // What the quality sheet and Home read too, so they offer the same update.
        UpdatePrompt.remember(applicationContext, manifest)
        if (manifest == null) return Result.success()

        // "Later" on any of the three holds the daily reminder back as well.
        val snoozedUntil = UpdatePrompt.snoozedUntil(applicationContext).value
        if (System.currentTimeMillis() < snoozedUntil) return Result.success()

        notify(manifest)
        return Result.success()
    }

    private fun notify(manifest: UpdateManifest) {
        val context = applicationContext
        // A tap starts the update itself; opening Home alone left people not knowing
        // what to do next.
        val open = UpdateNotice.startUpdatePendingIntent(context)

        // In the app's language even if the worker's context has fallen back to the phone's.
        val strings = AppLocale.resources(context)
        val notification = NotificationCompat.Builder(context, SnapGrabApp.CHANNEL_UPDATE)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(strings.getString(R.string.update_prompt_title))
            .setContentText(strings.getString(R.string.update_prompt_text))
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(0, strings.getString(R.string.update_prompt_action), open)
            .addAction(0, strings.getString(R.string.update_later), UpdateNotice.laterPendingIntent(context))
            .build()

        // Android 13+ lets the user refuse notifications. The update check still ran and
        // the Home screen still offers the update; there is just no notice to post.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.i(TAG, "update available, but notifications are not allowed")
            return
        }
        try {
            NotificationManagerCompat.from(context).notify(UpdateNotice.NOTIFICATION_ID, notification)
        } catch (revoked: SecurityException) {
            // Revoked between the check and the call.
            Log.w(TAG, "update notification suppressed", revoked)
        }
    }

    companion object {
        private const val TAG = "AppUpdateWorker"
        private const val WORK_NAME = "app-update-check"

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<AppUpdateWorker>(1, TimeUnit.DAYS)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .setRequiresBatteryNotLow(true)
                            .build()
                    )
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.HOURS)
                    .build(),
            )
        }
    }
}
