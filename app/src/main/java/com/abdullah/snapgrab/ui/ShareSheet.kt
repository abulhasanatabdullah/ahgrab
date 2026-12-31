package com.abdullah.snapgrab.ui

import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.core.DownloadOption
import com.abdullah.snapgrab.core.HttpHeaders
import com.abdullah.snapgrab.core.LinkCheck
import com.abdullah.snapgrab.core.OptionBuilder
import com.abdullah.snapgrab.core.PlaylistSupport
import com.abdullah.snapgrab.core.SizeEstimate
import com.abdullah.snapgrab.core.StorageSpace
import com.abdullah.snapgrab.data.DownloadEntity
import com.abdullah.snapgrab.download.DownloadService
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Quality picker.
 *
 * Resolving a link takes several seconds (Python startup plus whatever the site does),
 * so the picker does **not** wait for it. A standard quality ladder is shown and is
 * tappable straight away; the title, real sizes and the actual available heights fill
 * in when the resolve finishes. yt-dlp works out the best matching format at download
 * time anyway, so an early tap loses nothing.
 *
 * Shown as a bottom sheet: video qualities as a two-column grid of tiles, audio below,
 * each tile a download button of its own.
 *
 * The resolve and the rest of the state live in [ShareSheetViewModel], scoped to this
 * sheet: turning the phone keeps the resolve going, closing the sheet kills it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(
    url: String,
    /**
     * Request headers to replay, when this URL came from the in-app browser. Empty for a
     * shared or pasted link, which is a page yt-dlp resolves on its own.
     */
    headers: Map<String, String> = emptyMap(),
    onDismiss: () -> Unit,
) {
    // A playlist or channel link needs the batch picker, not a format ladder for one
    // video. Branching here means every entry point — share sheet, browser, pasted
    // link — gets the behaviour for free.
    if (PlaylistSupport.isPlaylistUrl(url)) {
        PlaylistSheet(url = url, onDismiss = onDismiss)
        return
    }

    val context = LocalContext.current
    // Strings for state built outside composition (coroutines, callbacks). Read via
    // LocalResources so they follow a configuration change, which a Context captured
    // from LocalContext does not promise.
    val resources = LocalResources.current

    // Keyed on the headers too: the same link captured again with other headers (a
    // fresh session, a different referer) needs a model built with the new ones.
    val model = viewModel(viewModelStoreOwner = rememberSheetViewModelStoreOwner(url to headers)) {
        ShareSheetViewModel(url, headers, YtDlpResolveSource(context))
    }
    val state by model.state.collectAsStateWithLifecycle()
    val info = state.info
    // Now, or wait for the night pack. Asked once for the sheet, before the tiles.
    var night by rememberSaveable { mutableStateOf(false) }
    // Queued for the night without "Alarms & reminders": explain before closing.
    var askNightPermission by rememberSaveable { mutableStateOf(false) }

    fun start(option: DownloadOption) {
        DownloadService.enqueue(
            context = context,
            url = url,
            title = downloadTitle(info, url),
            selector = option.selector,
            audioOnly = option.audioOnly,
            // Stored as shown, so the Downloads list and the duplicate warning say it
            // the way the user read it in the picker.
            qualityLabel = option.labelText(resources),
            httpHeaders = HttpHeaders.encode(headers),
            night = night,
        )
        if (needsNightPermission(context, night)) askNightPermission = true else onDismiss()
    }

    val options = remember(info) { info?.let { OptionBuilder.build(it) } ?: OptionBuilder.generic() }
    val freeBytes = rememberFreeBytes()
    val title = info?.title ?: info?.fulltitle ?: url
    val subtitle = info?.uploader ?: info?.extractorKey

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val failure = state.error?.takeIf { info == null }
    val failedToResolve = failure != null

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                VideoThumb(info?.thumbnail)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (failedToResolve) stringResource(R.string.error_title) else title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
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

            UpdateSheetBanner()

            if (failure != null) {
                Text(
                    text = failure.text(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(14.dp),
                )
            } else {
                if (state.resolving) CheckingRow()
                FreeSpaceLine(freeBytes)

                NightChooser(night = night, onNightChange = { night = it })

                // A previous save is confirmed rather than silently repeated, and one that
                // will not fit is warned about first.
                val fits: (DownloadOption) -> Boolean = { StorageSpace.fits(it.spaceNeeded, freeBytes) }
                val pick: (DownloadOption) -> Unit = { option ->
                    if (model.pick(option, fits(option))) start(option)
                }
                val (audio, video) = options.partition { it.audioOnly }
                if (video.isNotEmpty()) {
                    SectionLabel(stringResource(R.string.sheet_video))
                    // Two tiles a row, each half the width; an odd one out keeps its half.
                    video.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            pair.forEach { option ->
                                OptionTile(option, fits(option), Modifier.weight(1f)) { pick(option) }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                if (audio.isNotEmpty()) {
                    SectionLabel(stringResource(R.string.sheet_audio))
                    audio.forEach { option -> AudioRow(option, fits(option)) { pick(option) } }
                }
            }
        }
    }

    if (askNightPermission) NightPermissionPrompt(onDone = onDismiss)
    val lowSpace = state.lowSpaceOption
    val lowSpaceNeeded = lowSpace?.spaceNeeded
    if (lowSpaceNeeded != null && freeBytes != null) {
        LowSpaceDialog(
            spaceNeeded = lowSpaceNeeded,
            freeBytes = freeBytes,
            onDownloadAnyway = { model.acceptLowSpace()?.let(::start) },
            onDismiss = { model.clearLowSpace() },
        )
    }

    val previous = state.alreadySaved
    val option = state.pendingOption
    if (previous != null && option != null) {
        AlreadyDownloadedDialog(
            previous = previous,
            onOpenPrevious = {
                when (MediaOpener.open(context, previous.mediaUri, previous.title)) {
                    // Opened: this sheet has done its job.
                    MediaOpener.Result.OPENED -> {
                        model.clearPending()
                        onDismiss()
                    }
                    // Gone or unplayable: say so and leave the choice open, since
                    // downloading it again is now the likely answer.
                    MediaOpener.Result.MISSING ->
                        Toast.makeText(context, R.string.file_missing, Toast.LENGTH_LONG).show()
                    MediaOpener.Result.NO_APP ->
                        Toast.makeText(context, R.string.error_no_player, Toast.LENGTH_SHORT).show()
                    MediaOpener.Result.NO_ACCESS ->
                        Toast.makeText(context, R.string.file_no_access, Toast.LENGTH_LONG).show()
                    MediaOpener.Result.FOLDER_AWAY ->
                        Toast.makeText(context, R.string.file_folder_away, Toast.LENGTH_LONG).show()
                }
            },
            onDownloadAgain = {
                model.clearPending()
                start(option)
            },
            onDismiss = { model.clearPending() },
        )
    }
}

/**
 * Says *when* and *at what quality* rather than just "already downloaded", because that is
 * what decides the answer: the same quality again is almost always a mistake, while a
 * better one is often the whole point of coming back.
 */
@Composable
private fun AlreadyDownloadedDialog(
    previous: DownloadEntity,
    onOpenPrevious: () -> Unit,
    onDownloadAgain: () -> Unit,
    onDismiss: () -> Unit,
) {
    val quality = previous.qualityLabel.ifBlank { stringResource(R.string.duplicate_unknown_quality) }
    val savedWhen = previous.completedAt?.let {
        DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            .toString()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.duplicate_title)) },
        text = {
            Text(
                text = if (savedWhen != null) {
                    stringResource(R.string.duplicate_message_when, quality, savedWhen)
                } else {
                    stringResource(R.string.duplicate_message, quality)
                }
            )
        },
        confirmButton = {
            // The buttons sit in one row, which wraps on a narrow screen.
            FlowRow(horizontalArrangement = Arrangement.End) {
                // Only offered when the row knows where its file went.
                if (previous.mediaUri != null) {
                    TextButton(onClick = onOpenPrevious) {
                        Text(stringResource(R.string.duplicate_open_previous))
                    }
                }
                TextButton(onClick = onDownloadAgain) {
                    Text(stringResource(R.string.duplicate_download_again))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/**
 * Tapping before the resolve finishes means we have no title yet. The service replaces
 * this with the real one once yt-dlp has named the file.
 */
private fun downloadTitle(info: VideoInfo?, url: String): String =
    info?.title ?: info?.fulltitle ?: url

@Composable
private fun CheckingRow() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(
            text = stringResource(R.string.sheet_checking),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The video's own picture, once the link has resolved and the site gave one. Underneath
 * it, and all that shows while it loads, if it fails or if there is none: a sky tile
 * with a white play mark.
 */
@Composable
private fun VideoThumb(thumbnailUrl: String?) {
    Box(
        modifier = Modifier
            .size(width = 88.dp, height = 60.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.extraColors.tile),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_play),
            contentDescription = null,
            tint = MaterialTheme.extraColors.onHero,
            modifier = Modifier.size(28.dp),
        )
        // Only a web address: yt-dlp passes on whatever the site wrote there.
        if (thumbnailUrl != null && LinkCheck.isDownloadable(thumbnailUrl)) {
            AsyncImage(
                model = thumbnailUrl,
                // The title next to it says what the video is.
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
    }
}

/** One video quality: big label, size underneath. The whole tile starts the download. */
@Composable
private fun OptionTile(option: DownloadOption, fits: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val resources = LocalResources.current
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant), MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = option.labelText(resources),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = painterResource(R.drawable.ic_tab_downloads_filled),
                // The tile as a whole is the button; its label says what it downloads.
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
        OptionDetail(option, fits)
    }
}

/** An audio-only choice (MP3), full width with a music tile. */
@Composable
private fun AudioRow(option: DownloadOption, fits: Boolean, onClick: () -> Unit) {
    val resources = LocalResources.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant), MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon = R.drawable.ic_music, style = TileStyle.Turquoise, size = 40.dp, iconSize = 20.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(text = option.labelText(resources), style = MaterialTheme.typography.titleMedium)
            OptionDetail(option, fits)
        }
        Icon(
            painter = painterResource(R.drawable.ic_tab_downloads_filled),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * The line under a quality: its size when the resolve told us ("≈ 245 MB"), else what it
 * is ("MP4"). A size that will not fit in the free space is flagged in the error colour.
 */
@Composable
private fun OptionDetail(option: DownloadOption, fits: Boolean) {
    val resources = LocalResources.current
    val locale = currentLocale
    val size = option.size
    val color = if (fits) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
    Text(
        text = size?.text(resources, locale) ?: option.detailText(resources),
        style = MaterialTheme.typography.bodySmall,
        color = color,
        modifier = if (size != null) {
            Modifier.semantics { contentDescription = size.spokenText(resources, locale) }
        } else {
            Modifier
        },
    )
    if (!fits) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.ic_error),
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = stringResource(R.string.size_low_space),
                style = MaterialTheme.typography.labelSmall,
                color = color,
            )
        }
    }
}

/**
 * Free space where downloads are saved, read off the main thread when the sheet opens.
 * Null until it has been read, or when it cannot be.
 */
@Composable
internal fun rememberFreeBytes(): Long? {
    val context = LocalContext.current
    val free by produceState<Long?>(initialValue = null, context) {
        value = withContext(Dispatchers.IO) { StorageSpace.freeBytes(context) }
    }
    return free
}

/** "Free on phone: 3.2 GB", near the qualities so it can be read against their sizes. */
@Composable
internal fun FreeSpaceLine(freeBytes: Long?) {
    if (freeBytes == null) return
    val resources = LocalResources.current
    Text(
        text = stringResource(R.string.storage_free, formatSize(freeBytes, resources, currentLocale)),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * Said before a download that would not fit, rather than letting it fail partway after
 * the data has been spent. Downloading anyway stays possible: space may be freed while it
 * runs, and the estimate is only an estimate.
 */
@Composable
private fun LowSpaceDialog(
    spaceNeeded: SizeEstimate,
    freeBytes: Long,
    onDownloadAnyway: () -> Unit,
    onDismiss: () -> Unit,
) {
    val resources = LocalResources.current
    val locale = currentLocale
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(R.drawable.ic_error), contentDescription = null) },
        title = { Text(stringResource(R.string.low_space_title)) },
        text = {
            Text(
                stringResource(
                    R.string.low_space_message,
                    formatSize(spaceNeeded.bytes, resources, locale),
                    formatSize(freeBytes, resources, locale),
                )
            )
        },
        confirmButton = {
            TextButton(onClick = onDownloadAnyway) {
                Text(stringResource(R.string.low_space_download_anyway))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
