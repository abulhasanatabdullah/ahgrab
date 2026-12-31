package com.abdullah.snapgrab.tile

import android.annotation.SuppressLint
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.abdullah.snapgrab.R

/**
 * The "SnapGrab" tile in Quick Settings: copy a video link anywhere, pull down the shade,
 * tap it, and SnapGrab opens on the quality picker for that link. With no link copied it
 * just opens the app.
 *
 * It is a button, not a toggle, so it always shows as inactive (a neutral tile) rather
 * than lit up as if something were switched on.
 */
class SnapGrabTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        tile.state = Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(R.string.tile_subtitle)
        }
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        // On a locked phone the app would open behind the lock screen; ask to unlock first.
        if (isLocked) unlockAndRun(::openApp) else openApp()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(QuickTile.launchPendingIntent(this))
        } else {
            // Android 14 made this throw for apps targeting it; before 14 it is the only way.
            @Suppress("DEPRECATION")
            startActivityAndCollapse(QuickTile.launchIntent(this))
        }
    }
}
