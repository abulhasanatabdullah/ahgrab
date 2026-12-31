package com.abdullah.snapgrab.ui

import com.abdullah.snapgrab.core.AudioExtraction
import com.abdullah.snapgrab.data.DownloadEntity
import com.abdullah.snapgrab.data.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How a "Make MP3" row differs on Home and in the Downloads list: no Pause, no kept percentage. */
class ExtractionRowTest {

    private fun row(status: DownloadStatus, mp3: Boolean, progress: Int = 40) = DownloadEntity(
        url = "https://example.test/v",
        title = "Video",
        selector = if (mp3) AudioExtraction.selectorFor("content://media/external/video/media/1") else "bv*+ba/b",
        audioOnly = mp3,
        qualityLabel = "MP3",
        status = status,
        progress = progress,
        createdAt = 0,
    )

    @Test
    fun `a running download offers Pause, a running mp3 does not`() {
        assertTrue(offersPause(row(DownloadStatus.RUNNING, mp3 = false)))
        assertFalse(offersPause(row(DownloadStatus.RUNNING, mp3 = true)))
        DownloadStatus.entries.filter { it != DownloadStatus.RUNNING }.forEach {
            assertFalse(it.name, offersPause(row(it, mp3 = false)))
        }
    }

    @Test
    fun `a paused mp3 shows no progress, since Resume starts it over`() {
        assertEquals(0, shownProgress(row(DownloadStatus.PAUSED, mp3 = true)))
        assertEquals("a paused download keeps its place", 40, shownProgress(row(DownloadStatus.PAUSED, mp3 = false)))
        assertEquals("a running mp3 shows how far it is", 40, shownProgress(row(DownloadStatus.RUNNING, mp3 = true)))
    }
}
