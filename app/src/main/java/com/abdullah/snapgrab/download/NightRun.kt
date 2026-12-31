package com.abdullah.snapgrab.download

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.abdullah.snapgrab.night.NightClock
import com.abdullah.snapgrab.night.NightNotifications
import com.abdullah.snapgrab.night.NightPrefs
import java.time.Duration

/**
 * The night downloads one [DownloadService] instance is running, for two things: a
 * partial wake lock while any of them runs, and one summary notification when the last
 * one is over.
 *
 * The wake lock is why a night download keeps going with the screen off. A foreground
 * service keeps the process alive and, in Doze, its network, but not the CPU: with the
 * screen off and nothing holding it awake, the phone suspends between packets and a
 * transfer crawls. It is held only for night downloads (a day download has the user
 * nearby), released with the last one, and bounded by a timeout in case something is
 * never released.
 */
internal class NightRun(private val context: Context) {

    private val ids = mutableSetOf<Long>()
    private var announced = false
    private var saved = 0
    private var failed = 0
    private var waiting = 0
    private var wakeLock: PowerManager.WakeLock? = null

    /** A night download has started (or is about to). */
    @Synchronized
    fun started(id: Long) {
        ids += id
        acquire()
    }

    /** This run started from the night's alarm, so it ends with a summary. */
    @Synchronized
    fun announce() {
        announced = true
    }

    @Synchronized
    fun outcome(saved: Boolean) {
        if (saved) this.saved++ else failed++
    }

    /** One was paused at the night's end, and carries on next night. */
    @Synchronized
    fun waiting() {
        waiting++
    }

    /** A job is over, however it ended. The last night one posts the summary. */
    @Synchronized
    fun ended(id: Long) {
        if (!ids.remove(id)) return
        if (ids.isNotEmpty()) return
        if (announced) NightNotifications.showFinished(context, saved, failed, waiting)
        reset()
    }

    /** Called when a start found nothing to run: an announced run with no jobs is no run. */
    @Synchronized
    fun forgetIfIdle() {
        if (ids.isEmpty()) reset()
    }

    /** The service is going; whatever was held goes with it. */
    @Synchronized
    fun release() {
        ids.clear()
        reset()
    }

    private fun reset() {
        announced = false
        saved = 0
        failed = 0
        waiting = 0
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun acquire() {
        if (wakeLock?.isHeld == true) return
        val power = context.getSystemService(PowerManager::class.java) ?: return
        val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
            setReferenceCounted(false)
        }
        try {
            lock.acquire(timeoutMs())
            wakeLock = lock
        } catch (refused: SecurityException) {
            Log.w(TAG, "no wake lock for the night downloads", refused)
        }
    }

    /** Until the night's end plus a margin; without an end, a fixed bound. */
    private fun timeoutMs(): Long {
        val now = NightClock.now()
        val untilEnd = NightPrefs.window(context).nextEnd(now)?.let { Duration.between(now, it).toMillis() }
        return (untilEnd ?: NO_END_TIMEOUT_MS) + MARGIN_MS
    }

    private companion object {
        const val TAG = "DownloadService"
        const val WAKE_LOCK_TAG = "SnapGrab:night"
        const val MARGIN_MS = 10 * 60 * 1000L
        const val NO_END_TIMEOUT_MS = 8 * 60 * 60 * 1000L
    }
}
