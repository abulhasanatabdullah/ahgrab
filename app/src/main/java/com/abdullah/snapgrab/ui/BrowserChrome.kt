package com.abdullah.snapgrab.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.browser.AddressInput
import com.abdullah.snapgrab.browser.Bookmark
import com.abdullah.snapgrab.browser.BrowserHistory
import com.abdullah.snapgrab.browser.HistoryEntry
import com.abdullah.snapgrab.browser.Suggestion

/*
 * Browse's controls around the page: the address row with its menu, find in page, the
 * suggestions shown while typing, and the history page.
 */

/** What the ⋮ menu offers for the open page. */
internal class PageMenuActions(
    val onSites: () -> Unit,
    val onTextSize: () -> Unit,
    val onTranslate: () -> Unit,
    val onAddToHome: () -> Unit,
    val canGoForward: Boolean,
    /** False in a private tab, which keeps nothing: no saving there. */
    val canSave: Boolean,
    val saved: Boolean,
    val desktop: Boolean,
    val onForward: () -> Unit,
    val onToggleSaved: () -> Unit,
    val onHistory: () -> Unit,
    val onSavedPages: () -> Unit,
    val onShare: () -> Unit,
    val onCopyLink: () -> Unit,
    val onFind: () -> Unit,
    val onDesktop: () -> Unit,
    val onOpenElsewhere: () -> Unit,
)

/**
 * One row, as in Chrome: the site list button, the address bar, Back, Reload and ⋮. While
 * typing, the bar alone, for room. (Download is a floating button of its own, see
 * [DownloadFab].)
 *
 * Text, not a URL keyboard: searches are as common as addresses, and a URL keyboard on
 * some phones offers no Bengali and no word suggestions.
 */
@Composable
internal fun AddressRow(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    editing: Boolean,
    onFocusChange: (Boolean) -> Unit,
    onVoice: (() -> Unit)?,
    pageButtons: Boolean,
    onGo: () -> Unit,
    tabCount: Int,
    onShowTabs: () -> Unit,
    canGoBack: Boolean,
    loading: Boolean,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onStop: () -> Unit,
    menu: PageMenuActions,
) {
    val buttonColors = IconButtonDefaults.iconButtonColors(
        contentColor = MaterialTheme.colorScheme.onSurface,
        disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.32f),
    )
    // The bar's text at rest, cut to fit with "…": measured in the field's own style, in the
    // room between its paddings (no icons beside the name over an open page).
    var fieldWidth by remember { mutableIntStateOf(0) }
    val measurer = rememberTextMeasurer()
    val textStyle = LocalTextStyle.current
    val density = LocalDensity.current
    val ellipsis = remember(value.text, fieldWidth, textStyle, density, pageButtons) {
        val room = fieldWidth - with(density) { ADDRESS_TEXT_PADDING.roundToPx() } -
            if (pageButtons) 0 else with(density) { ADDRESS_ICON_ROOM.roundToPx() }
        val shown = if (fieldWidth <= 0) {
            value.text
        } else {
            AddressInput.ellipsized(value.text, room) { measurer.measure(it, textStyle, maxLines = 1).size.width }
        }
        EllipsisTransformation(shown)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (editing) 20.dp else 4.dp, end = if (pageButtons) 0.dp else 20.dp, top = 8.dp, bottom = 8.dp)
            .animateContentSize(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The open tabs, counted, as in Chrome. Not a house: Home is the app's own tab, and
        // sites have homes of their own. (The site list is in ⋮.)
        AnimatedVisibility(!editing, enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()) {
            TabsButton(count = tabCount, onClick = onShowTabs)
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .weight(1f)
                .onSizeChanged { fieldWidth = it.width }
                .onFocusChanged { onFocusChange(it.isFocused) }
                // Some keyboards send an Enter key rather than their Go action. Both halves
                // of the key are taken here: the release, left to the window once the bar
                // had let go of focus, put focus straight back into it.
                .onPreviewKeyEvent { event ->
                    if (event.key != Key.Enter && event.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyUp) onGo()
                    true
                },
            placeholder = { Text(stringResource(R.string.browser_address_hint), maxLines = 1) },
            leadingIcon = if (pageButtons) null else {
                { Icon(painterResource(R.drawable.ic_search), contentDescription = null) }
            },
            trailingIcon = when {
                editing && value.text.isNotEmpty() -> {
                    {
                        IconButton(onClick = { onValueChange(TextFieldValue("")) }) {
                            Icon(
                                painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.browser_clear_address),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                // Voice search while typing, and on the site list, as in Chrome; not over an
                // open page, where all of the bar is the site's name.
                voiceShown(onVoice != null, editing, pageButtons) -> {
                    {
                        IconButton(onClick = { onVoice?.invoke() }) {
                            Icon(
                                painterResource(R.drawable.ic_mic),
                                contentDescription = stringResource(R.string.browser_voice_search),
                            )
                        }
                    }
                }
                else -> null
            },
            // A site's name too long for the bar shows from its start, with "…" at the end,
            // rather than cut off mid-letter. Only at rest: while typing, all of it is there.
            visualTransformation = if (editing) VisualTransformation.None else ellipsis,
            shape = CircleShape,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                focusedBorderColor = MaterialTheme.colorScheme.primary,
            ),
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Text,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { onGo() }),
        )
        AnimatedVisibility(pageButtons, enter = expandHorizontally() + fadeIn(), exit = shrinkHorizontally() + fadeOut()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, enabled = canGoBack, colors = buttonColors) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.browser_back))
                }
                IconButton(onClick = if (loading) onStop else onReload, colors = buttonColors) {
                    Icon(
                        painterResource(if (loading) R.drawable.ic_close else R.drawable.ic_refresh),
                        contentDescription = stringResource(if (loading) R.string.browser_stop else R.string.browser_reload),
                    )
                }
                PageMenu(menu, buttonColors)
            }
        }
    }
}

/** Whether the bar offers voice search: while typing, or on the site list; never over a page. */
internal fun voiceShown(hasVoice: Boolean, editing: Boolean, pageButtons: Boolean): Boolean =
    hasVoice && (editing || !pageButtons)

/** The bar's two side paddings, around its text. */
private val ADDRESS_TEXT_PADDING = 32.dp

/** The search icon and the voice button beside the text on the site list. */
private val ADDRESS_ICON_ROOM = 96.dp

/**
 * Shows [shown] (the address cut to fit, ending in "…") in place of the full text, which
 * the field keeps. A cursor or selection past the cut lands on the "…".
 */
private class EllipsisTransformation(private val shown: String) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (shown == text.text) return TransformedText(text, OffsetMapping.Identity)
        val kept = shown.length - 1
        return TransformedText(
            AnnotatedString(shown),
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int): Int = if (offset <= kept) offset else shown.length
                override fun transformedToOriginal(offset: Int): Int = if (offset <= kept) offset else text.length
            },
        )
    }
}

/**
 * Download, as a floating button in the bottom corner, in the same place whatever the page
 * does: it does not ride along with the address bar as that tucks away on scroll, and it
 * does not appear or vanish as videos come and go. A small round button with the icon
 * alone, in the app's own blue (the open tab's), so it covers as little of the page as it can.
 */
@Composable
internal fun DownloadFab(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val extra = MaterialTheme.extraColors
    Surface(
        onClick = onClick,
        modifier = modifier.size(56.dp),
        shape = CircleShape,
        color = Color.Transparent,
        shadowElevation = 6.dp,
    ) {
        Box(Modifier.fillMaxSize().background(extra.pill), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_tab_downloads_filled),
                contentDescription = stringResource(R.string.browser_download),
                tint = extra.onPill,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
private fun PageMenu(actions: PageMenuActions, buttonColors: androidx.compose.material3.IconButtonColors) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, colors = buttonColors) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.browser_menu))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            fun pick(action: () -> Unit): () -> Unit = {
                open = false
                action()
            }
            MenuItem(R.drawable.ic_grid, R.string.browser_sites, pick(actions.onSites))
            MenuItem(R.drawable.ic_arrow_forward, R.string.browser_forward, pick(actions.onForward), enabled = actions.canGoForward)
            if (actions.canSave) {
                MenuItem(
                    if (actions.saved) R.drawable.ic_star else R.drawable.ic_star_outline,
                    if (actions.saved) R.string.browser_bookmark_remove else R.string.browser_bookmark_add,
                    pick(actions.onToggleSaved),
                )
            }
            MenuItem(R.drawable.ic_history, R.string.browser_history, pick(actions.onHistory))
            if (actions.canSave) {
                MenuItem(R.drawable.ic_star_outline, R.string.browser_saved_pages, pick(actions.onSavedPages))
            }
            HorizontalDivider()
            MenuItem(R.drawable.ic_share, R.string.browser_share_page, pick(actions.onShare))
            MenuItem(R.drawable.ic_copy, R.string.browser_link_copy, pick(actions.onCopyLink))
            MenuItem(R.drawable.ic_search, R.string.browser_find_in_page, pick(actions.onFind))
            MenuItem(R.drawable.ic_text_size, R.string.browser_text_size, pick(actions.onTextSize))
            MenuItem(R.drawable.ic_translate, R.string.browser_translate, pick(actions.onTranslate))
            DropdownMenuItem(
                text = { Text(stringResource(R.string.browser_desktop_site)) },
                onClick = pick(actions.onDesktop),
                leadingIcon = { Icon(painterResource(R.drawable.ic_desktop), contentDescription = null) },
                trailingIcon = { Checkbox(checked = actions.desktop, onCheckedChange = null) },
            )
            MenuItem(R.drawable.ic_add, R.string.browser_add_to_home, pick(actions.onAddToHome))
            MenuItem(R.drawable.ic_open_in_new, R.string.browser_open_elsewhere, pick(actions.onOpenElsewhere))
        }
    }
}

@Composable
private fun MenuItem(icon: Int, label: Int, onClick: () -> Unit, enabled: Boolean = true) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        onClick = onClick,
        enabled = enabled,
        leadingIcon = { Icon(painterResource(icon), contentDescription = null) },
    )
}

/** How far the page has loaded, as a thin line under the address row; always 3dp tall. */
@Composable
internal fun ProgressLine(loading: Boolean, progress: Int) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(3.dp),
    ) {
        if (loading) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(progress.coerceIn(5, 100) / 100f)
                    .background(MaterialTheme.extraColors.tile),
            )
        }
    }
}

/** Find in page, in place of the address row: the words, how many, previous, next, close. */
@Composable
internal fun FindBar(
    matches: Int,
    current: Int,
    onQuery: (String) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                onQuery(it)
            },
            modifier = Modifier
                .weight(1f)
                .focusRequester(focus),
            placeholder = { Text(stringResource(R.string.browser_find_in_page), maxLines = 1) },
            trailingIcon = if (text.isNotEmpty()) {
                {
                    Text(
                        text = stringResource(R.string.browser_find_count, current, matches),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                }
            } else {
                null
            },
            singleLine = true,
            shape = CircleShape,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                focusedBorderColor = MaterialTheme.colorScheme.primary,
            ),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onNext() }),
        )
        IconButton(onClick = onPrevious, enabled = matches > 0) {
            Icon(painterResource(R.drawable.ic_expand_less), contentDescription = stringResource(R.string.browser_find_previous))
        }
        IconButton(onClick = onNext, enabled = matches > 0) {
            Icon(painterResource(R.drawable.ic_expand_more), contentDescription = stringResource(R.string.browser_find_next))
        }
        IconButton(onClick = onClose) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.browser_find_close))
        }
    }
}

/**
 * What shows under the address bar while typing, over the page or the site list: a
 * copied link first, then the user's own searches and pages, then Google's. A row opens;
 * its ↖ puts its words in the bar instead, to be added to.
 */
@Composable
internal fun SuggestionList(
    clipboardLink: String?,
    clipboardIsVideo: Boolean,
    suggestions: List<Suggestion>,
    onOpen: (String) -> Unit,
    onSearch: (String) -> Unit,
    onRemoveSearch: (String) -> Unit,
    onFill: (String) -> Unit,
    onDownloadLink: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(vertical = 4.dp),
    ) {
        if (clipboardLink != null) {
            item(key = "clipboard") {
                SuggestionRow(
                    icon = R.drawable.ic_paste,
                    title = stringResource(R.string.browser_copied_link),
                    subtitle = clipboardLink,
                    onClick = { onOpen(clipboardLink) },
                    trailing = {
                        if (clipboardIsVideo) {
                            TextButton(
                                onClick = { onDownloadLink(clipboardLink) },
                                modifier = Modifier.padding(end = 8.dp),
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_tab_downloads_filled),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.browser_download))
                            }
                        } else {
                            FillButton(clipboardLink, onFill)
                        }
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
            }
        }
        items(suggestions, key = { it.toString() }) { suggestion ->
            when (suggestion) {
                // A search of the user's own: 🕘, and ✕ (or touch and hold) forgets it.
                is Suggestion.Search -> SuggestionRow(
                    icon = if (suggestion.fromHistory) R.drawable.ic_history else R.drawable.ic_search,
                    title = suggestion.query,
                    subtitle = null,
                    onClick = { onSearch(suggestion.query) },
                    onLongClick = if (suggestion.fromHistory) {
                        { onRemoveSearch(suggestion.query) }
                    } else {
                        null
                    },
                    trailing = {
                        if (suggestion.fromHistory) {
                            IconButton(onClick = { onRemoveSearch(suggestion.query) }) {
                                Icon(
                                    painterResource(R.drawable.ic_close),
                                    contentDescription = stringResource(R.string.browser_forget_search, suggestion.query),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        FillButton(suggestion.query, onFill)
                    },
                )
                is Suggestion.Page -> SuggestionRow(
                    icon = if (suggestion.saved) R.drawable.ic_star else R.drawable.ic_link,
                    title = suggestion.title.ifBlank { AddressInput.siteName(suggestion.url) ?: suggestion.url },
                    subtitle = AddressInput.siteName(suggestion.url) ?: suggestion.url,
                    onClick = { onOpen(suggestion.url) },
                    trailing = { FillButton(suggestion.url, onFill) },
                )
            }
        }
    }
}

/** ↖: the row's words into the address bar, to be added to before going. */
@Composable
private fun FillButton(text: String, onFill: (String) -> Unit) {
    IconButton(onClick = { onFill(text) }) {
        Icon(
            painterResource(R.drawable.ic_arrow_insert),
            contentDescription = stringResource(R.string.browser_fill_suggestion, text),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SuggestionRow(
    icon: Int,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit,
) {
    val removeLabel = stringResource(R.string.action_remove)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClickLabel = if (onLongClick != null) removeLabel else null,
                onLongClick = onLongClick,
            )
            .padding(start = 20.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
    }
}

/**
 * A page in a list (recent, saved, history): its title, its site, and an optional action.
 * [onRemove] adds a ✕ at the end and the same on touch and hold.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PageRow(
    title: String,
    url: String,
    onClick: () -> Unit,
    icon: Int = R.drawable.ic_link,
    onRemove: (() -> Unit)? = null,
) {
    val site = AddressInput.siteName(url) ?: url
    val query = AddressInput.searchQuery(url)
    val removeLabel = stringResource(R.string.action_remove)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .combinedClickable(
                onClick = onClick,
                onLongClickLabel = if (onRemove != null) removeLabel else null,
                onLongClick = onRemove,
            )
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(if (query != null) R.drawable.ic_search else icon),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                text = query ?: title.ifBlank { site },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = site,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onRemove != null) {
            IconButton(onClick = onRemove) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = removeLabel,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/**
 * History and saved pages, over the tab's content: a search over the history, each page
 * with its own remove button. All of it stays on the phone.
 */
@Composable
internal fun HistoryPage(
    history: List<HistoryEntry>,
    bookmarks: List<Bookmark>,
    onOpen: (String) -> Unit,
    onRemove: (HistoryEntry) -> Unit,
    onRemoveSaved: (Bookmark) -> Unit,
    onClose: () -> Unit,
    startOnSaved: Boolean = false,
) {
    var showSaved by remember { mutableStateOf(startOnSaved) }
    var query by remember { mutableStateOf("") }
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            Row(
                modifier = Modifier.padding(start = 8.dp, end = 20.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_close))
                }
                Text(
                    text = stringResource(R.string.browser_history),
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            Row(
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChoiceChip(stringResource(R.string.browser_history), selected = !showSaved, onClick = { showSaved = false })
                ChoiceChip(stringResource(R.string.browser_saved_pages), selected = showSaved, onClick = { showSaved = true })
            }
            if (!showSaved) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    placeholder = { Text(stringResource(R.string.browser_history_search), maxLines = 1) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                    singleLine = true,
                    shape = CircleShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                    ),
                )
            }
            val rows: List<Pair<String, String>> = if (showSaved) {
                bookmarks.map { it.url to it.title }
            } else {
                BrowserHistory.search(history, query).map { it.url to it.title }
            }
            if (rows.isEmpty()) {
                Text(
                    text = stringResource(if (showSaved) R.string.browser_saved_empty else R.string.browser_history_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
            LazyColumn(contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp)) {
                items(rows, key = { it.first }) { (url, title) ->
                    PageRow(
                        title = title,
                        url = url,
                        onClick = { onOpen(url) },
                        icon = if (showSaved) R.drawable.ic_star else R.drawable.ic_link,
                        onRemove = {
                            if (showSaved) {
                                bookmarks.firstOrNull { it.url == url }?.let(onRemoveSaved)
                            } else {
                                history.firstOrNull { it.url == url }?.let(onRemove)
                            }
                        },
                    )
                }
            }
        }
    }
}

/** "Download this video?" under a video address the user just opened. */
@Composable
internal fun VideoPrompt(onDownload: () -> Unit, onClose: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shadowElevation = 6.dp,
        modifier = Modifier.cardSurface(),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.browser_video_prompt),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            VoltButton(
                text = stringResource(R.string.browser_download),
                onClick = onDownload,
                height = 40.dp,
            )
            IconButton(onClick = onClose) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.browser_close_prompt),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** The first web link on the clipboard, if any; read when the user goes into the bar. */
internal fun clipboardWebLink(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    val text = runCatching {
        clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
    }.getOrNull() ?: return null
    return CLIPBOARD_LINK.find(text)?.value?.trimEnd('.', ',', ')', ']', '"', '\'')
}

private val CLIPBOARD_LINK = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)

/** Hands the page to another app, SnapGrab's own share target left out. */
internal fun sharePage(context: Context, url: String, title: String) {
    if (url.isBlank()) return
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, url)
        .putExtra(Intent.EXTRA_SUBJECT, title)
    val chooser = Intent.createChooser(send, null)
        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, ShareActivity::class.java)))
    runCatching { context.startActivity(chooser) }
}

/** Opens the page in the phone's own browser (SnapGrab does not open web links itself). */
internal fun openInOtherBrowser(context: Context, url: String) {
    if (url.isBlank()) return
    val view = Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
    try {
        context.startActivity(view)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.browser_no_other_browser, Toast.LENGTH_SHORT).show()
    }
}
