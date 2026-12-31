package com.abdullah.snapgrab

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Proves the harness itself works before anything depends on it: Android's Uri parser,
 * a real Context for string lookup, and org.json all resolving on the JVM.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmokeTest {

    @Test
    fun `android Uri parses on the jvm`() {
        assertEquals("master.m3u8", Uri.parse("https://x.test/hls/master.m3u8?t=1").lastPathSegment)
        assertEquals("x.test", Uri.parse("https://x.test/hls/master.m3u8").host)
    }

    @Test
    fun `resources resolve through a real context`() {
        assertEquals("AHGrab", RuntimeEnvironment.getApplication().getString(R.string.app_name))
    }

    @Test
    fun `org json is the real implementation`() {
        val json = org.json.JSONObject().put("Referer", "https://x.test/")
        assertEquals("https://x.test/", org.json.JSONObject(json.toString()).optString("Referer"))
    }
}
