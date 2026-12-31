package com.abdullah.snapgrab.core

import android.content.Context

/**
 * Remembers when yt-dlp was last refreshed and which version we ended up on.
 *
 * This is what lets the app tell the difference between "freshly updated" and
 * "installed three months ago and quietly rotting".
 */
object EnginePrefs {

    private const val FILE = "engine_prefs"
    private const val KEY_LAST_UPDATE_AT = "last_update_at"
    private const val KEY_LAST_ATTEMPT_AT = "last_attempt_at"
    private const val KEY_VERSION = "version"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun recordSuccess(context: Context, version: String) {
        val now = System.currentTimeMillis()
        prefs(context).edit()
            .putLong(KEY_LAST_UPDATE_AT, now)
            .putLong(KEY_LAST_ATTEMPT_AT, now)
            .putString(KEY_VERSION, version)
            .apply()
    }

    fun recordAttempt(context: Context) {
        prefs(context).edit()
            .putLong(KEY_LAST_ATTEMPT_AT, System.currentTimeMillis())
            .apply()
    }

    /** Epoch millis of the last *successful* update, or 0 if it has never run. */
    fun lastUpdateAt(context: Context): Long = prefs(context).getLong(KEY_LAST_UPDATE_AT, 0L)

    fun lastAttemptAt(context: Context): Long = prefs(context).getLong(KEY_LAST_ATTEMPT_AT, 0L)

    fun version(context: Context): String? = prefs(context).getString(KEY_VERSION, null)

    fun isStale(context: Context, maxAgeMillis: Long): Boolean =
        System.currentTimeMillis() - lastUpdateAt(context) > maxAgeMillis
}
