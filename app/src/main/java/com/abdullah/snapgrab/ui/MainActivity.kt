package com.abdullah.snapgrab.ui

import androidx.compose.runtime.key
import com.abdullah.snapgrab.core.LinkCheck
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.browser.CookieJar
import com.abdullah.snapgrab.clipboard.ClipboardWatcher
import com.abdullah.snapgrab.core.LinkList
import com.abdullah.snapgrab.core.ThemeMode
import com.abdullah.snapgrab.core.ThemePrefs
import com.abdullah.snapgrab.core.UsageCount
import com.abdullah.snapgrab.data.DownloadRepository
import com.abdullah.snapgrab.download.DownloadService
import com.abdullah.snapgrab.tile.QuickTile
import com.abdullah.snapgrab.update.UpdateNotice
import com.abdullah.snapgrab.update.UpdatePrompt
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    private val copiedLink = mutableStateOf<String?>(null)

    /** Opened from the Quick Settings tile: show Home, then the copied link's sheet. */
    private val homeRequested = mutableStateOf(false)
    private val tileLink = mutableStateOf<String?>(null)

    /** Browse's tabs, kept across a theme or language change; see [BrowserModel]. */
    private val browserModel: BrowserModel by viewModels()

    /** A page to open in Browse, from a Home-screen shortcut ("Add to Home screen"). */
    private val browseLink = mutableStateOf<String?>(null)

    /** A tap on a download's progress notification: show the Downloads tab. */
    private val downloadsRequested = mutableStateOf(false)

    /** The tile opened the app and the clipboard is to be read once the window has focus. */
    private var tileLinkPending = false

    // The WebView writes its cookies (and with them a sign-in) to disk only every so often:
    // leaving the app writes them now, so closing or killing it next loses nothing.
    override fun onPause() {
        super.onPause()
        CookieJar.flushSoon()
    }

    // After this Android may end the process at any time: each tab's history and scroll
    // go to a file now, so the tab comes back as it was and not just from its address.
    override fun onStop() {
        super.onStop()
        browserModel.tabs.saveStates(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        copiedLink.value?.let { outState.putString(KEY_COPIED_LINK, it) }
        // Still set when Browse was not visited: the next visit is still the first.
        outState.putBoolean(KEY_BROWSE_HOME_FIRST, browserModel.tabs.homeFirst)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val mode = ThemePrefs.current(this)
        // Android 12+ is told the app's choice (ThemePrefs) and picks the light or dark
        // platform theme itself. Earlier versions only know the phone's setting, so the
        // window's colour is chosen here, before anything is drawn: without it a phone in
        // light mode with the app set to Dark would open on a white window.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            when (mode) {
                ThemeMode.Light -> setTheme(R.style.Theme_SnapGrab_Day)
                ThemeMode.Dark -> setTheme(R.style.Theme_SnapGrab_Night)
                ThemeMode.System -> Unit
            }
        }
        super.onCreate(savedInstanceState)
        browserModel.tabs.homeFirst = savedInstanceState?.getBoolean(KEY_BROWSE_HOME_FIRST) ?: true
        val createdDark = mode.isDark(resources.configuration)
        // A first guess (Home, with its sky header, is where the app opens); RootScreen
        // sets the bars again from the screen actually showing.
        applySystemBars(darkTheme = createdDark, skyHeaderUnderStatusBar = true)
        startupPermissions().takeIf { it.isNotEmpty() }?.let { permissions.launch(it) }

        // The platform theme (the window's colour, and the dark theme the browser's pages
        // are shown in) is fixed when the activity is created. Android 12+ recreates the
        // activity by itself when the app's night mode changes; before that, it is done
        // here. Compose has already switched by then, through the same flow.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            lifecycleScope.launch {
                ThemePrefs.mode(this@MainActivity).collect { chosen ->
                    if (chosen.isDark(resources.configuration) != createdDark) recreate()
                }
            }
        }

        // Not on recreation: the intent that started the activity is still the tile's,
        // and turning the phone must not open the sheet a second time.
        // The question about a copied link, if it was up: that copy is not offered twice.
        savedInstanceState?.getString(KEY_COPIED_LINK)?.let { copiedLink.value = it }
        if (savedInstanceState == null && QuickTile.isFromTile(intent)) onTileLaunch()
        // "Update" on the new-version notice: start the download straight away.
        if (savedInstanceState == null && UpdateNotice.isStartUpdate(intent)) UpdatePrompt.start(this)
        if (savedInstanceState == null) browseLinkIn(intent)?.let { browseLink.value = it }
        if (savedInstanceState == null && intent?.action == ACTION_OPEN_DOWNLOADS) downloadsRequested.value = true

        setContent {
            val dark = rememberDarkTheme()
            SnapGrabTheme(darkTheme = dark) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    RootScreen(
                        darkTheme = dark,
                        copiedLink = copiedLink.value,
                        onCopiedLinkHandled = { copiedLink.value = null },
                        homeRequested = homeRequested.value,
                        onHomeShown = { homeRequested.value = false },
                        tileLink = tileLink.value,
                        onTileLinkHandled = { tileLink.value = null },
                        browseLink = browseLink.value,
                        onBrowseLinkHandled = { browseLink.value = null },
                        downloadsRequested = downloadsRequested.value,
                        onDownloadsShown = { downloadsRequested.value = false },
                        browser = browserModel.tabs,
                    )
                    // If the app crashed last time, ask once whether to send the report.
                    CrashReportPrompt()
                    UpdatePromptDialogs()
                }
            }
        }
    }

    /**
     * Downloads parked by Wi-Fi-only start again here if the phone is now on Wi-Fi. The
     * service does this itself while it runs; when it is not running, only a foreground
     * app may start it (Android 12+), and this is that moment.
     */
    override fun onStart() {
        super.onStart()
        lifecycleScope.launch { DownloadService.resumeWaitingForWifi(this@MainActivity) }
        // Downloads stopped when the app last closed carry on by themselves.
        lifecycleScope.launch { DownloadService.resumeInterrupted(this@MainActivity) }
        // Night downloads the alarm missed start here if it is night; otherwise this
        // only puts back alarms a force stop may have dropped.
        DownloadService.startNightIfDue(this)
        UsageCount.noteAppUsed(this)
        UpdatePrompt.refreshIfDue(this)
    }

    /**
     * Android 10+ only lets the focused app read the clipboard, so this is the hook —
     * onResume can run before the window actually has focus.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        if (tileLinkPending) {
            readLinkForTile()
        } else if (copiedLink.value == null) {
            copiedLink.value = ClipboardWatcher.peekNewLink(this)
        }
    }

    /** The app is already open: the tile brings it forward with a new intent. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (QuickTile.isFromTile(intent)) onTileLaunch()
        if (UpdateNotice.isStartUpdate(intent)) UpdatePrompt.start(this)
        browseLinkIn(intent)?.let { browseLink.value = it }
        if (intent.action == ACTION_OPEN_DOWNLOADS) downloadsRequested.value = true
    }

    /** The page a Home-screen shortcut asks Browse to open; only ever a web address. */
    private fun browseLinkIn(intent: Intent?): String? =
        intent?.takeIf { it.action == ACTION_OPEN_IN_BROWSE }?.dataString?.takeIf { LinkCheck.isDownloadable(it) }

    private fun onTileLaunch() {
        homeRequested.value = true
        tileLinkPending = true
        // Usually focus comes back after this (the shade closing hands it over); if the
        // window already has it, no focus change is coming, so read now.
        if (hasWindowFocus()) readLinkForTile()
    }

    /**
     * The tile was a deliberate tap, so the link goes straight to the quality sheet with
     * no "download it?" prompt, even if that copy was offered before. No link copied:
     * Home alone, and nothing said about it.
     */
    private fun readLinkForTile() {
        tileLinkPending = false
        val link = ClipboardWatcher.currentLink(this) ?: return
        copiedLink.value = null
        tileLink.value = link
    }
}
private const val KEY_COPIED_LINK = "copied_link"
private const val KEY_BROWSE_HOME_FIRST = "browse_home_first"

/** What a download's progress notification opens: the app, on the Downloads tab. */
const val ACTION_OPEN_DOWNLOADS = "com.abdullah.snapgrab.action.OPEN_DOWNLOADS"

internal enum class Tab { Home, Browse, Downloads }

/** Screens inside the Home tab. Settings is the one with somewhere to go back to. */
internal enum class HomePage { Main, Settings }

/** What Back does once nothing nearer (the browser's history, an open dialog) took it. */
internal enum class BackStep { ExitFullscreen, ToHomeMain, ToHomeTab, ConfirmExit }

/**
 * Back, from the inside out: a browser video playing fullscreen leaves fullscreen, a
 * screen inside a tab goes back to that tab's main screen, any other tab goes back to
 * Home, and Home's main screen asks before leaving the app.
 */
internal fun backStep(tab: Tab, homePage: HomePage, videoFullscreen: Boolean): BackStep = when {
    videoFullscreen -> BackStep.ExitFullscreen
    tab == Tab.Home && homePage != HomePage.Main -> BackStep.ToHomeMain
    tab != Tab.Home -> BackStep.ToHomeTab
    else -> BackStep.ConfirmExit
}

@Composable
private fun RootScreen(
    darkTheme: Boolean,
    copiedLink: String?,
    onCopiedLinkHandled: () -> Unit,
    homeRequested: Boolean,
    onHomeShown: () -> Unit,
    tileLink: String?,
    onTileLinkHandled: () -> Unit,
    browseLink: String?,
    onBrowseLinkHandled: () -> Unit,
    downloadsRequested: Boolean,
    onDownloadsShown: () -> Unit,
    browser: BrowserSessionHolder,
) {
    val context = LocalContext.current
    // Saveable, so the open tab survives the activity being recreated (a theme or
    // language change, or the process being reclaimed in the background).
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    var homePage by rememberSaveable { mutableStateOf(HomePage.Main) }
    var confirmExit by remember { mutableStateOf(false) }
    // Set by BrowserScreen while a page's video is fullscreen; Back leaves it first.
    var fullscreenVideo by remember { mutableStateOf<FullscreenVideo?>(null) }
    // Browse is being read downwards: the tab bar tucks away with its address bar.
    var browseChromeHidden by remember { mutableStateOf(false) }
    var clipboardDownload by rememberSaveable { mutableStateOf<String?>(null) }
    val screens = rememberSaveableStateHolder()

    // The Quick Settings tile: Home, then the copied link's quality sheet if there is one.
    LaunchedEffect(homeRequested) {
        if (homeRequested) {
            tab = Tab.Home
            homePage = HomePage.Main
            onHomeShown()
        }
    }
    // A download's progress notification was tapped.
    LaunchedEffect(downloadsRequested) {
        if (downloadsRequested) {
            tab = Tab.Downloads
            onDownloadsShown()
        }
    }
    LaunchedEffect(tileLink) {
        if (tileLink != null) {
            clipboardDownload = tileLink
            onTileLinkHandled()
        }
    }

    // The one place the system bars' icons are decided: from the theme, and from whether
    // Home's sky header is what sits under the status bar.
    val activity = context as? ComponentActivity
    val skyHeader = tab == Tab.Home && homePage == HomePage.Main

    // Owned by the activity's BrowserModel rather than by BrowserScreen, so the page
    // survives switching tabs, and a theme or language change too. The WebViews now
    // belong to this activity.
    browser.attach(context)

    // A private browser tab is dark whatever the theme, and so are the bars' icons over it.
    val darkBars = darkTheme || (tab == Tab.Browse && browser.current?.incognito == true)
    DisposableEffect(activity, darkBars, skyHeader) {
        activity?.applySystemBars(darkBars, skyHeader)
        onDispose { }
    }

    // A Home-screen shortcut: its page in a new Browse tab (or this one, if all are open).
    LaunchedEffect(browseLink) {
        val link = browseLink ?: return@LaunchedEffect
        tab = Tab.Browse
        if (!browser.newTab(context, link)) {
            browser.obtain(context).let { session ->
                session.state.openPage()
                session.state.requestedUrl = link
                session.webView.loadUrl(link)
            }
        }
        onBrowseLinkHandled()
    }

    // Back, from the inside out. Handlers registered later win, so the browser's own
    // (BrowserScreen: back through the page history) is consulted before this one, and
    // dialogs, being windows of their own, close themselves before any of it. What is
    // left is decided by backStep().
    BackHandler {
        when (backStep(tab, homePage, videoFullscreen = fullscreenVideo != null)) {
            BackStep.ExitFullscreen -> fullscreenVideo?.exit()
            BackStep.ToHomeMain -> homePage = HomePage.Main
            BackStep.ToHomeTab -> {
                // Backing out of the browser means done with that page: coming back
                // starts from the site list. Switching tabs from the bar keeps it.
                if (tab == Tab.Browse) browser.closePage()
                tab = Tab.Home
            }
            BackStep.ConfirmExit -> confirmExit = true
        }
    }

    val repository = remember { DownloadRepository.get(context) }
    // Paused rows are neither running nor finished, and counting them here would leave
    // a badge sitting on the tab for a download nothing is working on. A COUNT rather
    // than the whole table: this is observed on every screen, and only the number shows.
    val activeCount by remember { repository.observeActiveCount() }
        .collectAsStateWithLifecycle(0)

    Scaffold(
        bottomBar = {
            // Tucks away over the page: the page above changes size once, not on every frame.
            BarSlide(visible = !(tab == Tab.Browse && browseChromeHidden), fromTop = false) {
            PillNavBar(
                listOf(
                    NavTab(
                        selected = tab == Tab.Home,
                        onClick = {
                            // Tapping Home while already on it returns to its main screen.
                            if (tab == Tab.Home) homePage = HomePage.Main
                            tab = Tab.Home
                        },
                        icon = R.drawable.ic_tab_home,
                        selectedIcon = R.drawable.ic_tab_home_filled,
                        label = stringResource(R.string.tab_home),
                    ),
                    NavTab(
                        selected = tab == Tab.Browse,
                        onClick = { tab = Tab.Browse },
                        icon = R.drawable.ic_tab_browse,
                        selectedIcon = R.drawable.ic_tab_browse_filled,
                        label = stringResource(R.string.tab_browse),
                    ),
                    NavTab(
                        selected = tab == Tab.Downloads,
                        onClick = { tab = Tab.Downloads },
                        icon = R.drawable.ic_tab_downloads,
                        selectedIcon = R.drawable.ic_tab_downloads_filled,
                        label = stringResource(R.string.tab_downloads),
                        badge = activeCount,
                        spokenLabel = if (activeCount > 0) {
                            stringResource(R.string.tab_downloads_active, activeCount)
                        } else {
                            stringResource(R.string.tab_downloads)
                        },
                    ),
                ),
            )
            }
        }
    ) { innerPadding ->
        when (tab) {
            Tab.Home -> when (homePage) {
                // Kept while another tab is on screen: the link being typed, the scroll.
                HomePage.Main -> screens.SaveableStateProvider("home") {
                    HomeScreen(
                        innerPadding,
                        onOpenSettings = { homePage = HomePage.Settings },
                        onOpenDownloads = { tab = Tab.Downloads },
                    )
                }
                HomePage.Settings -> SettingsScreen(innerPadding, onBack = { homePage = HomePage.Main })
            }
            Tab.Browse -> {
                val session = browser.obtain(context)
                // Keyed on the tab's WebView: switching tabs starts the screen afresh (the
                // address bar, open panels), each tab keeping its own page and history.
                key(session) {
                    val screen = @Composable {
                        BrowserScreen(
                            innerPadding,
                            session,
                            browser,
                            onFullscreenChange = { fullscreenVideo = it },
                            onChromeHiddenChange = { browseChromeHidden = it },
                        )
                    }
                    if (session.state.incognito) IncognitoTheme(screen) else screen()
                }
            }
            // And here the filters and how far the list was read.
            Tab.Downloads -> screens.SaveableStateProvider("downloads") {
                DownloadsScreen(innerPadding, onGoHome = { tab = Tab.Home })
            }
        }
    }

    if (copiedLink != null) {
        AlertDialog(
            onDismissRequest = onCopiedLinkHandled,
            title = { Text(stringResource(R.string.clipboard_title)) },
            text = {
                Text(
                    text = copiedLink,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboardDownload = copiedLink
                    onCopiedLinkHandled()
                }) {
                    Text(stringResource(R.string.clipboard_download))
                }
            },
            dismissButton = {
                TextButton(onClick = onCopiedLinkHandled) {
                    Text(stringResource(R.string.clipboard_ignore))
                }
            },
        )
    }

    clipboardDownload?.let { text ->
        val found = remember(text) { LinkList.find(text) }
        if (found.isList) {
            LinkListSheet(found = found, onDismiss = { clipboardDownload = null })
        } else {
            ShareSheet(url = text, onDismiss = { clipboardDownload = null })
        }
    }

    if (confirmExit) {
        AlertDialog(
            // Back (or a tap outside) while this is open keeps the app open.
            onDismissRequest = { confirmExit = false },
            title = { Text(stringResource(R.string.exit_title)) },
            text = { Text(stringResource(R.string.exit_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmExit = false
                    (context as? Activity)?.finish()
                }) {
                    Text(stringResource(R.string.exit_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmExit = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

/** One tab of [PillNavBar]. TalkBack reads [spokenLabel] ("Downloads (2)"). */
private class NavTab(
    val selected: Boolean,
    val onClick: () -> Unit,
    val icon: Int,
    val selectedIcon: Int,
    val label: String,
    val badge: Int = 0,
    val spokenLabel: String = label,
)

/**
 * The bottom bar: a white (dark: navy) sheet floating above the screen's edge, with the
 * open tab lit up as a blue gradient pill. Announced as a group of tabs, so TalkBack says which one is selected.
 *
 * Every tab shows its label when all three fit. On a narrow phone (360dp is common), at
 * a large font size or in a longer language they do not, and "Downloads" used to be cut
 * to "Downloa..."; then only the open tab keeps its label and the others show their icon
 * alone, named for TalkBack all the same. Measured, not guessed, so a roomier phone or
 * a shorter language keeps every label.
 */
@Composable
private fun PillNavBar(tabs: List<NavTab>) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
    ) {
        val measurer = rememberTextMeasurer()
        val labelStyle = MaterialTheme.typography.labelLarge
        val density = LocalDensity.current
        val labelWidthsDp = tabs.map { tab ->
            with(density) {
                measurer.measure(tab.label, labelStyle, maxLines = 1, softWrap = false).size.width.toDp().value
            }
        }
        val allLabels = navLabelsFit(
            availableDp = (maxWidth - NAV_BAR_INNER_PADDING * 2).value,
            labelWidthsDp = labelWidthsDp,
            selected = tabs.map { it.selected },
            badged = tabs.map { it.badge > 0 },
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp)
                .cardSurface(NavBarShape)
                .clip(NavBarShape)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .selectableGroup()
                .padding(horizontal = NAV_BAR_INNER_PADDING),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            tabs.forEach { tab -> PillNavItem(tab, showLabel = allLabels || tab.selected) }
        }
    }
}

private val NAV_BAR_INNER_PADDING = 10.dp
private val NavBarShape = RoundedCornerShape(26.dp)

/**
 * Whether every tab's label fits in [availableDp], each tab being its icon (20dp), the
 * gap after it (6dp, or 9dp when a badge reaches past the icon), its label, and its
 * horizontal padding (16dp a side when selected, 12dp otherwise). Pure, so the rule is
 * unit-tested.
 */
internal fun navLabelsFit(
    availableDp: Float,
    labelWidthsDp: List<Float>,
    selected: List<Boolean>,
    badged: List<Boolean>,
): Boolean {
    val needed = labelWidthsDp.indices.sumOf { i ->
        val padding = if (selected[i]) 16.0 else 12.0
        val gap = if (badged[i]) 9.0 else 6.0
        2 * padding + 20.0 + gap + labelWidthsDp[i]
    }
    return needed <= availableDp
}

/**
 * One tab: filled icon and white label on a blue gradient pill when selected, outlined
 * and muted when not. With [showLabel] the label beside the icon names it; without, the
 * tab is the icon alone in a 48dp target and carries the name itself.
 *
 * A badge above zero shows as a small count on the icon's corner, so "Downloads" keeps
 * its full width: sea blue on a quiet tab, lime on the blue pill.
 */
@Composable
private fun PillNavItem(tab: NavTab, showLabel: Boolean) {
    val selected = tab.selected
    val badge = tab.badge
    val extra = MaterialTheme.extraColors
    val scheme = MaterialTheme.colorScheme
    val content = if (selected) extra.onPill else scheme.onSurfaceVariant
    // The colour right behind the badge, for the ring that keeps it apart from the icon.
    val behindBadge = if (selected) extra.pillEdge else scheme.surfaceContainerLow
    val badgeColor = if (selected) scheme.tertiary else scheme.primary
    val onBadge = if (selected) scheme.onTertiary else scheme.onPrimary
    Row(
        modifier = Modifier
            .height(48.dp)
            .defaultMinSize(minWidth = 48.dp)
            .clip(CircleShape)
            .then(if (selected) Modifier.background(extra.pill) else Modifier)
            .selectable(selected = selected, onClick = tab.onClick, role = Role.Tab)
            .then(
                // With the label gone, the tab itself has to say what it is.
                if (showLabel) Modifier else Modifier.semantics { contentDescription = tab.spokenLabel }
            )
            .padding(horizontal = if (selected) 16.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Box {
            Icon(
                painter = painterResource(if (selected) tab.selectedIcon else tab.icon),
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(20.dp),
            )
            if (badge > 0) {
                // On the icon's corner, not after the label: three tabs plus a badge
                // after "Downloads" did not fit a normal phone. The ring, in the colour
                // behind the tab, keeps the badge apart from the icon it overlaps.
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 7.dp, y = (-7).dp)
                        .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                        .border(2.dp, behindBadge, CircleShape)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(badgeColor)
                        .padding(horizontal = 3.dp)
                        // Already part of the spoken label.
                        .clearAndSetSemantics { },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        // In the language's own digits, like the "(%d)" TalkBack reads.
                        text = formatCapped(badge, max = 9, locale = currentLocale),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 10.sp),
                        color = onBadge,
                        maxLines = 1,
                    )
                }
            }
        }
        if (showLabel) {
            // Wider with a badge, which reaches past the icon's edge.
            Spacer(Modifier.width(if (badge > 0) 9.dp else 6.dp))
            Text(
                text = tab.label,
                style = MaterialTheme.typography.labelLarge,
                color = content,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { contentDescription = tab.spokenLabel },
            )
        }
    }
}
