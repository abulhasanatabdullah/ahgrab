package com.abdullah.snapgrab.download

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Looper
import androidx.room.Room
import com.abdullah.snapgrab.core.SaveOutcome
import com.abdullah.snapgrab.core.SavedIn
import com.abdullah.snapgrab.data.DownloadEntity
import com.abdullah.snapgrab.data.DownloadRepository
import com.abdullah.snapgrab.data.DownloadStatus
import com.abdullah.snapgrab.data.SnapGrabDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * One [DownloadService] under Robolectric's ServiceController, with yt-dlp replaced by a
 * [FakeEngine], the gallery by a [FakePublisher] and the database by an in-memory Room
 * whose writes can be held ([dbExecutor]).
 *
 * The service's coroutines run on real threads; its stop check is posted to the main
 * looper, which only the test thread runs, so every wait here idles that looper.
 *
 * What Robolectric cannot show: it has no ActivityManager, so `stopSelfResult` always
 * succeeds and a stop never destroys the service by itself. [awaitStop] destroys it right
 * after a stop, as the system would.
 *
 * An exception nothing catches in the service's coroutines would crash the app on a
 * phone. Here it would only be printed by a worker thread, so the harness collects every
 * uncaught exception and [close] fails the test with it.
 */
internal class ServiceHarness {

    private val uncaught = CopyOnWriteArrayList<Throwable>()
    private val previousHandler = Thread.getDefaultUncaughtExceptionHandler()

    init {
        Thread.setDefaultUncaughtExceptionHandler { _, error -> uncaught += error }
    }

    val app = RuntimeEnvironment.getApplication()

    init {
        // The gallery entries FakePublisher hands back live here, so the "open the file"
        // intent can ask for their type, as it does on a phone.
        Robolectric.setupContentProvider(FakeMediaProvider::class.java, "media")
    }

    val dbExecutor = HoldableExecutor()
    private val db = Room.inMemoryDatabaseBuilder(app, SnapGrabDatabase::class.java)
        .setQueryExecutor(dbExecutor)
        .setTransactionExecutor(dbExecutor)
        .build()
    val repository = DownloadRepository(app, db.downloadDao())
    val engine = FakeEngine()
    val converter = FakeConverter()
    val publisher = FakePublisher()

    private val controller = Robolectric.buildService(DownloadService::class.java)
    val service: DownloadService get() = controller.get()
    val shadow get() = shadowOf(service)

    var lastStartId = 0
        private set
    private var destroyed = false

    private val connectivity = app.getSystemService(ConnectivityManager::class.java)

    fun create(): ServiceHarness {
        service.engine = engine
        service.converter = converter
        service.publisher = publisher
        service.repository = repository
        service.networkSettleMs = 0
        controller.create()
        return this
    }

    // ---- intents, built by the public helpers and delivered by hand ----

    private fun send(helper: () -> Unit) {
        helper()
        val intent: Intent = shadowOf(app).nextStartedService
        controller.withIntent(intent).startCommand(0, ++lastStartId)
    }

    fun download(title: String = "Queued title", audioOnly: Boolean = false, url: String = URL) = send {
        DownloadService.enqueue(app, url, title, "bv*+ba/b", audioOnly, "720p")
    }

    /** "Make MP3" from the saved video [video], as the Downloads menu asks for it. */
    fun makeMp3(video: Long) = send { DownloadService.extractAudio(app, find(video)) }

    fun resume(id: Long) = send { DownloadService.resume(app, id) }

    /** A download picked for the night pack. */
    fun downloadAtNight(title: String = "Night title", url: String = URL) = send {
        DownloadService.enqueue(app, url, title, "bv*+ba/b", false, "720p", night = true)
    }

    /** What the start alarm (or a tap on "night downloads are waiting") delivers. */
    fun nightStart(announce: Boolean = true) = deliver(DownloadService.nightStartIntent(app, announce))

    /** What the end alarm delivers to a running service. */
    fun nightEnd() = deliver(DownloadService.nightEndIntent(app))

    private fun deliver(intent: Intent) {
        controller.withIntent(intent).startCommand(0, ++lastStartId)
    }

    fun pause(id: Long) = send { DownloadService.pause(app, id) }

    fun cancel(id: Long) = send { DownloadService.cancel(app, id) }

    // ---- rows ----

    /** A row as an earlier attempt left it. */
    fun row(status: DownloadStatus, progress: Int = 0): Long = runBlocking {
        val id = repository.create(URL, "Video", "bv*+ba/b", false, "720p")
        if (progress > 0) repository.updateProgress(id, progress, "$progress%")
        when (status) {
            DownloadStatus.QUEUED -> Unit
            DownloadStatus.RUNNING -> repository.updateProgress(id, progress, "running")
            DownloadStatus.PAUSED -> repository.markPaused(id, "paused earlier")
            DownloadStatus.FAILED -> repository.markFailed(id, "dropped")
            DownloadStatus.CANCELLED -> repository.markCancelled(id, "cancelled earlier")
            DownloadStatus.COMPLETED -> repository.markCompleted(id, Uri.parse("content://media/old/$id"))
        }
        id
    }

    fun find(id: Long): DownloadEntity = runBlocking { repository.find(id)!! }

    fun rows(): List<DownloadEntity> = runBlocking { repository.observeAll().first() }

    fun workDir(id: Long): File = DownloadService.workDirFor(app, id)

    /** A partial file from an earlier attempt, where a resume will look for it. */
    fun partial(id: Long, name: String = "video.mp4.part"): File =
        File(workDir(id).apply { mkdirs() }, name).apply { writeText("old bytes") }

    // ---- network ----

    fun setOnWifi(onWifi: Boolean) {
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addTransportType(
            if (onWifi) NetworkCapabilities.TRANSPORT_WIFI else NetworkCapabilities.TRANSPORT_CELLULAR,
        )
        shadowOf(connectivity).setNetworkCapabilities(connectivity.activeNetwork, caps)
    }

    /** What the system does on a network change: tell every registered callback. */
    fun networkChanged() {
        val network = connectivity.activeNetwork
        shadowOf(connectivity).networkCallbacks.forEach { it.onAvailable(network!!) }
    }

    // ---- waiting ----

    fun idle() = shadowOf(Looper.getMainLooper()).idle()

    fun eventually(message: String, timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            idle()
            if (condition()) return
            Thread.sleep(5)
        }
        idle()
        assertTrue(message, condition())
    }

    /** Lets the service's threads and the main looper run for [ms] without waiting on anything. */
    fun runFor(ms: Long) {
        val deadline = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < deadline) {
            idle()
            Thread.sleep(5)
        }
    }

    fun eventuallyStatus(id: Long, status: DownloadStatus) =
        eventually("row $id never became $status") { find(id).status == status }

    /**
     * Waits until the service has asked to stop, without destroying it: everything it
     * was running has fully unwound, which a row's status alone does not show.
     */
    fun awaitStopRequested() =
        eventually("service never asked to stop") { shadow.isStoppedBySelf }

    /** Waits for the service to stop itself, then destroys it as the system would. */
    fun awaitStop(timeoutMs: Long = 10_000) {
        eventually("service never stopped", timeoutMs) { shadow.isStoppedBySelf }
        destroy()
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        controller.destroy()
    }

    fun close() {
        try {
            destroy()
            engine.killAll()
            converter.killAll()
            dbExecutor.release()
            // Let anything already unwinding reach a cancelled scope before the database goes.
            Thread.sleep(50)
            db.close()
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
        }
        if (uncaught.isNotEmpty()) {
            val first = uncaught.first()
            fail("uncaught in the service (${uncaught.size}): ${first.stackTraceToString()}")
        }
    }

    companion object {
        const val URL = "https://example.test/watch?v=abc"
    }
}

/** Stands in for the gallery: records what was exported, and can be told to refuse. */
internal class FakePublisher : MediaPublisher {

    @Volatile
    var fails = false

    @Volatile
    var needsPermission = false

    /** (file name, content) of every file handed over, in order. */
    val exported = CopyOnWriteArrayList<Pair<String, String>>()

    /** Whether each of [exported] went to Music (true) or Movies. */
    val exportedAsAudio = CopyOnWriteArrayList<Boolean>()

    override fun needsStoragePermission(context: android.content.Context) = needsPermission

    /** Where every export says it went; a test sets it to stage a picked folder or a fallback. */
    @Volatile
    var savedIn: SavedIn = SavedIn.Default

    /** When set, every export throws it, as MediaStore once did on a stale row. */
    @Volatile
    var throws: RuntimeException? = null

    /** When set, every export fails this way (a picked folder and the default both failing, say). */
    @Volatile
    var notSaved: SaveOutcome.NotSaved? = null

    override fun export(context: android.content.Context, source: File, audioOnly: Boolean): SaveOutcome {
        exported += source.name to source.readText()
        exportedAsAudio += audioOnly
        throws?.let { throw it }
        if (fails) return SaveOutcome.NotSaved()
        notSaved?.let { return it }
        return SaveOutcome.Saved(Uri.parse("content://media/external/video/media/${exported.size}"), savedIn)
    }
}

/** Answers what the "open the file" intent asks of a gallery entry: its type. */
class FakeMediaProvider : ContentProvider() {
    override fun onCreate() = true

    override fun getType(uri: Uri): String = "video/mp4"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ) = 0
}

/**
 * The in-memory database's executor. While held, every query submitted waits, which is
 * how a test catches the service stopping before a write it started has landed.
 */
internal class HoldableExecutor : Executor {
    private val threads = Executors.newCachedThreadPool()

    @Volatile
    private var gate = CountDownLatch(0)

    fun hold() {
        gate = CountDownLatch(1)
    }

    fun release() = gate.countDown()

    override fun execute(command: Runnable) {
        val latch = gate
        threads.execute {
            latch.await()
            command.run()
        }
    }
}
