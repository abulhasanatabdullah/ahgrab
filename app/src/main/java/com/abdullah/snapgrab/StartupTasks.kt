package com.abdullah.snapgrab

import android.content.Context
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.abdullah.snapgrab.core.LegacyAria2c
import com.abdullah.snapgrab.core.SaveFolder
import com.abdullah.snapgrab.data.DownloadRepository
import com.abdullah.snapgrab.download.DownloadService
import com.abdullah.snapgrab.night.NightAlarms
import com.abdullah.snapgrab.update.AppUpdateWorker
import com.abdullah.snapgrab.work.EngineUpdateScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The startup chores, and the gate that keeps downloads out of their way.
 *
 * Settling stranded rows to PAUSED and sweeping orphaned work directories both assume no
 * job is running — true of the *process* at startup, but not of the app: the UI shares
 * the process, and the share sheet can be tapped before anything has resolved. A job
 * created in that window would be settled to PAUSED while it ran (after which the
 * progress guard drops every update), or have its work directory swept from under it.
 * So [DownloadService] awaits [await] before it creates, resumes or runs any job.
 */
object StartupTasks {

    private val started = AtomicBoolean(false)

    @Volatile
    private var settled = CompletableDeferred<Unit>()

    /** Called once, from [SnapGrabApp.onCreate]. Later calls do nothing. */
    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        val gate = settled
        // Everything here touches the database, SharedPreferences or WorkManager's own
        // database, so keep it off the startup path.
        CoroutineScope(Dispatchers.IO).launch {
            val repository = DownloadRepository.get(app)
            runInOrder(
                gate = gate,
                // A download killed with the process leaves its row stuck in RUNNING,
                // which would show as a progress bar that never moves. These settle to
                // PAUSED rather than failed: the half-written file is still on disk, so
                // this is a download waiting to be resumed, not one that went wrong.
                settle = {
                    repository.reconcileStranded(app.getString(R.string.status_paused_interrupted))
                },
                // Afterwards, so the rows just settled above count as worth keeping.
                // Only directories with no resumable row behind them are deleted.
                sweep = {
                    DownloadService.clearOrphanedWork(app, repository.idsWithPartialFiles().toSet())
                    // Before the gate opens, so no job is copying into a picked folder:
                    // half-written copies a killed process left there go, and so does
                    // the grant on any old folder nothing in the list points into.
                    SaveFolder.sweepPartials(app)
                    SaveFolder.releaseUnused(app, repository.savedUris())
                },
                // Nothing here cares about running jobs, so it goes after the gate opens
                // instead of making a waiting download sit through it. The aria2c
                // clean-up (files older versions unpacked) is last and never throws, so
                // it cannot keep the update checks from being scheduled.
                afterwards = {
                    EngineUpdateScheduler.schedule(app)
                    AppUpdateWorker.schedule(app)
                    LegacyAria2c.removeLeftovers(app)
                    // A force stop drops the night alarms, and so does anything the
                    // reschedule receiver missed; this is the next chance to set them.
                    NightAlarms.onProcessStart(app)
                },
                report = { message, error -> Log.e(TAG, message, error) },
            )
        }
    }

    /** Returns once the startup chores that assume nothing is running are done. */
    suspend fun await() = settled.await()

    /**
     * Swaps in a closed gate, so a test can hold the service's jobs at [await]. The test
     * must complete it afterwards: the gate is process-wide.
     */
    @VisibleForTesting
    internal fun closeGateForTest(): CompletableDeferred<Unit> =
        CompletableDeferred<Unit>().also { settled = it }

    /**
     * [settle], then [sweep], then opens [gate], then [afterwards].
     *
     * A failing chore is handed to [report] and the rest carries on: the gate opens (a
     * download that waits forever is worse than one that skipped a cleanup) and
     * [afterwards] still schedules the update checks. Nothing is rethrown — this runs in
     * a bare launch at startup, where an exception would take the whole app down. A
     * failed [settle] skips [sweep], whose idea of what is worth keeping depends on it.
     */
    internal suspend fun runInOrder(
        gate: CompletableDeferred<Unit>,
        settle: suspend () -> Unit,
        sweep: suspend () -> Unit,
        afterwards: suspend () -> Unit,
        report: (String, Throwable) -> Unit,
    ) {
        try {
            settle()
            sweep()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report("startup cleanup failed", e)
        } finally {
            gate.complete(Unit)
        }
        try {
            afterwards()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            report("scheduling the update checks failed", e)
        }
    }

    private const val TAG = "StartupTasks"
}
