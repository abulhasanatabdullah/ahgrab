package com.abdullah.snapgrab.core

import com.abdullah.snapgrab.core.PlaylistDedup.SkipReason
import org.junit.Assert.assertEquals
import org.junit.Test

/** Pure set logic over DownloadKey, so plain JUnit. */
class PlaylistDedupTest {

    private fun entry(url: String) = PlaylistEntry(url = url, title = url, durationSeconds = null)

    private fun key(url: String) = DownloadKey.normalize(url)

    @Test
    fun `new videos are all queued`() {
        val entries = listOf(entry("https://youtu.be/aaaaaaaaaaa"), entry("https://youtu.be/bbbbbbbbbbb"))
        val result = PlaylistDedup.partition(entries, savedKeys = emptySet(), inProgressKeys = emptySet())
        assertEquals(entries, result.toQueue)
        assertEquals(0, result.skippedCount)
    }

    /** Same rule as the single-video warning: a different address for the same video matches. */
    @Test
    fun `a video saved before is skipped even under another address`() {
        val saved = setOf(key("https://www.youtube.com/watch?v=aaaaaaaaaaa"))
        val result = PlaylistDedup.partition(
            listOf(entry("https://youtu.be/aaaaaaaaaaa?si=share"), entry("https://youtu.be/bbbbbbbbbbb")),
            savedKeys = saved,
            inProgressKeys = emptySet(),
        )
        assertEquals(listOf("https://youtu.be/bbbbbbbbbbb"), result.toQueue.map { it.url })
        assertEquals(mapOf(SkipReason.ALREADY_SAVED to 1), result.skipped)
    }

    @Test
    fun `a video already queued, downloading or paused is skipped`() {
        val result = PlaylistDedup.partition(
            listOf(entry("https://youtu.be/aaaaaaaaaaa")),
            savedKeys = emptySet(),
            inProgressKeys = setOf(key("https://youtu.be/aaaaaaaaaaa")),
        )
        assertEquals(emptyList<PlaylistEntry>(), result.toQueue)
        assertEquals(mapOf(SkipReason.IN_PROGRESS to 1), result.skipped)
    }

    @Test
    fun `a video listed twice in the playlist is queued once`() {
        val result = PlaylistDedup.partition(
            listOf(
                entry("https://www.youtube.com/watch?v=aaaaaaaaaaa"),
                entry("https://youtu.be/aaaaaaaaaaa"),
                entry("https://youtu.be/bbbbbbbbbbb"),
            ),
            savedKeys = emptySet(),
            inProgressKeys = emptySet(),
        )
        assertEquals(2, result.toQueue.size)
        assertEquals("https://www.youtube.com/watch?v=aaaaaaaaaaa", result.toQueue.first().url)
        assertEquals(mapOf(SkipReason.REPEATED to 1), result.skipped)
    }

    /** Each copy is counted under one reason only. */
    @Test
    fun `two copies of a saved video count as already saved, not also as repeated`() {
        val result = PlaylistDedup.partition(
            listOf(entry("https://youtu.be/aaaaaaaaaaa"), entry("https://youtu.be/aaaaaaaaaaa")),
            savedKeys = setOf(key("https://youtu.be/aaaaaaaaaaa")),
            inProgressKeys = emptySet(),
        )
        assertEquals(mapOf(SkipReason.ALREADY_SAVED to 2), result.skipped)
    }

    /** Saved wins over in progress: the user has the file, which is the stronger reason. */
    @Test
    fun `saved is reported ahead of in progress`() {
        val k = key("https://youtu.be/aaaaaaaaaaa")
        val result = PlaylistDedup.partition(
            listOf(entry("https://youtu.be/aaaaaaaaaaa")),
            savedKeys = setOf(k),
            inProgressKeys = setOf(k),
        )
        assertEquals(mapOf(SkipReason.ALREADY_SAVED to 1), result.skipped)
    }

    @Test
    fun `a link that normalises to nothing is never called a duplicate`() {
        val result = PlaylistDedup.partition(
            listOf(entry(" "), entry(" ")),
            savedKeys = setOf(""),
            inProgressKeys = setOf(""),
        )
        assertEquals(2, result.toQueue.size)
    }
}
