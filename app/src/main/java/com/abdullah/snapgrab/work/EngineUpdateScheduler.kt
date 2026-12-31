package com.abdullah.snapgrab.work

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.abdullah.snapgrab.core.EnginePrefs
import kotlinx.coroutines.flow.Flow
import java.util.concurrent.TimeUnit

object EngineUpdateScheduler {

    private const val PERIODIC_WORK = "engine-update-periodic"
    private const val CATCH_UP_WORK = "engine-update-catch-up"

    /** Anything older than this is treated as "probably already broken". */
    private val STALE_AFTER_MS = TimeUnit.DAYS.toMillis(1)

    private val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .build()

    private val catchUpConstraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    /**
     * Safe to call on every app start: both requests are keyed by unique name with
     * a KEEP policy, so an already-scheduled job is never rebuilt or restarted.
     */
    fun schedule(context: Context) {
        val workManager = WorkManager.getInstance(context)

        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<EngineUpdateWorker>(1, TimeUnit.DAYS)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build(),
        )

        // The periodic job's first run can be up to a day out, and the yt-dlp baked
        // into the APK is already stale on the day it ships. So a fresh or dormant
        // install gets one catch-up run as soon as there is network.
        if (EnginePrefs.isStale(context, STALE_AFTER_MS)) {
            workManager.enqueueUniqueWork(
                CATCH_UP_WORK,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<EngineUpdateWorker>()
                    // Network only, not "battery not low" like the daily job: a stale
                    // engine fails the very first download, and ~3 MB is not worth
                    // holding that back on a phone at 14%.
                    .setConstraints(catchUpConstraints)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
                    .build(),
            )
        }
    }

    /** Used by the "Update now" button so the manual path shares the worker's logic. */
    fun updateNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            CATCH_UP_WORK,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<EngineUpdateWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .build(),
        )
    }

    /** Lets the UI show progress for whichever update run is currently in flight. */
    fun observeUpdates(context: Context): Flow<List<WorkInfo>> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(CATCH_UP_WORK)
}
