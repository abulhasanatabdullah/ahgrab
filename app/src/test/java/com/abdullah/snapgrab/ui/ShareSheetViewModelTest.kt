package com.abdullah.snapgrab.ui

import androidx.lifecycle.ViewModelStore
import com.abdullah.snapgrab.core.DownloadOption
import com.abdullah.snapgrab.data.DownloadEntity
import com.abdullah.snapgrab.data.DownloadStatus
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** State changes of the single-video picker, with the engine and database faked. */
@OptIn(ExperimentalCoroutinesApi::class)
class ShareSheetViewModelTest {

    private val url = "https://youtu.be/aaaaaaaaaaa"
    private val option = DownloadOption(label = "720p", detail = "", selector = "bv*[height<=720]+ba/b")
    private val previous = DownloadEntity(
        id = 7,
        url = url,
        title = "Earlier",
        selector = "b",
        audioOnly = false,
        qualityLabel = "720p",
        status = DownloadStatus.COMPLETED,
        createdAt = 0,
    )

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

    private fun model(headers: Map<String, String> = emptyMap()) =
        store.obtain { ShareSheetViewModel(url, headers, source) }

    @Test
    fun `starts resolving, then shows the resolved info`() {
        val model = model()
        assertTrue(model.state.value.resolving)

        val info = VideoInfo()
        source.info.complete(info)

        assertSame(info, model.state.value.info)
        assertFalse(model.state.value.resolving)
        assertNull(model.state.value.error)
    }

    @Test
    fun `a cached link opens complete and is not resolved again`() {
        val info = VideoInfo()
        source.cached = info
        val model = model()

        assertSame(info, model.state.value.info)
        assertFalse(model.state.value.resolving)
        assertEquals(0, source.infoFetches)
    }

    @Test
    fun `the browser's headers reach the resolve`() {
        model(mapOf("Referer" to "https://example.com/"))
        assertEquals(mapOf("Referer" to "https://example.com/"), source.lastHeaders)
    }

    @Test
    fun `an engine that cannot start fails without a resolve`() {
        source.ready = false
        val model = model()

        assertEquals(ResolveFailure.EngineUnavailable, model.state.value.error)
        assertFalse(model.state.value.resolving)
        assertEquals(0, source.infoFetches)
    }

    @Test
    fun `a failed resolve keeps yt-dlp's message for mapping`() {
        val model = model()
        source.info.completeExceptionally(IllegalStateException("ERROR: Private video"))

        assertEquals(ResolveFailure.Error("ERROR: Private video"), model.state.value.error)
        assertNull(model.state.value.info)
        assertFalse(model.state.value.resolving)
    }

    /** ARCHITECTURE: the picker is usable before the resolve finishes. */
    @Test
    fun `a quality can be picked while the link is still resolving`() {
        val model = model()
        source.saved.complete(null)

        assertTrue(model.state.value.resolving)
        assertTrue(model.pick(option))
        assertNull(model.state.value.pendingOption)
    }

    @Test
    fun `a video saved before is held back for the duplicate question`() {
        val model = model()
        source.saved.complete(previous)

        assertEquals(previous, model.state.value.alreadySaved)
        assertFalse(model.pick(option))
        assertEquals(option, model.state.value.pendingOption)

        model.clearPending()
        assertNull(model.state.value.pendingOption)
    }

    @Test
    fun `the duplicate lookup does not wait for the resolve`() {
        val model = model()
        source.saved.complete(previous)

        assertTrue(model.state.value.resolving)
        assertEquals(previous, model.state.value.alreadySaved)
    }

    @Test
    fun `a download that will not fit waits for the space warning`() {
        val model = model()
        source.saved.complete(null)

        assertFalse(model.pick(option, fitsStorage = false))
        assertEquals(option, model.state.value.lowSpaceOption)

        model.clearLowSpace()
        assertNull(model.state.value.lowSpaceOption)
    }

    @Test
    fun `downloading anyway starts it when it was not saved before`() {
        val model = model()
        source.saved.complete(null)
        model.pick(option, fitsStorage = false)

        assertEquals(option, model.acceptLowSpace())
        assertNull(model.state.value.lowSpaceOption)
        assertNull(model.state.value.pendingOption)
    }

    /** Both questions are asked, one after the other, never one instead of the other. */
    @Test
    fun `downloading anyway still asks about an earlier save`() {
        val model = model()
        source.saved.complete(previous)
        model.pick(option, fitsStorage = false)

        assertNull(model.acceptLowSpace())
        assertNull(model.state.value.lowSpaceOption)
        assertEquals(option, model.state.value.pendingOption)
    }

    @Test
    fun `clearing the model cancels a resolve still in progress`() {
        model()
        assertFalse(source.fetchCancelled)

        store.clear()

        assertTrue(source.fetchCancelled)
    }
}
