package com.abdullah.snapgrab.core

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/**
 * Brings a stale engine up to date before it is used, so the first download after a fresh
 * install does not fail.
 *
 * The yt-dlp inside the APK is the one youtubedl-android bundles, already months old on
 * release day, and YouTube refuses it with HTTP 403. The background catch-up job
 * ([com.abdullah.snapgrab.work.EngineUpdateScheduler]) fixes that within minutes, but a
 * new user pastes a link straight away, and the job cannot swap the file while that
 * resolve or download is running. So when the engine has not been brought up to date for
 * [STALE_AFTER_MS] (never, on a fresh install), the first link resolve or download waits
 * for one update first, at most [WAIT_MS].
 *
 * The update runs in its own scope: if the wait runs out, or the caller is cancelled, the
 * update carries on and the caller goes ahead with the engine it has. A failed or offline
 * update costs one try per [RETRY_AFTER_MS], never a wait on every link.
 */
internal object EngineFreshness {

    private const val TAG = "EngineFreshness"

    /** The daily job keeps a used install far fresher than this. */
    val STALE_AFTER_MS: Long = TimeUnit.DAYS.toMillis(7)

    /** After a try that did not bring the engine up to date, links go ahead without waiting. */
    val RETRY_AFTER_MS: Long = TimeUnit.MINUTES.toMillis(10)

    /** The update is a GitHub API call and a ~3 MB download; on a slow line, stop waiting. */
    val WAIT_MS: Long = TimeUnit.SECONDS.toMillis(45)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var inFlight: Deferred<*>? = null

    /**
     * When this gate last started an update, in this process. Deliberately not
     * [EnginePrefs.lastAttemptAt]: the background catch-up job records an attempt the
     * moment the app starts, and going by that, the very first link would skip the wait
     * and run on the stale engine while the job's update is still downloading. Waiting
     * here instead queues behind that update ([EngineUpdater.update] is one at a time),
     * whose swap then goes through because nothing is running yet.
     */
    @Volatile
    private var lastOwnAttemptAt = 0L

    /**
     * Whether to update before use: the last successful check is older than
     * [STALE_AFTER_MS] (or never happened), and this gate has not tried in the last
     * [RETRY_AFTER_MS].
     */
    fun shouldRefresh(lastUpdateAt: Long, lastOwnAttemptAt: Long, now: Long): Boolean =
        now - lastUpdateAt > STALE_AFTER_MS && now - lastOwnAttemptAt > RETRY_AFTER_MS

    /**
     * Updates the engine first when it is stale, waiting at most [waitMs]. Returns whether
     * it waited. Never throws: a failed update leaves the old engine in place, which may
     * still work for most sites.
     */
    suspend fun refreshIfStale(
        context: Context,
        now: Long = System.currentTimeMillis(),
        waitMs: Long = WAIT_MS,
        update: suspend (Context) -> Unit = { EngineUpdater.update(it) },
    ): Boolean {
        val app = context.applicationContext
        val job = synchronized(this) {
            // A caller arriving while an update this gate started is still running waits
            // for that same one.
            inFlight?.takeIf { it.isActive }
                ?: if (!shouldRefresh(EnginePrefs.lastUpdateAt(app), lastOwnAttemptAt, now)) {
                    return false
                } else {
                    lastOwnAttemptAt = now
                    scope.async {
                        runCatching { update(app) }.onFailure { Log.w(TAG, "engine update failed", it) }
                    }.also { inFlight = it }
                }
        }
        Log.i(TAG, "engine is stale; updating it before use")
        val finished = withTimeoutOrNull(waitMs) { job.await() } != null
        if (!finished) Log.i(TAG, "engine update still running after ${waitMs} ms; going ahead")
        return true
    }

    /** Tests only: forget this process's attempt and any update in flight. */
    internal fun resetForTest() {
        synchronized(this) {
            inFlight = null
            lastOwnAttemptAt = 0L
        }
    }
}
