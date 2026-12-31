package com.abdullah.snapgrab.ui

import android.annotation.SuppressLint
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.night.NightAlarms
import com.abdullah.snapgrab.night.NightClock
import com.abdullah.snapgrab.night.NightNotifications
import com.abdullah.snapgrab.night.NightPrefs
import com.abdullah.snapgrab.night.NightWindow

/** The night settings and rows as a screen sees them, re-read whenever they change. */
internal data class NightView(
    val window: NightWindow,
    val ids: Set<Long>,
    val endMinute: Int,
    /** The last night's start was refused; see [NightPrefs.startBlocked]. */
    val startBlocked: Boolean,
)

@Composable
internal fun rememberNightView(): NightView {
    val context = LocalContext.current
    val version by NightPrefs.changes().collectAsStateWithLifecycle()
    return remember(version) {
        NightView(
            NightPrefs.window(context),
            NightPrefs.ids(context),
            NightPrefs.endMinute(context),
            NightPrefs.startBlocked(context),
        )
    }
}

/**
 * Bumped each time the screen comes back, e.g. from Android's permission page, so what
 * is read from the system (the exact-alarm permission, battery optimisation) is fresh.
 */
@Composable
private fun rememberResumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        tick++
        onPauseOrDispose { }
    }
    return tick
}

@Composable
internal fun nightTime(minute: Int): String = NightNotifications.time(LocalContext.current, minute)

/**
 * "When: Now | Night pack · 1:00 AM" in a quality picker, with a line under it saying
 * what the night choice will do. The permission is asked for after the download is
 * queued ([NightPermissionPrompt]), not here: the share sheet's activity keeps no
 * history, so leaving it for Android's settings page would lose the pick.
 */
@Composable
internal fun NightChooser(night: Boolean, onNightChange: (Boolean) -> Unit) {
    val view = rememberNightView()
    val tick = rememberResumeTick()
    val start = nightTime(view.window.startMinute)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel(stringResource(R.string.night_when_label))
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ChoiceChip(
                label = stringResource(R.string.night_when_now),
                selected = !night,
                onClick = { onNightChange(false) },
            )
            ChoiceChip(
                label = stringResource(R.string.night_when_night, start),
                selected = night,
                onClick = { onNightChange(true) },
            )
        }
        if (night) {
            // Read again on every resume: the night may have begun while the sheet was open.
            val inside = remember(tick, view) { view.window.isInside(NightClock.now()) }
            val end = view.window.effectiveEnd?.let { nightTime(it) }
            Text(
                text = when {
                    inside && end != null -> stringResource(R.string.night_when_hint_now_end, end)
                    inside -> stringResource(R.string.night_when_hint_now_no_end)
                    end != null -> stringResource(R.string.night_when_hint_end, start, end)
                    else -> stringResource(R.string.night_when_hint_no_end, start)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Whether a night download just queued should be followed by [NightPermissionPrompt]. */
internal fun needsNightPermission(context: Context, night: Boolean): Boolean =
    night && !NightAlarms.canScheduleExact(context)

/**
 * After a night download is queued without "Alarms & reminders": what it is for and
 * what happens without it. "Allow" opens Android's page; either way the download stays
 * queued for the night, and [onDone] closes the picker.
 */
@Composable
internal fun NightPermissionPrompt(onDone: () -> Unit) {
    val context = LocalContext.current
    val start = nightTime(rememberNightView().window.startMinute)
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.night_exact_title)) },
        text = { Text(stringResource(R.string.night_exact_text, start)) },
        confirmButton = {
            TextButton(onClick = {
                openExactAlarmSettings(context)
                onDone()
            }) { Text(stringResource(R.string.night_exact_allow)) }
        },
        dismissButton = {
            TextButton(onClick = onDone) { Text(stringResource(R.string.night_exact_later)) }
        },
    )
}

/** Settings → Night pack: the start, the optional end, and what still needs allowing. */
@Composable
internal fun NightSettingsCard() {
    val context = LocalContext.current
    val view = rememberNightView()
    val tick = rememberResumeTick()
    val exact = remember(tick) { NightAlarms.canScheduleExact(context) }
    val batteryFree = remember(tick) { ignoresBatteryOptimizations(context) }
    val endEnabled = view.window.endMinute != null

    fun changed() {
        // The alarms follow the settings at once, for rows already waiting.
        NightAlarms.reschedule(context)
    }

    SectionCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        TimeRow(
            title = stringResource(R.string.night_start),
            detail = stringResource(R.string.night_start_detail),
            minute = view.window.startMinute,
            onPick = {
                NightPrefs.setStart(context, it)
                changed()
            },
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
        SwitchRow(
            title = stringResource(R.string.night_end),
            detail = stringResource(R.string.night_end_detail),
            checked = endEnabled,
            onCheckedChange = {
                NightPrefs.setEndEnabled(context, it)
                changed()
            },
        )
        if (endEnabled) {
            TimeRow(
                title = stringResource(R.string.night_end_time),
                detail = null,
                minute = view.endMinute,
                onPick = {
                    NightPrefs.setEnd(context, it)
                    changed()
                },
            )
        }
        if (!exact) {
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            LinkRow(
                title = stringResource(R.string.night_exact_off),
                detail = stringResource(R.string.night_exact_off_detail),
                onClick = { openExactAlarmSettings(context) },
            )
        }
        if (!batteryFree) {
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            LinkRow(
                title = stringResource(R.string.night_battery),
                detail = stringResource(R.string.night_battery_detail),
                onClick = { requestIgnoreBatteryOptimizations(context) },
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
        Text(
            text = stringResource(R.string.night_wifi_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 12.dp),
        )
    }
}

/** A time setting: tapping it opens Android's own time picker, in the phone's 12/24-hour style. */
@Composable
private fun TimeRow(title: String, detail: String?, minute: Int, onPick: (Int) -> Unit) {
    val context = LocalContext.current
    val shown = nightTime(minute)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) {
                TimePickerDialog(
                    context,
                    { _, hour, min -> onPick(hour * 60 + min) },
                    minute / 60, minute % 60,
                    DateFormat.is24HourFormat(context),
                ).show()
            }
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (detail != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            text = shown,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 16.dp),
        )
    }
}

/** Android 12+'s "Alarms & reminders" page for this app. Below 12 there is nothing to allow. */
internal fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val forApp = "package:${context.packageName}".toUri()
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, forApp).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, forApp).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

private fun ignoresBatteryOptimizations(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) ?: true

/**
 * Asks Android to stop optimising SnapGrab's battery use: one dialog, the user's choice.
 * Lint warns that Play forbids this for most apps; SnapGrab is not on Play, and the
 * request is a button the user presses after reading why (Realme and others hold
 * background work back otherwise, and it makes the start without "Alarms & reminders"
 * automatic too).
 */
@SuppressLint("BatteryLife")
private fun requestIgnoreBatteryOptimizations(context: Context) {
    val forApp = "package:${context.packageName}".toUri()
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, forApp).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.onFailure {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
