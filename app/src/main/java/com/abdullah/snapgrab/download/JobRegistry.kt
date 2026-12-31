package com.abdullah.snapgrab.download

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Why a job was told to stop. */
internal enum class StopReason {
    /** The user's Pause. Keeps the partial file. */
    Pause,

    /** The user's Cancel. Throws the partial file away, and outranks every pause. */
    Cancel,

    /** Wi-Fi-only, and the phone is not on Wi-Fi. A pause recorded as waiting for Wi-Fi. */
    Network,

    /**
     * The foreground time limit. Unwinds like a pause; which message the row gets comes
     * from [JobRegistry.timeLimitReached], not from here, because a job can also be caught
     * by the limit without ever having been flagged (its row was still being created).
     */
    TimeLimit,

    /**
     * The night pack's end time came while a night download ran. A pause that keeps the
     * row listed as a night row ([com.abdullah.snapgrab.night.NightPrefs]), so it carries
     * on by itself the next night.
     */
    Night,
}

/**
 * The stops asked of one id, kept exactly as they were asked: a later "that stop is
 * written now" ([JobRegistry.settled]) takes back only its own part.
 *
 * [pause] is shared by [StopReason.Pause], [StopReason.TimeLimit], [StopReason.Network]
 * and [StopReason.Night]; [forWifi] only says that a pause was for Wi-Fi, and [forNight]
 * that it was for the end of the night.
 */
internal data class Stops(
    val pause: Boolean = false,
    val cancel: Boolean = false,
    val forWifi: Boolean = false,
    val forNight: Boolean = false,
) {
    /** True when the job must not carry on. [forWifi] or [forNight] alone stops nothing. */
    val any: Boolean get() = pause || cancel

    /** How a stopped job unwinds: cancel beats any pause. Null when it is not stopping. */
    val reason: StopReason?
        get() = when {
            cancel -> StopReason.Cancel
            pause && forNight -> StopReason.Night
            pause && forWifi -> StopReason.Network
            pause -> StopReason.Pause
            else -> null
        }

    fun with(reason: StopReason): Stops = when (reason) {
        StopReason.Pause, StopReason.TimeLimit -> copy(pause = true)
        StopReason.Cancel -> copy(cancel = true)
        StopReason.Network -> copy(pause = true, forWifi = true)
        StopReason.Night -> copy(pause = true, forNight = true)
    }

    /** Takes back what a [StopReason.Pause] or [StopReason.Cancel] on an idle row put here. */
    fun without(reason: StopReason): Stops = when (reason) {
        StopReason.Pause -> copy(pause = false)
        StopReason.Cancel -> copy(cancel = false)
        StopReason.Network, StopReason.TimeLimit, StopReason.Night ->
            throw IllegalArgumentException("$reason is never settled on an idle row")
    }

    companion object {
        val NONE = Stops()
    }
}

/** Where one row id stands, as far as this service instance knows. */
internal sealed interface JobState {

    /** Every stop asked of this id and not yet taken back. */
    val stops: Stops

    /** Accepted and not over: the job owns the row id. */
    val isActive: Boolean get() = this !is Settling

    /** Waiting for the startup gate, a slot or the speed-limited lane. */
    data class Queued(override val stops: Stops = Stops.NONE) : JobState

    /** Admitted: holds a slot, and yt-dlp may be running under the row id. */
    data class Running(override val stops: Stops = Stops.NONE) : JobState

    /**
     * Not a job. A Pause or Cancel for a row with nothing running, while that is being
     * written. It is recorded here only so that a job accepted for the id in the meantime
     * still meets the stop; once written, [JobRegistry.settled] takes it back again.
     */
    data class Settling(override val stops: Stops) : JobState
}

/**
 * Every job's state, for one [DownloadService] instance, and every change to it.
 *
 * Each change to one id is atomic. What is deliberately *not* here is the decision to
 * stop the service: that runs on the main thread ([DownloadService.stopIfIdle]), which
 * only reads [isIdle].
 *
 * Per instance, not static, for the same reason as the service's scope: the busy count
 * is decremented in coroutines that the scope's cancellation can skip, and a leak must
 * not reach the next instance.
 */
internal class JobRegistry {

    private val jobs = ConcurrentHashMap<Long, JobState>()
    private val lastProgressAt = ConcurrentHashMap<Long, Long>()

    /**
     * Requests accepted and not yet done that are not (or not yet) a job: a row being
     * created, a stop being written, a request being parked.
     */
    private val busy = AtomicInteger(0)

    /**
     * The foreground time limit has been reached, or the foreground was refused. While
     * set, nothing new is started: requests are parked as PAUSED instead.
     */
    @Volatile
    var timeLimitReached = false

    // ---- jobs ----

    /**
     * A Download whose row was just created. A stop that reached the id while the row was
     * being created ([JobState.Settling]) stays with it, and the job meets it before it
     * starts.
     */
    fun accept(id: Long) {
        jobs.compute(id) { _, state ->
            when (state) {
                null -> JobState.Queued()
                is JobState.Settling -> JobState.Queued(state.stops)
                else -> state
            }
        }
    }

    /**
     * A Resume or Retry for a row that may not run already. False when it does. A row
     * that was cancelled or paused before runs again from a clean slate: every earlier
     * stop is dropped, or it would kill this run the instant it started.
     */
    fun claim(id: Long): Boolean {
        var claimed = false
        jobs.compute(id) { _, state ->
            if (state != null && state.isActive) {
                state
            } else {
                claimed = true
                JobState.Queued()
            }
        }
        return claimed
    }

    /** A claimed row turned out not to exist. Its stops stay recorded, as before. */
    fun abandon(id: Long) {
        jobs.computeIfPresent(id) { _, state ->
            when {
                !state.isActive -> state
                state.stops == Stops.NONE -> null
                else -> JobState.Settling(state.stops)
            }
        }
    }

    /** The job got its slot and is about to run. */
    fun admit(id: Long) {
        jobs.computeIfPresent(id) { _, state ->
            if (state is JobState.Queued) JobState.Running(state.stops) else state
        }
    }

    /** The job is over, however it ended: everything about the id is forgotten. */
    fun finish(id: Long) {
        jobs.remove(id)
        lastProgressAt.remove(id)
    }

    fun state(id: Long): JobState? = jobs[id]

    fun isActive(id: Long): Boolean = jobs[id]?.isActive == true

    fun activeIds(): List<Long> = jobs.entries.filter { it.value.isActive }.map { it.key }

    // ---- stops ----

    /**
     * Records a stop. On an active job it is what the job's unwind (or its check before
     * starting) reads; on an id with nothing running it is a [JobState.Settling] until the
     * caller has written the row and calls [settled].
     */
    fun requestStop(id: Long, reason: StopReason) {
        jobs.compute(id) { _, state ->
            when (state) {
                null -> JobState.Settling(Stops.NONE.with(reason))
                is JobState.Queued -> JobState.Queued(state.stops.with(reason))
                is JobState.Running -> JobState.Running(state.stops.with(reason))
                is JobState.Settling -> JobState.Settling(state.stops.with(reason))
            }
        }
    }

    /**
     * Wi-Fi went: pauses an active job that nothing else has stopped yet. False, and
     * nothing recorded, for one already stopping — a job the user paused stays the
     * user's pause, and is not resumed when Wi-Fi comes back.
     */
    fun pauseForNetwork(id: Long): Boolean {
        var paused = false
        jobs.computeIfPresent(id) { _, state ->
            if (!state.isActive || state.stops.any) {
                state
            } else {
                paused = true
                withStops(state, state.stops.with(StopReason.Network))
            }
        }
        return paused
    }

    /**
     * The night is over: pauses an active job that nothing else has stopped, as
     * [pauseForNetwork] does. A job the user paused stays the user's pause, and is not
     * picked up again the next night.
     */
    fun pauseForNight(id: Long): Boolean {
        var paused = false
        jobs.computeIfPresent(id) { _, state ->
            if (!state.isActive || state.stops.any) {
                state
            } else {
                paused = true
                withStops(state, state.stops.with(StopReason.Night))
            }
        }
        return paused
    }

    /** A night job about to start outside the night: it waits for the next one instead. */
    fun markForNight(id: Long) {
        jobs.computeIfPresent(id) { _, state -> withStops(state, state.stops.copy(forNight = true)) }
    }

    /** A job about to start off Wi-Fi: it is paused as waiting for Wi-Fi instead. */
    fun markForWifi(id: Long) {
        jobs.computeIfPresent(id) { _, state -> withStops(state, state.stops.copy(forWifi = true)) }
    }

    /** The row a [requestStop] on an idle id was for has been written; take the stop back. */
    fun settled(id: Long, reason: StopReason) {
        jobs.computeIfPresent(id) { _, state ->
            val stops = state.stops.without(reason)
            if (state is JobState.Settling && stops == Stops.NONE) null else withStops(state, stops)
        }
    }

    fun stops(id: Long): Stops = jobs[id]?.stops ?: Stops.NONE

    /** Null when the job is not stopping. */
    fun stopReason(id: Long): StopReason? = stops(id).reason

    fun isStopping(id: Long): Boolean = stops(id).any

    private fun withStops(state: JobState, stops: Stops): JobState = when (state) {
        is JobState.Queued -> state.copy(stops = stops)
        is JobState.Running -> state.copy(stops = stops)
        is JobState.Settling -> state.copy(stops = stops)
    }

    // ---- progress ----

    /**
     * yt-dlp emits progress several times a second; the notification and the database
     * need a couple of updates a second. True when this one is worth reporting, which
     * also counts it as the last one reported. A stopping job's lines are never reported:
     * they describe a job on its way down.
     */
    fun progressDue(id: Long, now: Long, percent: Int): Boolean {
        val last = lastProgressAt[id] ?: 0L
        if (now - last < PROGRESS_INTERVAL_MS && percent < 100) return false
        if (isStopping(id)) return false
        lastProgressAt[id] = now
        return true
    }

    // ---- work in hand ----

    /** Counted synchronously, before any stop check can run; [endWork] in a `finally`. */
    fun beginWork() {
        busy.incrementAndGet()
    }

    fun endWork() {
        busy.decrementAndGet()
    }

    fun isBusy(): Boolean = busy.get() != 0

    /** Nothing active and nothing in hand. Only the main thread acts on this. */
    fun isIdle(): Boolean = !isBusy() && jobs.values.none { it.isActive }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 500L
    }
}
