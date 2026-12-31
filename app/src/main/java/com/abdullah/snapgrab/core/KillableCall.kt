package com.abdullah.snapgrab.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Runs a blocking call that only [kill] can stop, so that cancelling the coroutine
 * really stops it.
 *
 * Cancelling a coroutine does not interrupt a thread blocked in a subprocess: without
 * this, a closed picker would leave its yt-dlp process running to the end, holding the
 * engine's read lock all the while. On cancellation [kill] is called until it reports
 * success or [block] returns on its own — it can report failure when it lands before
 * the process has been registered under its id, or after it has already exited.
 *
 * Returns only once [block] has finished, cancelled or not, so a caller that has been
 * cancelled knows the process is gone and the engine lock is released.
 */
internal suspend fun <T> runKillable(
    kill: () -> Boolean,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    retryMs: Long = 50,
    block: () -> T,
): T = coroutineScope {
    // Wrapped, so a failure of the call reaches the caller as itself instead of
    // cancelling this scope first.
    val work = async(dispatcher) { runCatching(block) }
    val result = try {
        work.await()
    } catch (cancelled: CancellationException) {
        withContext(NonCancellable) {
            while (!work.isCompleted && !kill()) delay(retryMs)
        }
        throw cancelled
    }
    result.getOrThrow()
}
