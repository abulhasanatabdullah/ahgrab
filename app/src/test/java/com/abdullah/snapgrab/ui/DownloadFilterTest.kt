package com.abdullah.snapgrab.ui

import com.abdullah.snapgrab.data.DownloadEntity
import com.abdullah.snapgrab.data.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which downloads each chip on the Downloads screen shows. */
class DownloadFilterTest {

    private fun shownBy(filter: DownloadFilter): Set<DownloadStatus> =
        DownloadStatus.entries.filterTo(mutableSetOf()) { filter.matches(it) }

    @Test
    fun `All shows every download`() {
        assertEquals(DownloadStatus.entries.toSet(), shownBy(DownloadFilter.All))
    }

    /**
     * Paused (and waiting for Wi-Fi, which is stored as a pause) is unfinished, so it sits
     * with the running ones, where Resume is.
     */
    @Test
    fun `Unfinished shows everything not finished, paused included`() {
        assertEquals(
            setOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING, DownloadStatus.PAUSED),
            shownBy(DownloadFilter.Unfinished),
        )
    }

    /**
     * The chip is not called "Active": Home's "In progress" card and the tab's badge count
     * only what is running or queued, and the same word must not mean two things.
     */
    @Test
    fun `Unfinished is wider than what the badge counts`() {
        val badge = DownloadStatus.entries.filterTo(mutableSetOf()) { it.isActive }
        val unfinished = shownBy(DownloadFilter.Unfinished)
        assertEquals(setOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING), badge)
        assertEquals(setOf(DownloadStatus.PAUSED), unfinished - badge)
    }

    @Test
    fun `Saved shows only completed downloads`() {
        assertEquals(setOf(DownloadStatus.COMPLETED), shownBy(DownloadFilter.Saved))
    }

    @Test
    fun `Failed or cancelled shows failed and cancelled downloads`() {
        assertEquals(
            setOf(DownloadStatus.FAILED, DownloadStatus.CANCELLED),
            shownBy(DownloadFilter.FailedOrCancelled),
        )
    }

    /** Unfinished, Saved and Failed-or-cancelled cover every download exactly once. */
    @Test
    fun `the three narrow filters split the list without overlap`() {
        val narrow = listOf(DownloadFilter.Unfinished, DownloadFilter.Saved, DownloadFilter.FailedOrCancelled)
        DownloadStatus.entries.forEach { status ->
            assertEquals(status.name, 1, narrow.count { it.matches(status) })
        }
    }

    private fun row(id: Long, status: DownloadStatus, audioOnly: Boolean) = DownloadEntity(
        id = id, url = "https://example.test/$id", title = "Row $id", selector = "b",
        audioOnly = audioOnly, qualityLabel = "720p", status = status, createdAt = id,
    )

    private val rows = listOf(
        row(1, DownloadStatus.COMPLETED, audioOnly = false),
        row(2, DownloadStatus.COMPLETED, audioOnly = true),
        row(3, DownloadStatus.COMPLETED, audioOnly = true),
        row(4, DownloadStatus.RUNNING, audioOnly = true),
        row(5, DownloadStatus.FAILED, audioOnly = false),
    )

    private fun ids(filter: DownloadFilter, kind: DownloadKind) = rows.matching(filter, kind).map { it.id }

    @Test
    fun `Videos and Audio split the list without overlap`() {
        listOf(true, false).forEach { audioOnly ->
            assertEquals(1, listOf(DownloadKind.Video, DownloadKind.Audio).count { it.matches(audioOnly) })
            assertEquals(true, DownloadKind.All.matches(audioOnly))
        }
    }

    @Test
    fun `both choices apply together`() {
        assertEquals(listOf(2L, 3L), ids(DownloadFilter.Saved, DownloadKind.Audio))
        assertEquals(listOf(1L), ids(DownloadFilter.Saved, DownloadKind.Video))
        assertEquals(listOf(1L, 5L), ids(DownloadFilter.All, DownloadKind.Video))
        assertEquals(listOf(4L), ids(DownloadFilter.Unfinished, DownloadKind.Audio))
        assertEquals(emptyList<Long>(), ids(DownloadFilter.Unfinished, DownloadKind.Video))
    }
}
