package com.abdullah.snapgrab.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * A blocked thread stands in for the yt-dlp process: it ends only when "killed".
 * Real threads, because what is under test is a coroutine meeting a blocking call.
 */
class KillableCallTest {

    private fun CountDownLatch.awaitOrFail() {
        if (!await(5, TimeUnit.SECONDS)) fail("timed out")
    }

    @Test
    fun `the call's result is returned`() = runBlocking {
        assertEquals("out", runKillable(kill = { throw AssertionError("killed") }) { "out" })
    }

    @Test
    fun `the call's own failure reaches the caller unchanged`() = runBlocking {
        val thrown = runCatching {
            runKillable(kill = { false }) { throw IllegalStateException("ERROR: private video") }
        }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException)
        assertEquals("ERROR: private video", thrown?.message)
    }

    @Test
    fun `cancelling kills the call and waits until it has stopped`() = runBlocking {
        val started = CountDownLatch(1)
        val process = CountDownLatch(1)
        val stopped = AtomicBoolean(false)
        val kills = AtomicInteger()

        val job = launch(Dispatchers.Default) {
            runKillable(kill = { kills.incrementAndGet(); process.countDown(); true }) {
                started.countDown()
                process.await()
                stopped.set(true)
            }
        }
        started.awaitOrFail()
        job.cancelAndJoin()

        assertEquals(1, kills.get())
        // Returning only after the call ended is what guarantees the engine lock is free.
        assertTrue(stopped.get())
    }

    /** A cancel that lands before the process is registered under its id finds nothing to kill. */
    @Test
    fun `a kill that finds nothing yet is tried again`() = runBlocking {
        val started = CountDownLatch(1)
        val process = CountDownLatch(1)
        val kills = AtomicInteger()

        val job = launch(Dispatchers.Default) {
            runKillable(
                kill = {
                    val registered = kills.incrementAndGet() >= 3
                    if (registered) process.countDown()
                    registered
                },
                retryMs = 1,
            ) {
                started.countDown()
                process.await()
            }
        }
        started.awaitOrFail()
        job.cancelAndJoin()

        assertEquals(3, kills.get())
    }

    /** One that lands after the process exited never succeeds; the loop must still end. */
    @Test
    fun `retrying stops once the call has ended by itself`() = runBlocking {
        val started = CountDownLatch(1)
        val process = CountDownLatch(1)
        val kills = AtomicInteger()

        val job = launch(Dispatchers.Default) {
            runKillable(
                kill = {
                    if (kills.incrementAndGet() == 2) process.countDown()
                    false
                },
                retryMs = 1,
            ) {
                started.countDown()
                process.await()
            }
        }
        started.awaitOrFail()
        job.cancelAndJoin()

        assertTrue(kills.get() >= 2)
    }

    @Test
    fun `resolve ids can never be mistaken for a download's row id`() {
        val id = YtDlp.newResolveId()
        assertTrue(id.startsWith(YtDlp.RESOLVE_ID_PREFIX))
        assertEquals(null, id.toLongOrNull())
        assertFalse(id == YtDlp.newResolveId())
    }
}
