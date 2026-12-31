package com.abdullah.snapgrab.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abdullah.snapgrab.core.DownloadOption
import com.abdullah.snapgrab.core.OptionBuilder
import com.abdullah.snapgrab.core.PlaylistEntry
import com.abdullah.snapgrab.core.PlaylistInfo
import com.abdullah.snapgrab.core.PlaylistSupport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal sealed interface PlaylistState {
    data object Loading : PlaylistState

    data class Ready(val title: String, val entries: List<PlaylistEntry>, val truncated: Boolean) :
        PlaylistState

    data class Failed(val failure: ResolveFailure) : PlaylistState
}

internal data class PlaylistSheetState(
    val load: PlaylistState = PlaylistState.Loading,
    /** Urls of the ticked entries. */
    val selected: Set<String> = emptySet(),
    val quality: DownloadOption = OptionBuilder.generic().first(),
    /** Urls that are listed but cannot be ticked: a playlist among pasted links. */
    val blocked: Set<String> = emptySet(),
)

/**
 * The batch picker's state. Like [ShareSheetViewModel], it keeps the listing — and the
 * user's ticks and quality — across the activity being recreated, and clearing it kills
 * a listing still in progress.
 *
 * With [links] the list is already known — several links pasted or shared together — and
 * nothing is read for it: each name arrives when that link is downloaded.
 */
internal class PlaylistSheetViewModel(
    private val url: String,
    private val source: ResolveSource,
    links: PlaylistInfo? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(PlaylistSheetState())
    val state: StateFlow<PlaylistSheetState> = _state.asStateFlow()

    init {
        if (links == null) {
            viewModelScope.launch { load() }
        } else {
            listLinks(links)
            // Brings a stale engine up to date, as opening either other picker does.
            viewModelScope.launch { source.engineReady() }
        }
    }

    private fun listLinks(links: PlaylistInfo) {
        // A playlist would download every video in it under one row, so it stays out.
        val blocked = links.entries.map { it.url }.filter(PlaylistSupport::isPlaylistUrl).toSet()
        _state.update {
            it.copy(
                load = PlaylistState.Ready(links.title, links.entries, links.truncated),
                selected = links.entries.map { e -> e.url }.toSet() - blocked,
                blocked = blocked,
            )
        }
    }

    private suspend fun load() {
        val next = try {
            if (!source.engineReady()) {
                PlaylistState.Failed(ResolveFailure.EngineUnavailable)
            } else {
                val playlist = source.fetchPlaylist(url)
                if (playlist.entries.isEmpty()) {
                    PlaylistState.Failed(ResolveFailure.EmptyPlaylist)
                } else {
                    PlaylistState.Ready(playlist.title, playlist.entries, playlist.truncated)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            // Enumerating a channel fails the same ways a single video does, so the
            // batch picker gets the same mapped message.
            PlaylistState.Failed(ResolveFailure.Error(t.message))
        }
        _state.update { current ->
            // Everything starts ticked.
            val selected = (next as? PlaylistState.Ready)?.entries?.map { it.url }?.toSet()
            current.copy(load = next, selected = selected ?: current.selected)
        }
    }

    fun setSelected(entryUrl: String, selected: Boolean) {
        _state.update { it.copy(selected = if (selected) it.selected + entryUrl else it.selected - entryUrl) }
    }

    fun toggle(entryUrl: String) {
        setSelected(entryUrl, entryUrl !in _state.value.selected)
    }

    fun selectAll(selected: Boolean) {
        val ready = _state.value.load as? PlaylistState.Ready ?: return
        _state.update {
            it.copy(selected = if (selected) ready.entries.map { e -> e.url }.toSet() - it.blocked else emptySet())
        }
    }

    fun chooseQuality(option: DownloadOption) {
        _state.update { it.copy(quality = option) }
    }

    /** The ticked entries, in listing order. */
    fun picked(): List<PlaylistEntry> {
        val current = _state.value
        val ready = current.load as? PlaylistState.Ready ?: return emptyList()
        return ready.entries.filter { it.url in current.selected }
    }
}
