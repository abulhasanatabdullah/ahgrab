package com.abdullah.snapgrab.tile

import android.content.Context
import android.content.Intent
import android.content.ComponentName
import android.service.quicksettings.Tile
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.ui.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuickTileTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun `the tile opens the main screen marked as coming from the tile`() {
        val intent = QuickTile.launchIntent(context)

        assertEquals(ComponentName(context, MainActivity::class.java), intent.component)
        assertTrue(QuickTile.isFromTile(intent))
    }

    /**
     * A service has no task to start into, so NEW_TASK is required; CLEAR_TOP with
     * SINGLE_TOP hands an already open app the intent instead of stacking a second copy,
     * which is what makes the tile work when SnapGrab was left open.
     */
    @Test
    fun `the tile reuses an open app rather than stacking another`() {
        val flags = QuickTile.launchIntent(context).flags

        assertTrue(flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertTrue(flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
        assertTrue(flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
    }

    /** Android 14+ only takes a PendingIntent from a tile; it must carry the same launch. */
    @Test
    fun `the pending intent wraps the same launch and is immutable`() {
        val pending = shadowOf(QuickTile.launchPendingIntent(context))

        assertTrue(pending.isActivityIntent)
        assertTrue(pending.isImmutable)
        val saved = pending.savedIntent
        assertEquals(ComponentName(context, MainActivity::class.java), saved.component)
        assertTrue(QuickTile.isFromTile(saved))
    }

    @Test
    fun `an ordinary launch is not taken for the tile`() {
        assertFalse(QuickTile.isFromTile(null))
        assertFalse(QuickTile.isFromTile(Intent(Intent.ACTION_MAIN)))
        assertFalse(QuickTile.isFromTile(Intent(context, MainActivity::class.java)))
    }

    @Test
    fun `the tile shows its name and stays a neutral button`() {
        val service = Robolectric.buildService(SnapGrabTileService::class.java).create().get()

        service.onStartListening()

        val tile = service.qsTile
        assertEquals("AHGrab", tile.label)
        assertEquals(context.getString(R.string.tile_subtitle), tile.subtitle)
        assertEquals(Tile.STATE_INACTIVE, tile.state)
    }
}

/**
 * Before Android 14 the tile hands over a plain Intent. Robolectric can follow that one
 * (it records the start); the Android 14 PendingIntent path goes through the system's
 * tile binder, which only exists on a device, so that one was checked on the emulator.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SnapGrabTileServiceClickTest {

    @Test
    fun `tapping the tile opens the app from the tile`() {
        val app = RuntimeEnvironment.getApplication()
        val service = Robolectric.buildService(SnapGrabTileService::class.java).create().get()

        service.onClick()

        val started = shadowOf(app).nextStartedActivity
        assertNotNull(started)
        assertEquals(ComponentName(app, MainActivity::class.java), started.component)
        assertTrue(QuickTile.isFromTile(started))
    }

    @Test
    fun `on a locked phone the tile still opens the app once unlocked`() {
        val app = RuntimeEnvironment.getApplication()
        val service = Robolectric.buildService(SnapGrabTileService::class.java).create().get()
        shadowOf(service).setLocked(true)

        service.onClick()

        assertTrue(QuickTile.isFromTile(shadowOf(app).nextStartedActivity))
    }
}
