package com.abdullah.snapgrab.ui

import com.abdullah.snapgrab.browser.BrowserPrefs
import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.core.DownloadPrefs
import com.abdullah.snapgrab.core.FeedbackKind
import com.abdullah.snapgrab.core.FolderStatus
import com.abdullah.snapgrab.core.SaveFolder
import com.abdullah.snapgrab.core.ThemeMode
import com.abdullah.snapgrab.core.ThemePrefs
import com.abdullah.snapgrab.core.UsageCount
import com.abdullah.snapgrab.core.UsagePrefs
import com.abdullah.snapgrab.data.DownloadRepository
import com.abdullah.snapgrab.download.DownloadService
import com.abdullah.snapgrab.tile.SnapGrabTileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Download settings, opened from the Home tab. Every change is saved at once
 * (SharedPreferences, via [DownloadPrefs]) and applies to downloads that start after it.
 */
@Composable
fun SettingsScreen(contentPadding: PaddingValues, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var wifiOnly by remember { mutableStateOf(DownloadPrefs.wifiOnly(context)) }
    var speedLimit by remember { mutableIntStateOf(DownloadPrefs.speedLimitKib(context)) }
    var subtitles by remember { mutableStateOf(DownloadPrefs.subtitles(context)) }
    val themeMode by ThemePrefs.mode(context).collectAsStateWithLifecycle()
    val usageCount by UsagePrefs.enabled(context).collectAsStateWithLifecycle()
    var showFeedback by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onBack,
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_back),
                    contentDescription = stringResource(R.string.action_back),
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineMedium,
            )
        }

        Spacer(Modifier.height(4.dp))
        SectionLabel(stringResource(R.string.settings_section_appearance))
        SectionCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    text = stringResource(R.string.settings_theme),
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_theme_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemeMode.entries.forEach { mode ->
                        ChoiceChip(
                            label = stringResource(themeModeLabel(mode)),
                            selected = mode == themeMode,
                            onClick = { ThemePrefs.setMode(context, mode) },
                        )
                    }
                }
            }

            // Android 13+ has a per-app language page of its own (fed by
            // locales_config.xml), so the app links to it rather than keeping a second
            // list. Earlier versions have no such page, so there is nothing to show.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                LanguageRow(onClick = { openAppLanguageSettings(context) })
            }
        }

        Spacer(Modifier.height(8.dp))
        SectionLabel(stringResource(R.string.settings_section_downloads))
        SectionCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            SaveFolderRow()

            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)

            SwitchRow(
                title = stringResource(R.string.settings_wifi_only),
                detail = stringResource(R.string.settings_wifi_only_detail),
                checked = wifiOnly,
                onCheckedChange = { enabled ->
                    wifiOnly = enabled
                    DownloadPrefs.setWifiOnly(context, enabled)
                    // Switching it off releases anything that was only waiting for Wi-Fi.
                    if (!enabled) scope.launch { DownloadService.resumeWaitingForWifi(context) }
                },
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)

            Column(Modifier.padding(vertical = 12.dp)) {
                Text(
                    text = stringResource(R.string.settings_speed_limit),
                    style = MaterialTheme.typography.titleSmall,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_speed_limit_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DownloadPrefs.SPEED_LIMITS_KIB.forEach { kib ->
                        ChoiceChip(
                            label = speedLimitLabel(kib),
                            selected = kib == speedLimit,
                            onClick = {
                                speedLimit = kib
                                DownloadPrefs.setSpeedLimitKib(context, kib)
                            },
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)

            SwitchRow(
                title = stringResource(R.string.settings_subtitles),
                detail = stringResource(R.string.settings_subtitles_detail),
                checked = subtitles,
                onCheckedChange = { enabled ->
                    subtitles = enabled
                    DownloadPrefs.setSubtitles(context, enabled)
                },
            )

            // Android 13+ can show its own "Add tile?" dialog, on this tap only. Earlier
            // versions cannot, and the tile is added from the shade's edit screen there.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
                LinkRow(
                    title = stringResource(R.string.settings_tile_add),
                    detail = stringResource(R.string.settings_tile_add_detail),
                    onClick = { askToAddTile(context) },
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        SectionLabel(stringResource(R.string.tab_browse))
        SectionCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            var suggestions by remember { mutableStateOf(BrowserPrefs.searchSuggestions(context)) }
            SwitchRow(
                title = stringResource(R.string.settings_search_suggestions),
                detail = stringResource(R.string.settings_search_suggestions_detail),
                checked = suggestions,
                onCheckedChange = { enabled ->
                    suggestions = enabled
                    BrowserPrefs.setSearchSuggestions(context, enabled)
                },
            )
        }

        Spacer(Modifier.height(8.dp))
        SectionLabel(stringResource(R.string.night_section))
        NightSettingsCard()

        // Moved here from Home: useful to check, but not what anyone opens the app for.
        Spacer(Modifier.height(8.dp))
        SectionLabel(stringResource(R.string.engine_section))
        EngineSection()

        Spacer(Modifier.height(8.dp))
        SectionLabel(stringResource(R.string.app_section))
        SectionCard(contentPadding = PaddingValues(16.dp)) { AppUpdateSection() }

        Spacer(Modifier.height(8.dp))
        SectionLabel(stringResource(R.string.feedback_section))
        SectionCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            LinkRow(
                title = stringResource(R.string.feedback_give),
                detail = stringResource(R.string.feedback_give_detail),
                onClick = { showFeedback = true },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            SwitchRow(
                title = stringResource(R.string.usage_count_title),
                detail = stringResource(R.string.usage_count_detail),
                checked = usageCount,
                onCheckedChange = { UsageCount.setEnabled(context, it) },
            )
        }

        // Quietly at the very bottom: a link, never a popup or anything that
        // interrupts a download.
        Spacer(Modifier.height(8.dp))
        SectionLabel(stringResource(R.string.other_app_section))
        SectionCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            LinkRow(
                title = stringResource(R.string.other_app_omniplay_title),
                detail = stringResource(R.string.other_app_omniplay_detail),
                onClick = { openOmniPlay(context) },
            )
        }
        Spacer(Modifier.height(8.dp))
    }

    if (showFeedback) {
        FeedbackDialog(kind = FeedbackKind.Opinion, onDismiss = { showFeedback = false })
    }
}

/** A row that opens something: title, a line under it, and a chevron. */
@Composable
internal fun LinkRow(title: String, detail: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "Language", with the language the app is in now, opening Android's page for it. */
@Composable
private fun LanguageRow(onClick: () -> Unit) {
    val locale = currentLocale
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                // The language's own name for itself: "বাংলা", "English".
                text = locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Opens the OmniPlay download page in the phone's browser. */
private fun openOmniPlay(context: Context) {
    try {
        context.startActivity(
            Intent(
                Intent.ACTION_VIEW,
                "https://abulhasanatabdullah.github.io/omniplay-releases/".toUri(),
            ),
        )
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.other_app_open_failed, Toast.LENGTH_LONG).show()
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun openAppLanguageSettings(context: Context) {
    val forApp = "package:${context.packageName}".toUri()
    val opened = runCatching {
        context.startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, forApp))
    }.isSuccess
    // A phone maker that left the page out still has the app's info page, where the
    // language setting lives too.
    if (!opened) {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, forApp))
        }
    }
}

/**
 * Asks Android to add the Quick Settings tile. The system shows the dialog and adds it;
 * the app only hears how it went, and speaks up only when there is something to do.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun askToAddTile(context: Context) {
    val statusBar = context.getSystemService(StatusBarManager::class.java) ?: return
    statusBar.requestAddTileService(
        ComponentName(context, SnapGrabTileService::class.java),
        context.getString(R.string.tile_label),
        Icon.createWithResource(context, R.drawable.ic_tab_downloads),
        context.mainExecutor,
    ) { result ->
        val message = when (result) {
            // Added, or the user said no: either way they have just seen the answer.
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED,
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> null
            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> R.string.tile_already_added
            // A phone that refused to ask still lets the tile be dragged in by hand.
            else -> R.string.tile_add_manually
        }
        message?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
    }
}

private fun themeModeLabel(mode: ThemeMode): Int = when (mode) {
    ThemeMode.System -> R.string.settings_theme_system
    ThemeMode.Light -> R.string.settings_theme_light
    ThemeMode.Dark -> R.string.settings_theme_dark
}

/** "Unlimited", "512 KB/s", "2 MB/s". KB and MB are 1024-based, as yt-dlp's "K" is. */
@Composable
internal fun speedLimitLabel(kib: Int): String = when {
    kib <= 0 -> stringResource(R.string.settings_speed_unlimited)
    kib % 1024 == 0 -> stringResource(R.string.settings_speed_mb, kib / 1024)
    else -> stringResource(R.string.settings_speed_kb, kib)
}

@Composable
internal fun SwitchRow(
    title: String,
    detail: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // The whole row toggles, and is announced as one switch with its title.
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(4.dp))
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // The icon's blue track with a white knob when on, in both themes.
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = MaterialTheme.extraColors.accent,
                checkedThumbColor = MaterialTheme.extraColors.onPill,
                checkedIconColor = MaterialTheme.extraColors.accent,
                uncheckedBorderColor = MaterialTheme.colorScheme.outline,
            ),
        )
    }
}

/**
 * Where finished downloads go: the default gallery folders, or a folder picked with the
 * system's folder picker (SAF), which needs no storage permission. See [SaveFolder].
 */
@Composable
private fun SaveFolderRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var chosen by remember { mutableStateOf(SaveFolder.current(context)) }
    // Checked again whenever the screen comes back: the SD card may have been taken out,
    // or the folder deleted, while the user was away.
    var checks by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        checks++
        onPauseOrDispose { }
    }
    val status by produceState<FolderStatus?>(initialValue = null, chosen, checks) {
        value = withContext(Dispatchers.IO) { SaveFolder.status(context) }
    }

    // The old folder's grant is given up only when no saved download is in it, or Open
    // and Remove would stop working for those files.
    fun forget(previous: Uri?) {
        if (previous == null) return
        scope.launch(Dispatchers.IO) {
            SaveFolder.releaseIfUnused(context, previous, DownloadRepository.get(context).savedUris())
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree == null) return@rememberLauncherForActivityResult
        val previous = SaveFolder.current(context)
        if (SaveFolder.choose(context, tree)) {
            chosen = tree
            if (previous != tree) forget(previous)
        } else {
            Toast.makeText(context, R.string.settings_save_folder_not_kept, Toast.LENGTH_LONG).show()
        }
    }

    Column(Modifier.padding(vertical = 12.dp)) {
        Text(
            text = stringResource(R.string.settings_save_folder),
            style = MaterialTheme.typography.titleSmall,
        )
        Spacer(Modifier.height(4.dp))
        val current = status
        Text(
            text = if (chosen == null) {
                stringResource(R.string.settings_save_folder_default)
            } else {
                current?.label.orEmpty()
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        if (chosen != null && current != null && !current.usable) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.settings_save_folder_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.settings_save_folder_detail),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(onClick = {
                try {
                    picker.launch(null)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, R.string.settings_save_folder_no_picker, Toast.LENGTH_LONG).show()
                }
            }) {
                Text(
                    stringResource(
                        if (chosen == null) R.string.settings_save_folder_choose else R.string.settings_save_folder_change,
                    ),
                )
            }
            if (chosen != null) {
                TextButton(onClick = {
                    val previous = chosen
                    SaveFolder.reset(context)
                    chosen = null
                    forget(previous)
                }) {
                    Text(stringResource(R.string.settings_save_folder_reset))
                }
            }
        }
    }
}
