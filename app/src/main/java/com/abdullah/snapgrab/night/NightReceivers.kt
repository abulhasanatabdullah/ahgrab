package com.abdullah.snapgrab.night

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import com.abdullah.snapgrab.download.DownloadService

/**
 * Where the night alarms land. The start alarm starts the download service, which picks
 * up every waiting night download; the end alarm tells a running service to pause the
 * night downloads still going. Either way the alarms are set again for the next night.
 *
 * Only this app can send it (not exported); the alarms' PendingIntents name it directly.
 */
class NightAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            NightAlarms.ACTION_START -> if (NightPrefs.ids(app).isNotEmpty()) startNight(app)
            NightAlarms.ACTION_END -> endNight(app)
        }
        NightAlarms.reschedule(app)
    }

    private fun startNight(context: Context) {
        try {
            // Allowed from the background because this is an exact alarm the user set up
            // (Android 12+), or because there is no such restriction (8 to 11).
            startForeground(context, DownloadService.nightStartIntent(context, announce = true))
        } catch (refused: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException: the alarm was inexact (no
            // "Alarms & reminders" permission) and battery optimisation is on. One tap on
            // the notification counts as the user starting it, which is allowed.
            Log.w(TAG, "not allowed to start the night downloads from the background", refused)
            NightPrefs.setStartBlocked(context, true)
            NightNotifications.showReady(context)
        }
    }

    private fun endNight(context: Context) {
        // Nothing runs unless the service does, and a service that is not running must not
        // be started just to find that out.
        if (!DownloadService.isRunning) return
        try {
            // A plain start: the service is already in the foreground, which also makes
            // the app count as foreground for this call.
            context.startService(DownloadService.nightEndIntent(context))
        } catch (refused: IllegalStateException) {
            Log.w(TAG, "could not reach the download service at the end of the night", refused)
        }
    }

    internal companion object {
        private const val TAG = "NightAlarms"

        /** How the start alarm starts the service; a test makes it refuse, as Android can. */
        @VisibleForTesting
        @Volatile
        var startForeground: (Context, Intent) -> Unit = { context, intent ->
            ContextCompat.startForegroundService(context, intent)
        }
    }
}

/**
 * Rebuilds the night alarms when Android has dropped them or their times have moved:
 * after a reboot, an app update, a change of clock or time zone (an alarm is a fixed
 * instant, so 1:00 AM in the old zone is the wrong time in the new one), and when the
 * "Alarms & reminders" permission changes (alarms set without it are inexact).
 *
 * If the night is already under way, the waiting downloads start a few seconds later
 * through the start alarm ([NightAlarms.CATCH_UP_DELAY_SECONDS]). Not from here: on
 * Android 15 a dataSync foreground service may not be started from BOOT_COMPLETED.
 */
class NightRescheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            -> NightAlarms.reschedule(context, catchUp = true)
        }
    }
}
