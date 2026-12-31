package com.abdullah.snapgrab.ui

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import com.abdullah.snapgrab.data.DownloadRepository
import com.abdullah.snapgrab.data.SnapGrabDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * What a progress write costs the Downloads screen. The service writes each running job's
 * progress twice a second, and Room re-runs the whole-table query on every write, so the
 * list receives a fresh copy of every row each time. The screen stays cheap only if a card
 * whose row did not change is skipped.
 *
 * Counted with Compose's composition tracer: the compiler emits a trace event at the start
 * of a composable's body, after the skip check, so an event means the body actually ran.
 * The real screen runs against the real repository and Room (Robolectric's SQLite).
 */
@OptIn(InternalComposeTracingApi::class)
@RunWith(RobolectricTestRunner::class)
// Tall enough that every card is composed; a LazyColumn leaves off-screen items out.
@Config(sdk = [34], qualifiers = "w411dp-h2000dp")
class DownloadsRecompositionTest {

    private val bodies = ConcurrentHashMap<String, AtomicInteger>()

    private val counting = object : CompositionTracer {
        override fun isTraceInProgress() = true
        override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
            // "com.abdullah.snapgrab.ui.DownloadCard (DownloadsScreen.kt:252)" -> "DownloadCard"
            val name = info.substringBefore(" (").substringAfterLast('.')
            bodies.getOrPut(name) { AtomicInteger() }.incrementAndGet()
        }
        override fun traceEventEnd() = Unit
    }

    private val off = object : CompositionTracer {
        override fun isTraceInProgress() = false
        override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) = Unit
        override fun traceEventEnd() = Unit
    }

    private fun ran(name: String) = bodies[name]?.get() ?: 0

    @Before
    fun trace() = Composer.setTracer(counting)

    @After
    fun stopTracing() = Composer.setTracer(off)

    /**
     * Room delivers on its own threads and Compose recomposes on frames of the paused main
     * looper, so the main looper is pumped in real time until [done], then for a little
     * longer so that any late emission is counted too.
     */
    private fun pumpUntil(done: () -> Boolean) {
        val main = shadowOf(Looper.getMainLooper())
        val deadline = System.currentTimeMillis() + 5_000
        while (!done() && System.currentTimeMillis() < deadline) {
            main.idleFor(Duration.ofMillis(16))
            Thread.sleep(5)
        }
        assertTrue("timed out waiting for the screen", done())
        val settle = System.currentTimeMillis() + 500
        while (System.currentTimeMillis() < settle) {
            main.idleFor(Duration.ofMillis(16))
            Thread.sleep(5)
        }
    }

    @Test
    fun `a progress write recomposes only the card whose row changed`() {
        val app = RuntimeEnvironment.getApplication()
        val repository = DownloadRepository.get(app)
        val ids = runBlocking {
            (1..3).map { repository.create("https://example.test/$it", "Video $it", "b", false, "720p") }
                .onEach { repository.updateProgress(it, 10, "10%") }
        }

        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            SnapGrabTheme(darkTheme = false) {
                DownloadsScreen(PaddingValues(), onGoHome = {})
            }
        }
        pumpUntil { ran("DownloadCard") >= ids.size }

        // Room's own emissions, before distinctUntilChanged: proof that a write was seen.
        val roomEmissions = AtomicInteger()
        val watcher = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        SnapGrabDatabase.get(app).downloadDao().observeAll()
            .onEach { roomEmissions.incrementAndGet() }
            .launchIn(watcher)
        pumpUntil { roomEmissions.get() >= 1 }

        // One row's progress moves: the list is re-read and emitted, but only that card runs.
        bodies.clear()
        runBlocking { repository.updateProgress(ids[1], 55, "55%") }
        pumpUntil { ran("DownloadsScreen") >= 1 }
        val screen = ran("DownloadsScreen")
        val cards = ran("DownloadCard")
        println("progress write: DownloadsScreen ran $screen time(s), DownloadCard ran $cards of ${ids.size}")
        assertEquals(1, cards)

        // The same values written again: Room still re-runs the query and emits an equal
        // list, and nothing recomposes. Measured: this holds even without the repository's
        // distinctUntilChanged, because the collected State compares structurally and an
        // equal list does not invalidate it. What it cannot save is the query itself.
        bodies.clear()
        val before = roomEmissions.get()
        runBlocking { repository.updateProgress(ids[1], 55, "55%") }
        pumpUntil { roomEmissions.get() > before }
        watcher.cancel()
        println(
            "unchanged write: Room emitted ${roomEmissions.get() - before} time(s), " +
                "DownloadsScreen ran ${ran("DownloadsScreen")} time(s), DownloadCard ran ${ran("DownloadCard")}"
        )
        assertEquals(0, ran("DownloadsScreen"))
        assertEquals(0, ran("DownloadCard"))
    }
}
