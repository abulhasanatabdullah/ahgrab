package com.abdullah.snapgrab.night

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.time.ZonedDateTime

/**
 * The two alarms behind the night pack: one at the start time, which starts the waiting
 * night downloads, and one at the end time, which pauses the ones still running.
 *
 * Why an alarm, and which one (README, "Night-pack downloads"): from Android 12 an app in
 * the background may not start a foreground service, and the download service is one.
 * An *exact* alarm the user asked for is one of the few exemptions, so on 12+ the alarms
 * are exact when the app holds "Alarms & reminders" (`SCHEDULE_EXACT_ALARM`), and
 * `setExactAndAllowWhileIdle` so they fire in Doze. Without the permission they are
 * inexact: they can be late, and on 12+ the service may then be refused, in which case
 * [NightNotifications.showReady] asks for one tap. Android 8 to 11 need no permission for
 * either. A user-initiated data transfer job (14+) cannot be used: it must be scheduled
 * while the app is visible and takes no time delay. WorkManager cannot start the
 * foreground service from the background either.
 *
 * Alarms do not survive a reboot or a force stop. [NightRescheduleReceiver] rebuilds them
 * after a reboot, an app update, a clock or time-zone change and a change to the
 * permission; the app rebuilds them whenever it starts. A force stop is final until the
 * user opens the app again — Android delivers nothing to a force-stopped app.
 */
object NightAlarms {

    const val ACTION_START = "com.abdullah.snapgrab.NIGHT_START_ALARM"
    const val ACTION_END = "com.abdullah.snapgrab.NIGHT_END_ALARM"

    private const val REQUEST_START = 7101
    private const val REQUEST_END = 7102

    /**
     * After a reboot or a clock change in the middle of the night, the waiting downloads
     * start this soon, through the same alarm, rather than the next night.
     */
    const val CATCH_UP_DELAY_SECONDS = 10L

    private const val TAG = "NightAlarms"

    /** When the next start and end alarms should fire; null for an alarm that is not needed. */
    data class Plan(val start: ZonedDateTime?, val end: ZonedDateTime?)

    /**
     * The plan, pure. Nothing is scheduled when no download waits for the night. With
     * [catchUp], a night already under way starts in a few seconds instead of tomorrow.
     */
    fun plan(window: NightWindow, now: ZonedDateTime, hasNightRows: Boolean, catchUp: Boolean): Plan {
        if (!hasNightRows) return Plan(null, null)
        val start = if (catchUp && window.isInside(now)) {
            now.plusSeconds(CATCH_UP_DELAY_SECONDS)
        } else {
            window.nextStart(now)
        }
        return Plan(start, window.nextEnd(now))
    }

    /** True when the alarms can be exact: always below Android 12, by permission from 12. */
    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return false
        return alarms.canScheduleExactAlarms()
    }

    /**
     * What the app's startup sets. Always a catch-up: the process may have been started
     * for BOOT_COMPLETED or MY_PACKAGE_REPLACED, whose receiver has just set a catch-up
     * start a few seconds away. The two run on different threads in either order, and
     * a plain reschedule landing second moved that start to tomorrow, so a reboot at 3 AM
     * downloaded nothing that night. A catch-up on a night already running costs one
     * extra start, which skips the rows that are running.
     */
    fun onProcessStart(context: Context): Plan = reschedule(context, catchUp = true)

    /** Sets (or clears) both alarms from the stored settings and night rows. */
    fun reschedule(context: Context, catchUp: Boolean = false): Plan {
        val app = context.applicationContext
        val plan = plan(NightPrefs.window(app), NightClock.now(), NightPrefs.ids(app).isNotEmpty(), catchUp)
        set(app, ACTION_START, REQUEST_START, plan.start)
        set(app, ACTION_END, REQUEST_END, plan.end)
        Log.i(TAG, "night alarms: start=${plan.start} end=${plan.end} exact=${canScheduleExact(app)}")
        return plan
    }

    private fun set(context: Context, action: String, requestCode: Int, at: ZonedDateTime?) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val pending = PendingIntent.getBroadcast(
            context, requestCode,
            Intent(context, NightAlarmReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        if (at == null) {
            alarms.cancel(pending)
            return
        }
        val millis = at.toInstant().toEpochMilli()
        if (canScheduleExact(context)) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending)
                return
            } catch (revoked: SecurityException) {
                // Taken away between the check and the call.
                Log.w(TAG, "exact alarm refused, falling back to an inexact one", revoked)
            }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, millis, pending)
    }
}
