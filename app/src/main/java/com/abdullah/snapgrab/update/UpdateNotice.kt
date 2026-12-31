package com.abdullah.snapgrab.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import com.abdullah.snapgrab.ui.MainActivity

/**
 * The new-version notice's two taps. "Update" opens the app and starts the download at
 * once (the notice used to only open Home, where nothing said what to do); "Later"
 * removes the notice and holds the reminders back for [UpdatePrompt.SNOOZE_MS].
 */
object UpdateNotice {

    const val NOTIFICATION_ID = 2
    const val ACTION_START_UPDATE = "com.abdullah.snapgrab.action.START_UPDATE"
    internal const val ACTION_LATER = "com.abdullah.snapgrab.action.UPDATE_LATER"

    fun startUpdateIntent(context: Context): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_START_UPDATE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun isStartUpdate(intent: Intent?): Boolean = intent?.action == ACTION_START_UPDATE

    fun startUpdatePendingIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            startUpdateIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    fun laterPendingIntent(context: Context): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            1,
            Intent(context, UpdateLaterReceiver::class.java).setAction(ACTION_LATER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}

/** "Later" on the notice. Not exported: only the app's own PendingIntent reaches it. */
class UpdateLaterReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UpdateNotice.ACTION_LATER) return
        UpdatePrompt.snooze(context)
        NotificationManagerCompat.from(context).cancel(UpdateNotice.NOTIFICATION_ID)
    }
}
