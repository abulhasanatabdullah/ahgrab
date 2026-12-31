package com.abdullah.snapgrab.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The state changes on their own, so plain JUnit; the service's use of them is in DownloadService*Test. */
class JobRegistryTest {

    private val registry = JobRegistry()

    @Test
    fun `a claimed job is queued, then running once admitted, then forgotten`() {
        assertTrue(registry.claim(1))
        assertEquals(JobState.Queued(), registry.state(1))
        assertFalse("claimed twice", registry.claim(1))

        registry.admit(1)
        assertEquals(JobState.Running(), registry.state(1))
        assertEquals(listOf(1L), registry.activeIds())

        registry.finish(1)
        assertNull(registry.state(1))
        assertTrue(registry.isIdle())
    }

    @Test
    fun `cancel outranks a pause whichever came first`() {
        registry.claim(1)
        registry.requestStop(1, StopReason.Pause)
        registry.requestStop(1, StopReason.Cancel)
        assertEquals(StopReason.Cancel, registry.stopReason(1))

        registry.claim(2)
        registry.requestStop(2, StopReason.Cancel)
        registry.requestStop(2, StopReason.Pause)
        assertEquals(StopReason.Cancel, registry.stopReason(2))
    }

    @Test
    fun `the time limit unwinds as a pause`() {
        registry.claim(1)
        registry.requestStop(1, StopReason.TimeLimit)
        assertEquals(StopReason.Pause, registry.stopReason(1))
    }

    @Test
    fun `Wi-Fi pauses only a job nothing else has stopped`() {
        registry.claim(1)
        registry.claim(2)
        registry.requestStop(2, StopReason.Pause)

        assertTrue(registry.pauseForNetwork(1))
        assertFalse("a user pause would become a Wi-Fi wait", registry.pauseForNetwork(2))
        assertFalse("not active", registry.pauseForNetwork(3))
        assertNull(registry.state(3))

        assertEquals(StopReason.Network, registry.stopReason(1))
        assertEquals(StopReason.Pause, registry.stopReason(2))
        // A later Pause keeps it a Wi-Fi wait; a Cancel still wins.
        registry.requestStop(1, StopReason.Pause)
        assertEquals(StopReason.Network, registry.stopReason(1))
        registry.requestStop(1, StopReason.Cancel)
        assertEquals(StopReason.Cancel, registry.stopReason(1))
    }

    @Test
    fun `the night's end pauses only a job nothing else has stopped`() {
        registry.claim(1)
        registry.claim(2)
        registry.requestStop(2, StopReason.Pause)

        assertTrue(registry.pauseForNight(1))
        assertFalse("a user pause would carry on next night", registry.pauseForNight(2))
        assertFalse("not active", registry.pauseForNight(3))
        assertNull(registry.state(3))

        assertEquals(StopReason.Night, registry.stopReason(1))
        assertTrue(registry.stops(1).forNight)
        assertEquals(StopReason.Pause, registry.stopReason(2))
        registry.requestStop(1, StopReason.Cancel)
        assertEquals(StopReason.Cancel, registry.stopReason(1))
    }

    @Test
    fun `a night job held back before it starts is marked, not stopped`() {
        registry.claim(1)
        registry.markForNight(1)
        assertTrue(registry.stops(1).forNight)
        assertNull(registry.stopReason(1))
        assertFalse(registry.isStopping(1))
    }

    @Test
    fun `a stop on an idle row is settling until written, and is no job`() {
        registry.requestStop(1, StopReason.Cancel)
        assertEquals(JobState.Settling(Stops(cancel = true)), registry.state(1))
        assertFalse(registry.isActive(1))
        assertTrue("a settling write is not a job; the busy count covers it", registry.isIdle())

        registry.settled(1, StopReason.Cancel)
        assertNull(registry.state(1))
    }

    /** A stale flag would kill the row's next resume the instant it started. */
    @Test
    fun `a claim starts clean, dropping every earlier stop`() {
        registry.requestStop(1, StopReason.Cancel)
        registry.requestStop(1, StopReason.Pause)
        assertTrue(registry.claim(1))
        assertNull(registry.stopReason(1))
    }

    /** A Download's row id is new, but a stop that reached it while the row was made must hold. */
    @Test
    fun `an accepted download keeps a stop that arrived while its row was created`() {
        registry.requestStop(1, StopReason.Cancel)
        registry.accept(1)
        assertEquals(JobState.Queued(Stops(cancel = true)), registry.state(1))
        assertTrue(registry.isActive(1))
    }

    /** The idle write's own flag only, as the separate sets did before. */
    @Test
    fun `settling takes back only its own stop`() {
        registry.claim(1)
        registry.requestStop(1, StopReason.Pause)
        registry.requestStop(1, StopReason.Cancel)
        registry.settled(1, StopReason.Cancel)
        assertEquals(StopReason.Pause, registry.stopReason(1))

        registry.claim(2)
        registry.pauseForNetwork(2)
        registry.settled(2, StopReason.Pause)
        assertEquals(Stops(forWifi = true), registry.stops(2))
        assertNull("a Wi-Fi mark alone stops nothing", registry.stopReason(2))
        assertTrue(registry.isActive(2))
    }

    @Test
    fun `an abandoned claim keeps any stop that reached it`() {
        registry.claim(1)
        registry.abandon(1)
        assertNull(registry.state(1))

        registry.claim(2)
        registry.requestStop(2, StopReason.Pause)
        registry.abandon(2)
        assertEquals(JobState.Settling(Stops(pause = true)), registry.state(2))
        assertTrue(registry.isIdle())
    }

    @Test
    fun `a job about to start off Wi-Fi is marked, not otherwise stopped`() {
        registry.claim(1)
        registry.markForWifi(1)
        assertTrue(registry.stops(1).forWifi)
        assertNull(registry.stopReason(1))
    }

    @Test
    fun `work in hand keeps the registry busy`() {
        registry.beginWork()
        assertFalse(registry.isIdle())
        registry.endWork()
        assertTrue(registry.isIdle())

        registry.claim(1)
        assertFalse("an active job", registry.isIdle())
    }

    @Test
    fun `progress is reported at most twice a second, always at 100, never while stopping`() {
        registry.claim(1)
        assertTrue(registry.progressDue(1, now = 1_000, percent = 10))
        assertFalse(registry.progressDue(1, now = 1_200, percent = 20))
        assertTrue(registry.progressDue(1, now = 1_200, percent = 100))
        assertTrue(registry.progressDue(1, now = 1_800, percent = 30))

        registry.requestStop(1, StopReason.Pause)
        assertFalse(registry.progressDue(1, now = 5_000, percent = 40))

        // A finished job's throttle goes with it.
        registry.finish(1)
        registry.claim(1)
        assertTrue(registry.progressDue(1, now = 5_100, percent = 0))
    }
}
