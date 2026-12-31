package com.abdullah.snapgrab.ui

import android.annotation.SuppressLint
import android.content.res.Configuration
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import com.abdullah.snapgrab.core.FeedbackKind
import com.abdullah.snapgrab.core.problemReport
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.core.AudioExtraction
import com.abdullah.snapgrab.core.SaveFolder
import com.abdullah.snapgrab.data.DownloadEntity
import com.abdullah.snapgrab.data.DownloadRepository
import com.abdullah.snapgrab.data.DownloadStatus
import com.abdullah.snapgrab.download.DownloadService
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun DownloadsScreen(contentPadding: PaddingValues, onGoHome: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repository = remember { DownloadRepository.get(context) }

    val downloads by remember { repository.observeAll() }
        .collectAsStateWithLifecycle(emptyList())

    var pendingDelete by remember { mutableStateOf<DownloadEntity?>(null) }
    var confirmClearFinished by remember { mutableStateOf(false) }
    var reportFor by remember { mutableStateOf<DownloadEntity?>(null) }

    /** A video whose MP3 was made before, with that MP3: the duplicate question. */
    var mp3Again by remember { mutableStateOf<Pair<DownloadEntity, DownloadEntity>?>(null) }

    fun makeMp3(video: DownloadEntity) {
        DownloadService.extractAudio(context, video)
        val started = if (SaveFolder.current(context) != null) R.string.mp3_started_folder else R.string.mp3_started
        Toast.makeText(context, started, Toast.LENGTH_SHORT).show()
    }

    if (downloads.isEmpty()) {
        EmptyDownloads(contentPadding, onGoHome)
        return
    }

    var filter by rememberSaveable { mutableStateOf(DownloadFilter.All) }
    var kind by rememberSaveable { mutableStateOf(DownloadKind.All) }
    val shown = downloads.matching(filter, kind)
    val waitingTexts = appStringInAllLanguages(R.string.status_waiting_wifi)
    // Which paused rows wait for the night pack, and from when.
    val nightView = rememberNightView()
    val nightStart = nightTime(nightView.window.startMinute)

    LazyColumn(
        // Below the status bar, so rows scrolled up do not run under the clock and icons.
        modifier = Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding()),
        contentPadding = PaddingValues(
            start = 20.dp,
            end = 20.dp,
            top = 16.dp,
            bottom = contentPadding.calculateBottomPadding() + 16.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header") {
            // Flows rather than squeezing: with a large font on a narrow phone the button
            // moves under the title instead of breaking the title mid-word.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.tab_downloads),
                    style = MaterialTheme.typography.headlineMedium,
                )
                if (downloads.any { it.status.isFinished }) {
                    OutlinePillButton(
                        text = stringResource(R.string.downloads_clear_finished),
                        onClick = { confirmClearFinished = true },
                    )
                }
            }
        }

        // Each row counts within the other's choice, so a chip's number is always what
        // tapping it would show.
        item(key = "filters") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterRow(
                    selected = filter,
                    counts = DownloadFilter.entries.associateWith { downloads.matching(it, kind).size },
                    onSelect = { filter = it },
                )
                KindRow(
                    selected = kind,
                    counts = DownloadKind.entries.associateWith { downloads.matching(filter, it).size },
                    onSelect = { kind = it },
                )
            }
        }

        if (shown.isEmpty()) {
            item(key = "none") {
                Text(
                    text = stringResource(kind.noneText),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                )
            }
        }

        items(shown, key = { it.id }) { download ->
            DownloadCard(
                download = download,
                waitingForWifi = download.status == DownloadStatus.PAUSED && download.statusLine in waitingTexts,
                nightStart = nightStart.takeIf {
                    download.status == DownloadStatus.PAUSED && download.id in nightView.ids
                },
                nightBlocked = nightView.startBlocked,
                onCancel = { DownloadService.cancel(context, download.id) },
                onPause = { DownloadService.pause(context, download.id) },
                onOpen = { openMedia(context, download) },
                onShare = { shareMedia(context, download) },
                // Resume and Retry are the same call. Re-running the existing row rather
                // than enqueueing a new one is what lets yt-dlp pick up the partial file
                // instead of starting the transfer over.
                onResume = { DownloadService.resume(context, download.id) },
                onReport = { reportFor = download },
                // The same duplicate rule as a download (DownloadKey, completed rows only),
                // narrowed to MP3s: the video itself always matches.
                onMakeMp3 = {
                    scope.launch {
                        val earlier = repository.findCompletedMatching(download.url, audioOnly = true)
                        if (earlier != null) mp3Again = download to earlier else makeMp3(download)
                    }
                },
                onRemove = {
                    if (download.mediaUri != null) {
                        pendingDelete = download
                    } else {
                        scope.launch { repository.remove(download.id, alsoDeleteFile = false) }
                    }
                },
            )
        }
    }

    if (confirmClearFinished) {
        AlertDialog(
            onDismissRequest = { confirmClearFinished = false },
            title = { Text(stringResource(R.string.downloads_clear_finished_title)) },
            text = { Text(stringResource(R.string.downloads_clear_finished_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearFinished = false
                    scope.launch { repository.clearFinished() }
                }) {
                    Text(stringResource(R.string.downloads_clear_finished))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearFinished = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    mp3Again?.let { (video, earlier) ->
        Mp3AlreadyMadeDialog(
            earlier = earlier,
            onOpenEarlier = {
                when (MediaOpener.open(context, earlier.mediaUri, earlier.title)) {
                    MediaOpener.Result.OPENED -> mp3Again = null
                    // Gone: say so and leave the choice open, since making it again is
                    // now the likely answer.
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
            onMakeAgain = {
                mp3Again = null
                makeMp3(video)
            },
            onDismiss = { mp3Again = null },
        )
    }

    reportFor?.let { target ->
        FeedbackDialog(
            kind = FeedbackKind.Problem,
            error = problemReport(target.errorMessage, target.url, target.qualityLabel),
            onDismiss = { reportFor = null },
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.downloads_remove_title)) },
            text = { Text(stringResource(R.string.downloads_remove_message)) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        if (!repository.remove(target.id, alsoDeleteFile = true)) {
                            Toast.makeText(context, R.string.remove_folder_away, Toast.LENGTH_LONG).show()
                        }
                    }
                    pendingDelete = null
                }) {
                    Text(stringResource(R.string.downloads_delete_file))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    scope.launch { repository.remove(target.id, alsoDeleteFile = false) }
                    pendingDelete = null
                }) {
                    Text(stringResource(R.string.downloads_keep_file))
                }
            },
        )
    }
}

/**
 * Which downloads the list shows. Pure, so the grouping is unit-tested.
 *
 * Named for exactly what each one holds: "Unfinished" rather than "Active", because it
 * also holds paused downloads and ones waiting for Wi-Fi, which Home's "In progress" and
 * the tab's badge (running or queued only) do not count.
 */
internal enum class DownloadFilter(val label: Int) {
    All(R.string.downloads_filter_all),
    Unfinished(R.string.downloads_filter_unfinished),
    Saved(R.string.downloads_filter_saved),
    FailedOrCancelled(R.string.downloads_filter_failed_cancelled);

    fun matches(status: DownloadStatus): Boolean = when (this) {
        All -> true
        // Queued, running, paused (waiting for Wi-Fi is a pause): Resume is one tap away.
        Unfinished -> !status.isFinished
        Saved -> status == DownloadStatus.COMPLETED
        FailedOrCancelled -> status == DownloadStatus.FAILED || status == DownloadStatus.CANCELLED
    }
}

/** Videos, audio or both; narrows the list together with [DownloadFilter]. */
internal enum class DownloadKind(val label: Int, val noneText: Int) {
    All(R.string.downloads_filter_all, R.string.downloads_filter_none),
    Video(R.string.downloads_kind_video, R.string.downloads_kind_none_video),
    Audio(R.string.downloads_kind_audio, R.string.downloads_kind_none_audio);

    fun matches(audioOnly: Boolean): Boolean = when (this) {
        All -> true
        Video -> !audioOnly
        Audio -> audioOnly
    }
}

/** The rows both choices let through. */
internal fun List<DownloadEntity>.matching(filter: DownloadFilter, kind: DownloadKind): List<DownloadEntity> =
    filter { filter.matches(it.status) && kind.matches(it.audioOnly) }

/** All, Unfinished, Saved, Failed or cancelled, each with its count. One group of choices. */
@Composable
private fun FilterRow(
    selected: DownloadFilter,
    counts: Map<DownloadFilter, Int>,
    onSelect: (DownloadFilter) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DownloadFilter.entries.forEach { f ->
            ChoiceChip(
                label = stringResource(R.string.downloads_filter_count, stringResource(f.label), counts[f] ?: 0),
                selected = f == selected,
                onClick = { onSelect(f) },
            )
        }
    }
}

/** The smaller second row: All, Videos, Audio. A group of its own. */
@Composable
private fun KindRow(
    selected: DownloadKind,
    counts: Map<DownloadKind, Int>,
    onSelect: (DownloadKind) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
            .padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DownloadKind.entries.forEach { k ->
            ChoiceChip(
                label = stringResource(R.string.downloads_filter_count, stringResource(k.label), counts[k] ?: 0),
                selected = k == selected,
                onClick = { onSelect(k) },
                small = true,
            )
        }
    }
}

@Composable
private fun DownloadCard(
    download: DownloadEntity,
    waitingForWifi: Boolean,
    /** The night's start time, for a row waiting for the night pack; null otherwise. */
    nightStart: String?,
    /** Android refused the last night's start, so the row says so instead. */
    nightBlocked: Boolean,
    onCancel: () -> Unit,
    onPause: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onResume: () -> Unit,
    onReport: () -> Unit,
    onMakeMp3: () -> Unit,
    onRemove: () -> Unit,
) {
    val failed = download.status == DownloadStatus.FAILED
    SectionCard(contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            MediaTile(audioOnly = download.audioOnly, status = download.status, waitingForWifi = waitingForWifi)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = download.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = nightStart?.let {
                        stringResource(if (nightBlocked) R.string.night_start_blocked else R.string.night_starts_at, it)
                    } ?: downloadStatusText(download),
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        failed -> MaterialTheme.colorScheme.error
                        nightStart != null && nightBlocked -> MaterialTheme.extraColors.warning
                        waitingForWifi -> MaterialTheme.extraColors.warning
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                // A link rather than a third button: the row's buttons already fill a
                // narrow phone's width.
                if (failed) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.feedback_report_problem),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.small)
                            .clickable(role = Role.Button, onClick = onReport)
                            .padding(vertical = 4.dp),
                    )
                }
            }
        }

        if (!download.status.isFinished) {
            Spacer(Modifier.height(12.dp))
            DownloadProgressBar(download)
        }

        Spacer(Modifier.height(12.dp))
        // Wraps: at a large font the last button was squeezed until its word broke apart.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (nightStart != null) {
                // Waiting for the night: start it now (on whatever network), or drop it.
                SecondaryAction(R.drawable.ic_close, R.string.action_cancel, onCancel)
                PrimaryAction(R.drawable.ic_play, R.string.action_start_now, onResume)
            } else when (download.status) {
                // Nothing is running yet, so there is no transfer to keep — Cancel
                // is the only thing Pause could mean here.
                DownloadStatus.QUEUED ->
                    SecondaryAction(R.drawable.ic_close, R.string.action_cancel, onCancel)

                DownloadStatus.RUNNING -> {
                    SecondaryAction(R.drawable.ic_close, R.string.action_cancel, onCancel)
                    // An MP3 being made has nothing a pause could keep: Cancel only.
                    if (offersPause(download)) PrimaryAction(R.drawable.ic_pause, R.string.action_pause, onPause)
                }

                DownloadStatus.PAUSED -> {
                    SecondaryAction(R.drawable.ic_delete, R.string.action_remove, onRemove)
                    PrimaryAction(R.drawable.ic_play, R.string.action_resume, onResume)
                }

                DownloadStatus.COMPLETED -> {
                    // Only with a file to speak of: there is nothing to share otherwise.
                    if (!download.mediaUri.isNullOrBlank()) {
                        ItemMenu(
                            onShare = onShare,
                            onMakeMp3 = onMakeMp3.takeIf { AudioExtraction.canExtractFrom(download) },
                        )
                    }
                    SecondaryAction(R.drawable.ic_delete, R.string.action_remove, onRemove)
                    PrimaryAction(R.drawable.ic_play, R.string.action_open, onOpen)
                }

                DownloadStatus.FAILED, DownloadStatus.CANCELLED -> {
                    SecondaryAction(R.drawable.ic_delete, R.string.action_remove, onRemove)
                    PrimaryAction(R.drawable.ic_refresh, R.string.action_retry, onResume)
                }
            }
        }
    }
}

/**
 * A saved file's less common actions, behind a "more" button so the row's two pills
 * still fit a narrow phone: Share, and "Make MP3" for a video ([onMakeMp3] null otherwise).
 */
@Composable
private fun ItemMenu(onShare: () -> Unit, onMakeMp3: (() -> Unit)?) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                painterResource(R.drawable.ic_more_vert),
                contentDescription = stringResource(R.string.downloads_more_options),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_share)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_share), contentDescription = null) },
                onClick = {
                    open = false
                    onShare()
                },
            )
            if (onMakeMp3 != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_make_mp3)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_music), contentDescription = null) },
                    onClick = {
                        open = false
                        onMakeMp3()
                    },
                )
            }
        }
    }
}

/**
 * An MP3 of this video was saved before. Says when, and offers that file, as the
 * download's own duplicate question does.
 */
@Composable
private fun Mp3AlreadyMadeDialog(
    earlier: DownloadEntity,
    onOpenEarlier: () -> Unit,
    onMakeAgain: () -> Unit,
    onDismiss: () -> Unit,
) {
    val savedWhen = earlier.completedAt?.let {
        DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
            .toString()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mp3_duplicate_title)) },
        text = {
            Text(
                if (savedWhen != null) {
                    stringResource(R.string.mp3_duplicate_message_when, savedWhen)
                } else {
                    stringResource(R.string.mp3_duplicate_message)
                }
            )
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.End) {
                if (earlier.mediaUri != null) {
                    TextButton(onClick = onOpenEarlier) {
                        Text(stringResource(R.string.duplicate_open_previous))
                    }
                }
                TextButton(onClick = onMakeAgain) { Text(stringResource(R.string.mp3_make_again)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** The action the row is most likely there for: a soft sky-blue pill. */
@Composable
private fun PrimaryAction(icon: Int, label: Int, onClick: () -> Unit) {
    SoftPillButton(text = stringResource(label), onClick = onClick, icon = icon)
}

@Composable
private fun SecondaryAction(icon: Int, label: Int, onClick: () -> Unit) {
    OutlinePillButton(text = stringResource(label), onClick = onClick, icon = icon)
}

/** No downloads yet: say so, and offer the way to the first one. */
@Composable
private fun EmptyDownloads(contentPadding: PaddingValues, onGoHome: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(96.dp)
                .clip(CircleShape)
                .background(MaterialTheme.extraColors.tile),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_tab_downloads_filled),
                contentDescription = null,
                tint = MaterialTheme.extraColors.onHero,
                modifier = Modifier.size(44.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.downloads_empty_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.downloads_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        VoltButton(
            text = stringResource(R.string.downloads_empty_action),
            onClick = onGoHome,
            icon = R.drawable.ic_link,
        )
    }
}

/** One line on where a download stands, shared with Home's recent list. */
@Composable
internal fun downloadStatusText(download: DownloadEntity): String {
    val quality = download.qualityLabel.ifBlank { "—" }
    return when (download.status) {
        DownloadStatus.QUEUED -> "$quality · ${stringResource(R.string.status_queued)}"
        DownloadStatus.RUNNING ->
            "$quality · ${download.statusLine.ifBlank { stringResource(R.string.status_downloading) }}"

        DownloadStatus.COMPLETED -> {
            val when_ = download.completedAt?.let {
                DateUtils.getRelativeTimeSpanString(
                    it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
                ).toString()
            }.orEmpty()
            val saved = "$quality · ${stringResource(R.string.status_completed)} $when_".trim()
            // A note left by the job, such as subtitles that could not be fetched.
            if (download.statusLine.isNotBlank()) "$saved · ${download.statusLine}" else saved
        }

        // Saying where it will pick up from is the whole reassurance of a pause — unless
        // the pause has a reason the user has to act on (waiting for Wi-Fi, the daily
        // background limit), which matters more than the percentage.
        DownloadStatus.PAUSED -> {
            val plainPause = stringResource(R.string.status_paused)
            // The row stores the text in the language it was written in, so a plain
            // "Paused" saved in English must not read as a special reason in Bengali.
            val plainPauses = appStringInAllLanguages(R.string.status_paused)
            val reason = download.statusLine.takeIf { it.isNotBlank() && it !in plainPauses }
            when {
                reason != null -> reason
                // An MP3 starts over on Resume, so there is no "from here" to promise.
                AudioExtraction.isExtraction(download.selector) -> plainPause
                download.progress > 0 -> stringResource(R.string.status_resumes_from, download.progress)
                else -> plainPause
            }
        }

        DownloadStatus.CANCELLED -> stringResource(R.string.status_cancelled)
        DownloadStatus.FAILED -> download.errorMessage ?: stringResource(R.string.error_generic)
    }
}

private fun openMedia(context: android.content.Context, download: DownloadEntity) {
    when (MediaOpener.open(context, download.mediaUri, download.title)) {
        MediaOpener.Result.OPENED -> Unit
        MediaOpener.Result.MISSING ->
            Toast.makeText(context, R.string.file_missing, Toast.LENGTH_LONG).show()
        MediaOpener.Result.NO_APP ->
            Toast.makeText(context, R.string.error_no_player, Toast.LENGTH_SHORT).show()
        MediaOpener.Result.NO_ACCESS ->
            Toast.makeText(context, R.string.file_no_access, Toast.LENGTH_LONG).show()
        MediaOpener.Result.FOLDER_AWAY ->
            Toast.makeText(context, R.string.file_folder_away, Toast.LENGTH_LONG).show()
    }
}

private fun shareMedia(context: android.content.Context, download: DownloadEntity) {
    val problem = when (MediaOpener.share(context, download.mediaUri, download.audioOnly)) {
        MediaOpener.ShareResult.SHARED -> return
        MediaOpener.ShareResult.MISSING -> R.string.file_missing
        MediaOpener.ShareResult.NO_ACCESS -> R.string.file_no_access
        MediaOpener.ShareResult.FOLDER_AWAY -> R.string.file_folder_away
        MediaOpener.ShareResult.NOT_READABLE -> R.string.share_not_readable
        MediaOpener.ShareResult.FAILED -> R.string.share_failed
    }
    Toast.makeText(context, problem, Toast.LENGTH_LONG).show()
}

/**
 * One of the app's own strings in every language it ships, so a status the service
 * stored in one language (a plain "Paused", "Waiting for Wi-Fi") is recognised after the
 * user switches to another. Only reads the app's own strings in another locale; nothing
 * is downloaded, and the app ships as APKs (not split by language), so every locale's
 * strings are always present.
 */
@SuppressLint("AppBundleLocaleChanges")
@Composable
private fun appStringInAllLanguages(resId: Int): Set<String> {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(context, configuration, resId) {
        listOf("en", "bn").mapTo(mutableSetOf()) { tag ->
            val config = Configuration(configuration).apply {
                setLocale(Locale.forLanguageTag(tag))
            }
            context.createConfigurationContext(config).getString(resId)
        }
    }
}
