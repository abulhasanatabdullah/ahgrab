package com.abdullah.snapgrab.core

import android.content.Context
import android.util.Log
import com.abdullah.snapgrab.browser.CookieJar
import com.abdullah.snapgrab.browser.PrivateCookies
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLResponse
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read

/**
 * Thin wrapper around the on-device yt-dlp engine.
 *
 * The first call to [ensureReady] unpacks a bundled Python runtime, yt-dlp and
 * ffmpeg into app storage. That takes a few seconds and must never run on the
 * main thread, so everything here is a suspend function.
 */
object YtDlp {

    private const val TAG = "YtDlp"

    private val initLock = Mutex()

    @Volatile
    private var ready = false

    /**
     * Idempotent, thread-safe engine bootstrap. Safe to call before every job.
     *
     * There is no aria2c here any more: the library's build of it could never start on
     * Android, so the dependency is gone (README, "the aria2c dead end").
     */
    suspend fun ensureReady(context: Context): Result<Unit> = initLock.withLock {
        if (ready) return@withLock Result.success(Unit)

        withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            runCatching {
                val app = context.applicationContext
                YoutubeDL.init(app)
                FFmpeg.init(app)
                Unit
            }.onSuccess {
                ready = true
                Log.i(TAG, "engine ready in ${System.currentTimeMillis() - startedAt} ms")
            }.onFailure {
                Log.e(TAG, "engine init failed", it)
            }
        }
    }

    /**
     * Every yt-dlp process runs under the read side; swapping the engine file takes the
     * write side.
     *
     * The swap itself is an atomic rename, but that alone is not enough: Python's
     * zipimport re-opens the archive *by path* whenever it loads a module, so a process
     * that started on the old file would go on to read modules out of the new one at the
     * old one's offsets. Readers never block each other; the updater only ever *tries*
     * the write side and backs off, so a download is never held up by an update.
     */
    private val engineLock = ReentrantReadWriteLock()

    /** True while any yt-dlp process is running. A hint only; the swap re-checks. */
    internal fun isEngineBusy(): Boolean = engineLock.readLockCount > 0

    /** Runs a blocking yt-dlp call while guaranteeing the engine is not swapped under it. */
    fun <T> usingEngine(block: () -> T): T = engineLock.read(block)

    /**
     * Runs [block] only if no yt-dlp process is running, holding every new one off until
     * it returns. Returns null without running it when the engine is busy.
     */
    internal fun <T> whileEngineIdle(block: () -> T): T? {
        val write = engineLock.writeLock()
        if (!write.tryLock()) return null
        return try {
            block()
        } finally {
            write.unlock()
        }
    }

    /**
     * Resolving a link is slow — a few seconds of Python startup plus however long the
     * site takes to answer — so a result is worth keeping for a short while. Reopening
     * the same link (very common: pick a quality, close, reopen) is then instant.
     * The window is deliberately short because format URLs expire.
     */
    private val infoCache = ExpiringCache<String, VideoInfo>(ttlMs = TimeUnit.MINUTES.toMillis(5))

    /** A previously resolved result for this URL, if one is still fresh. */
    fun peekCached(url: String): VideoInfo? = infoCache.get(url)

    /**
     * Process ids for the pickers' resolves. They must never look like a Room row id,
     * which is what a download runs under — `cancel` on one must not kill the other.
     */
    internal const val RESOLVE_ID_PREFIX = "resolve-"

    internal fun newResolveId(): String = RESOLVE_ID_PREFIX + UUID.randomUUID()

    /**
     * Runs a resolve under its own process id, so that cancelling the calling coroutine
     * — a picker closed before its link resolved — kills the process instead of leaving
     * it running, and holding the engine lock, until it finishes on its own.
     */
    private suspend fun executeKillable(request: YoutubeDLRequest): YoutubeDLResponse {
        val processId = newResolveId()
        return runKillable(kill = { cancel(processId) }) {
            usingEngine { YoutubeDL.execute(request, processId, null) }
        }
    }

    /**
     * Replays the request headers the in-app browser used.
     *
     * A stream URL sniffed out of a page is regularly refused on its own: hotlink checks
     * read `Referer`/`Origin`, and some CDNs answer differently to a client whose
     * `User-Agent` is not the one that was handed the manifest. Both the resolve and the
     * download need these — resolving without them fails the picker before a download is
     * ever attempted.
     */
    fun YoutubeDLRequest.applyHeaders(headers: Map<String, String>) {
        headers["Referer"]?.let { addOption("--referer", it) }
        headers["User-Agent"]?.let { addOption("--user-agent", it) }
        headers.forEach { (name, value) ->
            if (name != "Referer" && name != "User-Agent") {
                addOption("--add-header", "$name:$value")
            }
        }
    }

    /**
     * Facebook page links already looked up anonymously. Kept longer than [infoCache]:
     * this holds a video id, not format URLs, so it does not go stale in minutes, and the
     * download that follows a pick should not have to look it up again.
     */
    private val publicVideoCache = ExpiringCache<String, PublicVideo>(ttlMs = TimeUnit.HOURS.toMillis(6))

    /**
     * Where a Facebook share or group link really points, looked up without the login;
     * see [FacebookLinks] for why. Null for every other link, and whenever the anonymous
     * lookup fails (a private group, for one): the link is then used as it is.
     */
    internal suspend fun findPublicVideo(context: Context, url: String): PublicVideo? {
        if (!FacebookLinks.needsPublicLookup(url)) return null
        publicVideoCache.get(url)?.let { return it }
        if (ensureReady(context).isFailure) return null

        return withContext(Dispatchers.IO) {
            try {
                // No cookies, on purpose: logged in, the page carries other videos too.
                val response = executeKillable(dumpJsonRequest(url))
                FacebookLinks.parsePublicVideo(response.out)?.also { publicVideoCache.put(url, it) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.i(TAG, "no public video behind ${SensitiveDataRedactor.redact(url)}: ${SensitiveDataRedactor.redact(e.message)}")
                null
            }
        }
    }

    /** The URL a download of [url] should run against, and whether it may use the login. */
    internal suspend fun downloadTarget(context: Context, url: String): DownloadTarget {
        val video = findPublicVideo(context, url) ?: return DownloadTarget(url, useCookies = true)
        return DownloadTarget(video.url, useCookies = !video.withoutCookies, title = video.title)
    }

    /**
     * yt-dlp's marker for "no options after this": everything that follows is read as a
     * URL, never as an option, however it starts.
     */
    internal const val END_OF_OPTIONS = "--"

    /**
     * The only way a [YoutubeDLRequest] should be made. youtubedl-android puts the URLs
     * straight after the options with nothing between them, so a "URL" that starts with
     * `-` would be read by yt-dlp as one more option, and some of its options write files,
     * fetch code or run commands. The link comes from places the app does not control —
     * a web page's markup, another app's share, a playlist's JSON — so the request ends its
     * options explicitly. The library adds its own options to the same list, and
     * [YoutubeDLRequest.buildCommand] always places this after them and before the URL.
     */
    internal fun requestFor(url: String): YoutubeDLRequest =
        YoutubeDLRequest(url).apply { addCommands(listOf(END_OF_OPTIONS)) }

    private fun dumpJsonRequest(url: String) = requestFor(url).apply {
        addOption("--no-playlist")
        addOption("--no-warnings")
        // What YoutubeDL.getInfo adds. That call takes no process id, so nothing
        // could kill it; its two steps are done here instead.
        addOption("--dump-json")
    }

    private suspend fun probe(
        context: Context,
        url: String,
        headers: Map<String, String>,
        withCookies: Boolean,
    ): String {
        val request = dumpJsonRequest(url).apply {
            applyHeaders(headers)
            if (withCookies) applyCookies(context, url)
        }
        return executeKillable(request).out
    }

    /** Resolves a page URL into title + available formats. */
    suspend fun fetchInfo(
        context: Context,
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): VideoInfo {
        peekCached(url)?.let { return it }

        val video = findPublicVideo(context, url)
        val target = video?.url ?: url

        return withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            var json = probe(context, target, headers, withCookies = video?.withoutCookies != true)
            var info = parseInfo(json)

            if (video != null && info.id != null && info.id != video.id) {
                // Even the video's own address went astray logged in. The anonymous
                // answer is the right video, if perhaps not the best quality; the
                // download has to stay anonymous with it.
                Log.w(TAG, "logged-in resolve of a Facebook video drifted; using it without the login")
                publicVideoCache.put(url, video.copy(withoutCookies = true))
                json = probe(context, target, headers, withCookies = false)
                info = parseInfo(json)
            }
            if (video?.title != null && FacebookLinks.isPlaceholderTitle(info.title)) {
                info = FacebookLinks.withTitle(json, video.title)
            }

            info.also {
                Log.i(TAG, "resolved ${SensitiveDataRedactor.redact(url)} in ${System.currentTimeMillis() - startedAt} ms")
                infoCache.put(url, it)
            }
        }
    }

    /**
     * Lists the videos in a playlist or channel without resolving each one's formats.
     * `--flat-playlist` is what keeps this to a single request instead of one per entry.
     */
    suspend fun fetchPlaylist(context: Context, url: String): PlaylistInfo =
        withContext(Dispatchers.IO) {
            val request = requestFor(url).apply {
                addOption("--flat-playlist")
                addOption("--no-warnings")
                addOption("-J")
                addOption("--playlist-end", PlaylistSupport.MAX_ENTRIES.toString())
                applyCookies(context, url)
            }
            val response = executeKillable(request)
            PlaylistSupport.parse(response.out)
        }

    /** The parse `YoutubeDL.getInfo` does, with the library's own mapper and messages. */
    private fun parseInfo(json: String): VideoInfo {
        val info: VideoInfo? = try {
            YoutubeDL.objectMapper.readValue(json, VideoInfo::class.java)
        } catch (e: IOException) {
            throw YoutubeDLException("Unable to parse video information", e)
        }
        return info ?: throw YoutubeDLException("Failed to fetch video information")
    }

    /**
     * Attaches the in-app browser's session for this host, if it has one. This is what
     * lets a logged-in Facebook or Instagram video actually download. A link from a
     * private tab gets that tab's own cookies (see [PrivateCookies]) and never the normal
     * tabs' cookie file.
     */
    fun YoutubeDLRequest.applyCookies(context: Context, url: String) {
        if (PrivateCookies.holds(url)) {
            applyCookieHeader(PrivateCookies.headerFor(url))
        } else {
            applyCookieFile(CookieJar.fileFor(context, url))
        }
    }

    /**
     * A private tab's cookies, as a request header rather than a file: nothing is written
     * anywhere. yt-dlp keeps a Cookie header to the address's own site.
     */
    fun YoutubeDLRequest.applyCookieHeader(cookies: String?) {
        cookies?.takeIf { it.isNotBlank() }?.let { addOption("--add-header", "Cookie:$it") }
    }

    /** [applyCookies] for a snapshot already looked up, so a request builder can stay pure. */
    fun YoutubeDLRequest.applyCookieFile(file: File?) {
        file?.let { addOption("--cookies", it.absolutePath) }
    }

    fun cancel(processId: String): Boolean = YoutubeDL.destroyProcessById(processId)
}
