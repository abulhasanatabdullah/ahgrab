package com.abdullah.snapgrab.download

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.StartupTasks
import com.abdullah.snapgrab.core.DownloadPrefs
import com.abdullah.snapgrab.data.DownloadStatus
import com.abdullah.snapgrab.night.NightAlarms
import com.abdullah.snapgrab.night.NightClock
import com.abdullah.snapgrab.night.NightNotifications
import com.abdullah.snapgrab.night.NightPrefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Night-pack downloads in the service: waiting for the night, starting at its start,
 * pausing at its end with the partial file kept, and how Start now, Cancel, the user's
 * Pause and Wi-Fi only fit around that. The night is 1:00 to 7:00 (the default).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadServiceNightTest {

    private lateinit var h: ServiceHarness
    private val dhaka = ZoneId.of("Asia/Dhaka")

    @Before
    fun start() {
        runBlocking { StartupTasks.await() }
        h = ServiceHarness()
    }

    @After
    fun stop() {
        h.close()
        NightClock.source = { ZonedDateTime.now() }
    }

    /** "02:00", or with seconds, "06:59:59.800". */
    private fun standAt(time: String, date: String = "2026-11-16") {
        val full = if (time.length == 5) "$time:00" else time
        val at = LocalDateTime.parse("${date}T$full").atZone(dhaka)
        NightClock.source = { at }
    }

    private fun string(res: Int) = h.app.getString(res)

    /** A row waiting for the night, as the picker (or a night's end) leaves one. */
    private fun waitingNightRow(progress: Int = 0): Long =
        h.row(DownloadStatus.PAUSED, progress).also { NightPrefs.add(h.app, it) }

    private fun nightIds() = NightPrefs.ids(h.app)

    private val alarms get() = shadowOf(h.app.getSystemService(AlarmManager::class.java))

    // ---- picking the night ----

    @Test
    fun `a night download picked by day waits as a paused night row, with its alarms set`() {
        standAt("14:00")
        h.create()
        h.downloadAtNight()
        h.awaitStop()

        val row = h.rows().single()
        assertEquals(DownloadStatus.PAUSED, row.status)
        assertEquals(string(R.string.status_waiting_night), row.statusLine)
        assertEquals(setOf(row.id), nightIds())
        assertTrue(h.engine.started.isEmpty())
        assertEquals(2, alarms.scheduledAlarms.size)
    }

    @Test
    fun `a night download picked during the night starts at once`() {
        standAt("02:00")
        h.create()
        h.downloadAtNight()
        val run = h.engine.awaitStarted()
        val id = run.processId.toLong()
        assertEquals(setOf(id), nightIds())

        run.write("Clip.mp4").exit()
        h.eventuallyStatus(id, DownloadStatus.COMPLETED)
        h.awaitStop()
        assertTrue(nightIds().isEmpty())
    }

    // ---- the start ----

    @Test
    fun `the start runs every waiting night row and leaves the user's paused rows alone`() {
        standAt("01:00")
        h.create()
        val night = waitingNightRow(progress = 40)
        h.partial(night)
        val userPaused = h.row(DownloadStatus.PAUSED)

        h.nightStart()
        val run = h.engine.awaitRun(night)
        // The partial file is still there for --continue to pick up.
        assertTrue(File(h.workDir(night), "video.mp4.part").exists())
        run.write("Clip.mp4").exit()
        h.eventuallyStatus(night, DownloadStatus.COMPLETED)
        h.awaitStop()

        assertTrue(h.engine.runsFor(userPaused).isEmpty())
        assertEquals(DownloadStatus.PAUSED, h.find(userPaused).status)
        assertTrue(nightIds().isEmpty())
    }

    @Test
    fun `a start that arrives after the end waits for the next night`() {
        // An inexact alarm can be this late.
        standAt("07:30")
        h.create()
        val night = waitingNightRow()
        h.nightStart()
        h.awaitStop()

        assertTrue(h.engine.started.isEmpty())
        assertEquals(DownloadStatus.PAUSED, h.find(night).status)
        assertEquals(setOf(night), nightIds())
    }

    @Test
    fun `rows that finished or went away leave the night list at the start`() {
        standAt("01:00")
        h.create()
        val saved = h.row(DownloadStatus.COMPLETED).also { NightPrefs.add(h.app, it) }
        NightPrefs.add(h.app, 999)
        h.nightStart()
        h.awaitStop()

        assertTrue(h.engine.started.isEmpty())
        assertEquals(DownloadStatus.COMPLETED, h.find(saved).status)
        assertTrue(nightIds().isEmpty())
    }

    // ---- the end ----

    @Test
    fun `the end pauses night downloads, keeps their partial file, and the next night carries on`() {
        standAt("02:00")
        h.create()
        val night = waitingNightRow()
        h.nightStart()
        h.engine.awaitRun(night).write("Clip.mp4.part")
        // A download the user started by hand is not the night's to stop.
        h.download(title = "Day")
        val day = h.engine.awaitStarted(index = 1)

        standAt("07:00")
        h.nightEnd()
        h.eventuallyStatus(night, DownloadStatus.PAUSED)
        h.runFor(100)

        assertEquals(string(R.string.status_waiting_night), h.find(night).statusLine)
        assertTrue(File(h.workDir(night), "Clip.mp4.part").exists())
        assertEquals(setOf(night), nightIds())
        assertFalse(day.processId in h.engine.cancels)
        assertEquals(DownloadStatus.RUNNING, h.find(day.processId.toLong()).status)

        standAt("01:00", date = "2026-11-17")
        h.nightStart()
        h.engine.awaitRun(night, index = 1).write("Clip.mp4").exit()
        h.eventuallyStatus(night, DownloadStatus.COMPLETED)
        day.write("Day.mp4").exit()
        h.awaitStop()
        assertTrue(nightIds().isEmpty())
    }

    @Test
    fun `a night download still waiting for a slot at the end waits for the next night`() {
        standAt("02:00")
        h.create()
        // Three downloads take every slot.
        repeat(3) { h.download(title = "Day $it") }
        val days = (0 until 3).map { h.engine.awaitStarted(index = it) }
        val night = waitingNightRow()
        h.nightStart()
        h.eventuallyStatus(night, DownloadStatus.QUEUED)

        standAt("07:00")
        h.nightEnd()
        days.first().write("Day.mp4").exit()
        h.eventuallyStatus(night, DownloadStatus.PAUSED)

        assertTrue(h.engine.runsFor(night).isEmpty())
        assertEquals(string(R.string.status_waiting_night), h.find(night).statusLine)
        assertEquals(setOf(night), nightIds())
        days.drop(1).forEach { it.write("Day.mp4").exit() }
        h.awaitStop()
    }

    /** Three day downloads hold every slot, and a night row queues behind them. */
    private fun nightRowBehindThreeDayDownloads(): Pair<Long, List<FakeEngine.Run>> {
        repeat(3) { h.download(title = "Day $it") }
        val days = (0 until 3).map { h.engine.awaitStarted(index = it) }
        val night = waitingNightRow()
        h.nightStart()
        h.eventuallyStatus(night, DownloadStatus.QUEUED)
        return night to days
    }

    @Test
    fun `without an end time a night download waiting for a slot runs whenever it gets one`() {
        NightPrefs.setEndEnabled(h.app, false)
        standAt("02:00")
        h.create()
        val (night, days) = nightRowBehindThreeDayDownloads()

        // Past the six hours the night is assumed to last: still not stopped.
        standAt("09:00")
        days.first().write("Day.mp4").exit()
        h.engine.awaitRun(night).write("Clip.mp4").exit()
        h.eventuallyStatus(night, DownloadStatus.COMPLETED)
        days.drop(1).forEach { it.write("Day.mp4").exit() }
        h.awaitStop()
    }

    @Test
    fun `an end equal to the start counts as no end and stops nothing`() {
        NightPrefs.setEnd(h.app, NightPrefs.window(h.app).startMinute)
        standAt("02:00")
        h.create()
        val (night, days) = nightRowBehindThreeDayDownloads()

        standAt("09:00")
        days.first().write("Day.mp4").exit()
        h.engine.awaitRun(night).write("Clip.mp4").exit()
        h.eventuallyStatus(night, DownloadStatus.COMPLETED)
        days.drop(1).forEach { it.write("Day.mp4").exit() }
        h.awaitStop()
    }

    @Test
    fun `the service times the end itself, without waiting for the end alarm`() {
        standAt("06:59:59.800")
        h.create()
        val night = waitingNightRow()
        h.nightStart()
        h.engine.awaitRun(night).write("Clip.mp4.part")
        h.runFor(300)
        assertEquals("still the night", DownloadStatus.RUNNING, h.find(night).status)

        // No nightEnd(): the alarm may be an hour late without the exact permission.
        standAt("07:00:00.100")
        h.eventuallyStatus(night, DownloadStatus.PAUSED)
        assertEquals(string(R.string.status_waiting_night), h.find(night).statusLine)
        assertTrue(File(h.workDir(night), "Clip.mp4.part").exists())
        assertEquals(setOf(night), nightIds())
        h.awaitStop()
    }

    // ---- Android 15's daily foreground limit ----

    @Test
    fun `the daily limit pauses night downloads, keeps them for next night, and says how to go on`() {
        shadowOf(h.app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        standAt("05:00")
        h.create()
        val night = waitingNightRow()
        h.nightStart()
        h.engine.awaitRun(night).write("Clip.mp4.part")

        h.service.onTimeout(h.lastStartId, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        h.eventuallyStatus(night, DownloadStatus.PAUSED)
        h.awaitStop()

        assertEquals(setOf(night), nightIds())
        assertEquals(
            string(R.string.night_notify_limited_title),
            nightNotice()?.extras?.getString(Notification.EXTRA_TITLE),
        )
    }

    @Test
    fun `a night start the daily limit refuses is recorded and explained, not dropped silently`() {
        shadowOf(h.app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        h.shadow.setThrowInStartForeground(IllegalStateException("time limit spent"))
        standAt("01:00")
        h.create()
        val night = waitingNightRow()
        h.nightStart()
        h.awaitStop()

        assertTrue(h.engine.started.isEmpty())
        assertEquals(DownloadStatus.PAUSED, h.find(night).status)
        assertTrue(NightPrefs.startBlocked(h.app))
        assertEquals(
            string(R.string.night_notify_limited_title),
            nightNotice()?.extras?.getString(Notification.EXTRA_TITLE),
        )
    }

    @Test
    fun `start now under the daily limit still takes the row out of the night`() {
        h.shadow.setThrowInStartForeground(IllegalStateException("time limit spent"))
        standAt("14:00")
        h.create()
        val night = waitingNightRow()
        h.resume(night)
        h.awaitStop()
        assertTrue(nightIds().isEmpty())
        assertEquals(string(R.string.status_paused_time_limit), h.find(night).statusLine)
    }

    @Test
    fun `a start that runs clears an earlier refused start`() {
        NightPrefs.setStartBlocked(h.app, true)
        standAt("01:00")
        h.create()
        val night = waitingNightRow()
        h.nightStart()
        h.engine.awaitRun(night).write("Clip.mp4").exit()
        h.eventuallyStatus(night, DownloadStatus.COMPLETED)
        h.awaitStop()
        assertFalse(NightPrefs.startBlocked(h.app))
    }

    // ---- what the user does ----

    @Test
    fun `start now makes a waiting night row an ordinary download`() {
        standAt("14:00")
        h.create()
        val night = waitingNightRow()
        h.resume(night)
        h.engine.awaitRun(night).write("Clip.mp4").exit()
        h.eventuallyStatus(night, DownloadStatus.COMPLETED)
        h.awaitStop()
        assertTrue(nightIds().isEmpty())
    }

    @Test
    fun `when the last night row leaves, the alarms go with it`() {
        standAt("14:00")
        h.create()
        val first = waitingNightRow()
        val second = waitingNightRow()
        NightAlarms.reschedule(h.app)
        assertEquals(2, alarms.scheduledAlarms.size)

        h.cancel(first)
        h.eventuallyStatus(first, DownloadStatus.CANCELLED)
        assertEquals("one row still waits", 2, alarms.scheduledAlarms.size)
        h.resume(second)
        h.engine.awaitRun(second).write("Clip.mp4").exit()
        h.eventuallyStatus(second, DownloadStatus.COMPLETED)
        h.awaitStop()
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun `cancelling a waiting night row drops it and its partial file`() {
        standAt("14:00")
        h.create()
        val night = waitingNightRow()
        h.partial(night)
        h.cancel(night)
        h.eventuallyStatus(night, DownloadStatus.CANCELLED)
        h.awaitStop()

        assertFalse(h.workDir(night).exists())
        assertTrue(nightIds().isEmpty())
    }

    @Test
    fun `the user's pause takes a running night download out of the night`() {
        standAt("02:00")
        h.create()
        val night = waitingNightRow()
        h.nightStart()
        h.engine.awaitRun(night).write("Clip.mp4.part")
        h.pause(night)
        h.eventuallyStatus(night, DownloadStatus.PAUSED)
        h.awaitStop()

        assertEquals(string(R.string.status_paused), h.find(night).statusLine)
        assertTrue(nightIds().isEmpty())
    }

    @Test
    fun `a failed night download leaves the night, for a Retry by hand`() {
        standAt("02:00")
        h.create()
        val night = waitingNightRow()
        h.nightStart()
        h.engine.awaitRun(night).fail("ERROR: Unable to download webpage")
        h.eventuallyStatus(night, DownloadStatus.FAILED)
        h.awaitStop()
        assertTrue(nightIds().isEmpty())
    }

    // ---- Wi-Fi only ----

    @Test
    fun `Wi-Fi only does not hold back a night download, nor pause it on mobile data`() {
        DownloadPrefs.setWifiOnly(h.app, true)
        h.setOnWifi(false)
        standAt("01:00")
        h.create()
        val night = waitingNightRow()
        h.nightStart()
        val run = h.engine.awaitRun(night)

        h.networkChanged()
        h.runFor(100)
        assertEquals(DownloadStatus.RUNNING, h.find(night).status)
        assertTrue(DownloadPrefs.waitingForWifi(h.app).isEmpty())

        run.write("Clip.mp4").exit()
        h.eventuallyStatus(night, DownloadStatus.COMPLETED)
        h.awaitStop()
    }

    @Test
    fun `Wi-Fi only still holds back a download started by hand at night`() {
        DownloadPrefs.setWifiOnly(h.app, true)
        h.setOnWifi(false)
        standAt("02:00")
        h.create()
        val id = h.row(DownloadStatus.FAILED)
        h.resume(id)
        h.awaitStop()
        assertEquals(string(R.string.status_waiting_wifi), h.find(id).statusLine)
    }

    // ---- notifications and the wake lock ----

    private val notifications get() = h.app.getSystemService(NotificationManager::class.java)

    private fun nightNotice(): Notification? =
        notifications.activeNotifications.singleOrNull { it.tag == "night" }?.notification

    @Test
    fun `one quiet notice says the night started, and is replaced by what it did`() {
        shadowOf(h.app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        standAt("01:00")
        h.create()
        val first = waitingNightRow()
        val second = waitingNightRow()
        h.nightStart()
        val firstRun = h.engine.awaitRun(first)
        h.engine.awaitRun(second)

        h.eventually("no notice that the night started") { nightNotice() != null }
        val started = nightNotice()!!
        assertEquals(NightNotifications.CHANNEL, started.channelId)
        assertEquals(string(R.string.night_notify_started_title), started.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(
            NotificationManager.IMPORTANCE_LOW,
            notifications.getNotificationChannel(NightNotifications.CHANNEL).importance,
        )

        firstRun.write("One.mp4").exit()
        standAt("07:00")
        h.nightEnd()
        h.eventuallyStatus(second, DownloadStatus.PAUSED)
        h.eventually("no summary") {
            nightNotice()?.extras?.getString(Notification.EXTRA_TITLE) == string(R.string.night_notify_finished_title)
        }
        val text = nightNotice()!!.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text, text.contains(h.app.resources.getQuantityString(R.plurals.night_notify_saved, 1, 1)))
        assertTrue(text, text.startsWith("1"))
        assertEquals(1, notifications.activeNotifications.count { it.tag == "night" })
        // Stopped by the end, so the second one's process is gone too.
        assertTrue(second.toString() in h.engine.cancels)
        h.awaitStop()
    }

    @Test
    fun `a night download holds a wake lock until the last one is over`() {
        standAt("01:00")
        h.create()
        val night = waitingNightRow()
        h.nightStart()
        val run = h.engine.awaitRun(night)
        val lock = ShadowPowerManager.getLatestWakeLock()
        assertNotNull(lock)
        assertTrue(lock!!.isHeld)

        run.write("Clip.mp4").exit()
        h.eventuallyStatus(night, DownloadStatus.COMPLETED)
        h.eventually("wake lock never released") { !lock.isHeld }
        h.awaitStop()
    }

    @Test
    fun `a day download takes no wake lock`() {
        standAt("14:00")
        h.create()
        h.download()
        h.engine.awaitStarted().write("Clip.mp4").exit()
        h.awaitStop()
        assertNull(ShadowPowerManager.getLatestWakeLock())
    }

    @Test
    fun `the end is ignored by a service with no night downloads`() {
        standAt("07:00")
        h.create()
        h.download()
        val run = h.engine.awaitStarted()
        h.nightEnd()
        h.runFor(100)
        assertTrue(h.engine.cancels.isEmpty())
        run.write("Clip.mp4").exit()
        h.awaitStop()
        assertNull(NightAlarms.plan(NightPrefs.window(h.app), NightClock.now(), nightIds().isNotEmpty(), false).start)
    }
}
