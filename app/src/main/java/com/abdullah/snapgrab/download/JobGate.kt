package com.abdullah.snapgrab.download

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Decides when a queued job may start: at most [maxConcurrent] at once, and jobs with a
 * speed limit one at a time, so the limit the user picked is the total, not three times it.
 *
 * A limited job never waits for the lane while holding a slot. If the lane is taken it
 * gives its slot back, waits for the lane, then queues for a slot again. Holding the slot
 * would let two waiting limited jobs fill every free slot while unlimited jobs behind
 * them could not start at all.
 *
 * Kept free of Android so the admission order can be tested on the JVM.
 */
internal class JobGate(maxConcurrent: Int) {

    private val slots = Semaphore(maxConcurrent)
    private val limitedLane = Mutex()

    /**
     * Runs [body] once the job is admitted, or not at all.
     *
     * Every time a slot is taken, and so before anything starts, [stopped] is asked
     * whether a cancel, pause or loss of Wi-Fi arrived while the job waited; it settles
     * the row itself and returns true when the job must not run. That includes the
     * second time round, after a wait for the lane that can be long. [settings] is then
     * read inside the slot, so a job starts with the settings current at its start, and
     * [isLimited] says whether those settings put it in the lane.
     */
    suspend fun <S> run(
        stopped: suspend () -> Boolean,
        settings: () -> S,
        isLimited: (S) -> Boolean,
        body: suspend (S) -> Unit,
    ) {
        var holdsLane = false
        try {
            while (true) {
                val admitted = slots.withPermit {
                    if (stopped()) return
                    val current = settings()
                    if (isLimited(current)) {
                        if (!holdsLane) holdsLane = limitedLane.tryLock()
                        // Lane busy: give the slot back before waiting for it.
                        if (!holdsLane) return@withPermit false
                    } else if (holdsLane) {
                        // The limit was turned off while this job waited for the lane.
                        limitedLane.unlock()
                        holdsLane = false
                    }
                    body(current)
                    true
                }
                if (admitted) return
                limitedLane.lock()
                holdsLane = true
            }
        } finally {
            if (holdsLane) limitedLane.unlock()
        }
    }
}
