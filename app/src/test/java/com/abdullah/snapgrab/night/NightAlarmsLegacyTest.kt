package com.abdullah.snapgrab.night

import android.app.AlarmManager
import android.content.Intent
import com.abdullah.snapgrab.download.DownloadService
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Android 8 to 11: there is no exact-alarm permission, so the alarms are always exact,
 * and the start alarm may start the foreground service from the background.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 30])
class NightAlarmsLegacyTest {

    private val app = RuntimeEnvironment.getApplication()
    private val alarms get() = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val dhaka = ZoneId.of("Asia/Dhaka")

    private fun at(date: String, time: String): ZonedDateTime =
        LocalDateTime.parse("${date}T$time:00").atZone(dhaka)

    @After
    fun tearDown() {
        NightClock.source = { ZonedDateTime.now() }
    }

    @Test
    fun `alarms are exact and fire in Doze without any permission`() {
        NightClock.source = { at("2026-11-16", "21:00") }
        NightPrefs.add(app, 5)
        NightAlarms.reschedule(app)

        assertTrue(NightAlarms.canScheduleExact(app))
        val start = alarms.scheduledAlarms.single {
            it.operation?.let { op -> shadowOf(op).savedIntent.action } == NightAlarms.ACTION_START
        }
        assertEquals(at("2026-11-17", "01:00").toInstant().toEpochMilli(), start.triggerAtMs)
        assertTrue(start.isAllowWhileIdle)
        assertEquals(0L, start.windowLengthMs)
    }

    @Test
    fun `the start alarm starts the download service`() {
        NightClock.source = { at("2026-11-16", "01:00") }
        NightPrefs.add(app, 5)
        NightAlarmReceiver().onReceive(app, Intent(NightAlarms.ACTION_START))
        val started = shadowOf(app).nextStartedService
        assertEquals(DownloadService::class.java.name, started.component?.className)
    }

    @Test
    fun `a reboot sets both alarms again`() {
        NightClock.source = { at("2026-11-16", "21:00") }
        NightPrefs.add(app, 5)
        NightRescheduleReceiver().onReceive(app, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(2, alarms.scheduledAlarms.size)
    }
}
