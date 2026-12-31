package com.abdullah.snapgrab.tile

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.abdullah.snapgrab.ui.MainActivity

/**
 * What the Quick Settings tile opens, kept apart from [SnapGrabTileService] so it can be
 * unit-tested without binding a tile.
 *
 * The tile only opens the app; it never reads the clipboard itself. Since Android 10 only
 * the focused app may, and a tile is a background service. [MainActivity] reads it once
 * its window has focus, through the same `ClipboardWatcher` as the copied-link prompt.
 */
object QuickTile {

    /** Marks a launch from the tile, so the copied link goes straight to the quality sheet. */
    const val ACTION_OPEN_FROM_TILE = "com.abdullah.snapgrab.action.OPEN_FROM_TILE"

    /**
     * Opens [MainActivity] in its own task, or brings the running one forward and hands
     * it this intent (onNewIntent) instead of stacking a second copy on top.
     */
    fun launchIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_OPEN_FROM_TILE)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )

    /** Android 14+ only takes a PendingIntent from a tile; immutable, as nothing fills it in. */
    fun launchPendingIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            launchIntent(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    fun isFromTile(intent: Intent?): Boolean = intent?.action == ACTION_OPEN_FROM_TILE
}
