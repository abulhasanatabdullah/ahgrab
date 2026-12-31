package com.abdullah.snapgrab.night

import android.content.Context
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.ZonedDateTime

/**
 * The night-pack settings and which downloads belong to the night, in SharedPreferences
 * of their own so they survive a restart (and a reboot, which is what the alarms are
 * rebuilt from).
 *
 * A *night row* is a download the user picked for the night pack. While it waits it is
 * an ordinary PAUSED row; what makes it wait for the night rather than for a Resume tap
 * is being listed here. It stays listed while it runs at night, so the end of the night
 * can tell it from a download the user started by day, and leaves the list when it
 * finishes, is cancelled, is paused by the user, or is started now.
 */
object NightPrefs {

    private const val FILE = "night_prefs"
    private const val KEY_START = "start_minute"
    private const val KEY_END_ENABLED = "end_enabled"
    private const val KEY_END = "end_minute"
    private const val KEY_IDS = "night_ids"
    private const val KEY_START_BLOCKED = "start_blocked"

    /**
     * Bumped on every write, so a screen can re-read the settings and the list. The
     * values themselves are always read from SharedPreferences, never cached here: this
     * object outlives a test's Application, and a cached copy would leak between tests.
     */
    private val changes = MutableStateFlow(0)

    fun changes(): StateFlow<Int> = changes.asStateFlow()

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun window(context: Context): NightWindow {
        val store = prefs(context)
        val start = store.getInt(KEY_START, NightWindow.DEFAULT_START).validMinute(NightWindow.DEFAULT_START)
        val end = store.getInt(KEY_END, NightWindow.DEFAULT_END).validMinute(NightWindow.DEFAULT_END)
        // The end is on by default: a night pack stops being cheap at a set time, and
        // carrying on past it would spend the user's normal data.
        val endEnabled = store.getBoolean(KEY_END_ENABLED, true)
        return NightWindow(start, if (endEnabled) end else null)
    }

    /** The end time shown in Settings, kept while the end is switched off. */
    fun endMinute(context: Context): Int =
        prefs(context).getInt(KEY_END, NightWindow.DEFAULT_END).validMinute(NightWindow.DEFAULT_END)

    fun setStart(context: Context, minute: Int) = write(context) { putInt(KEY_START, minute.checked()) }

    fun setEnd(context: Context, minute: Int) = write(context) { putInt(KEY_END, minute.checked()) }

    fun setEndEnabled(context: Context, enabled: Boolean) = write(context) { putBoolean(KEY_END_ENABLED, enabled) }

    fun isInside(context: Context, now: ZonedDateTime = NightClock.now()): Boolean = window(context).isInside(now)

    /**
     * The last night's start was refused by Android (or by the daily background limit)
     * and nothing has started since. The Downloads page says so on the waiting rows, so
     * they do not just read "Starts at 1:00 AM" night after night.
     */
    fun startBlocked(context: Context): Boolean = prefs(context).getBoolean(KEY_START_BLOCKED, false)

    fun setStartBlocked(context: Context, blocked: Boolean) {
        if (startBlocked(context) == blocked) return
        write(context) { putBoolean(KEY_START_BLOCKED, blocked) }
    }

    // ---- the night rows ----

    fun ids(context: Context): Set<Long> =
        prefs(context).getStringSet(KEY_IDS, emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet()

    fun contains(context: Context, id: Long): Boolean = id in ids(context)

    fun add(context: Context, id: Long) = editIds(context) { it += id.toString() }

    /** True when [id] was listed. */
    fun remove(context: Context, id: Long): Boolean {
        var removed = false
        editIds(context) { removed = it.remove(id.toString()) }
        return removed
    }

    @Synchronized
    private fun editIds(context: Context, change: (MutableSet<String>) -> Unit) {
        val store = prefs(context)
        // A copy: the set SharedPreferences returns must not be modified in place.
        val before = store.getStringSet(KEY_IDS, emptySet()).orEmpty()
        val next = before.toMutableSet()
        change(next)
        if (next == before) return
        store.edit { putStringSet(KEY_IDS, next) }
        changes.value++
    }

    private fun write(context: Context, block: android.content.SharedPreferences.Editor.() -> Unit) {
        prefs(context).edit(action = block)
        changes.value++
    }

    private fun Int.validMinute(fallback: Int) = takeIf { it in 0 until NightWindow.MINUTES_PER_DAY } ?: fallback

    private fun Int.checked(): Int {
        require(this in 0 until NightWindow.MINUTES_PER_DAY) { "minute $this out of range" }
        return this
    }
}

/**
 * The wall clock every night decision reads, so a test can stand at 00:59 or 06:59.
 * Local time in the phone's current zone, read afresh each call: the zone can change
 * between two nights (and the reschedule receiver listens for exactly that).
 */
object NightClock {

    @Volatile
    @VisibleForTesting
    var source: () -> ZonedDateTime = { ZonedDateTime.now() }

    fun now(): ZonedDateTime = source()
}
