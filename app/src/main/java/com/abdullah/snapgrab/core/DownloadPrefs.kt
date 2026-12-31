package com.abdullah.snapgrab.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri

/**
 * The user's download settings, kept in SharedPreferences so they survive a restart.
 *
 * Read when a job *starts* (or resumes), never mid-transfer: yt-dlp takes its options
 * on the command line, so a running download keeps whatever it was started with.
 */
object DownloadPrefs {

    private const val FILE = "download_prefs"
    private const val KEY_WIFI_ONLY = "wifi_only"
    private const val KEY_SPEED_LIMIT_KIB = "speed_limit_kib"
    private const val KEY_SUBTITLES = "subtitles"
    private const val KEY_WAITING_FOR_WIFI = "waiting_for_wifi"
    private const val KEY_SAVE_FOLDER = "save_folder"

    /** KiB/s choices offered in Settings. 0 is "unlimited". */
    val SPEED_LIMITS_KIB = listOf(0, 256, 512, 1024, 2048, 5120)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun wifiOnly(context: Context): Boolean = prefs(context).getBoolean(KEY_WIFI_ONLY, false)

    fun setWifiOnly(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_WIFI_ONLY, enabled) }
    }

    /** 0 when unlimited. An unknown stored value (from an older build) reads as unlimited. */
    fun speedLimitKib(context: Context): Int =
        prefs(context).getInt(KEY_SPEED_LIMIT_KIB, 0).takeIf { it in SPEED_LIMITS_KIB } ?: 0

    fun setSpeedLimitKib(context: Context, kib: Int) {
        require(kib in SPEED_LIMITS_KIB) { "unsupported speed limit $kib" }
        prefs(context).edit { putInt(KEY_SPEED_LIMIT_KIB, kib) }
    }

    /** Off by default: subtitles are an extra request per language and an opt-in. */
    fun subtitles(context: Context): Boolean = prefs(context).getBoolean(KEY_SUBTITLES, false)

    fun setSubtitles(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_SUBTITLES, enabled) }
    }

    /**
     * The folder finished downloads go to (a SAF tree uri), or null for the default
     * gallery folders. Set through [SaveFolder], which also keeps the grant behind it.
     */
    fun saveFolder(context: Context): Uri? =
        prefs(context).getString(KEY_SAVE_FOLDER, null)?.takeIf { it.isNotBlank() }?.toUri()

    fun setSaveFolder(context: Context, tree: Uri?) {
        prefs(context).edit {
            if (tree == null) remove(KEY_SAVE_FOLDER) else putString(KEY_SAVE_FOLDER, tree.toString())
        }
    }

    /**
     * Rows paused only because Wi-Fi-only was on and the phone was on mobile data. Kept
     * apart from ordinary pauses so they — and only they — start again by themselves
     * when Wi-Fi is back; a download the user paused stays paused.
     */
    fun waitingForWifi(context: Context): Set<Long> =
        prefs(context).getStringSet(KEY_WAITING_FOR_WIFI, emptySet()).orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .toSet()

    fun markWaitingForWifi(context: Context, id: Long) = editWaiting(context) { it += id.toString() }

    fun clearWaitingForWifi(context: Context, id: Long) = editWaiting(context) { it -= id.toString() }

    @Synchronized
    private fun editWaiting(context: Context, change: (MutableSet<String>) -> Unit) {
        val store = prefs(context)
        // A copy: the set SharedPreferences returns must not be modified in place.
        val next = store.getStringSet(KEY_WAITING_FOR_WIFI, emptySet()).orEmpty().toMutableSet()
        change(next)
        store.edit { putStringSet(KEY_WAITING_FOR_WIFI, next) }
    }
}

/** Whether the network the phone is using right now may be used for downloading. */
object NetworkPolicy {

    /** The rule itself, separate from asking Android, so it can be tested. */
    fun allowsDownload(wifiOnly: Boolean, onWifi: Boolean): Boolean = !wifiOnly || onWifi

    /**
     * Wi-Fi or Ethernet. Mobile data is what the setting is about, so a network with no
     * Wi-Fi/Ethernet transport (cellular, or none at all) does not count.
     */
    fun isOnWifi(context: Context): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    }

    fun mayDownloadNow(context: Context): Boolean =
        allowsDownload(DownloadPrefs.wifiOnly(context), isOnWifi(context))
}
