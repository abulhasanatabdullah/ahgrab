package com.abdullah.snapgrab.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.abdullah.snapgrab.core.DownloadOption
import com.abdullah.snapgrab.data.DownloadEntity
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class ShareSheetState(
    val info: VideoInfo? = null,
    val error: ResolveFailure? = null,
    /** Null means this video has not been saved before (or the lookup has not finished). */
    val alreadySaved: DownloadEntity? = null,
    /** A quality tapped while [alreadySaved] is set, waiting on the duplicate question. */
    val pendingOption: DownloadOption? = null,
    /** A quality tapped that may not fit in the free space, waiting on the warning. */
    val lowSpaceOption: DownloadOption? = null,
) {
    /**
     * Still waiting on the resolve. The picker does not wait with it: the generic ladder
     * is tappable the whole time.
     */
    val resolving: Boolean get() = info == null && error == null
}

/**
 * The single-video picker's state, kept out of composition so the resolve — a fresh
 * Python process, seconds before it does any work — survives the activity being
 * recreated instead of starting again. Clearing this ViewModel cancels the resolve,
 * which kills its process.
 */
internal class ShareSheetViewModel(
    private val url: String,
    private val headers: Map<String, String>,
    private val source: ResolveSource,
) : ViewModel() {

    // A recently resolved link opens instantly.
    private val _state = MutableStateFlow(ShareSheetState(info = source.cachedInfo(url)))
    val state: StateFlow<ShareSheetState> = _state.asStateFlow()

    init {
        if (_state.value.info == null) viewModelScope.launch { resolve() }
        // Looked up while the link resolves, so tapping a quality never has to wait on
        // the database.
        viewModelScope.launch {
            val saved = source.findSaved(url)
            _state.update { it.copy(alreadySaved = saved) }
        }
    }

    private suspend fun resolve() {
        try {
            if (!source.engineReady()) {
                _state.update { it.copy(error = ResolveFailure.EngineUnavailable) }
                return
            }
            val info = source.fetchInfo(url, headers)
            _state.update { it.copy(info = info) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            _state.update { it.copy(error = ResolveFailure.Error(t.message)) }
        }
    }

    /**
     * True when [option] should download straight away. Two things hold it back until the
     * user answers. A download that will not fit ([fitsStorage] false) waits as
     * [ShareSheetState.lowSpaceOption]: it is still allowed, since the user may be about
     * to free space, but not silently, since it would fail partway after spending the
     * data. And downloading the same thing twice by accident is easy and wastes a lot of
     * data, so a previous save holds it back as [ShareSheetState.pendingOption].
     */
    fun pick(option: DownloadOption, fitsStorage: Boolean = true): Boolean {
        if (!fitsStorage) {
            _state.update { it.copy(lowSpaceOption = option) }
            return false
        }
        if (_state.value.alreadySaved == null) return true
        _state.update { it.copy(pendingOption = option) }
        return false
    }

    /**
     * The user chose to download despite the space warning. Returns the option when it
     * should start now; null when it moved on to the duplicate question (or there was none).
     */
    fun acceptLowSpace(): DownloadOption? {
        val option = _state.value.lowSpaceOption ?: return null
        _state.update { it.copy(lowSpaceOption = null) }
        return option.takeIf { pick(it) }
    }

    fun clearLowSpace() {
        _state.update { it.copy(lowSpaceOption = null) }
    }

    fun clearPending() {
        _state.update { it.copy(pendingOption = null) }
    }
}
