package com.abdullah.snapgrab.ui

import com.abdullah.snapgrab.data.DownloadStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a download's bar animates by itself: only while it is running with no percentage yet. */
class ProgressBarTest {

    @Test
    fun `a running download with no percentage yet moves`() {
        assertTrue(progressBarMoves(DownloadStatus.RUNNING, 0))
    }

    @Test
    fun `a running download with a percentage shows it instead`() {
        assertFalse(progressBarMoves(DownloadStatus.RUNNING, 42))
    }

    /** A moving bar reads as "working on it"; a queued download has not started. */
    @Test
    fun `a queued download stays still`() {
        assertFalse(progressBarMoves(DownloadStatus.QUEUED, 0))
    }

    @Test
    fun `a paused download stays still, even at 0 percent`() {
        assertFalse(progressBarMoves(DownloadStatus.PAUSED, 0))
        assertFalse(progressBarMoves(DownloadStatus.PAUSED, 30))
    }
}
