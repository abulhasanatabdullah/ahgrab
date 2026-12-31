package com.abdullah.snapgrab.core

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** SharedPreferences needs a Context, hence Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadPrefsTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `defaults are any network, unlimited, no subtitles`() {
        assertFalse(DownloadPrefs.wifiOnly(context))
        assertEquals(0, DownloadPrefs.speedLimitKib(context))
        assertFalse(DownloadPrefs.subtitles(context))
    }

    @Test
    fun `choices are stored and read back`() {
        DownloadPrefs.setWifiOnly(context, true)
        DownloadPrefs.setSpeedLimitKib(context, 1024)
        DownloadPrefs.setSubtitles(context, true)

        assertTrue(DownloadPrefs.wifiOnly(context))
        assertEquals(1024, DownloadPrefs.speedLimitKib(context))
        assertTrue(DownloadPrefs.subtitles(context))
    }

    @Test
    fun `only the offered speed limits can be stored`() {
        assertThrows(IllegalArgumentException::class.java) { DownloadPrefs.setSpeedLimitKib(context, 300) }
    }

    /** A value an older or newer build left behind is treated as unlimited, not used raw. */
    @Test
    fun `an unknown stored speed limit reads as unlimited`() {
        context.getSharedPreferences("download_prefs", Context.MODE_PRIVATE)
            .edit().putInt("speed_limit_kib", 777).commit()
        assertEquals(0, DownloadPrefs.speedLimitKib(context))
    }

    @Test
    fun `rows waiting for Wi-Fi are remembered until cleared`() {
        DownloadPrefs.markWaitingForWifi(context, 3)
        DownloadPrefs.markWaitingForWifi(context, 7)
        DownloadPrefs.clearWaitingForWifi(context, 3)
        assertEquals(setOf(7L), DownloadPrefs.waitingForWifi(context))
    }

    @Test
    fun `wifi only blocks downloading off Wi-Fi and nothing else`() {
        assertTrue(NetworkPolicy.allowsDownload(wifiOnly = false, onWifi = false))
        assertTrue(NetworkPolicy.allowsDownload(wifiOnly = false, onWifi = true))
        assertTrue(NetworkPolicy.allowsDownload(wifiOnly = true, onWifi = true))
        assertFalse(NetworkPolicy.allowsDownload(wifiOnly = true, onWifi = false))
    }
}
