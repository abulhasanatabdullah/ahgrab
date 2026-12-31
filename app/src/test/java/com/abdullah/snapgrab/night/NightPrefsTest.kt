package com.abdullah.snapgrab.night

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The stored night settings and night rows, and that they survive being read back cold. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NightPrefsTest {

    private val app = RuntimeEnvironment.getApplication()

    @Test
    fun `the default night is 1 AM to 7 AM with the end on`() {
        assertEquals(NightWindow(60, 420), NightPrefs.window(app))
    }

    @Test
    fun `settings are kept, and the end time is kept while the end is off`() {
        NightPrefs.setStart(app, 23 * 60)
        NightPrefs.setEnd(app, 5 * 60 + 30)
        NightPrefs.setEndEnabled(app, false)
        assertEquals(NightWindow(23 * 60, null), NightPrefs.window(app))
        assertEquals(5 * 60 + 30, NightPrefs.endMinute(app))
        NightPrefs.setEndEnabled(app, true)
        assertEquals(NightWindow(23 * 60, 5 * 60 + 30), NightPrefs.window(app))
    }

    @Test
    fun `a stored value out of range reads as the default`() {
        app.getSharedPreferences("night_prefs", Context.MODE_PRIVATE).edit()
            .putInt("start_minute", 5000).putInt("end_minute", -3).commit()
        assertEquals(NightWindow(60, 420), NightPrefs.window(app))
    }

    @Test
    fun `night rows are added and removed, and removing says whether it was listed`() {
        val before = NightPrefs.changes().value
        NightPrefs.add(app, 4)
        NightPrefs.add(app, 9)
        assertEquals(setOf(4L, 9L), NightPrefs.ids(app))
        assertTrue(NightPrefs.remove(app, 4))
        assertFalse(NightPrefs.remove(app, 4))
        assertTrue(NightPrefs.contains(app, 9))
        assertFalse(NightPrefs.contains(app, 4))
        // Every real change is announced to the screens; a no-op is not.
        assertEquals(before + 3, NightPrefs.changes().value)
    }

    @Test
    fun `nothing is listed on a fresh install`() {
        assertTrue(NightPrefs.ids(app).isEmpty())
    }
}
