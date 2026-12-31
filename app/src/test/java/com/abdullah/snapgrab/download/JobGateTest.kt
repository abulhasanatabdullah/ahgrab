package com.abdullah.snapgrab.download

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/** Admission order only, so plain JUnit; the jobs are deferreds standing in for transfers. */
class JobGateTest {

    private val limited = { _: Unit -> true }
    private val unlimited = { _: Unit -> false }
    private val neverStopped: suspend () -> Boolean = { false }

    /** Gives every launched coroutine a chance to reach the point where it waits. */
    private suspend fun settle() = repeat(20) { yield() }

    /**
     * The reported bug: with two slots, a running limited job plus a second limited one
     * waiting for the lane used to fill both, and an unlimited job could not start.
     */
    @Test
    fun `a limited job waiting for the lane does not hold a slot`() = runBlocking {
        val gate = JobGate(maxConcurrent = 2)
        val releaseFirst = CompletableDeferred<Unit>()
        val started = Collections.synchronizedList(mutableListOf<String>())

        val first = launch {
            gate.run(neverStopped, {}, limited) { started += "limited-1"; releaseFirst.await() }
        }
        settle()
        val second = launch {
            gate.run(neverStopped, {}, limited) { started += "limited-2" }
        }
        settle()
        val unlimitedJob = launch {
            gate.run(neverStopped, {}, unlimited) { started += "unlimited" }
        }

        withTimeout(2_000) { unlimitedJob.join() }
        assertEquals(listOf("limited-1", "unlimited"), started.toList())

        releaseFirst.complete(Unit)
        withTimeout(2_000) { first.join(); second.join() }
        assertEquals(listOf("limited-1", "unlimited", "limited-2"), started.toList())
    }

    @Test
    fun `limited jobs never run at the same time`() = runBlocking {
        val gate = JobGate(maxConcurrent = 3)
        var running = 0
        var most = 0
        val jobs = List(5) {
            launch {
                gate.run(neverStopped, {}, limited) {
                    running++
                    most = maxOf(most, running)
                    settle()
                    running--
                }
            }
        }
        withTimeout(2_000) { jobs.forEach { it.join() } }
        assertEquals(1, most)
    }

    @Test
    fun `no more than the slot count run at once`() = runBlocking {
        val gate = JobGate(maxConcurrent = 2)
        var running = 0
        var most = 0
        val jobs = List(6) {
            launch {
                gate.run(neverStopped, {}, unlimited) {
                    running++
                    most = maxOf(most, running)
                    settle()
                    running--
                }
            }
        }
        withTimeout(2_000) { jobs.forEach { it.join() } }
        assertEquals(2, most)
    }

    /** A cancel that lands during the lane wait has no process to kill; the gate must catch it. */
    @Test
    fun `stop is checked again once a limited job gets its slot back`() = runBlocking {
        val gate = JobGate(maxConcurrent = 3)
        val releaseFirst = CompletableDeferred<Unit>()
        var cancelled = false
        var stopChecks = 0
        var ran = false

        val first = launch { gate.run(neverStopped, {}, limited) { releaseFirst.await() } }
        settle()
        val second = launch {
            gate.run(
                stopped = { stopChecks++; cancelled },
                settings = {},
                isLimited = limited,
            ) { ran = true }
        }
        settle()
        assertEquals(1, stopChecks)

        cancelled = true
        releaseFirst.complete(Unit)
        withTimeout(2_000) { first.join(); second.join() }
        assertEquals(2, stopChecks)
        assertFalse(ran)
    }

    @Test
    fun `a stopped job never runs and leaves the lane free`() = runBlocking {
        val gate = JobGate(maxConcurrent = 1)
        var ran = false
        gate.run(stopped = { true }, settings = {}, isLimited = limited) { ran = true }
        assertFalse(ran)

        var next = false
        withTimeout(2_000) { gate.run(neverStopped, {}, limited) { next = true } }
        assertTrue(next)
    }

    /** Settings are read when the job starts, so a limit turned off during the wait applies. */
    @Test
    fun `settings are read again after the lane wait`() = runBlocking {
        val gate = JobGate(maxConcurrent = 3)
        val releaseFirst = CompletableDeferred<Unit>()
        var limitKib = 500

        val first = launch { gate.run(neverStopped, {}, limited) { releaseFirst.await() } }
        settle()
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            var seen = -1
            gate.run(neverStopped, { limitKib }, { it > 0 }) { seen = it }
            seen
        }
        settle()
        limitKib = 0
        releaseFirst.complete(Unit)
        val seen = withTimeout(2_000) { second.await() }
        first.join()
        assertEquals(0, seen)

        // The lane was handed back even though the job ended up unlimited.
        var next = false
        withTimeout(2_000) { gate.run(neverStopped, {}, limited) { next = true } }
        assertTrue(next)
    }

    @Test
    fun `a job cancelled while waiting for the lane releases nothing it does not hold`() = runBlocking {
        val gate = JobGate(maxConcurrent = 2)
        val releaseFirst = CompletableDeferred<Unit>()
        val first = launch { gate.run(neverStopped, {}, limited) { releaseFirst.await() } }
        settle()
        val waiting = launch { gate.run(neverStopped, {}, limited) {} }
        settle()
        waiting.cancel()
        waiting.join()

        releaseFirst.complete(Unit)
        first.join()
        var next = false
        withTimeout(2_000) { gate.run(neverStopped, {}, limited) { next = true } }
        assertTrue(next)
    }
}
