package com.abdullah.snapgrab.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.abdullah.snapgrab.core.PlaylistInfo
import com.abdullah.snapgrab.data.DownloadEntity
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred

/**
 * Stands in for yt-dlp and the database. Each fetch waits until the test completes its
 * deferred, so a test decides when a "resolve" finishes — or that it never does.
 */
internal class FakeResolveSource(
    var cached: VideoInfo? = null,
    var ready: Boolean = true,
) : ResolveSource {
    val info = CompletableDeferred<VideoInfo>()
    val playlist = CompletableDeferred<PlaylistInfo>()
    val saved = CompletableDeferred<DownloadEntity?>()

    var infoFetches = 0
    var playlistFetches = 0
    var lastHeaders: Map<String, String>? = null

    /** Set when a fetch in progress was cancelled — the point at which yt-dlp is killed. */
    var fetchCancelled = false

    override fun cachedInfo(url: String): VideoInfo? = cached

    override suspend fun engineReady(): Boolean = ready

    override suspend fun fetchInfo(url: String, headers: Map<String, String>): VideoInfo {
        infoFetches++
        lastHeaders = headers
        return awaitTracked(info)
    }

    override suspend fun fetchPlaylist(url: String): PlaylistInfo {
        playlistFetches++
        return awaitTracked(playlist)
    }

    override suspend fun findSaved(url: String): DownloadEntity? = saved.await()

    private suspend fun <T> awaitTracked(result: CompletableDeferred<T>): T = try {
        result.await()
    } catch (cancelled: CancellationException) {
        fetchCancelled = true
        throw cancelled
    }
}

/** Creates a ViewModel in [this] store, the way `viewModel()` does in composition. */
internal inline fun <reified VM : ViewModel> ViewModelStore.obtain(crossinline create: () -> VM): VM =
    ViewModelProvider(
        this,
        object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
        },
    )[VM::class.java]
