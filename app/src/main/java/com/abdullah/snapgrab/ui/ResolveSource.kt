package com.abdullah.snapgrab.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.core.DownloadError
import com.abdullah.snapgrab.core.EngineFreshness
import com.abdullah.snapgrab.core.PlaylistInfo
import com.abdullah.snapgrab.core.YtDlp
import com.abdullah.snapgrab.data.DownloadEntity
import com.abdullah.snapgrab.data.DownloadRepository
import com.yausername.youtubedl_android.mapper.VideoInfo

/**
 * Everything the pickers' ViewModels fetch, behind one seam so their state changes can
 * be tested without an engine or a database.
 */
internal interface ResolveSource {
    /** A recent resolve of this link, which lets the picker open complete. */
    fun cachedInfo(url: String): VideoInfo?

    /** False when the engine could not be unpacked; nothing can be resolved then. */
    suspend fun engineReady(): Boolean

    suspend fun fetchInfo(url: String, headers: Map<String, String>): VideoInfo

    suspend fun fetchPlaylist(url: String): PlaylistInfo

    /** The completed download of this same video, if there is one. */
    suspend fun findSaved(url: String): DownloadEntity?
}

/** The real thing. Holds only the application context, so a ViewModel may keep it. */
internal class YtDlpResolveSource(context: Context) : ResolveSource {
    private val app = context.applicationContext

    override fun cachedInfo(url: String): VideoInfo? = YtDlp.peekCached(url)

    /** Also brings a stale engine up to date first; see [EngineFreshness]. */
    override suspend fun engineReady(): Boolean =
        YtDlp.ensureReady(app).onSuccess { EngineFreshness.refreshIfStale(app) }.isSuccess

    override suspend fun fetchInfo(url: String, headers: Map<String, String>): VideoInfo =
        YtDlp.fetchInfo(app, url, headers)

    override suspend fun fetchPlaylist(url: String): PlaylistInfo = YtDlp.fetchPlaylist(app, url)

    override suspend fun findSaved(url: String): DownloadEntity? =
        DownloadRepository.get(app).findCompletedMatching(url)
}

/**
 * Why a link could not be resolved. Kept as a reason rather than a sentence: a ViewModel
 * outlives a language change, and the sentence is worded when it is shown.
 */
internal sealed interface ResolveFailure {
    data object EngineUnavailable : ResolveFailure

    data object EmptyPlaylist : ResolveFailure

    /** yt-dlp's own message, mapped by [DownloadError] when shown. */
    data class Error(val raw: String?) : ResolveFailure
}

@Composable
internal fun ResolveFailure.text(): String = when (this) {
    ResolveFailure.EngineUnavailable -> stringResource(R.string.error_engine)
    ResolveFailure.EmptyPlaylist -> stringResource(R.string.playlist_empty)
    // A resolve fails for the same reasons a download does — private video, sign-in
    // needed, stale extractor — so it gets the same answer rather than yt-dlp's raw
    // last line.
    is ResolveFailure.Error -> {
        val context = LocalContext.current
        remember(raw, context) { DownloadError.describe(context, raw) }
    }
}
