package com.abdullah.snapgrab.update

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.abdullah.snapgrab.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Tells people a newer SnapGrab is out, where they will actually see it.
 *
 * Many users never open the app: they share a link to it, pick a quality and leave, so
 * the update check in Settings and a notice that only opened Home went unnoticed. The
 * newest release found is kept here and in SharedPreferences, so the quality sheet,
 * Home and the notification can all offer it, and all start the same download.
 *
 * Nothing is downloaded or installed until the user taps Update; Android still asks
 * before installing.
 */
object UpdatePrompt {

    private const val TAG = "UpdatePrompt"
    private const val FILE = "update_prompt"
    private const val KEY_LAST_CHECK = "last_check_at"
    private const val KEY_MANIFEST = "manifest"
    private const val KEY_SNOOZED_UNTIL = "home_snoozed_until"

    /** Opening the app or sharing a link checks again once this has passed. */
    val CHECK_EVERY_MS: Long = TimeUnit.HOURS.toMillis(6)

    /** "Later" on the Home card hides it this long; the sheet banner stays. */
    val SNOOZE_MS: Long = TimeUnit.DAYS.toMillis(3)

    sealed interface Download {
        data object Idle : Download
        /** 0..100, or -1 when the size is unknown. */
        data class Running(val percent: Int) : Download
        data object Failed : Download
        /** Installing other apps is off for SnapGrab; Settings must be opened first. */
        data object NeedsPermission : Download
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val available = MutableStateFlow<UpdateManifest?>(null)
    private val download = MutableStateFlow<Download>(Download.Idle)
    private val snoozedUntil = MutableStateFlow(0L)

    @Volatile
    private var loaded = false

    @Volatile
    private var running: Job? = null

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The newer release this phone can install, or null. */
    fun available(context: Context): StateFlow<UpdateManifest?> = load(context).let { available.asStateFlow() }

    fun download(): StateFlow<Download> = download.asStateFlow()

    fun snoozedUntil(context: Context): StateFlow<Long> = load(context).let { snoozedUntil.asStateFlow() }

    /** Whether the Home card shows: an update exists and "Later" has run out. */
    fun showOnHome(manifest: UpdateManifest?, snoozedUntil: Long, now: Long): Boolean =
        manifest != null && now >= snoozedUntil

    /** Whether to ask the update server again: never asked, or asked over [CHECK_EVERY_MS] ago. */
    fun isDue(lastCheckAt: Long, now: Long): Boolean = now - lastCheckAt >= CHECK_EVERY_MS

    /**
     * Called when the app opens or a link is shared. Reads a few hundred bytes at most
     * once every [CHECK_EVERY_MS]; never throws, never blocks the caller.
     */
    fun refreshIfDue(
        context: Context,
        now: Long = System.currentTimeMillis(),
        check: suspend () -> Result<UpdateManifest?> = { UpdateChecker.check() },
    ): Job? {
        val app = context.applicationContext
        load(app)
        if (!isDue(prefs(app).getLong(KEY_LAST_CHECK, 0L), now)) return null
        prefs(app).edit { putLong(KEY_LAST_CHECK, now) }
        return scope.launch {
            check().onSuccess { remember(app, it) }
                .onFailure { Log.i(TAG, "update check failed; trying again later") }
        }
    }

    /** Records what a check found: the newer release, or none. */
    fun remember(context: Context, manifest: UpdateManifest?) {
        val app = context.applicationContext
        val newer = manifest?.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
        prefs(app).edit {
            if (newer == null) remove(KEY_MANIFEST) else putString(KEY_MANIFEST, toJson(newer))
        }
        loaded = true
        available.value = newer
    }

    /** "Later" on the Home card. */
    fun snooze(context: Context, now: Long = System.currentTimeMillis()) {
        val until = now + SNOOZE_MS
        prefs(context).edit { putLong(KEY_SNOOZED_UNTIL, until) }
        snoozedUntil.value = until
    }

    /**
     * Downloads the update and opens Android's installer. A second tap while one is
     * running does nothing.
     */
    fun start(context: Context) {
        val app = context.applicationContext
        val manifest = available(app).value ?: return
        if (running?.isActive == true) return
        if (!ApkInstaller.canInstall(app)) {
            download.value = Download.NeedsPermission
            return
        }
        download.value = Download.Running(0)
        running = scope.launch {
            ApkInstaller.download(app, manifest) { download.value = Download.Running(it) }
                .onSuccess { apk ->
                    download.value = Download.Idle
                    runCatching { ApkInstaller.launchInstaller(app, apk) }
                        .onFailure { Log.w(TAG, "could not open the installer", it); download.value = Download.Failed }
                }
                .onFailure {
                    Log.w(TAG, "update download failed")
                    download.value = Download.Failed
                }
        }
    }

    /** After the permission dialog or a failure message has been shown. */
    fun acknowledge() {
        val current = download.value
        if (current is Download.Failed || current is Download.NeedsPermission) download.value = Download.Idle
    }

    private fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val prefs = prefs(context)
            available.value = prefs.getString(KEY_MANIFEST, null)
                ?.let { runCatching { fromJson(it) }.getOrNull() }
                // Already installed (or newer), e.g. updated from the download page.
                ?.takeIf { it.versionCode > BuildConfig.VERSION_CODE }
            snoozedUntil.value = prefs.getLong(KEY_SNOOZED_UNTIL, 0L)
            loaded = true
        }
    }

    internal fun toJson(m: UpdateManifest): String = JSONObject()
        .put("versionCode", m.versionCode)
        .put("versionName", m.versionName)
        .put("abi", m.abi)
        .put("apkUrl", m.apkUrl)
        .put("notes", m.notes)
        .put("sha256", m.sha256)
        .put("sizeBytes", m.sizeBytes)
        .toString()

    internal fun fromJson(json: String): UpdateManifest = JSONObject(json).let {
        UpdateManifest(
            versionCode = it.getInt("versionCode"),
            versionName = it.getString("versionName"),
            abi = it.getString("abi"),
            apkUrl = it.getString("apkUrl"),
            notes = it.optString("notes"),
            sha256 = it.getString("sha256"),
            sizeBytes = it.optLong("sizeBytes", -1L),
        )
    }

    /** Tests only. */
    internal fun resetForTest(context: Context) {
        running?.cancel()
        running = null
        prefs(context).edit { clear() }
        available.value = null
        download.value = Download.Idle
        snoozedUntil.value = 0L
        loaded = false
    }
}
