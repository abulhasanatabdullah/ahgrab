package com.abdullah.snapgrab.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.abdullah.snapgrab.core.EngineUpdater

/**
 * Pulls the newest yt-dlp in the background.
 *
 * Sites change their players constantly, so a frozen extractor starts returning
 * "HTTP 403" within weeks of shipping. This job is what keeps an install alive
 * without the user ever knowing the engine exists. Only releases signed by yt-dlp's
 * own key are installed — see [EngineUpdater].
 */
class EngineUpdateWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result =
        EngineUpdater.update(applicationContext).fold(
            onSuccess = { outcome ->
                when (outcome) {
                    is EngineUpdater.Outcome.Updated -> {
                        Log.i(TAG, "engine updated to ${outcome.version}")
                        Result.success()
                    }

                    is EngineUpdater.Outcome.AlreadyCurrent -> Result.success()

                    // A download or a link resolve was running. Nothing was touched, so
                    // simply come back after the backoff.
                    EngineUpdater.Outcome.Busy -> {
                        Log.i(TAG, "engine busy (a download or link resolve is running); retrying later")
                        Result.retry()
                    }
                }
            },
            onFailure = { error ->
                Log.w(TAG, "engine update failed: ${EngineUpdater.describeFailure(error)}")
                retryOrFail()
            },
        )

    /**
     * A failed update is not an emergency — the previously working yt-dlp is still
     * installed. Retry a few times with backoff, then wait for the next daily run
     * instead of hammering the network.
     */
    private fun retryOrFail(): Result =
        if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()

    private companion object {
        const val TAG = "EngineUpdateWorker"
        const val MAX_ATTEMPTS = 3
    }
}
