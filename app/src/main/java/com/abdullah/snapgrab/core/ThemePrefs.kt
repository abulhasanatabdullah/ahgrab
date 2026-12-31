package com.abdullah.snapgrab.core

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Light, dark, or whatever the phone is set to. */
enum class ThemeMode {
    System,
    Light,
    Dark;

    /** Whether the app should be dark, given whether the phone is. */
    fun isDark(systemIsDark: Boolean): Boolean = when (this) {
        System -> systemIsDark
        Light -> false
        Dark -> true
    }

    /** The value Android 12+ keeps for this app's own night mode. */
    internal val uiModeManagerValue: Int
        get() = when (this) {
            // "Auto" is how UiModeManager spells "follow the phone".
            System -> UiModeManager.MODE_NIGHT_AUTO
            Light -> UiModeManager.MODE_NIGHT_NO
            Dark -> UiModeManager.MODE_NIGHT_YES
        }

    companion object {
        /** An unknown or missing stored value (another build's) reads as [System]. */
        fun fromStored(name: String?): ThemeMode = entries.firstOrNull { it.name == name } ?: System
    }
}

/**
 * The chosen [ThemeMode], kept in SharedPreferences like [DownloadPrefs], and published
 * as a [StateFlow] so a change in Settings reaches every screen at once.
 *
 * On Android 12+ the choice is also handed to the system ([UiModeManager.setApplicationNightMode]),
 * which keeps it for the app: the window Android draws before the app's own code runs,
 * `isSystemInDarkTheme()` and the WebView's dark theme then all follow it too.
 */
object ThemePrefs {

    private const val FILE = "appearance_prefs"
    private const val KEY_THEME_MODE = "theme_mode"

    @Volatile
    private var state: MutableStateFlow<ThemeMode>? = null

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun mode(context: Context): StateFlow<ThemeMode> = flow(context).asStateFlow()

    fun current(context: Context): ThemeMode = flow(context).value

    fun setMode(context: Context, mode: ThemeMode) {
        prefs(context).edit { putString(KEY_THEME_MODE, mode.name) }
        flow(context).value = mode
        applyToSystem(context, mode)
    }

    /**
     * Hands the stored choice to Android 12+ again, in case the two ever disagree (the
     * app's data was cleared, say). Setting the value Android already has changes nothing.
     */
    fun syncWithSystem(context: Context) = applyToSystem(context, current(context))

    private fun applyToSystem(context: Context, mode: ThemeMode) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        context.getSystemService(UiModeManager::class.java)
            ?.setApplicationNightMode(mode.uiModeManagerValue)
    }

    private fun flow(context: Context): MutableStateFlow<ThemeMode> =
        state ?: synchronized(this) {
            state ?: MutableStateFlow(
                ThemeMode.fromStored(prefs(context).getString(KEY_THEME_MODE, null))
            ).also { state = it }
        }

    /** Tests only: forget the in-memory copy so the next read goes back to the file. */
    internal fun resetForTest() {
        state = null
    }
}
