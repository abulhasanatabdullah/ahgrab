package com.abdullah.snapgrab.ui

import android.app.Activity
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Which system bar icons are light (for a dark background behind them). Pure, so the
 * rule is unit-tested; [applySystemBars] is the one place that acts on it.
 */
internal data class SystemBarIcons(val lightStatusIcons: Boolean, val lightNavigationIcons: Boolean)

/**
 * Light icons on the dark theme, dark icons on the light one — except that the status bar
 * keeps light icons while Home's sky header runs up under it, in either theme. The
 * navigation bar sits over the screen's own background, never over the header.
 */
internal fun systemBarIcons(darkTheme: Boolean, skyHeaderUnderStatusBar: Boolean) = SystemBarIcons(
    lightStatusIcons = darkTheme || skyHeaderUnderStatusBar,
    lightNavigationIcons = darkTheme,
)

/**
 * Edge to edge, with the bars' icons set from the app's own theme rather than the phone's
 * (which is all `enableEdgeToEdge()` with no arguments looks at). Safe to call again
 * whenever the theme or the screen changes.
 */
internal fun ComponentActivity.applySystemBars(darkTheme: Boolean, skyHeaderUnderStatusBar: Boolean) {
    val icons = systemBarIcons(darkTheme, skyHeaderUnderStatusBar)
    enableEdgeToEdge(
        statusBarStyle = if (icons.lightStatusIcons) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        },
        // The scrims only show with three-button navigation, where Android draws the
        // bar itself; with gestures the bar stays transparent. Same values as AndroidX's
        // defaults.
        navigationBarStyle = if (icons.lightNavigationIcons) {
            SystemBarStyle.dark(DARK_SCRIM)
        } else {
            SystemBarStyle.light(LIGHT_SCRIM, DARK_SCRIM)
        },
    )
}

/**
 * Hides the status and navigation bars for a fullscreen video, or brings them back. While
 * hidden, a swipe from the edge shows them for a moment without leaving fullscreen.
 */
internal fun Activity.setSystemBarsHidden(hidden: Boolean) {
    val controller = WindowCompat.getInsetsController(window, window.decorView)
    if (hidden) {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    } else {
        controller.show(WindowInsetsCompat.Type.systemBars())
    }
}

private val LIGHT_SCRIM = Color.argb(0xE6, 0xFF, 0xFF, 0xFF)
private val DARK_SCRIM = Color.argb(0x80, 0x1B, 0x1B, 0x1B)
