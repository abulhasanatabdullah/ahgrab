package com.abdullah.snapgrab.download

import android.Manifest
import android.app.Application
import android.app.Notification
import com.abdullah.snapgrab.R
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A playlist's rows stayed at "Saving to gallery…" after they were saved. Android sheds
 * notification *updates* once an app posts more than about five a second, and the
 * outcome was an update of the progress notification, so it was the one dropped.
 *
 * [SheddingSink] is the worst case of that rule: every update to a posted key is shed,
 * new notifications and cancels always go through.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadNotificationsSheddingTest {

    private class SheddingSink : DownloadNotifications.Sink {
        val active = linkedMapOf<Pair<String, Int>, Notification>()

        override fun notify(tag: String, id: Int, notification: Notification) {
            val key = tag to id
            if (key in active) return // an update, shed
            active[key] = notification
        }

        override fun cancel(tag: String, id: Int) {
            active.remove(tag to id)
        }

        fun textsFor(id: Int): List<String?> =
            active.filterKeys { it.second == id }.values.map { it.extras.getString(Notification.EXTRA_TEXT) }
    }

    private lateinit var app: Application
    private lateinit var sink: SheddingSink
    private lateinit var notifications: DownloadNotifications

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        sink = SheddingSink()
        notifications = DownloadNotifications(app, sink)
    }

    private val saving get() = app.getString(R.string.status_saving)

    @Test
    fun `a saved row's outcome replaces its saving notification even when updates are shed`() {
        for (id in 1L..3L) {
            notifications.showProgress(id, "Clip $id", 0, "Preparing")
            notifications.showProgress(id, "Clip $id", 40, "40%")
            notifications.showProgress(id, "Clip $id", 100, saving)
        }
        for (id in 1L..3L) {
            notifications.showDone(id, "Clip $id", "Saved", uri = null)
        }

        for (id in 1..3) {
            assertEquals("row $id", listOf("Saved"), sink.textsFor(id))
        }
        assertEquals(setOf(DownloadNotifications.OUTCOME_TAG), sink.active.keys.map { it.first }.toSet())
    }

    @Test
    fun `a retry clears the earlier outcome, and its own outcome still gets through`() {
        notifications.showProgress(7, "Clip", 100, saving)
        notifications.showDone(7, "Clip", "Failed", uri = null)

        // Retry: the service clears the old outcome as the job starts.
        notifications.clearOutcome(7)
        notifications.showProgress(7, "Clip", 0, "Preparing")
        assertEquals(listOf("Preparing"), sink.textsFor(7))

        notifications.showProgress(7, "Clip", 100, saving)
        notifications.showDone(7, "Clip", "Saved", uri = null)
        assertEquals(listOf("Saved"), sink.textsFor(7))
    }

    @Test
    fun `dismissing takes away the progress and any outcome`() {
        notifications.showDone(3, "Clip", "Failed", uri = null)
        notifications.showProgress(3, "Clip", 10, "10%")
        notifications.dismiss(3)
        assertEquals(emptyList<String?>(), sink.textsFor(3))
    }
}
