package com.abdullah.snapgrab.ui

import com.abdullah.snapgrab.core.PlaylistDedup
import com.abdullah.snapgrab.core.PlaylistDedup.SkipReason
import com.abdullah.snapgrab.core.PlaylistEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Builds the line from string resources, so Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaylistSkipSummaryTest {

    private val resources get() = RuntimeEnvironment.getApplication().resources

    private fun entries(n: Int) = List(n) { PlaylistEntry("https://example.test/$it", "v$it", null) }

    @Test
    fun `nothing skipped says nothing`() {
        assertNull(playlistSkipSummary(resources, PlaylistDedup.Result(entries(3), emptyMap())))
    }

    @Test
    fun `skips are counted by reason`() {
        val result = PlaylistDedup.Result(
            toQueue = entries(7),
            skipped = mapOf(SkipReason.ALREADY_SAVED to 2, SkipReason.REPEATED to 1),
        )
        assertEquals(
            "Queued 7. Skipped 3: already saved 2, repeated in this playlist 1.",
            playlistSkipSummary(resources, result),
        )
    }

    @Test
    fun `everything skipped says there was nothing new`() {
        val result = PlaylistDedup.Result(
            toQueue = emptyList(),
            skipped = mapOf(SkipReason.IN_PROGRESS to 4),
        )
        assertEquals(
            "Nothing new to download: already downloading 4.",
            playlistSkipSummary(resources, result),
        )
    }
}
