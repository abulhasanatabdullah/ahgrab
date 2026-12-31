package com.abdullah.snapgrab.night

import android.app.AlarmManager
import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.core.content.ContextCompat
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.download.DownloadService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The night alarms: what is scheduled, exact or not, and that they come back after a
 * reboot and the other events that drop or move them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NightAlarmsTest {

    private val app = RuntimeEnvironment.getApplication()
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val dhaka = ZoneId.of("Asia/Dhaka")

    private fun at(date: String, time: String): ZonedDateTime =
        LocalDateTime.parse("${date}T$time:00").atZone(dhaka)

    private fun standAt(time: ZonedDateTime) {
        NightClock.source = { time }
    }

    @Before
    fun setUp() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        // The app's own startup has scheduled whatever it found; start from nothing.
        dropAllAlarms()
    }

    /** What a reboot or a force stop does to them. */
    private fun dropAllAlarms() {
        val manager = app.getSystemService(AlarmManager::class.java)
        alarms.scheduledAlarms.toList().forEach { it.operation?.let(manager::cancel) }
    }

    @After
    fun tearDown() {
        NightClock.source = { ZonedDateTime.now() }
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        NightAlarmReceiver.startForeground = { context, intent ->
            ContextCompat.startForegroundService(context, intent)
        }
    }

    private fun action(alarm: ShadowAlarmManager.ScheduledAlarm): String? =
        shadowOf(alarm.operation).savedIntent.action

    private fun alarm(action: String) = alarms.scheduledAlarms.singleOrNull { action(it) == action }

    // ---- the plan ----

    @Test
    fun `nothing is planned while no download waits for the night`() {
        val plan = NightAlarms.plan(NightWindow(60, 420), at("2026-11-15", "21:00"), hasNightRows = false, catchUp = true)
        assertNull(plan.start)
        assertNull(plan.end)
    }

    @Test
    fun `a catch-up in the middle of the night starts in a few seconds`() {
        val now = at("2026-11-16", "03:00")
        val plan = NightAlarms.plan(NightWindow(60, 420), now, hasNightRows = true, catchUp = true)
        assertEquals(now.plusSeconds(NightAlarms.CATCH_UP_DELAY_SECONDS), plan.start)
        assertEquals(at("2026-11-16", "07:00"), plan.end)
    }

    @Test
    fun `without a catch-up the night under way starts again tomorrow`() {
        val plan = NightAlarms.plan(NightWindow(60, 420), at("2026-11-16", "03:00"), hasNightRows = true, catchUp = false)
        assertEquals(at("2026-11-17", "01:00"), plan.start)
    }

    @Test
    fun `a catch-up by day waits for the night as usual`() {
        val plan = NightAlarms.plan(NightWindow(60, 420), at("2026-11-16", "14:00"), hasNightRows = true, catchUp = true)
        assertEquals(at("2026-11-17", "01:00"), plan.start)
        assertEquals(at("2026-11-17", "07:00"), plan.end)
    }

    // ---- the alarms ----

    @Test
    fun `a waiting night row sets exact start and end alarms that fire in Doze`() {
        standAt(at("2026-11-15", "21:00"))
        NightPrefs.add(app, 5)
        NightAlarms.reschedule(app)

        val start = alarm(NightAlarms.ACTION_START)!!
        val end = alarm(NightAlarms.ACTION_END)!!
        assertEquals(at("2026-11-16", "01:00").toInstant().toEpochMilli(), start.triggerAtMs)
        assertEquals(at("2026-11-16", "07:00").toInstant().toEpochMilli(), end.triggerAtMs)
        assertEquals(AlarmManager.RTC_WAKEUP, start.getType())
        assertTrue(start.isAllowWhileIdle)
        assertTrue(end.isAllowWhileIdle)
        // An exact alarm has no window.
        assertEquals(0L, start.windowLengthMs)
        assertEquals(0L, end.windowLengthMs)
    }

    @Test
    fun `without the exact-alarm permission the alarms are inexact, but still set`() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        standAt(at("2026-11-15", "21:00"))
        NightPrefs.add(app, 5)
        NightAlarms.reschedule(app)

        val start = alarm(NightAlarms.ACTION_START)!!
        assertEquals(at("2026-11-16", "01:00").toInstant().toEpochMilli(), start.triggerAtMs)
        assertTrue(start.isAllowWhileIdle)
        assertNotEquals(0L, start.windowLengthMs)
    }

    @Test
    fun `with no end time only the start alarm is set`() {
        standAt(at("2026-11-15", "21:00"))
        NightPrefs.setEndEnabled(app, false)
        NightPrefs.add(app, 5)
        NightAlarms.reschedule(app)

        assertTrue(alarm(NightAlarms.ACTION_START) != null)
        assertNull(alarm(NightAlarms.ACTION_END))
    }

    @Test
    fun `the start time from Settings is the one scheduled`() {
        standAt(at("2026-11-15", "21:00"))
        NightPrefs.setStart(app, 23 * 60 + 30)
        NightPrefs.setEnd(app, 5 * 60)
        NightPrefs.add(app, 5)
        NightAlarms.reschedule(app)

        assertEquals(at("2026-11-15", "23:30").toInstant().toEpochMilli(), alarm(NightAlarms.ACTION_START)!!.triggerAtMs)
        assertEquals(at("2026-11-16", "05:00").toInstant().toEpochMilli(), alarm(NightAlarms.ACTION_END)!!.triggerAtMs)
    }

    @Test
    fun `when the last night row is gone the alarms are cancelled`() {
        standAt(at("2026-11-15", "21:00"))
        NightPrefs.add(app, 5)
        NightAlarms.reschedule(app)
        NightPrefs.remove(app, 5)
        NightAlarms.reschedule(app)

        assertNull(alarm(NightAlarms.ACTION_START))
        assertNull(alarm(NightAlarms.ACTION_END))
    }

    @Test
    fun `rescheduling replaces the alarms rather than adding more`() {
        standAt(at("2026-11-15", "21:00"))
        NightPrefs.add(app, 5)
        NightAlarms.reschedule(app)
        NightAlarms.reschedule(app)
        NightAlarms.reschedule(app)
        assertEquals(2, alarms.scheduledAlarms.size)
    }

    // ---- after a restart, and the other events ----

    private fun broadcast(action: String) =
        NightRescheduleReceiver().onReceive(app, Intent(action))

    @Test
    fun `after a reboot the alarms are set again from what was stored`() {
        standAt(at("2026-11-15", "21:00"))
        NightPrefs.add(app, 5)
        // A reboot drops every alarm.
        NightAlarms.reschedule(app)
        dropAllAlarms()
        broadcast(Intent.ACTION_BOOT_COMPLETED)

        assertEquals(at("2026-11-16", "01:00").toInstant().toEpochMilli(), alarm(NightAlarms.ACTION_START)!!.triggerAtMs)
        assertEquals(at("2026-11-16", "07:00").toInstant().toEpochMilli(), alarm(NightAlarms.ACTION_END)!!.triggerAtMs)
    }

    @Test
    fun `a reboot in the middle of the night starts the waiting downloads a few seconds later`() {
        val now = at("2026-11-16", "03:00")
        standAt(now)
        NightPrefs.add(app, 5)
        broadcast(Intent.ACTION_BOOT_COMPLETED)

        val start = alarm(NightAlarms.ACTION_START)!!
        assertEquals(now.plusSeconds(NightAlarms.CATCH_UP_DELAY_SECONDS).toInstant().toEpochMilli(), start.triggerAtMs)
        assertEquals(at("2026-11-16", "07:00").toInstant().toEpochMilli(), alarm(NightAlarms.ACTION_END)!!.triggerAtMs)
    }

    @Test
    fun `a new time zone moves the start to 1 AM in that zone`() {
        standAt(at("2026-11-15", "21:00"))
        NightPrefs.add(app, 5)
        NightAlarms.reschedule(app)

        val kolkata = ZoneId.of("Asia/Kolkata")
        standAt(LocalDateTime.parse("2026-11-15T20:30:00").atZone(kolkata))
        broadcast(Intent.ACTION_TIMEZONE_CHANGED)

        val expected = LocalDateTime.parse("2026-11-16T01:00:00").atZone(kolkata).toInstant().toEpochMilli()
        assertEquals(expected, alarm(NightAlarms.ACTION_START)!!.triggerAtMs)
    }

    @Test
    fun `the clock, an app update and the permission each set the alarms again`() {
        standAt(at("2026-11-15", "21:00"))
        NightPrefs.add(app, 5)
        for (action in listOf(
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )) {
            dropAllAlarms()
            broadcast(action)
            assertTrue("$action did not set the start alarm", alarm(NightAlarms.ACTION_START) != null)
        }
    }

    @Test
    fun `an unrelated broadcast changes nothing`() {
        standAt(at("2026-11-15", "21:00"))
        NightPrefs.add(app, 5)
        broadcast(Intent.ACTION_SCREEN_ON)
        assertNull(alarm(NightAlarms.ACTION_START))
    }

    @Test
    fun `the app's startup after a reboot keeps the receiver's catch-up, in either order`() {
        val now = at("2026-11-16", "03:00")
        standAt(now)
        NightPrefs.add(app, 5)
        val catchUp = now.plusSeconds(NightAlarms.CATCH_UP_DELAY_SECONDS).toInstant().toEpochMilli()

        // The receiver first (main thread), then StartupTasks (IO), as after BOOT_COMPLETED.
        broadcast(Intent.ACTION_BOOT_COMPLETED)
        NightAlarms.onProcessStart(app)
        assertEquals(catchUp, alarm(NightAlarms.ACTION_START)!!.triggerAtMs)

        // And the other way round.
        dropAllAlarms()
        NightAlarms.onProcessStart(app)
        broadcast(Intent.ACTION_MY_PACKAGE_REPLACED)
        assertEquals(catchUp, alarm(NightAlarms.ACTION_START)!!.triggerAtMs)
    }

    @Test
    fun `the app's startup by day sets the next night's alarms`() {
        standAt(at("2026-11-16", "14:00"))
        NightPrefs.add(app, 5)
        NightAlarms.onProcessStart(app)
        assertEquals(at("2026-11-17", "01:00").toInstant().toEpochMilli(), alarm(NightAlarms.ACTION_START)!!.triggerAtMs)
    }

    // ---- the alarm going off ----

    @Test
    fun `the start alarm starts the download service and sets tomorrow's`() {
        standAt(at("2026-11-16", "01:00"))
        NightPrefs.add(app, 5)
        NightAlarmReceiver().onReceive(app, Intent(NightAlarms.ACTION_START))

        val started = shadowOf(app).nextStartedService
        assertEquals(DownloadService::class.java.name, started.component?.className)
        assertEquals(DownloadService.nightStartIntent(app, announce = true).action, started.action)
        assertEquals(at("2026-11-17", "01:00").toInstant().toEpochMilli(), alarm(NightAlarms.ACTION_START)!!.triggerAtMs)
        assertEquals(at("2026-11-16", "07:00").toInstant().toEpochMilli(), alarm(NightAlarms.ACTION_END)!!.triggerAtMs)
    }

    @Test
    fun `a start Android refuses posts a tap-to-start notice and marks the rows`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        NightAlarmReceiver.startForeground = { _, _ ->
            throw IllegalStateException("ForegroundServiceStartNotAllowedException")
        }
        standAt(at("2026-11-16", "01:00"))
        NightPrefs.add(app, 5)
        NightAlarmReceiver().onReceive(app, Intent(NightAlarms.ACTION_START))

        assertTrue(NightPrefs.startBlocked(app))
        val notice = app.getSystemService(NotificationManager::class.java)
            .activeNotifications.single { it.tag == "night" }.notification
        assertEquals(app.getString(R.string.night_notify_ready_title), notice.extras.getString(Notification.EXTRA_TITLE))
        // The tap starts the service: a user action, which Android allows.
        assertTrue(shadowOf(notice.contentIntent).isForegroundService)
        assertEquals(
            DownloadService.nightStartIntent(app, announce = true).action,
            shadowOf(notice.contentIntent).savedIntent.action,
        )
        // Tomorrow is still set.
        assertEquals(at("2026-11-17", "01:00").toInstant().toEpochMilli(), alarm(NightAlarms.ACTION_START)!!.triggerAtMs)
    }

    @Test
    fun `the start alarm with nothing waiting starts nothing and clears the alarms`() {
        standAt(at("2026-11-16", "01:00"))
        NightAlarmReceiver().onReceive(app, Intent(NightAlarms.ACTION_START))
        assertNull(shadowOf(app).nextStartedService)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun `the end alarm does not start a service that is not running`() {
        standAt(at("2026-11-16", "07:00"))
        NightPrefs.add(app, 5)
        NightAlarmReceiver().onReceive(app, Intent(NightAlarms.ACTION_END))
        assertNull(shadowOf(app).nextStartedService)
        assertEquals(at("2026-11-17", "01:00").toInstant().toEpochMilli(), alarm(NightAlarms.ACTION_START)!!.triggerAtMs)
    }
}
