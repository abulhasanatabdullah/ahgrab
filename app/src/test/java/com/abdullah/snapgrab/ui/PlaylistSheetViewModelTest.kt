package com.abdullah.snapgrab.ui

import androidx.lifecycle.ViewModelStore
import com.abdullah.snapgrab.core.OptionBuilder
import com.abdullah.snapgrab.core.PlaylistEntry
import com.abdullah.snapgrab.core.PlaylistInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** State changes of the batch picker, with the engine faked. */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistSheetViewModelTest {

    private val url = "https://www.youtube.com/playlist?list=PL123"
    private val a = PlaylistEntry(url = "https://youtu.be/aaaaaaaaaaa", title = "A", durationSeconds = 60)
    private val b = PlaylistEntry(url = "https://youtu.be/bbbbbbbbbbb", title = "B", durationSeconds = null)
    private val c = PlaylistEntry(url = "https://youtu.be/ccccccccccc", title = "C", durationSeconds = 5)

    private val store = ViewModelStore()
    private val source = FakeResolveSource()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        store.clear()
        Dispatchers.resetMain()
    }

    private fun model() = store.obtain { PlaylistSheetViewModel(url, source) }

    private fun loaded(vararg entries: PlaylistEntry, truncated: Boolean = false) = model().also {
        source.playlist.complete(PlaylistInfo("List", entries.toList(), truncated))
    }

    @Test
    fun `starts loading, then lists every entry ticked`() {
        val model = model()
        assertEquals(PlaylistState.Loading, model.state.value.load)

        source.playlist.complete(PlaylistInfo("List", listOf(a, b), truncated = true))

        assertEquals(PlaylistState.Ready("List", listOf(a, b), truncated = true), model.state.value.load)
        assertEquals(setOf(a.url, b.url), model.state.value.selected)
    }

    @Test
    fun `an empty listing is its own failure`() {
        val model = loaded()
        assertEquals(PlaylistState.Failed(ResolveFailure.EmptyPlaylist), model.state.value.load)
    }

    @Test
    fun `an engine that cannot start fails without a listing`() {
        source.ready = false
        val model = model()

        assertEquals(PlaylistState.Failed(ResolveFailure.EngineUnavailable), model.state.value.load)
        assertEquals(0, source.playlistFetches)
    }

    @Test
    fun `a failed listing keeps yt-dlp's message for mapping`() {
        val model = model()
        source.playlist.completeExceptionally(IllegalStateException("ERROR: This channel does not exist"))

        assertEquals(
            PlaylistState.Failed(ResolveFailure.Error("ERROR: This channel does not exist")),
            model.state.value.load,
        )
    }

    @Test
    fun `ticks can be toggled and set`() {
        val model = loaded(a, b)

        model.toggle(a.url)
        assertEquals(setOf(b.url), model.state.value.selected)
        model.toggle(a.url)
        assertEquals(setOf(a.url, b.url), model.state.value.selected)
        model.setSelected(b.url, false)
        assertEquals(setOf(a.url), model.state.value.selected)
    }

    @Test
    fun `select all and none cover the whole listing`() {
        val model = loaded(a, b, c)

        model.selectAll(false)
        assertTrue(model.state.value.selected.isEmpty())
        model.selectAll(true)
        assertEquals(setOf(a.url, b.url, c.url), model.state.value.selected)
    }

    @Test
    fun `the picked entries keep the listing's order`() {
        val model = loaded(a, b, c)
        model.selectAll(false)
        model.toggle(c.url)
        model.toggle(a.url)

        assertEquals(listOf(a, c), model.picked())
    }

    @Test
    fun `nothing is picked before the listing arrives`() {
        assertEquals(emptyList<PlaylistEntry>(), model().picked())
    }

    @Test
    fun `the chosen quality is kept`() {
        val model = loaded(a)
        val audio = OptionBuilder.generic().last()

        model.chooseQuality(audio)

        assertEquals(audio, model.state.value.quality)
    }

    @Test
    fun `clearing the model cancels a listing still in progress`() {
        model()
        store.clear()
        assertTrue(source.fetchCancelled)
    }

    @Test
    fun `pasted links are listed at once, ticked, with no listing read`() {
        val model = store.obtain {
            PlaylistSheetViewModel("", source, PlaylistInfo("Links", listOf(a, b), truncated = false))
        }

        assertEquals(PlaylistState.Ready("Links", listOf(a, b), truncated = false), model.state.value.load)
        assertEquals(setOf(a.url, b.url), model.state.value.selected)
        assertEquals(0, source.playlistFetches)
    }

    @Test
    fun `a playlist among pasted links is never ticked`() {
        val list = PlaylistEntry(url, url, null)
        val model = store.obtain {
            PlaylistSheetViewModel("", source, PlaylistInfo("Links", listOf(a, list), truncated = false))
        }
        assertEquals(setOf(url), model.state.value.blocked)
        assertEquals(setOf(a.url), model.state.value.selected)

        model.selectAll(false)
        model.selectAll(true)

        assertEquals(listOf(a), model.picked())
    }
}
