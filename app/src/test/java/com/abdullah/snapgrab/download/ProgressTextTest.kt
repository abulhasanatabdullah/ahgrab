package com.abdullah.snapgrab.download

import android.content.res.Resources
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** yt-dlp's progress lines, as the downloads list and the notification show them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProgressTextTest {

    private val resources: Resources get() = RuntimeEnvironment.getApplication().resources

    /** Without the invisible word joiner that keeps "MB/s" on one line. */
    private fun localize(line: String) = ProgressText.localize(line, resources).replace("⁠", "")

    @Test
    fun `a speed is never split at its slash`() {
        val text = ProgressText.localize("41.7% of 29.28MiB at 579.87KiB/s", resources)
        assertEquals(true, text.endsWith("KB/⁠s"))
    }

    @Test
    fun `percent, size, speed and time left`() {
        assertEquals(
            "41% of 29.3 MB · 580 KB/s · 0:30 left",
            localize("  41.7% of   29.28MiB at  579.87KiB/s ETA 00:30"),
        )
    }

    @Test
    @Config(qualifiers = "bn")
    fun `in bengali, with bengali digits`() {
        assertEquals(
            "২৯.৩ MB-এর ৪১% · ৫৮০ KB/s · ০:৩০ বাকি",
            localize("  41.7% of   29.28MiB at  579.87KiB/s ETA 00:30"),
        )
    }

    @Test
    fun `an estimated size of a fragmented stream`() {
        assertEquals(
            "5% of 100 MB · 1.0 MB/s · 1:30 left",
            localize("5.0% of ~ 100.00MiB at  1.00MiB/s ETA 01:30 (frag 3/60)"),
        )
    }

    @Test
    fun `hours in the time left`() {
        assertEquals("1% of 3.2 GB · 50.0 KB/s · 1:02:03 left", localize("1.0% of 3.20GiB at 50.00KiB/s ETA 01:02:03"))
    }

    @Test
    fun `an unknown speed or time left is left out`() {
        assertEquals("10% of 5.0 MB", localize("10.0% of 5.00MiB at Unknown B/s ETA Unknown"))
    }

    @Test
    fun `the finished line keeps percent and size`() {
        assertEquals("100% of 29.3 MB", localize("100% of   29.28MiB in 00:00:52 at 570.00KiB/s"))
    }

    @Test
    fun `a line it does not know is shown as it is`() {
        assertEquals("10.0% of Unknown size", localize("10.0% of Unknown size"))
    }
}
