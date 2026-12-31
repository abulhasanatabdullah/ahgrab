package com.abdullah.snapgrab

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The order of the startup chores against the gate DownloadService waits on. A job that
 * gets past the gate before the reconciliation is done is settled to PAUSED while it runs.
 */
class StartupTasksTest {

    @Test
    fun `settles, then sweeps, then opens the gate, then schedules`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        StartupTasks.runInOrder(
            gate = gate,
            settle = { events += "settle, open=${gate.isCompleted}" },
            sweep = { events += "sweep, open=${gate.isCompleted}" },
            afterwards = { events += "schedule, open=${gate.isCompleted}" },
            report = { _, e -> throw e },
        )
        assertEquals(
            listOf("settle, open=false", "sweep, open=false", "schedule, open=true"),
            events,
        )
    }

    @Test
    fun `a job waiting on the gate is held until the sweep is done`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val settleMayFinish = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        // Both run on runBlocking's single thread, so every interleaving is explicit.
        val job = launch {
            gate.await()
            events += "job"
        }
        val chores = launch {
            StartupTasks.runInOrder(
                gate = gate,
                settle = {
                    settleMayFinish.await()
                    events += "settle"
                },
                sweep = { events += "sweep" },
                afterwards = { events += "schedule" },
                report = { _, e -> throw e },
            )
        }

        yield()
        assertTrue("nothing may run while the reconciliation is pending", events.isEmpty())
        assertTrue(job.isActive)

        settleMayFinish.complete(Unit)
        job.join()
        chores.join()
        assertEquals(listOf("settle", "sweep"), events.take(2))
        assertTrue(events.indexOf("job") > events.indexOf("sweep"))
    }

    @Test
    fun `a failing chore is reported, not thrown, and everything after it still runs`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val reported = mutableListOf<Throwable>()
        // Called directly, no runCatching: in the app this runs in a bare launch, where
        // anything thrown would crash the process.
        StartupTasks.runInOrder(
            gate = gate,
            settle = { error("database unavailable") },
            sweep = { events += "sweep" },
            afterwards = { events += "schedule" },
            report = { _, e -> reported += e },
        )
        assertTrue("a download must not wait forever", gate.isCompleted)
        assertFalse("the sweep depends on the reconciliation", "sweep" in events)
        assertTrue("the update checks are still scheduled", "schedule" in events)
        assertEquals(listOf("database unavailable"), reported.map { it.message })
    }

    @Test
    fun `a failure while scheduling is reported too`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val reported = mutableListOf<Throwable>()
        StartupTasks.runInOrder(
            gate = gate,
            settle = {},
            sweep = {},
            afterwards = { error("WorkManager unavailable") },
            report = { _, e -> reported += e },
        )
        assertTrue(gate.isCompleted)
        assertEquals(listOf("WorkManager unavailable"), reported.map { it.message })
    }
}
