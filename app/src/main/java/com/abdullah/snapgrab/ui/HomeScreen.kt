package com.abdullah.snapgrab.ui

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.core.LinkCheck
import com.abdullah.snapgrab.core.LinkList
import com.abdullah.snapgrab.data.DownloadEntity
import com.abdullah.snapgrab.data.DownloadRepository
import com.abdullah.snapgrab.data.DownloadStatus
import com.abdullah.snapgrab.download.DownloadService

/**
 * The start screen: one job, done well — get a link in and start a download. A sky
 * header holds the link field and the lime button; below it, what is downloading now and
 * what was saved last. Everything technical (the engine, app updates) lives in Settings.
 */
@Composable
fun HomeScreen(
    contentPadding: PaddingValues,
    onOpenSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val context = LocalContext.current
    // Saveable, so a link being typed and an open quality sheet survive the activity
    // being recreated (a language change, or the app set to follow a phone that just
    // switched between light and dark).
    var pastedUrl by rememberSaveable { mutableStateOf("") }
    var showSheetFor by rememberSaveable { mutableStateOf<String?>(null) }
    // The text whose several links the list picker is showing.
    var showListFor by rememberSaveable { mutableStateOf<String?>(null) }

    val repository = remember { DownloadRepository.get(context) }
    // Everything running or queued — the same set the Downloads tab's badge counts. A
    // download that is in progress never also shows under Recent, without its bar.
    // Only the rows Home shows are read, not the whole table: a queued playlist can be
    // hundreds of rows, and these queries re-run on every progress write.
    val inProgress by remember { repository.observeActive(IN_PROGRESS_SHOWN) }
        .collectAsStateWithLifecycle(emptyList())
    val inProgressTotal by remember { repository.observeActiveCount() }
        .collectAsStateWithLifecycle(0)
    val recent by remember { repository.observeRecentInactive(RECENT_COUNT) }
        .collectAsStateWithLifecycle(emptyList())

    val link = pastedUrl.trim()
    val found = remember(link) { LinkList.find(link) }
    // A real http(s) address with a host, not merely text that starts with "http"; or
    // text with one or more of them among words.
    val canFetch = LinkCheck.isDownloadable(link) || found.links.isNotEmpty()

    val scroll = rememberScrollState()
    var heroHeight by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(bottom = contentPadding.calculateBottomPadding() + 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Hero(
                pastedUrl = pastedUrl,
                onUrlChange = { pastedUrl = it },
                canFetch = canFetch,
                onFetch = {
                    when {
                        found.isList -> showListFor = link
                        LinkCheck.isDownloadable(link) -> showSheetFor = link
                        else -> showSheetFor = found.links.firstOrNull()
                    }
                },
                onPaste = {
                    val fromClipboard = clipboardLink(context)
                    if (fromClipboard != null) {
                        pastedUrl = fromClipboard
                    } else {
                        Toast.makeText(context, R.string.home_paste_none, Toast.LENGTH_SHORT).show()
                    }
                },
                onOpenSettings = onOpenSettings,
                modifier = Modifier.onSizeChanged { heroHeight = it.height },
            )

            Column(
                modifier = Modifier.padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                UpdateHomeCard()
                if (inProgress.isNotEmpty()) {
                    InProgressCard(
                        downloads = inProgress,
                        total = inProgressTotal,
                        onClick = onOpenDownloads,
                        onPause = { DownloadService.pause(context, it.id) },
                    )
                }
                if (recent.isNotEmpty()) {
                    RecentCard(recent, onOpenDownloads)
                } else if (inProgress.isEmpty()) {
                    HowItWorks()
                }
            }
        }

        // Keeps the sky behind the status bar once the header has scrolled away, so its
        // light icons never end up on the light background. Drawn only from then on:
        // over the header itself the strip's straight gradient would show as a seam in
        // the header's diagonal one. Read while drawing, so scrolling only redraws it.
        val skyTop = MaterialTheme.extraColors.skyTop
        Spacer(
            Modifier
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars)
                .drawBehind {
                    if (scroll.value >= heroHeight - size.height) drawRect(skyTop)
                }
        )
    }

    showSheetFor?.let { url ->
        ShareSheet(url = url, onDismiss = { showSheetFor = null })
    }
    showListFor?.let { text ->
        LinkListSheet(
            found = remember(text) { LinkList.find(text) },
            onDismiss = { showListFor = null },
        )
    }
}

private const val RECENT_COUNT = 3

/** Bars shown on Home at most; the rest are counted ("2 more in progress"). */
private const val IN_PROGRESS_SHOWN = 2

@Composable
private fun Hero(
    pastedUrl: String,
    onUrlChange: (String) -> Unit,
    canFetch: Boolean,
    onFetch: () -> Unit,
    onPaste: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val extra = MaterialTheme.extraColors
    // A soft shadow under the white words, so they hold up where the sky turns light.
    val onSky = Shadow(color = HeroTextShadow, offset = Offset(0f, 1f), blurRadius = 8f)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(extra.sky, RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp))
            .drawBehind { drawStars(extra.onHero) }
            .statusBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppMark(size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge.copy(shadow = onSky),
                color = extra.onHero,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.border(1.dp, extra.heroGlassEdge, CircleShape),
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = extra.heroGlass,
                    contentColor = extra.onHero,
                ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_settings),
                    contentDescription = stringResource(R.string.settings_title),
                )
            }
        }

        Spacer(Modifier.height(4.dp))
        Text(
            text = stringResource(R.string.home_hero_title),
            style = MaterialTheme.typography.headlineMedium.copy(shadow = onSky),
            color = extra.onHero,
        )
        Text(
            text = stringResource(R.string.home_hint),
            style = MaterialTheme.typography.bodyMedium.copy(shadow = onSky),
            color = extra.onHeroMuted,
        )

        OutlinedTextField(
            value = pastedUrl,
            onValueChange = onUrlChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(R.string.home_paste_label)) },
            leadingIcon = {
                Icon(painterResource(R.drawable.ic_link), contentDescription = null)
            },
            trailingIcon = { PasteChip(onPaste) },
            singleLine = true,
            shape = CircleShape,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = extra.linkField,
                unfocusedContainerColor = extra.linkField,
                unfocusedBorderColor = extra.linkFieldEdge,
                // Lime, the button's colour, rings the field while typing.
                focusedBorderColor = MaterialTheme.colorScheme.tertiary,
            ),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { if (canFetch) onFetch() }),
        )

        VoltButton(
            text = stringResource(R.string.home_fetch),
            onClick = onFetch,
            enabled = canFetch,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private val HeroTextShadow = Color(0x4D0A1E5A)

/**
 * A few small stars in the sky, as on the launcher icon: where each sits (as a fraction
 * of the header's width and height), its radius in dp and how bright it is. Kept to the
 * top right, away from the words.
 */
private val Stars = listOf(
    Star(0.56f, 0.13f, 1.6f, 0.85f),
    Star(0.74f, 0.11f, 2.4f, 0.95f),
    Star(0.68f, 0.30f, 1.2f, 0.6f),
    Star(0.60f, 0.23f, 1.0f, 0.5f),
    Star(0.88f, 0.34f, 1.8f, 0.8f),
    Star(0.97f, 0.13f, 1.2f, 0.6f),
)

private class Star(val x: Float, val y: Float, val radiusDp: Float, val alpha: Float)

private fun DrawScope.drawStars(color: Color) {
    Stars.forEach { star ->
        drawCircle(
            color = color.copy(alpha = star.alpha),
            radius = star.radiusDp.dp.toPx(),
            center = Offset(size.width * star.x, size.height * star.y),
        )
    }
}

/** "Paste", inside the link field. Says its name, so it needs no separate description. */
@Composable
private fun PasteChip(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .padding(end = 6.dp)
            .heightIn(min = 40.dp)
            .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(R.drawable.ic_paste),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            stringResource(R.string.home_paste),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

/**
 * What is running or queued now, each with its bar and (once running) a Pause button.
 * Past [IN_PROGRESS_SHOWN] the rest are counted rather than listed: a queued playlist
 * would otherwise push everything else off Home. [downloads] arrives already ordered
 * (running first) and limited by [DownloadRepository.observeActive]; [total] is every
 * active row.
 */
@Composable
private fun InProgressCard(
    downloads: List<DownloadEntity>,
    total: Int,
    onClick: () -> Unit,
    onPause: (DownloadEntity) -> Unit,
) {
    SectionCard(onClick = onClick, contentPadding = PaddingValues(16.dp)) {
        SectionLabel(stringResource(R.string.home_in_progress))
        downloads.take(IN_PROGRESS_SHOWN).forEachIndexed { index, download ->
            if (index > 0) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            }
            Spacer(Modifier.height(12.dp))
            InProgressRow(download, onPause = { onPause(download) })
        }
        // The two flows can be one write apart, so a momentarily negative difference is
        // possible; it simply shows nothing.
        val more = total - downloads.take(IN_PROGRESS_SHOWN).size
        if (more > 0) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = pluralStringResource(R.plurals.home_more_in_progress, more, more),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun InProgressRow(download: DownloadEntity, onPause: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MediaTile(audioOnly = download.audioOnly, status = download.status)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = download.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = downloadStatusText(download),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // Only a running transfer can pause; a queued one has nothing to keep yet, and
        // neither has an MP3 being made.
        if (offersPause(download)) {
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = onPause,
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
            ) {
                Icon(
                    painterResource(R.drawable.ic_pause),
                    contentDescription = stringResource(R.string.action_pause),
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    DownloadProgressBar(download)
}

/** The last few downloads in one card, with the way to the full list. */
@Composable
private fun RecentCard(recent: List<DownloadEntity>, onOpenDownloads: () -> Unit) {
    SectionCard(contentPadding = PaddingValues(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(stringResource(R.string.home_recent), modifier = Modifier.weight(1f))
            TextButton(onClick = onOpenDownloads) {
                Text(stringResource(R.string.home_see_all))
            }
        }
        recent.forEachIndexed { index, download ->
            if (index > 0) {
                HorizontalDivider(
                    modifier = Modifier.padding(end = 8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                )
            }
            RecentRow(download, onClick = onOpenDownloads)
        }
    }
}

@Composable
private fun RecentRow(download: DownloadEntity, onClick: () -> Unit) {
    val failed = download.status == DownloadStatus.FAILED
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MediaTile(audioOnly = download.audioOnly, status = download.status, size = 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = download.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = downloadStatusText(download),
                style = MaterialTheme.typography.bodySmall,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
    }
}

/** Shown until the first download, so an empty Home still says what to do. */
@Composable
private fun HowItWorks() {
    SectionCard {
        SectionLabel(stringResource(R.string.home_how_title))
        Spacer(Modifier.height(12.dp))
        listOf(R.string.home_how_1, R.string.home_how_2, R.string.home_how_3)
            .forEachIndexed { index, step ->
                Row(
                    modifier = Modifier.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(text = localizedNumber(index + 1), style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = stringResource(step),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
    }
}

/**
 * What Paste puts in the field, read on the user's tap: the first link on the clipboard,
 * or the whole text when it holds several, so none of them is lost.
 */
private fun clipboardLink(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    val text = runCatching {
        clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
    }.getOrNull() ?: return null
    val found = LinkList.find(text)
    return if (found.isList) text.trim() else found.links.firstOrNull()
}
