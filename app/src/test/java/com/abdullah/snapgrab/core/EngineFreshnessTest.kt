package com.abdullah.snapgrab.core

import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Updating a stale engine before the first resolve or download uses it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EngineFreshnessTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val calls = AtomicInteger()

    @Before
    @After
    fun reset() {
        EngineFreshness.resetForTest()
        context.getSharedPreferences("engine_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        calls.set(0)
    }

    private fun refresh(waitMs: Long = 5_000, update: suspend (Context) -> Unit = { calls.incrementAndGet() }) =
        runBlocking { EngineFreshness.refreshIfStale(context, waitMs = waitMs, update = update) }

    @Test
    fun `a fresh install updates before its first use`() {
        assertTrue("it waited for an update", refresh())
        assertEquals(1, calls.get())
    }

    @Test
    fun `an engine checked recently is used as it is`() {
        EnginePrefs.recordSuccess(context, "2026.10.26")

        assertFalse(refresh())
        assertEquals(0, calls.get())
    }

    @Test
    fun `an engine not checked for over a week is updated first`() {
        val eightDaysAgo = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(8)
        context.getSharedPreferences("engine_prefs", Context.MODE_PRIVATE).edit()
            .putLong("last_update_at", eightDaysAgo).commit()

        assertTrue(refresh())
        assertEquals(1, calls.get())
    }

    @Test
    fun `the background job's attempt does not make the first link skip the wait`() {
        // What the catch-up job writes the moment the app starts, before its update lands.
        EnginePrefs.recordAttempt(context)

        assertTrue(refresh())
        assertEquals(1, calls.get())
    }

    @Test
    fun `a failed update never throws, and is not retried on every link`() {
        assertTrue(refresh { calls.incrementAndGet(); error("offline") })
        assertFalse("no second wait within the retry window", refresh())
        assertEquals(1, calls.get())
    }

    @Test
    fun `a slow update stops holding the link up, and carries on by itself`() {
        val release = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()

        val started = System.nanoTime()
        assertTrue(refresh(waitMs = 200) { release.await(); finished.complete(Unit) })
        assertTrue("gave up waiting near the limit", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) < 3_000)

        release.complete(Unit)
        runBlocking { finished.await() }
    }

    @Test
    fun `two links at once share one update`() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val update: suspend (Context) -> Unit = { calls.incrementAndGet(); release.await() }

        val first = async { EngineFreshness.refreshIfStale(context, waitMs = 5_000, update = update) }
        delay(100)
        val second = async { EngineFreshness.refreshIfStale(context, waitMs = 5_000, update = update) }
        delay(100)
        release.complete(Unit)

        assertTrue(first.await())
        assertTrue("the second waited for the same update", second.await())
        assertEquals(1, calls.get())
    }

    @Test
    fun `stale means not checked for a week and not tried in the last ten minutes`() {
        val now = TimeUnit.DAYS.toMillis(30)
        val day = TimeUnit.DAYS.toMillis(1)
        val minute = TimeUnit.MINUTES.toMillis(1)

        assertTrue(EngineFreshness.shouldRefresh(lastUpdateAt = 0, lastOwnAttemptAt = 0, now = now))
        assertTrue(EngineFreshness.shouldRefresh(now - 8 * day, now - 11 * minute, now))
        assertFalse(EngineFreshness.shouldRefresh(now - 6 * day, 0, now))
        assertFalse(EngineFreshness.shouldRefresh(now - 8 * day, now - 9 * minute, now))
    }
}
