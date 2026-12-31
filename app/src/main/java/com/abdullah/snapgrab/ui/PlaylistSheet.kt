package com.abdullah.snapgrab.ui

import android.content.res.Resources
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.core.DownloadOption
import com.abdullah.snapgrab.core.LinkList
import com.abdullah.snapgrab.core.OptionBuilder
import com.abdullah.snapgrab.core.PlaylistDedup
import com.abdullah.snapgrab.core.PlaylistEntry
import com.abdullah.snapgrab.core.PlaylistInfo
import com.abdullah.snapgrab.core.PlaylistSupport
import com.abdullah.snapgrab.data.DownloadRepository
import com.abdullah.snapgrab.download.DownloadService
import kotlinx.coroutines.launch

@Composable
fun PlaylistSheet(url: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // The listing, ticks and quality live in a ViewModel scoped to this sheet: turning
    // the phone keeps them, closing the sheet kills a listing still in progress.
    val model = viewModel(viewModelStoreOwner = rememberSheetViewModelStoreOwner(url)) {
        PlaylistSheetViewModel(url, YtDlpResolveSource(context))
    }
    BatchSheet(model, linkList = false, onDismiss = onDismiss)
}

/**
 * The picker for several links pasted or shared at once: the playlist's list, ticks and
 * quality, without anything to read first.
 */
@Composable
internal fun LinkListSheet(found: LinkList.Found, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val title = stringResource(R.string.links_title)
    val model = viewModel(viewModelStoreOwner = rememberSheetViewModelStoreOwner(found.links)) {
        PlaylistSheetViewModel(
            url = "",
            source = YtDlpResolveSource(context),
            links = PlaylistInfo(
                title = title,
                // The link stands in for the name until the download brings the real one.
                entries = found.links.map { PlaylistEntry(url = it, title = it, durationSeconds = null) },
                truncated = found.truncated,
            ),
        )
    }
    BatchSheet(model, linkList = true, onDismiss = onDismiss)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BatchSheet(model: PlaylistSheetViewModel, linkList: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Strings for state built outside composition (coroutines, callbacks). Read via
    // LocalResources so they follow a configuration change, which a Context captured
    // from LocalContext does not promise.
    val resources = LocalResources.current
    val sheet by model.state.collectAsStateWithLifecycle()
    val state = sheet.load
    val quality = sheet.quality
    val scope = rememberCoroutineScope()
    // The duplicate check reads the database, so the button can be tapped again before
    // it finishes; a second tap must not queue the batch twice.
    var queueing by remember { mutableStateOf(false) }
    // Now, or the whole batch waits for the night pack.
    var night by rememberSaveable { mutableStateOf(false) }
    var askNightPermission by rememberSaveable { mutableStateOf(false) }

    // A sheet from the bottom, like the one-video picker, so every "what to download"
    // question looks and closes the same way.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    val ready = state as? PlaylistState.Ready
                    Text(
                        // Worded here for a link list, so it follows a language change.
                        text = if (linkList) stringResource(R.string.links_title)
                        else ready?.title ?: stringResource(R.string.playlist_title),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (ready != null) {
                        Text(
                            text = stringResource(
                                if (linkList) R.string.links_count else R.string.playlist_count,
                                ready.entries.size,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = {
                        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
                    },
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.action_close),
                    )
                }
            }

            when (val current = state) {
                PlaylistState.Loading -> {
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.playlist_loading),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                is PlaylistState.Failed -> {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = current.failure.text(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .background(MaterialTheme.colorScheme.errorContainer)
                            .padding(14.dp),
                    )
                }

                is PlaylistState.Ready -> ReadyContent(
                    playlist = current,
                    selected = sheet.selected,
                    blocked = sheet.blocked,
                    linkList = linkList,
                    onSelectedChange = model::setSelected,
                    onSelectAll = model::selectAll,
                    quality = quality,
                    onQualityChange = model::chooseQuality,
                    night = night,
                    onNightChange = { night = it },
                    onDownload = onDownload@{
                        if (queueing) return@onDownload
                        queueing = true
                        val picked = model.picked()
                        scope.launch {
                            // Same rule as a single video, applied per entry: nothing
                            // already saved, already downloading, or listed twice is
                            // queued again.
                            val known = DownloadRepository.get(context).knownKeys(quality.audioOnly)
                            val result = PlaylistDedup.partition(picked, known.saved, known.inProgress)
                            result.toQueue.forEach { entry ->
                                DownloadService.enqueue(
                                    context = context,
                                    url = entry.url,
                                    title = entry.title,
                                    selector = quality.selector,
                                    audioOnly = quality.audioOnly,
                                    qualityLabel = quality.labelText(resources),
                                    night = night,
                                )
                            }
                            playlistSkipSummary(resources, result)?.let {
                                Toast.makeText(context, it, Toast.LENGTH_LONG).show()
                            }
                            if (result.toQueue.isNotEmpty() && needsNightPermission(context, night)) {
                                askNightPermission = true
                            } else {
                                onDismiss()
                            }
                        }
                    },
                )
            }
        }
    }
    if (askNightPermission) NightPermissionPrompt(onDone = onDismiss)
}

@Composable
private fun ColumnScope.ReadyContent(
    playlist: PlaylistState.Ready,
    selected: Set<String>,
    blocked: Set<String>,
    linkList: Boolean,
    onSelectedChange: (String, Boolean) -> Unit,
    onSelectAll: (Boolean) -> Unit,
    quality: DownloadOption,
    onQualityChange: (DownloadOption) -> Unit,
    night: Boolean,
    onNightChange: (Boolean) -> Unit,
    onDownload: () -> Unit,
) {
    val selectedCount = playlist.entries.count { it.url in selected }
    val selectable = playlist.entries.size - blocked.size
    val allSelected = selectable > 0 && selectedCount == selectable

    // Everything but the button scrolls when the window is too short for it (a phone
    // held sideways), so the button stays on screen. Taller, it only wraps its content.
    Column(
        Modifier
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState()),
    ) {
        if (playlist.truncated) {
            Text(
                text = stringResource(R.string.playlist_truncated, PlaylistSupport.MAX_ENTRIES),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        Spacer(Modifier.height(12.dp))

        SectionLabel(stringResource(R.string.playlist_quality))
        Spacer(Modifier.height(8.dp))
        Row(
            // Five chips do not fit on a narrow screen; scrolling beats wrapping the
            // last label onto two lines.
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val resources = LocalResources.current
            OptionBuilder.generic().forEach { option ->
                ChoiceChip(
                    label = option.labelText(resources),
                    // Compared on the English label, which does not change with the language.
                    selected = option.label == quality.label,
                    onClick = { onQualityChange(option) },
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        NightChooser(night = night, onNightChange = onNightChange)
        // No total size here: the list is resolved flat, with no formats behind each entry,
        // and sizing every video would mean one resolve per video. Free space still helps.
        val freeBytes = rememberFreeBytes()
        if (freeBytes != null) {
            Spacer(Modifier.height(8.dp))
            FreeSpaceLine(freeBytes)
        }

        Spacer(Modifier.height(8.dp))

        TextButton(
            onClick = { onSelectAll(!allSelected) }
        ) {
            Text(
                stringResource(
                    if (allSelected) R.string.playlist_select_none else R.string.playlist_select_all
                )
            )
        }

        LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
            items(playlist.entries, key = { it.url }) { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        // The whole row is the checkbox, so TalkBack reads the title as its label.
                        .toggleable(
                            value = entry.url in selected,
                            enabled = entry.url !in blocked,
                            role = Role.Checkbox,
                            onValueChange = { onSelectedChange(entry.url, it) },
                        )
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = entry.url in selected,
                        enabled = entry.url !in blocked,
                        onCheckedChange = null,
                        // Keeps the 48dp it had as a button of its own, so the row does not shift.
                        modifier = Modifier.minimumInteractiveComponentSize(),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.title,
                            style = MaterialTheme.typography.bodyMedium,
                            // A link needs its end to be told apart from the next one.
                            maxLines = if (linkList) 2 else 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (entry.url in blocked) {
                            Text(
                                text = stringResource(R.string.links_playlist_row),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        entry.durationSeconds?.let {
                            Text(
                                text = formatDuration(it, currentLocale),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    Spacer(Modifier.height(12.dp))

    VoltButton(
        text = stringResource(R.string.playlist_download, selectedCount),
        onClick = onDownload,
        enabled = selectedCount > 0,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * One short line on what the duplicate check left out, or null when nothing was:
 * "Queued 7. Skipped 3: already saved 2, already downloading 1."
 */
internal fun playlistSkipSummary(resources: Resources, result: PlaylistDedup.Result): String? {
    if (result.skippedCount == 0) return null
    val reasons = PlaylistDedup.SkipReason.entries.mapNotNull { reason ->
        val count = result.skipped[reason] ?: return@mapNotNull null
        resources.getString(
            when (reason) {
                PlaylistDedup.SkipReason.ALREADY_SAVED -> R.string.playlist_skip_saved
                PlaylistDedup.SkipReason.IN_PROGRESS -> R.string.playlist_skip_in_progress
                PlaylistDedup.SkipReason.REPEATED -> R.string.playlist_skip_repeated
            },
            count,
        )
    }.joinToString(resources.getString(R.string.list_separator))
    return if (result.toQueue.isEmpty()) {
        resources.getString(R.string.playlist_nothing_new, reasons)
    } else {
        resources.getString(R.string.playlist_skipped, result.toQueue.size, result.skippedCount, reasons)
    }
}
