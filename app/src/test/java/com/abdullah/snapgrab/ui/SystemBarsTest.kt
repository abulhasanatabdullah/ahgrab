package com.abdullah.snapgrab.ui

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SystemBarsTest {

    @Test
    fun `light theme has dark icons, except the status bar over Home's sky header`() {
        assertEquals(SystemBarIcons(lightStatusIcons = false, lightNavigationIcons = false), systemBarIcons(false, false))
        assertEquals(SystemBarIcons(lightStatusIcons = true, lightNavigationIcons = false), systemBarIcons(false, true))
    }

    @Test
    fun `dark theme has light icons everywhere`() {
        assertEquals(SystemBarIcons(lightStatusIcons = true, lightNavigationIcons = true), systemBarIcons(true, false))
        assertEquals(SystemBarIcons(lightStatusIcons = true, lightNavigationIcons = true), systemBarIcons(true, true))
    }

    @Test
    fun `withNight flips only the night bits`() {
        val day = Configuration().apply {
            uiMode = Configuration.UI_MODE_TYPE_NORMAL or Configuration.UI_MODE_NIGHT_NO
        }
        val night = day.withNight(true)
        assertTrue(night.isNight)
        assertEquals(Configuration.UI_MODE_TYPE_NORMAL, night.uiMode and Configuration.UI_MODE_TYPE_MASK)
        assertFalse(night.withNight(false).isNight)
        // Already right: the same object, so nothing downstream recomposes for it.
        assertSame(day, day.withNight(false))
    }
}
