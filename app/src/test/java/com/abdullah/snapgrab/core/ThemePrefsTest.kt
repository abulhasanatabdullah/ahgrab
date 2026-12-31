package com.abdullah.snapgrab.core

import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemePrefsTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    // The flow is a process-wide singleton; each test starts from the file.
    @Before
    @After
    fun reset() = ThemePrefs.resetForTest()

    @Test
    fun `the default is to follow the phone`() {
        assertEquals(ThemeMode.System, ThemePrefs.current(context))
    }

    @Test
    fun `a choice is stored and survives a restart`() {
        ThemePrefs.setMode(context, ThemeMode.Dark)
        ThemePrefs.resetForTest()
        assertEquals(ThemeMode.Dark, ThemePrefs.current(context))
    }

    /** Settings and every open screen read the same flow, so a change shows at once. */
    @Test
    fun `a change reaches the flow straight away`() {
        val flow = ThemePrefs.mode(context)
        ThemePrefs.setMode(context, ThemeMode.Light)
        assertEquals(ThemeMode.Light, flow.value)
        ThemePrefs.setMode(context, ThemeMode.System)
        assertEquals(ThemeMode.System, flow.value)
    }

    @Test
    fun `an unknown stored value reads as System`() {
        context.getSharedPreferences("appearance_prefs", Context.MODE_PRIVATE)
            .edit().putString("theme_mode", "Sepia").commit()
        assertEquals(ThemeMode.System, ThemePrefs.current(context))
        assertEquals(ThemeMode.System, ThemeMode.fromStored(null))
    }

    @Test
    fun `System follows the phone, Light and Dark ignore it`() {
        assertTrue(ThemeMode.System.isDark(systemIsDark = true))
        assertFalse(ThemeMode.System.isDark(systemIsDark = false))
        assertFalse(ThemeMode.Light.isDark(systemIsDark = true))
        assertFalse(ThemeMode.Light.isDark(systemIsDark = false))
        assertTrue(ThemeMode.Dark.isDark(systemIsDark = true))
        assertTrue(ThemeMode.Dark.isDark(systemIsDark = false))
    }

    /** What Android 12+ is told: Auto is UiModeManager's "follow the phone". */
    @Test
    fun `each mode maps to the matching system night mode`() {
        assertEquals(android.app.UiModeManager.MODE_NIGHT_AUTO, ThemeMode.System.uiModeManagerValue)
        assertEquals(android.app.UiModeManager.MODE_NIGHT_NO, ThemeMode.Light.uiModeManagerValue)
        assertEquals(android.app.UiModeManager.MODE_NIGHT_YES, ThemeMode.Dark.uiModeManagerValue)
    }
}
