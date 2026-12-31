package com.abdullah.snapgrab.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.abdullah.snapgrab.browser.FaviconStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.browser.AddressInput
import com.abdullah.snapgrab.browser.BrowserPrefs

/*
 * Browse's tabs on screen: the count button in the address row, the list of open tabs,
 * and a few page actions from the ⋮ menu (text size, adding a page to the Home screen).
 */

/**
 * The open tabs' count in a rounded square, as in Chrome; opens the tab list. Dashed in
 * a private tab's colours there. Says how many tabs for TalkBack.
 */
@Composable
internal fun TabsButton(count: Int, onClick: () -> Unit) {
    val label = pluralStringResource(R.plurals.browser_tabs_open, count, count)
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = label }) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .border(BorderStroke(2.dp, MaterialTheme.colorScheme.onSurface), RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = localizedNumber(count),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 12.sp),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

/**
 * The open tabs, over the tab's content: each with its site and a close button, the one
 * on screen marked; new tab and new private tab on top.
 */
@Composable
internal fun TabsPage(
    tabs: List<BrowserTab>,
    currentIndex: Int,
    privateSupported: Boolean,
    onSelect: (Int) -> Unit,
    onClose: (Int) -> Unit,
    onNewTab: () -> Unit,
    onNewPrivateTab: () -> Unit,
    onBack: () -> Unit,
) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            Row(
                modifier = Modifier.padding(start = 8.dp, end = 20.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_close))
                }
                Text(
                    text = stringResource(R.string.browser_tabs),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SoftPillButton(text = stringResource(R.string.browser_new_tab), onClick = onNewTab, icon = R.drawable.ic_add)
                if (privateSupported) {
                    OutlinePillButton(text = stringResource(R.string.browser_new_private_tab), onClick = onNewPrivateTab)
                }
            }
            LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
                itemsIndexed(tabs, key = { _, tab -> tab.id }) { index, tab ->
                    TabRow(tab = tab, current = index == currentIndex, onClick = { onSelect(index) }, onClose = { onClose(index) })
                    Spacer(Modifier.size(8.dp))
                }
            }
        }
    }
}

@Composable
private fun TabRow(tab: BrowserTab, current: Boolean, onClick: () -> Unit, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val private = tab.incognito
    Surface(
        shape = MaterialTheme.shapes.large,
        color = if (private) PRIVATE_TAB else scheme.surfaceContainerLow,
        contentColor = if (private) ON_PRIVATE_TAB else scheme.onSurface,
        border = if (current) BorderStroke(2.dp, scheme.primary) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 64.dp)
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = tab.title.ifBlank { stringResource(R.string.browser_new_tab) },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (private) stringResource(R.string.browser_private_tab) else AddressInput.siteName(tab.url).orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onClose) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.browser_close_tab),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** A private tab in the tab list: the private tab colours, whatever the app's theme. */
private val PRIVATE_TAB = androidx.compose.ui.graphics.Color(0xFF221D3C)
private val ON_PRIVATE_TAB = androidx.compose.ui.graphics.Color(0xFFEEEAFF)

/** At the top of a private tab's site list: what the tab does and does not keep. */
@Composable
internal fun PrivateTabNote(modifier: Modifier = Modifier) {
    SectionCard(modifier = modifier, contentPadding = PaddingValues(16.dp)) {
        Text(stringResource(R.string.browser_private_tab), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.size(4.dp))
        Text(
            stringResource(R.string.browser_private_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Small, normal or large text on pages, for every tab. */
@Composable
internal fun TextSizeDialog(current: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val labels = mapOf(
        85 to R.string.browser_text_small,
        100 to R.string.browser_text_normal,
        125 to R.string.browser_text_large,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.browser_text_size)) },
        text = {
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BrowserPrefs.TEXT_ZOOMS.forEach { zoom ->
                    ChoiceChip(
                        label = stringResource(labels.getValue(zoom)),
                        selected = zoom == current,
                        onClick = { onPick(zoom) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

/** "Most visited", from the user's own history: up to four sites in a row. */
@Composable
internal fun MostVisitedRow(sites: List<Pair<String, String>>, onOpen: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        sites.forEach { (name, url) ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .clip(MaterialTheme.shapes.medium)
                    .clickable { onOpen(url) }
                    .padding(vertical = 8.dp),
            ) {
                SiteIcon(siteUrl = url, letter = name.first().uppercase())
                Spacer(Modifier.size(6.dp))
                Text(
                    text = name,
                    style = MaterialTheme.typography.labelSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // Keep each tile a quarter wide when there are fewer than four.
        repeat(4 - sites.size) { Spacer(Modifier.weight(1f)) }
    }
}

/** What a shortcut on the Home screen opens: Browse, with the page at the intent's data. */
const val ACTION_OPEN_IN_BROWSE = "com.abdullah.snapgrab.action.OPEN_IN_BROWSE"

/**
 * Asks the launcher to put [url] on the Home screen, with the site's icon if the browser
 * kept one. False when the launcher cannot take shortcuts.
 */
internal fun addToHomeScreen(context: Context, url: String, title: String, icon: Bitmap?): Boolean {
    if (url.isBlank() || !ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
    val intent = Intent(context, MainActivity::class.java)
        .setAction(ACTION_OPEN_IN_BROWSE)
        .setData(url.toUri())
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    val label = title.ifBlank { AddressInput.siteName(url) ?: url }.take(SHORTCUT_LABEL_MAX)
    val shortcut = ShortcutInfoCompat.Builder(context, "page-${url.hashCode()}")
        .setShortLabel(label)
        .setLongLabel(title.ifBlank { label })
        .setIcon(icon?.let { IconCompat.createWithBitmap(it) } ?: IconCompat.createWithResource(context, R.mipmap.ic_launcher))
        .setIntent(intent)
        .build()
    return runCatching { ShortcutManagerCompat.requestPinShortcut(context, shortcut, null) }.getOrDefault(false)
}

private const val SHORTCUT_LABEL_MAX = 24

/** A site's kept icon on white, or its first letter on pale blue while there is none. */
@Composable
internal fun SiteIcon(siteUrl: String, letter: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val version by FaviconStore.version.collectAsStateWithLifecycle()
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, siteUrl, version) {
        value = withContext(Dispatchers.IO) { FaviconStore.load(context, siteUrl)?.asImageBitmap() }
    }
    val bitmap = icon
    if (bitmap != null) {
        LogoTile(bitmap)
    } else {
        Box(
            modifier = Modifier
                .size(LOGO_TILE)
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(letter, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

/** The size of every site tile's box on Browse, a logo's or a letter's. */
internal val LOGO_TILE = 44.dp

/**
 * A site's own logo on Browse, in the same box as every other tile: light behind it (logos
 * are drawn for that), a thin edge so it shows on a white card, and room around the logo.
 */
@Composable
internal fun LogoTile(logo: androidx.compose.ui.graphics.ImageBitmap) {
    val extra = MaterialTheme.extraColors
    Box(
        modifier = Modifier
            .size(LOGO_TILE)
            .clip(MaterialTheme.shapes.medium)
            .background(extra.faviconTile)
            .border(1.dp, extra.faviconTileEdge, MaterialTheme.shapes.medium),
        contentAlignment = Alignment.Center,
    ) {
        Image(bitmap = logo, contentDescription = null, modifier = Modifier.size(26.dp))
    }
}
