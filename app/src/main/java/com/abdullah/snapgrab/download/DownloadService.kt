package com.abdullah.snapgrab.download

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Resources
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.StartupTasks
import com.abdullah.snapgrab.browser.CookieJar
import com.abdullah.snapgrab.browser.PrivateCookies
import com.abdullah.snapgrab.core.AppLocale
import com.abdullah.snapgrab.core.AudioExtraction
import com.abdullah.snapgrab.core.AudioExtractionException
import com.abdullah.snapgrab.core.DownloadError
import com.abdullah.snapgrab.core.DownloadPrefs
import com.abdullah.snapgrab.core.FolderProblem
import com.abdullah.snapgrab.core.HttpHeaders
import com.abdullah.snapgrab.core.JobOptions
import com.abdullah.snapgrab.core.NetworkPolicy
import com.abdullah.snapgrab.core.SaveOutcome
import com.abdullah.snapgrab.core.SavedIn
import com.abdullah.snapgrab.core.SensitiveDataRedactor
import com.abdullah.snapgrab.core.YtDlp
import com.abdullah.snapgrab.data.DownloadEntity
import com.abdullah.snapgrab.data.DownloadRepository
import com.abdullah.snapgrab.data.DownloadStatus
import com.abdullah.snapgrab.night.NightAlarms
import com.abdullah.snapgrab.night.NightClock
import com.abdullah.snapgrab.night.NightNotifications
import com.abdullah.snapgrab.night.NightPrefs
import com.yausername.youtubedl_android.YoutubeDLResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.Duration

/**
 * Runs yt-dlp jobs in the background with a progress notification, records every
 * state change in the database, then publishes the finished file to the gallery.
 */
class DownloadService : Service() {

    companion object {
        private const val TAG = "DownloadService"

        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_SELECTOR = "extra_selector"
        private const val EXTRA_AUDIO_ONLY = "extra_audio_only"
        private const val EXTRA_QUALITY = "extra_quality"
        private const val EXTRA_HEADERS = "extra_headers"
        private const val EXTRA_DOWNLOAD_ID = "extra_download_id"
        private const val EXTRA_NIGHT = "extra_night"
        private const val EXTRA_ANNOUNCE = "extra_announce"

        private const val ACTION_DOWNLOAD = "com.abdullah.snapgrab.DOWNLOAD"
        private const val ACTION_CANCEL = "com.abdullah.snapgrab.CANCEL"
        private const val ACTION_PAUSE = "com.abdullah.snapgrab.PAUSE"
        private const val ACTION_RESUME = "com.abdullah.snapgrab.RESUME"
        private const val ACTION_NIGHT_START = "com.abdullah.snapgrab.NIGHT_START"
        private const val ACTION_NIGHT_END = "com.abdullah.snapgrab.NIGHT_END"

        /**
         * Batch downloads can queue hundreds of jobs at once. Each one is a real
         * yt-dlp process with its own ffmpeg, so they run a few at a time and the
         * rest sit in QUEUED until a slot frees up.
         */
        private const val MAX_CONCURRENT = 3

        /**
         * A network change is often a handover (Wi-Fi dropping for a second while the
         * phone roams). Waiting this long before acting stops a blip from pausing every
         * download.
         */
        private const val NETWORK_SETTLE_MS = 3_000L

        /** How long [onTimeout] may spend recording rows before it stops the service. */
        private const val SETTLE_TIMEOUT_MS = 2_000L

        /** How often [onTimeout] looks again for parked requests still being written. */
        private const val BUSY_POLL_MS = 50L

        /**
         * How long a job waits before each try again after a connection failure: three
         * tries, then the row fails as before. A dropped connection often comes back on
         * its own within seconds; a phone that stays offline gets two minutes in all.
         */
        private val NETWORK_RETRY_DELAYS_MS = listOf(10_000L, 30_000L, 90_000L)

        /** How often a job waiting to retry looks for a Pause or Cancel. */
        private const val RETRY_POLL_MS = 200L

        /** How often the in-service night-end timer looks at the clock and the settings. */
        private const val NIGHT_END_CHECK_MS = 60_000L

        /**
         * Everything in the work directory that is not the download itself.
         *
         * [producedFile] picks the most recently written file, so anything yt-dlp writes
         * *after* the video is a candidate to be exported in its place. Subtitle and
         * thumbnail sidecars are exactly that shape: they are normally deleted once
         * embedded, but a failed embed leaves them behind, newer than the video — and the
         * gallery would get a `.vtt` where the film should be.
         *
         * `.aria2` (aria2c's control file) stays listed in case aria2c is ever added back;
         * the app no longer carries it.
         * Note `webp` (a thumbnail) is excluded while `webm` (a container) is not.
         */
        private val INTERMEDIATE_EXTENSIONS = setOf(
            "part", "ytdl", "temp", "aria2",
            "vtt", "srt", "ass", "ssa", "lrc", "sbv", "ttml",
            "jpg", "jpeg", "png", "webp",
        )

        fun enqueue(
            context: Context,
            url: String,
            title: String,
            selector: String,
            audioOnly: Boolean,
            qualityLabel: String,
            /** Already JSON-encoded by [com.abdullah.snapgrab.core.HttpHeaders]. */
            httpHeaders: String = "",
            /**
             * For the night pack: the row waits until the night's start time (or starts at
             * once if the night is under way), and is paused at its end. See [NightPrefs].
             */
            night: Boolean = false,
        ) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_DOWNLOAD
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_SELECTOR, selector)
                putExtra(EXTRA_AUDIO_ONLY, audioOnly)
                putExtra(EXTRA_QUALITY, qualityLabel)
                putExtra(EXTRA_HEADERS, httpHeaders)
                putExtra(EXTRA_NIGHT, night)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        /**
         * "Make MP3" for a saved video: a new row, queued and run like a download, whose
         * selector names the video it is made from ([AudioExtraction]). The row keeps the
         * video's link, so the duplicate check and a problem report see the same video.
         */
        fun extractAudio(context: Context, source: DownloadEntity) {
            val uri = source.mediaUri ?: return
            enqueue(
                context = context,
                url = source.url,
                title = source.title,
                selector = AudioExtraction.selectorFor(uri),
                audioOnly = true,
                qualityLabel = AudioExtraction.QUALITY_LABEL,
            )
        }

        private fun workRoot(context: Context): File =
            File(context.getExternalFilesDir(null) ?: context.filesDir, "work").apply { mkdirs() }

        @VisibleForTesting
        internal fun workDirFor(context: Context, downloadId: Long): File =
            File(workRoot(context), "job_$downloadId")

        /**
         * Deletes the half-finished file for one job. Cancel and Remove mean the user is
         * done with it; pausing and failing deliberately do *not* come through here,
         * because that partial file is what makes resuming possible.
         */
        fun discardWork(context: Context, downloadId: Long) {
            runCatching { workDirFor(context, downloadId).deleteRecursively() }
                .onFailure { Log.w(TAG, "could not discard work for $downloadId", it) }
        }

        /**
         * Deletes work directories that no longer belong to a resumable row — a job whose
         * row was removed, or one that finished and was exported. Directories are named
         * after row ids, which never repeat, so anything not in [keepIds] is dead weight.
         *
         * Must never run while a job may be using its directory. That is enforced, not
         * assumed: the only caller is [com.abdullah.snapgrab.StartupTasks], before it opens
         * its gate, and this service awaits that gate before it creates, resumes or runs
         * any job.
         */
        fun clearOrphanedWork(context: Context, keepIds: Set<Long>) {
            runCatching {
                workRoot(context).listFiles()?.forEach { dir ->
                    val id = dir.name.removePrefix("job_").toLongOrNull()
                    if (id == null || id !in keepIds) dir.deleteRecursively()
                }
            }.onFailure { Log.w(TAG, "could not sweep workspace", it) }
        }

        fun cancel(context: Context, downloadId: Long) = send(context, ACTION_CANCEL, downloadId)

        /** Stops the job but keeps its partial file, so Resume carries on from here. */
        fun pause(context: Context, downloadId: Long) = send(context, ACTION_PAUSE, downloadId)

        /**
         * Restarts an existing row — paused, failed or cancelled — under its own id. A
         * night row waiting for the night starts now, and stops being a night row: "Start
         * now" means on whatever network the phone has, and not to stop at the night's end.
         */
        fun resume(context: Context, downloadId: Long) = send(context, ACTION_RESUME, downloadId)

        /**
         * True while a service instance exists in this process. The end-of-night alarm
         * reads it: with no service there is nothing to pause, and starting one from the
         * background just to find that out may not even be allowed.
         */
        @Volatile
        var isRunning = false
            private set

        /**
         * Starts every night row still waiting, if the night is under way. What the start
         * alarm sends, and the app when it comes to the foreground during the night.
         * [announce] posts the quiet "night downloads started" notice.
         */
        fun nightStartIntent(context: Context, announce: Boolean): Intent =
            Intent(context, DownloadService::class.java).apply {
                action = ACTION_NIGHT_START
                putExtra(EXTRA_ANNOUNCE, announce)
            }

        /** Pauses the night rows still running; sent by the end alarm to a running service. */
        fun nightEndIntent(context: Context): Intent =
            Intent(context, DownloadService::class.java).setAction(ACTION_NIGHT_END)

        /**
         * From the foreground app: night rows that are waiting although the night is under
         * way (the alarm was missed, the app was force-stopped, the phone was off) start
         * now. Outside the night it only makes sure the alarms are set — a force stop or
         * a reboot the receiver missed has dropped them.
         */
        fun startNightIfDue(context: Context) {
            val app = context.applicationContext
            NightAlarms.reschedule(app)
            if (NightPrefs.ids(app).isEmpty() || !NightPrefs.isInside(app)) return
            ContextCompat.startForegroundService(app, nightStartIntent(app, announce = false))
        }

        /**
         * Starts the downloads that were only waiting for Wi-Fi, if they may run now.
         *
         * While the service runs it does this itself when the network changes. When it is
         * not running, nothing in the background may start it (Android 12+ forbids
         * starting a foreground service from the background), so the app calls this when
         * it comes to the foreground, and when Wi-Fi-only is switched off.
         */
        suspend fun resumeWaitingForWifi(context: Context) {
            val app = context.applicationContext
            if (!NetworkPolicy.mayDownloadNow(app)) return
            val repository = DownloadRepository.get(app)
            DownloadPrefs.waitingForWifi(app).forEach { id ->
                if (repository.find(id)?.status == DownloadStatus.PAUSED) {
                    resume(app, id)
                } else {
                    DownloadPrefs.clearWaitingForWifi(app, id)
                }
            }
        }

        /**
         * Starts again the downloads the app's closing stopped (the process was killed, by
         * the system or a force stop): the rows the startup repair paused and marked
         * [DownloadEntity.interrupted]. Each carries on from its partial file.
         *
         * Called from the foreground app only, for the same reason as [resumeWaitingForWifi].
         * A night row is left to the night's own start ([startNightIfDue]): resumed here it
         * would stop being a night row. Wi-Fi-only is the service's to apply as usual.
         */
        suspend fun resumeInterrupted(context: Context) {
            val app = context.applicationContext
            // The repair that marks the rows runs at process start; wait for it.
            StartupTasks.await()
            DownloadRepository.get(app).interruptedIds().forEach { id ->
                if (NightPrefs.contains(app, id)) return@forEach
                try {
                    resume(app, id)
                } catch (refused: IllegalStateException) {
                    // The app left the foreground while the rows were read. The row stays
                    // marked, and the next time the app opens picks it up.
                    Log.w(TAG, "could not resume interrupted download $id now", refused)
                    return
                }
            }
        }

        /** What a notification's Pause button sends. */
        internal fun pauseIntent(context: Context, downloadId: Long) =
            actionIntent(context, ACTION_PAUSE, downloadId)

        /** What a notification's Cancel button sends. */
        internal fun cancelIntent(context: Context, downloadId: Long) =
            actionIntent(context, ACTION_CANCEL, downloadId)

        private fun actionIntent(context: Context, action: String, downloadId: Long) =
            Intent(context, DownloadService::class.java).apply {
                this.action = action
                putExtra(EXTRA_DOWNLOAD_ID, downloadId)
            }

        private fun send(context: Context, action: String, downloadId: Long) {
            ContextCompat.startForegroundService(context, actionIntent(context, action, downloadId))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Every job's state, the work in hand and the time-limit flag, in one place. Per
     * instance, like [scope]: see [JobRegistry]. (The engine updater does not read this:
     * it is held off by [YtDlp.usingEngine] instead, which also covers link resolves that
     * never touch this service.)
     */
    private val registry = JobRegistry()

    /** Each download's latest progress write, which may not have landed yet. */
    private val progressWrites = java.util.concurrent.ConcurrentHashMap<Long, Job>()

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * The newest startId delivered to [onStartCommand]. Main thread only, like
     * [stopIfIdle]'s check, so the two cannot interleave.
     */
    private var lastStartId = 0

    /** Main thread only. A stop check posted before [onDestroy] may still run after it. */
    private var destroyed = false

    /**
     * At most [MAX_CONCURRENT] jobs, and speed-limited ones one at a time; a limited job
     * waits for its lane without holding a slot.
     */
    private val gate = JobGate(MAX_CONCURRENT)
    private val notifications = DownloadNotifications(this)

    /** The night downloads this instance is running: the wake lock and the summary. */
    private val nightRun = NightRun(this)
    /**
     * Every string the service writes (notifications, and the status stored on the row)
     * comes through here, in the language picked for the app: on an Android 14 phone the
     * service's own resources fell back to the phone's language mid-job. See [AppLocale].
     */
    override fun getResources(): Resources = AppLocale.resources(this, super.getResources())

    /** Set before [onCreate] by tests (an in-memory database); the app's own otherwise. */
    @VisibleForTesting
    internal lateinit var repository: DownloadRepository

    /** yt-dlp itself; tests swap in a fake before [onCreate]. */
    @VisibleForTesting
    internal var engine: DownloadEngine = YtDlpEngine

    /** The gallery; tests swap in a fake before [onCreate]. */
    @VisibleForTesting
    internal var publisher: MediaPublisher = GalleryPublisher

    /** ffmpeg, for "Make MP3"; tests swap in a fake before [onCreate]. */
    @VisibleForTesting
    internal var converter: AudioConverter = FfmpegConverter

    @VisibleForTesting
    internal var networkSettleMs = NETWORK_SETTLE_MS

    /** One wait per automatic retry of a connection failure; tests shorten them. */
    @VisibleForTesting
    internal var networkRetryDelaysMs = NETWORK_RETRY_DELAYS_MS

    private val connectivity by lazy { getSystemService(ConnectivityManager::class.java) }
    private var networkCheck: Job? = null
    private var nightEndTimer: Job? = null

    /**
     * Watches the default network while the service runs. Every callback is folded into
     * one delayed re-check ([NETWORK_SETTLE_MS]) of the actual state.
     */
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
            scheduleNetworkCheck()

        override fun onLost(network: Network) = scheduleNetworkCheck()

        override fun onAvailable(network: Network) = scheduleNetworkCheck()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!::repository.isInitialized) repository = DownloadRepository.get(applicationContext)
        isRunning = true
        // startForegroundService() gives us ~5 seconds to post a notification or the
        // system kills the process, so claim the foreground slot before anything else.
        // Android 15+ gives `dataSync` foreground services about six hours a day. Once
        // that is spent, the system calls onTimeout and refuses promoteToForeground until
        // the user next opens the app; requests are then parked as PAUSED instead,
        // partial files intact, so Resume carries on once the allowance is back.
        registry.timeLimitReached = !promoteToForeground()
        runCatching { connectivity?.registerDefaultNetworkCallback(networkCallback) }
            .onFailure { Log.w(TAG, "cannot watch the network", it) }
    }

    @Synchronized
    private fun scheduleNetworkCheck() {
        networkCheck?.cancel()
        networkCheck = scope.launch {
            delay(networkSettleMs)
            applyNetworkPolicy()
        }
    }

    /**
     * Wi-Fi-only, applied to what is already running. On mobile data (or with no network
     * at all) every job is paused, partial file kept, and marked as waiting; back on
     * Wi-Fi the waiting ones resume. Jobs the user paused are not touched either way.
     */
    private suspend fun applyNetworkPolicy() {
        if (NetworkPolicy.mayDownloadNow(applicationContext)) {
            resumeWaitingForWifi()
            return
        }
        registry.activeIds().forEach { id ->
            // A night download runs on the night pack, which is mobile data: Wi-Fi only
            // does not apply to it (and it only ever runs during the night).
            if (NightPrefs.contains(applicationContext, id)) return@forEach
            // Making an MP3 uses no network at all, so Wi-Fi-only has nothing to say.
            if (AudioExtraction.isExtraction(repository.find(id)?.selector)) return@forEach
            // A job already stopping is left alone: one the user paused stays paused.
            if (!registry.pauseForNetwork(id)) return@forEach
            Log.i(TAG, "job $id paused: Wi-Fi only, and the phone is not on Wi-Fi")
            kill(id)
        }
    }

    private suspend fun resumeWaitingForWifi() {
        DownloadPrefs.waitingForWifi(applicationContext).forEach { id ->
            if (registry.isActive(id)) return@forEach
            // Only a row still sitting there paused. One the user cancelled, removed or
            // already finished must not be started behind their back.
            if (repository.find(id)?.status == DownloadStatus.PAUSED) {
                resumeRow(id)
            } else {
                DownloadPrefs.clearWaitingForWifi(applicationContext, id)
            }
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        registry.timeLimitReached = true
        val stopping = registry.activeIds()
        Log.w(TAG, "foreground time limit reached, pausing ${stopping.size} job(s)")
        // Night rows stay listed and carry on next night; the user is told why they
        // stopped early, and that opening the app starts them again.
        if (stopping.any { NightPrefs.contains(applicationContext, it) }) {
            // No summary afterwards: it would replace this notice, and the way on is here.
            nightRun.release()
            NightNotifications.showLimited(applicationContext)
        }
        // Same kill as a user pause: each running job unwinds through finishPaused and
        // keeps its partial file. Queued ones are caught by the check in runJob.
        stopping.forEach { id ->
            registry.requestStop(id, StopReason.TimeLimit)
            kill(id)
        }
        scope.launch {
            // The unwinding jobs record themselves, but the service has to be gone in a
            // few seconds and stopping it cancels them. So settle every row here too,
            // bounded, and only then stop.
            withTimeoutOrNull(SETTLE_TIMEOUT_MS) {
                stopping.forEach { id ->
                    repository.markPaused(id, getString(R.string.status_paused_time_limit))
                    notifications.dismiss(id)
                }
                // A Download or Resume that came in meanwhile is being parked, and a tap
                // on Cancel or Pause is being written: let those finish too, or the stop
                // below cancels them, losing the request or leaving its row QUEUED
                // with no job behind it. Still within the same bound.
                while (registry.isBusy()) delay(BUSY_POLL_MS)
            }
            ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /**
     * Records a request as a PAUSED row instead of running it, for when the service may
     * not run in the foreground. [rowFor] returns the row to park, or null for none.
     */
    private fun park(rowFor: suspend () -> Long?) {
        registry.beginWork()
        scope.launch {
            try {
                // Parking can create a row, which the startup reconciliation must not
                // see half-made.
                StartupTasks.await()
                rowFor()?.let { repository.markPaused(it, getString(R.string.status_paused_time_limit)) }
            } finally {
                registry.endWork()
                stopIfIdle()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (registry.timeLimitReached) {
            when (intent?.action) {
                ACTION_DOWNLOAD -> {
                    val url = intent.getStringExtra(EXTRA_URL)
                    if (!url.isNullOrBlank()) {
                        // Keep the request rather than drop it: a PAUSED row the user
                        // can Resume later is better than a tap that did nothing.
                        park {
                            repository.create(
                                url = url,
                                title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { getString(R.string.download_untitled) },
                                selector = intent.getStringExtra(EXTRA_SELECTOR) ?: "bv*+ba/b",
                                audioOnly = intent.getBooleanExtra(EXTRA_AUDIO_ONLY, false),
                                qualityLabel = intent.getStringExtra(EXTRA_QUALITY).orEmpty(),
                                httpHeaders = intent.getStringExtra(EXTRA_HEADERS).orEmpty(),
                            ).also { id ->
                                // Still the night's: the next night picks it up.
                                if (intent.getBooleanExtra(EXTRA_NIGHT, false)) {
                                    NightPrefs.add(applicationContext, id)
                                    NightAlarms.reschedule(applicationContext)
                                }
                            }
                        }
                    }
                    stopIfIdle()
                    return START_NOT_STICKY
                }

                ACTION_RESUME -> {
                    val id = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
                    // "Start now" on a night row makes it an ordinary download, here as
                    // on the normal path, even though it can only be parked for now.
                    if (id >= 0) {
                        leaveNight(id)
                        park { id }
                    }
                    stopIfIdle()
                    return START_NOT_STICKY
                }

                // Nothing may start now. The waiting rows stay waiting, and the alarms
                // are already set for the next night.
                ACTION_NIGHT_START -> {
                    // Android 15+'s daily dataSync allowance is used up. Opening the app
                    // resets it, and the app's start picks the rows up, so say that.
                    if (NightPrefs.ids(applicationContext).isNotEmpty() && NightPrefs.isInside(applicationContext)) {
                        NightPrefs.setStartBlocked(applicationContext, true)
                        NightNotifications.showLimited(applicationContext)
                    }
                    stopIfIdle()
                    return START_NOT_STICKY
                }

                // Pause, Cancel and the night's end start nothing, so they work as usual below.
            }
        }

        // Download and Resume wait for StartupTasks before touching a row; Pause and
        // Cancel deliberately do not. They create no row and run no job. On an active
        // job they only set a flag and kill a process, and a job still waiting on the
        // gate meets that flag in stoppedBeforeStart. On an idle row they write PAUSED or
        // CANCELLED, which the reconciliation (QUEUED/RUNNING -> PAUSED only) cannot undo
        // in either order, and the sweep deleting a cancelled row's directory as well is
        // harmless. Waiting would only make a tap during a cold start feel dead.
        when (intent?.action) {
            ACTION_CANCEL -> {
                val id = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
                if (id >= 0) {
                    registry.requestStop(id, StopReason.Cancel)
                    DownloadPrefs.clearWaitingForWifi(applicationContext, id)
                    leaveNight(id)
                    // Kills the yt-dlp (or ffmpeg) process; runJob then unwinds through
                    // its failure path and records the row as CANCELLED.
                    kill(id)
                    // Nothing is running for a row that was only ever queued or was
                    // already paused, so no unwind will do the work for us. Drop the flag
                    // again afterwards: nothing is coming to consume it, and a stale one
                    // would cancel this row's next resume the instant it started.
                    if (!registry.isActive(id)) {
                        // Counted as busy before the stopIfIdle() below can run, as
                        // park() is: a service started by this very tap would otherwise
                        // be idle at once, stop, and cancel the write with it.
                        registry.beginWork()
                        scope.launch {
                            try {
                                // Guarded on the row still being unfinished: a notification
                                // outlives the job by a moment, and a late tap must not
                                // reopen a download that already saved.
                                if (repository.find(id)?.status?.isFinished == false) {
                                    discardWork(applicationContext, id)
                                    releasePrivateCookies(id)
                                    repository.markCancelled(id, getString(R.string.status_cancelled))
                                }
                            } finally {
                                registry.settled(id, StopReason.Cancel)
                                registry.endWork()
                                stopIfIdle()
                            }
                        }
                    }
                }
                stopIfIdle()
            }

            ACTION_PAUSE -> {
                val id = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
                if (id >= 0) {
                    registry.requestStop(id, StopReason.Pause)
                    // The user's pause: it stays paused, and is not picked up next night.
                    leaveNight(id)
                    // Same kill as a cancel, but runJob unwinds down the pause path and
                    // leaves the half-finished file where it is.
                    kill(id)
                    if (!registry.isActive(id)) {
                        // Busy until written, for the same reason as cancel.
                        registry.beginWork()
                        scope.launch {
                            try {
                                // Same guard as cancel: pausing a row that already saved
                                // would strand it out of reach of every button.
                                if (repository.find(id)?.status?.isFinished == false) {
                                    repository.markPaused(id, getString(R.string.status_paused))
                                }
                            } finally {
                                registry.settled(id, StopReason.Pause)
                                registry.endWork()
                                stopIfIdle()
                            }
                        }
                    }
                }
                stopIfIdle()
            }

            ACTION_RESUME -> {
                val id = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1L)
                if (id < 0 || registry.isActive(id)) {
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                resumeRow(id)
            }

            ACTION_DOWNLOAD -> {
                val url = intent.getStringExtra(EXTRA_URL)
                if (url.isNullOrBlank()) {
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { getString(R.string.download_untitled) }
                val selector = intent.getStringExtra(EXTRA_SELECTOR) ?: "bv*+ba/b"
                val audioOnly = intent.getBooleanExtra(EXTRA_AUDIO_ONLY, false)
                val quality = intent.getStringExtra(EXTRA_QUALITY).orEmpty()
                val headers = intent.getStringExtra(EXTRA_HEADERS).orEmpty()
                val night = intent.getBooleanExtra(EXTRA_NIGHT, false)

                registry.beginWork()
                scope.launch {
                    // A row created before the startup reconciliation would be settled
                    // to PAUSED while it ran.
                    StartupTasks.await()
                    val id = repository.create(url, title, selector, audioOnly, quality, headers)
                    if (night) {
                        NightPrefs.add(applicationContext, id)
                        NightAlarms.reschedule(applicationContext)
                        if (!NightPrefs.isInside(applicationContext)) {
                            // Waits as a PAUSED row until the start alarm resumes it.
                            repository.markPaused(id, getString(R.string.status_waiting_night))
                            registry.endWork()
                            stopIfIdle()
                            return@launch
                        }
                        nightRun.started(id)
                        armNightEnd()
                    }
                    registry.accept(id)
                    runJob(id, url, title, selector, audioOnly)
                }
            }

            ACTION_NIGHT_START -> startNight(announce = intent.getBooleanExtra(EXTRA_ANNOUNCE, false))

            ACTION_NIGHT_END -> endNight()

            else -> stopIfIdle()
        }
        return START_NOT_STICKY
    }

    /**
     * Restarts an existing row under its own id: a Resume or Retry tap, or a row whose
     * Wi-Fi came back. A row that is already active is left alone.
     */
    private fun resumeRow(id: Long, forNight: Boolean = false) {
        // Claimed synchronously, before the coroutine gets a chance to run: a Cancel
        // arriving a moment later has to find this job already active and go through the
        // flag, rather than taking the "nothing is running" shortcut and settling a row
        // that is about to start.
        // Any earlier Pause or Cancel is dropped with it. A row that was cancelled had its
        // partial file thrown away, so this is a genuine restart; a paused or failed one
        // picks up where it left off.
        if (!registry.claim(id)) return
        DownloadPrefs.clearWaitingForWifi(applicationContext, id)
        // Any resume but the night's own makes a night row an ordinary download.
        if (forNight) {
            nightRun.started(id)
            armNightEnd()
        } else {
            leaveNight(id)
        }
        registry.beginWork()
        scope.launch {
            // requeue makes the row QUEUED, which the startup reconciliation would pause.
            StartupTasks.await()
            val row = repository.find(id)
            if (row == null) {
                registry.abandon(id)
                nightRun.ended(id)
                registry.endWork()
                stopIfIdle()
                return@launch
            }
            repository.requeue(id, getString(R.string.status_queued))
            runJob(id, row.url, row.title, row.selector, row.audioOnly)
        }
    }

    /**
     * Kills whatever runs under the row id: yt-dlp for a download, ffmpeg for an MP3
     * made from a saved video. Only one of them can be running for a row.
     */
    private fun kill(id: Long) {
        engine.cancel(id.toString())
        converter.cancel(id.toString())
    }

    /**
     * Takes a row off the night list. True when it was listed. The last one to go takes
     * the alarms with it, so an empty night does not wake the phone twice for nothing.
     */
    private fun leaveNight(id: Long): Boolean {
        val removed = NightPrefs.remove(applicationContext, id)
        if (removed && NightPrefs.ids(applicationContext).isEmpty()) NightAlarms.reschedule(applicationContext)
        return removed
    }

    /**
     * The night is over: every night download still running is paused, and keeps its
     * partial file for the next night. A job already stopping is left alone, as for Wi-Fi.
     * Reached from the end alarm and from [armNightEnd]'s timer, whichever comes first.
     */
    private fun endNight() {
        registry.activeIds().forEach { id ->
            if (!NightPrefs.contains(applicationContext, id)) return@forEach
            if (!registry.pauseForNight(id)) return@forEach
            Log.i(TAG, "job $id paused: the night pack's time is over")
            kill(id)
        }
        stopIfIdle()
    }

    /**
     * The end of the night, timed inside the service while night downloads run. The end
     * alarm is only the backup: without an exact alarm it can be up to an hour late, and
     * every minute of that is the user's normal, dear data. The wake lock the night run
     * holds keeps this timer honest with the screen off. It looks again at least every
     * [NIGHT_END_CHECK_MS], so a new end time in Settings is followed.
     */
    @Synchronized
    private fun armNightEnd() {
        if (nightEndTimer?.isActive == true) return
        nightEndTimer = scope.launch {
            while (true) {
                val now = NightClock.now()
                val end = NightPrefs.window(applicationContext).nextEnd(now) ?: return@launch
                delay(Duration.between(now, end).toMillis().coerceIn(0, NIGHT_END_CHECK_MS))
                if (!NightPrefs.isInside(applicationContext)) {
                    endNight()
                    return@launch
                }
            }
        }
    }

    /**
     * The night has started: every night row still waiting runs, under its own id, with
     * its partial file. Rows that finished or were removed meanwhile leave the list.
     */
    private fun startNight(announce: Boolean) {
        registry.beginWork()
        scope.launch {
            try {
                StartupTasks.await()
                // Checked here rather than trusted from the alarm: an inexact alarm can be
                // late, and a start after the end must wait for the next night.
                if (!NightPrefs.isInside(applicationContext)) return@launch
                NightPrefs.setStartBlocked(applicationContext, false)
                // Which rows run is settled first, and the "started" notice posted, before
                // any of them starts. Posted after the jobs had started, it could land after
                // something they set off (the daily limit's notice, from onTimeout on the
                // main thread) and replace it, since both share the one night notification.
                val toStart = mutableListOf<Long>()
                NightPrefs.ids(applicationContext).forEach { id ->
                    if (registry.isActive(id)) return@forEach
                    when (repository.find(id)?.status) {
                        DownloadStatus.PAUSED -> toStart += id
                        // Gone or finished: not a night row any more.
                        null, DownloadStatus.COMPLETED, DownloadStatus.FAILED, DownloadStatus.CANCELLED ->
                            leaveNight(id)
                        // Settled to PAUSED at the next startup; nothing to do now.
                        DownloadStatus.QUEUED, DownloadStatus.RUNNING -> Unit
                    }
                }
                Log.i(TAG, "night started: ${toStart.size} download(s)")
                // Before any job starts, so even the quickest one to end is counted in
                // the summary.
                if (announce) nightRun.announce()
                // Not once the daily limit has hit: its notice says what to do, this would not.
                if (toStart.isNotEmpty() && announce && !registry.timeLimitReached) {
                    NightNotifications.showStarted(applicationContext, toStart.size)
                }
                toStart.forEach { resumeRow(it, forNight = true) }
                // Nothing started (or it has all ended already): nothing to sum up later.
                nightRun.forgetIfIdle()
            } finally {
                NightAlarms.reschedule(applicationContext)
                registry.endWork()
                stopIfIdle()
            }
        }
    }

    override fun onDestroy() {
        destroyed = true
        isRunning = false
        nightRun.release()
        runCatching { connectivity?.unregisterNetworkCallback(networkCallback) }
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun runJob(
        id: Long,
        url: String,
        title: String,
        selector: String,
        audioOnly: Boolean,
    ) {
        // An MP3 made from a saved video shares the queue and every stop with downloads,
        // but needs no network and has no speed to limit.
        val source = AudioExtraction.sourceOf(selector)
        try {
            // Rows wait here in QUEUED until a slot frees up, which is what stops a
            // 200-video playlist from launching 200 yt-dlp processes at once.
            // A pause, cancel or loss of Wi-Fi while the job waits finds no process to
            // kill, so the gate asks stoppedBeforeStart each time it hands out a slot:
            // on the first one, and again after a limited job's wait for its lane.
            gate.run(
                stopped = { stoppedBeforeStart(id, title, needsNetwork = source == null) },
                // Settings are read per job, at its start. A running download keeps the
                // options it was started with.
                settings = {
                    if (source != null) {
                        0 to false
                    } else {
                        DownloadPrefs.speedLimitKib(applicationContext) to JobOptions.wantsSubtitles(
                            subtitlesSetting = DownloadPrefs.subtitles(applicationContext),
                            audioOnly = audioOnly,
                        )
                    }
                },
                isLimited = { (speedLimitKib, _) -> speedLimitKib > 0 },
            ) { (speedLimitKib, wantsSubtitles) ->
                registry.admit(id)
                if (source != null) {
                    extract(id, title, source.toUri())
                } else {
                    transfer(id, url, title, selector, audioOnly, speedLimitKib, wantsSubtitles)
                }
            }
        } finally {
            registry.finish(id)
            nightRun.ended(id)
            registry.endWork()
            stopIfIdle()
        }
    }

    /**
     * Settles a job that was stopped while it waited (for a slot, or the speed-limited
     * lane): there is no process to kill then, so the cancel or pause has to be caught
     * before anything starts. True when the job must not run.
     */
    private suspend fun stoppedBeforeStart(id: Long, title: String, needsNetwork: Boolean = true): Boolean {
        val reason = registry.stopReason(id)
        if (reason == StopReason.Cancel) {
            finishCancelled(id, title)
            return true
        }
        // The time limit also catches a job whose row was still being created when it
        // hit, so it was never active to be flagged.
        if (reason != null || registry.timeLimitReached) {
            finishPaused(id, title)
            return true
        }
        val night = NightPrefs.contains(applicationContext, id)
        // A night download outside the night (it waited for a slot past the end time, or
        // the night ended while its row was being created) waits for the next one.
        // Only with an end time: without one, nothing is ever stopped for the night.
        if (night && NightPrefs.window(applicationContext).effectiveEnd != null &&
            !NightPrefs.isInside(applicationContext)
        ) {
            registry.markForNight(id)
            finishPaused(id, title)
            return true
        }
        // Wi-Fi-only on mobile data: recorded as waiting rather than run, and started by
        // itself once the phone is back on Wi-Fi. Not a night download, which is meant
        // for the night pack's mobile data, nor an MP3 made from a saved video, which
        // needs no network at all.
        if (!night && needsNetwork && !NetworkPolicy.mayDownloadNow(applicationContext)) {
            registry.markForWifi(id)
            finishPaused(id, title)
            return true
        }
        return false
    }

    /** One job's transfer, export and outcome, once it holds a slot. */
    private suspend fun transfer(
        id: Long,
        url: String,
        title: String,
        selector: String,
        audioOnly: Boolean,
        speedLimitKib: Int,
        wantsSubtitles: Boolean,
    ) {

            // Read the row once: it carries both how far a resumed job got and the
            // headers to replay. Taking the headers from here rather than from the
            // intent is what makes Retry and Resume rebuild the identical request.
            val row = repository.find(id)
            val headers = HttpHeaders.decode(row?.httpHeaders)

            // A resumed job already has bytes on disk, so the bar should stay where it
            // stopped rather than snapping back to zero.
            val startProgress = row?.progress ?: 0
            repository.updateProgress(id, startProgress, getString(R.string.status_preparing))
            notifications.clearOutcome(id)
            notifications.showProgress(id, title, startProgress, getString(R.string.status_preparing))

            val init = engine.ensureReady(applicationContext)
            if (init.isFailure) {
                finish(id, title, getString(R.string.error_engine), null)
                return
            }

            // One directory per job so we can find the produced file without having to
            // predict yt-dlp's sanitised output filename. It is deliberately *not*
            // cleared: whatever a previous attempt left here is what makes resuming work.
            val workDir = workDirFor(applicationContext, id).apply { mkdirs() }

            // A connection failure is tried again by itself, a few times, after a pause
            // ([networkRetryDelaysMs]); the partial file makes each try carry on from where
            // the last one stopped. The count is this job's own: Retry starts from zero.
            var retries = 0
            var stoppedWaiting = false
            var outcome: Result<YoutubeDLResponse>
            while (true) {
                outcome = attempt(id, url, title, selector, audioOnly, speedLimitKib, wantsSubtitles, workDir, headers)
                if (registry.stopReason(id) != null || retries >= networkRetryDelaysMs.size) break
                val failure = connectionFailure(outcome, workDir) ?: break
                Log.w(TAG, "job $id: connection failed, retry ${retries + 1}: ${SensitiveDataRedactor.redact(failure)}")
                if (!waitToRetry(id, title, retries)) {
                    stoppedWaiting = true
                    break
                }
                retries++
            }

            // A stop while waiting to retry settles like a stop of the running process.
            if (outcome.isFailure || stoppedWaiting) {
                val cause = outcome.exceptionOrNull()
                when (registry.stopReason(id)) {
                    // Cancelling is the only stop that throws the partial file away.
                    StopReason.Cancel -> finishCancelled(id, title)

                    StopReason.Pause, StopReason.Network, StopReason.TimeLimit, StopReason.Night ->
                        finishPaused(id, title)

                    // Everything else keeps its partial file. Most failures here are a
                    // dropped connection, and Retry resumes instead of starting over.
                    null -> {
                        // The raw text still goes to the log; the row gets the version
                        // that says what to do about it.
                        Log.e(TAG, "job $id failed: ${SensitiveDataRedactor.redact(cause?.message)}")
                        finish(id, title, DownloadError.describe(this@DownloadService, cause?.message), null)
                    }
                }
                return
            }

            finishTransfer(id, title, audioOnly, wantsSubtitles, workDir, outcome.getOrNull())
    }

    /**
     * Waits before connection retry number [retry] (from 0), saying so on the row and in
     * the notification. False when a Pause, Cancel or other stop came meanwhile: the job
     * is still active all along, so the stop is recorded on it and nothing else settles it.
     */
    private suspend fun waitToRetry(id: Long, title: String, retry: Int): Boolean {
        val status = getString(R.string.status_retrying_network, retry + 1, networkRetryDelaysMs.size)
        // Let the last progress line land first: read too soon, the bar would drop back,
        // and written late, it would replace what is said about the retry.
        progressWrites.remove(id)?.join()
        val progress = repository.find(id)?.progress ?: 0
        repository.updateProgress(id, progress, status)
        notifications.showProgress(id, title, progress, status)
        var left = networkRetryDelaysMs[retry]
        while (left > 0) {
            if (registry.isStopping(id)) return false
            val step = minOf(left, RETRY_POLL_MS)
            delay(step)
            left -= step
        }
        return !registry.isStopping(id)
    }

    /** One run of yt-dlp for the job; a failure (a kill included) comes back as the result. */
    private suspend fun attempt(
        id: Long,
        url: String,
        title: String,
        selector: String,
        audioOnly: Boolean,
        speedLimitKib: Int,
        wantsSubtitles: Boolean,
        workDir: File,
        headers: Map<String, String>,
    ): Result<YoutubeDLResponse> = withContext(Dispatchers.IO) {
                runCatching {
                    // A Facebook share or group link is downloaded from the video it
                    // points at; downloaded as it is, it fetched other videos on the page.
                    // The row keeps the link the user gave.
                    val target = engine.target(applicationContext, url)
                    // The lookup runs its own process, which Cancel or Pause cannot reach.
                    check(registry.stopReason(id) == null) { "stopped before the download started" }
                    val request = DownloadRequest.build(
                        DownloadSpec(
                            url = target.url,
                            selector = selector,
                            audioOnly = audioOnly,
                            workDir = workDir,
                            speedLimitKib = speedLimitKib,
                            wantsSubtitles = wantsSubtitles,
                            headers = headers,
                            // A private tab's download: that tab's own cookies, from memory,
                            // and never the normal tabs' cookie file. See PrivateCookies.
                            cookieFile = if (target.useCookies && !PrivateCookies.holds(url)) {
                                CookieJar.fileFor(applicationContext, target.url)
                            } else {
                                null
                            },
                            cookieHeader = if (target.useCookies) PrivateCookies.headerFor(url) else null,
                            title = target.title,
                        )
                    )
                    engine.execute(request, id.toString()) { progress, _, line ->
                        onProgress(id, title, progress, line)
                    }
                }
    }

    /**
     * Why a run that did not save anything failed, when it was the connection and so is
     * worth another try. Null otherwise. With --ignore-errors a dropped connection can end
     * in a clean exit with no file, its reason in stderr, as well as in a throw.
     */
    private fun connectionFailure(outcome: Result<YoutubeDLResponse>, workDir: File): String? {
        val raw = outcome.fold(
            onSuccess = { response ->
                if (producedFile(workDir) != null) return null
                response?.err?.takeIf { it.contains("ERROR", ignoreCase = true) }
            },
            onFailure = { it.message },
        )
        return raw?.takeIf { DownloadError.isNetworkFailure(it) }
    }

    /** Export and outcome of a transfer that yt-dlp finished. */
    private suspend fun finishTransfer(
        id: Long,
        title: String,
        audioOnly: Boolean,
        wantsSubtitles: Boolean,
        workDir: File,
        response: YoutubeDLResponse?,
    ) {
            val produced = producedFile(workDir)

            if (produced == null) {
                // Whatever is left is kept, on the chance that resuming can finish it.
                // With --ignore-errors a real failure can end here rather than in the
                // branch above, so prefer yt-dlp's own reason when it gave one.
                val reason = response?.err?.takeIf { it.contains("ERROR", ignoreCase = true) }
                finish(
                    id, title,
                    reason?.let { DownloadError.describe(this@DownloadService, it) }
                        ?: getString(R.string.error_no_file),
                    null,
                )
                return
            }

            // --ignore-errors also lets a failed merge pass as success, leaving the video
            // and audio streams side by side. Saving the newest of them as "the video"
            // would be wrong, so that is a failure (the streams are kept for Retry).
            if (wantsSubtitles && JobOptions.hasUnmergedStreams(workDir.list().orEmpty().toList())) {
                finish(id, title, getString(R.string.error_convert_failed), null)
                return
            }

            val subtitles = JobOptions.subtitleOutcome(
                requested = wantsSubtitles,
                stdout = response?.out.orEmpty(),
                stderr = response?.err.orEmpty(),
            )

            // yt-dlp named the file from the real title, which may be better than what
            // we had when the job was queued: a quality tapped before the sheet resolved
            // queues the link itself as the title. From here on the row and every
            // notification carry the new name, so they never disagree.
            val savedTitle = produced.nameWithoutExtension.ifBlank { title }
            repository.updateTitle(id, savedTitle)

            // Android 8-9 write the public folders directly, which needs a runtime
            // permission. Checked before claiming "saving", so the row says what to fix.
            if (publisher.needsStoragePermission(applicationContext)) {
                finish(id, savedTitle, getString(R.string.error_storage_permission), null)
                return
            }

            repository.updateProgress(id, 100, getString(R.string.status_saving))
            notifications.showProgress(id, savedTitle, 100, getString(R.string.status_saving))

            val published = exportSafely(id, produced, audioOnly)

            // The work directory goes only once the file is safely published. A failed
            // export (storage full, MediaStore refusing the insert) keeps the finished
            // download where it is, so Retry finds it on disk instead of starting over.
            if (published is SaveOutcome.NotSaved) {
                finish(id, savedTitle, notSavedMessage(published), null)
                return
            }
            published as SaveOutcome.Saved
            workDir.deleteRecursively()

            val (saved, folderNote) = savedTexts(published.savedIn, audioOnly)
            val subtitlesNote = when (subtitles) {
                JobOptions.SubtitleOutcome.NONE_AVAILABLE -> getString(R.string.status_subs_none)
                JobOptions.SubtitleOutcome.FAILED -> getString(R.string.status_subs_failed)
                else -> null
            }
            val note = listOfNotNull(folderNote, subtitlesNote).joinToString(" · ")
            val message = listOfNotNull(folderNote ?: saved, subtitlesNote).joinToString(" · ")
            finish(id, savedTitle, message, published.uri, note)
    }

    /**
     * Saves [produced] to the picked folder or the default one. Nothing a save throws may
     * escape: it would crash the app with every download in it. A throw is a failed save.
     */
    private suspend fun exportSafely(id: Long, produced: File, audioOnly: Boolean): SaveOutcome =
        withContext(Dispatchers.IO) {
            try {
                publisher.export(applicationContext, produced, audioOnly)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "job $id: saving the file threw", e)
                SaveOutcome.NotSaved()
            }
        }

    /**
     * "Saved to …" for a saved file, and the note to show on the row when a picked folder
     * could not be used (it already names where the file went instead).
     */
    private fun savedTexts(savedIn: SavedIn, audioOnly: Boolean): Pair<String, String?> {
        val defaultFolder = if (audioOnly) "Music/AHGrab" else "Movies/AHGrab"
        val saved = getString(
            R.string.status_saved_to,
            if (savedIn is SavedIn.Chosen) savedIn.label else defaultFolder,
        )
        val folderNote = (savedIn as? SavedIn.DefaultInstead)?.let { fallbackNote(it, defaultFolder) }
        return saved to folderNote
    }

    /** Where the file went instead of the picked folder, and what to do about it. */
    private fun fallbackNote(savedIn: SavedIn.DefaultInstead, defaultFolder: String): String =
        getString(
            when (savedIn.problem) {
                FolderProblem.PERMISSION_LOST -> R.string.status_folder_fallback_permission
                FolderProblem.UNREACHABLE -> R.string.status_folder_fallback_missing
                FolderProblem.WRITE_FAILED -> R.string.status_folder_fallback_write
                FolderProblem.TOO_LARGE -> R.string.status_folder_fallback_too_large
            },
            defaultFolder,
            savedIn.label,
        )

    /**
     * Why nothing was saved. When the picked folder failed first, both failures are
     * named, so the user knows there are two things that could be fixed.
     */
    private fun notSavedMessage(outcome: SaveOutcome.NotSaved): String {
        val label = outcome.folderLabel
        val problem = outcome.problem
        if (label == null || problem == null) {
            return getString(if (outcome.needsStoragePermission) R.string.error_storage_permission else R.string.error_save)
        }
        return getString(
            if (outcome.needsStoragePermission) R.string.error_folder_needs_permission else R.string.error_folder_and_default,
            label,
            folderReason(problem),
        )
    }

    /** Why a picked folder could not be used, as part of a sentence. */
    private fun folderReason(problem: FolderProblem): String = getString(
        when (problem) {
            FolderProblem.PERMISSION_LOST -> R.string.folder_reason_permission
            FolderProblem.UNREACHABLE -> R.string.folder_reason_missing
            FolderProblem.WRITE_FAILED -> R.string.folder_reason_write
            FolderProblem.TOO_LARGE -> R.string.folder_reason_too_large
        },
    )

    /**
     * "Make MP3": the saved video at [source] through ffmpeg, then into Music/AHGrab
     * like an MP3 download.
     *
     * Unlike a download there is nothing to resume, so nothing half-made is ever kept:
     * the work directory is emptied before ffmpeg starts (a run cut short by the app
     * closing may have left a piece) and deleted however the job ends. A Pause is
     * therefore a cancel that leaves Resume behind, and Resume and Retry start over.
     */
    private suspend fun extract(id: Long, title: String, source: Uri) {
        val making = getString(R.string.status_making_mp3)
        repository.updateProgress(id, 0, making)
        notifications.clearOutcome(id)
        notifications.showProgress(id, title, 0, making, canPause = false)

        // Unpacks the ffmpeg package; the converter runs the very same binary.
        if (engine.ensureReady(applicationContext).isFailure) {
            finish(id, title, getString(R.string.error_engine), null)
            return
        }

        // Android 8-9 need the storage permission to read the video as much as to save
        // the MP3, so it is asked for before anything runs, as a download asks before saving.
        if (publisher.needsStoragePermission(applicationContext)) {
            finish(id, title, getString(R.string.error_storage_permission), null)
            return
        }

        val workDir = workDirFor(applicationContext, id)
        workDir.deleteRecursively()
        workDir.mkdirs()

        val outcome = withContext(Dispatchers.IO) {
            runCatching {
                converter.convert(
                    context = applicationContext,
                    job = ExtractionJob(source, title, workDir, id.toString()),
                    isStopped = { registry.isStopping(id) },
                ) { percent -> onExtractProgress(id, title, percent) }
            }
        }

        val produced = outcome.getOrElse { cause ->
            discardWork(applicationContext, id)
            when (registry.stopReason(id)) {
                StopReason.Cancel -> finishCancelled(id, title)
                // Night never reaches an MP3 being made (it is never a night row); listed
                // only because the stop reasons are exhaustive.
                StopReason.Pause, StopReason.Network, StopReason.TimeLimit, StopReason.Night ->
                    finishPaused(id, title)
                null -> {
                    Log.e(TAG, "mp3 $id failed: ${SensitiveDataRedactor.redact(cause.message)}")
                    finish(id, title, extractionMessage(cause), null)
                }
            }
            return
        }

        repository.updateProgress(id, 100, getString(R.string.status_saving))
        notifications.showProgress(id, title, 100, getString(R.string.status_saving), canPause = false)
        // Into the picked folder like any MP3 download, falling back the same way.
        val published = exportSafely(id, produced, audioOnly = true)
        // Retry makes the MP3 again from the video, so a file that could not be saved is
        // not worth keeping either.
        discardWork(applicationContext, id)
        if (published is SaveOutcome.NotSaved) {
            finish(id, title, mp3NotSavedMessage(published), null)
            return
        }
        published as SaveOutcome.Saved
        val (saved, folderNote) = savedTexts(published.savedIn, audioOnly = true)
        finish(id, title, folderNote ?: saved, published.uri, folderNote.orEmpty())
    }

    /**
     * Why a made MP3 was not saved. Unlike a download nothing is kept for Retry (it makes
     * the MP3 again), so the download's "the download is kept" texts do not fit.
     */
    private fun mp3NotSavedMessage(outcome: SaveOutcome.NotSaved): String {
        val label = outcome.folderLabel
        val problem = outcome.problem
        return when {
            outcome.needsStoragePermission -> notSavedMessage(outcome)
            label == null || problem == null -> getString(R.string.error_mp3_save)
            else -> getString(R.string.error_mp3_folder_and_default, label, folderReason(problem))
        }
    }

    /** What the row says when an MP3 could not be made. */
    private fun extractionMessage(cause: Throwable): String {
        val failure = (cause as? AudioExtractionException)?.failure ?: AudioExtraction.Failure.FAILED
        return when (failure) {
            AudioExtraction.Failure.SOURCE_MISSING -> getString(R.string.error_mp3_source_missing)
            AudioExtraction.Failure.NO_AUDIO -> getString(R.string.error_mp3_no_audio)
            AudioExtraction.Failure.NO_SPACE -> getString(R.string.error_mp3_no_space)
            // A stop the registry no longer knows about, or anything else: keep the clue.
            AudioExtraction.Failure.STOPPED, AudioExtraction.Failure.FAILED -> {
                // Without the app's own file paths: this goes into problem reports.
                val detail = ((cause as? AudioExtractionException)?.detail ?: cause.message)
                    ?.let { AudioExtraction.clue(it) }
                if (detail.isNullOrBlank()) {
                    getString(R.string.error_mp3_failed)
                } else {
                    getString(R.string.error_mp3_failed_detail, detail)
                }
            }
        }
    }

    private fun onExtractProgress(id: Long, title: String, percent: Int) {
        if (!registry.progressDue(id, System.currentTimeMillis(), percent)) return
        val status = getString(R.string.status_making_mp3_percent, percent)
        notifications.showProgress(id, title, percent, status, canPause = false)
        scope.launch { repository.updateProgress(id, percent, status) }
    }

    /**
     * The file yt-dlp actually produced.
     *
     * `.part` (in-flight transfer) and `.ytdl` (resume bookkeeping) are skipped: before
     * resume existed the directory was always wiped first, so anything in it had to be
     * output. Now leftovers from an earlier attempt sit alongside the real file, and a
     * stale video-only stream can easily be the *largest* thing here — so this picks the
     * most recently written file rather than the biggest one. `--no-mtime` is what makes
     * that timestamp the moment we wrote it.
     */
    private fun producedFile(workDir: File): File? =
        workDir.listFiles()
            ?.filter {
                it.isFile && it.length() > 0 && it.extension.lowercase() !in INTERMEDIATE_EXTENSIONS
            }
            ?.maxByOrNull { it.lastModified() }

    private fun onProgress(id: Long, title: String, progress: Float, line: String) {
        // yt-dlp emits progress lines several times a second; the notification and the
        // database only need a couple of updates per second.
        // A pause or cancel kills the process, and yt-dlp can still flush a progress line
        // on the way down. It describes a job that is stopping, so it is not worth a
        // notification or a write either. (The write would be harmless anyway:
        // updateProgress only touches rows that are still QUEUED or RUNNING.)
        val percent = progress.toInt().coerceIn(0, 100)
        if (!registry.progressDue(id, System.currentTimeMillis(), percent)) return

        // yt-dlp also emits "[download] Destination: /storage/..." lines. Those are
        // internal paths, not progress, so only percentage lines reach the UI.
        val status = line.substringAfter("[download]", "").trim()
            .takeIf { it.contains('%') }
            ?.let { ProgressText.localize(it, resources) }
            ?: getString(R.string.status_downloading)
        notifications.showProgress(id, title, percent, status)
        progressWrites[id] = scope.launch { repository.updateProgress(id, percent, status) }
    }

    private suspend fun finish(
        id: Long,
        title: String,
        message: String,
        uri: Uri?,
        /** Shown on a completed row, e.g. that its subtitles could not be fetched. */
        completedNote: String = "",
    ) {
        if (uri != null) {
            repository.markCompleted(id, uri, completedNote)
        } else {
            repository.markFailed(id, message)
        }
        releasePrivateCookies(id)
        // Done with, either way: a failed night row is retried by hand, like any other.
        val night = leaveNight(id)
        if (night) nightRun.outcome(saved = uri != null)
        // Silent at night: a sound per finished video at 3 AM would wake the house.
        notifications.showDone(id, title, message, uri, silent = night)
    }

    /** A private tab's cookies were lent for this one download, now over: let them go. */
    private suspend fun releasePrivateCookies(id: Long) {
        repository.find(id)?.url?.let(PrivateCookies::release)
    }

    private suspend fun finishCancelled(id: Long, title: String) {
        // Every cancel throws the partial file away, including one caught while the job
        // still waited for a slot. Kept, a later Retry would hand yt-dlp's --continue
        // the old bytes of a row whose progress says it starts from zero.
        discardWork(applicationContext, id)
        releasePrivateCookies(id)
        repository.markCancelled(id, getString(R.string.status_cancelled))
        notifications.dismiss(id)
        Log.i(TAG, "job $id cancelled by user (${SensitiveDataRedactor.redact(title)})")
    }

    /**
     * Unlike a cancel, this leaves the work directory alone — that partial file is the
     * whole point, and Resume hands it straight back to yt-dlp's `--continue`.
     */
    private suspend fun finishPaused(id: Long, title: String) {
        val bySystem = registry.timeLimitReached
        val forWifi = registry.stops(id).forWifi
        // Still listed only if nothing took it off meanwhile (the user's Pause does).
        val forNight = registry.stops(id).forNight && NightPrefs.contains(applicationContext, id)
        if (forWifi) DownloadPrefs.markWaitingForWifi(applicationContext, id)
        if (forNight || (bySystem && NightPrefs.contains(applicationContext, id))) nightRun.waiting()
        repository.markPaused(
            id,
            getString(
                when {
                    bySystem -> R.string.status_paused_time_limit
                    forNight -> R.string.status_waiting_night
                    forWifi -> R.string.status_waiting_wifi
                    else -> R.string.status_paused
                }
            ),
        )
        notifications.dismiss(id)
        Log.i(
            TAG,
            "job $id paused ${
                when {
                    bySystem -> "by the time limit"
                    forNight -> "for the next night"
                    forWifi -> "for Wi-Fi"
                    else -> "by user"
                }
            } " +
                "(${SensitiveDataRedactor.redact(title)})",
        )
    }

    /**
     * False when the system refused: on Android 15+ that is what happens once the daily
     * `dataSync` allowance is spent and the app is in the background (the refusal is a
     * ForegroundServiceStartNotAllowedException, an IllegalStateException). Uncaught,
     * it crashed the app — for instance on a tap of a stale notification's Pause.
     */
    private fun promoteToForeground(): Boolean {
        val notification = notifications.foreground()

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this, DownloadNotifications.FOREGROUND_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(DownloadNotifications.FOREGROUND_ID, notification)
            }
            true
        } catch (refused: IllegalStateException) {
            Log.w(TAG, "not allowed to run in the foreground right now", refused)
            false
        }
    }

    /**
     * Stops the service if nothing is left to do. Callable from any thread; the check and
     * the stop always run together on the main thread.
     *
     * onStartCommand runs on the main thread too, so a start delivered before the check is
     * seen by it. One the system has accepted but not yet delivered is what the startId is
     * for: [stopSelfResult] refuses when a newer start is pending, and the service lives
     * on to receive it. A plain stopSelf() would destroy it anyway, and [onDestroy]'s
     * scope.cancel() would kill the new job and leave its row QUEUED.
     */
    @VisibleForTesting
    internal fun stopIfIdle() {
        mainHandler.post {
            if (destroyed || !registry.isIdle()) return@post
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            if (!stopSelfResult(lastStartId)) {
                // A start is on its way. A start that reached an already-foreground
                // service owes no startForeground() of its own, so the service has to
                // take the slot back itself, as onCreate does.
                if (!promoteToForeground()) registry.timeLimitReached = true
            }
        }
    }

}
