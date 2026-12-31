package com.abdullah.snapgrab

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.abdullah.snapgrab.core.CrashLog
import com.abdullah.snapgrab.core.ThemePrefs

class SnapGrabApp : Application() {

    override fun onCreate() {
        super.onCreate()
        // First, so a crash anywhere after this is kept for the user to send.
        CrashLog.install(this)

        // Before any activity: on Android 12+ the system applies the app's light or dark
        // choice itself, and must have the stored one.
        ThemePrefs.syncWithSystem(this)

        // Settles stranded rows, sweeps orphaned work, then schedules the updaters, all
        // off the main thread. DownloadService waits for the first two before any job.
        StartupTasks.start(this)

        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PROGRESS,
                getString(R.string.channel_progress),
                NotificationManager.IMPORTANCE_LOW,
            )
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DONE,
                getString(R.string.channel_done),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_UPDATE,
                getString(R.string.channel_update),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
        )
    }

    companion object {
        const val CHANNEL_PROGRESS = "downloads_progress"
        const val CHANNEL_DONE = "downloads_done"
        const val CHANNEL_UPDATE = "app_updates"
    }
}
