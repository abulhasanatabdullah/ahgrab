package com.abdullah.snapgrab.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.core.AudioExtraction
import com.abdullah.snapgrab.data.DownloadEntity
import com.abdullah.snapgrab.data.DownloadStatus

/*
 * Small building blocks shared by the screens, so a card, a button or a status colour
 * looks the same everywhere.
 */

/**
 * A card's look, for anything that should sit on the page like a [SectionCard]: a soft
 * blue shadow in the light theme, a thin navy edge in the dark one (a shadow does not
 * show on a dark page).
 */
@Composable
fun Modifier.cardSurface(shape: Shape = MaterialTheme.shapes.large): Modifier {
    val extra = MaterialTheme.extraColors
    return this
        .shadow(
            elevation = if (extra.cardShadow.alpha > 0f) 10.dp else 0.dp,
            shape = shape,
            ambientColor = extra.cardShadow,
            spotColor = extra.cardShadow,
        )
        .then(
            if (extra.cardEdge.alpha > 0f) Modifier.border(1.dp, extra.cardEdge, shape) else Modifier
        )
}

/**
 * A white (dark: raised navy) rounded panel, for grouping a screen into sections. With
 * [onClick] the whole card is a button, its press ripple kept inside the rounded corners.
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(20.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = MaterialTheme.shapes.large
    val color = MaterialTheme.colorScheme.surfaceContainerLow
    val cardModifier = modifier.fillMaxWidth().cardSurface(shape)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = cardModifier,
            shape = shape,
            color = color,
        ) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    } else {
        Surface(modifier = cardModifier, shape = shape, color = color) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    }
}

/**
 * One choice among a few, as a pill: the blue gradient when chosen, pale sky blue when
 * not. Put a row of them in a `selectableGroup()`, so TalkBack reads them as radio buttons
 * and says which one is on.
 */
@Composable
fun ChoiceChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** A lower chip for a second, lesser row of choices; Compose keeps its touch target. */
    small: Boolean = false,
) {
    val extra = MaterialTheme.extraColors
    Box(
        modifier = modifier
            // At least 40dp: a larger font grows the chip rather than cutting its label.
            .heightIn(min = if (small) 32.dp else 40.dp)
            .clip(CircleShape)
            .then(
                if (selected) Modifier.background(extra.pill)
                else Modifier.background(MaterialTheme.colorScheme.primaryContainer)
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = if (small) 14.dp else 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = if (small) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
            color = if (selected) extra.onPill else MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
        )
    }
}

/** The small all-caps heading above a card: "DOWNLOADS", "TODAY". */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        // Uppercasing leaves Bengali, which has no case, as it is.
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.extraColors.sectionTitle,
        modifier = modifier.padding(horizontal = 4.dp),
    )
}

/**
 * The app's mark, as on the launcher icon: the white download arrow in a pane of glass.
 * Made for the sky header it sits on.
 */
@Composable
fun AppMark(size: Dp = 36.dp) {
    val extra = MaterialTheme.extraColors
    val shape = RoundedCornerShape(size * 0.32f)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(extra.heroGlass)
            .border(1.dp, extra.heroGlassEdge, shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_tab_downloads_filled),
            // Decoration next to the app's name, which is read instead.
            contentDescription = null,
            tint = extra.onHero,
            modifier = Modifier.size(size * 0.56f),
        )
    }
}

/**
 * A rounded square with an icon in it, in one of the app's three tile looks: the sky
 * gradient with a white mark, or pale sky blue, or pale turquoise.
 */
enum class TileStyle { Sky, Blue, Turquoise }

@Composable
fun IconTile(
    icon: Int,
    style: TileStyle,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = size * 0.5f,
) {
    val extra = MaterialTheme.extraColors
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(size / 3)
    val background = when (style) {
        TileStyle.Sky -> Modifier.background(extra.tile, shape)
        TileStyle.Blue -> Modifier.background(scheme.primaryContainer, shape)
        TileStyle.Turquoise -> Modifier.background(extra.turquoiseContainer, shape)
    }
    val tint = when (style) {
        TileStyle.Sky -> extra.onHero
        TileStyle.Blue -> scheme.onPrimaryContainer
        TileStyle.Turquoise -> extra.onTurquoiseContainer
    }
    Box(modifier = modifier.size(size).clip(shape).then(background), contentAlignment = Alignment.Center) {
        Icon(
            painter = painterResource(icon),
            // A tile is decoration; the text beside it says what it is.
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

/**
 * The lime button: the one action a screen is for. A pill, navy text on the icon's lime,
 * and only ever one per screen, so it keeps meaning "this is where you go".
 */
@Composable
fun VoltButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = R.drawable.ic_tab_downloads_filled,
    enabled: Boolean = true,
    height: Dp = 56.dp,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(height),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.tertiary,
            contentColor = MaterialTheme.colorScheme.onTertiary,
            // A faded lime rather than Material's grey: the grey all but vanishes on
            // the sky header, and the button should still say where to go once a link
            // is in.
            disabledContainerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f),
            disabledContentColor = MaterialTheme.colorScheme.onTertiary.copy(alpha = 0.6f),
        ),
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(text, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A quieter pill: sea blue on pale sky blue, for Resume, Retry, Open. */
@Composable
fun SoftPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    enabled: Boolean = true,
    leading: (@Composable RowScope.() -> Unit)? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        leading?.invoke(this)
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text)
    }
}

/** An outlined pill for the least likely action in a row, such as Remove. */
@Composable
fun OutlinePillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outlineVariant),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text)
    }
}

/**
 * Whether a row offers Pause, on Home and in the Downloads list alike: only a running
 * download. An MP3 being made from a saved video has nothing a pause could keep, so it
 * offers Cancel alone (the notification does the same).
 */
internal fun offersPause(download: DownloadEntity): Boolean =
    download.status == DownloadStatus.RUNNING && !AudioExtraction.isExtraction(download.selector)

/**
 * The percentage a row's bar shows. A paused MP3 starts over on Resume, so whatever it
 * reached before is not kept, whichever way it was paused (the system's time limit, the
 * app closing).
 */
internal fun shownProgress(download: DownloadEntity): Int =
    if (download.status == DownloadStatus.PAUSED && AudioExtraction.isExtraction(download.selector)) 0
    else download.progress

/** Whether [DownloadProgressBar] animates by itself. Pure, so the rule is unit-tested. */
internal fun progressBarMoves(status: DownloadStatus, progress: Int): Boolean =
    status == DownloadStatus.RUNNING && progress <= 0

/** Container and content colours for a download in [status]. */
data class StatusColors(val container: Color, val content: Color)

/**
 * One colour per kind of state, used by the media tile and the status text: sea blue
 * while something is happening, green once it is saved, amber while it waits for Wi-Fi,
 * neutral while paused, red for failures. (A saved download's tile is the sky gradient
 * instead; see [MediaTile].)
 */
@Composable
fun statusColors(status: DownloadStatus, waitingForWifi: Boolean = false): StatusColors {
    val scheme = MaterialTheme.colorScheme
    val extra = MaterialTheme.extraColors
    return when {
        waitingForWifi -> StatusColors(extra.warningContainer, extra.warning)
        else -> when (status) {
            DownloadStatus.QUEUED, DownloadStatus.RUNNING ->
                StatusColors(scheme.primaryContainer, scheme.primary)
            DownloadStatus.COMPLETED ->
                StatusColors(extra.successContainer, extra.success)
            DownloadStatus.PAUSED ->
                StatusColors(scheme.surfaceContainerHigh, scheme.onSurfaceVariant)
            DownloadStatus.FAILED, DownloadStatus.CANCELLED ->
                StatusColors(scheme.errorContainer, scheme.error)
        }
    }
}

/**
 * A rounded square showing whether a download is video or audio, coloured by its state.
 * A saved one gets the sky gradient with a white tick, like the launcher icon.
 */
@Composable
fun MediaTile(
    audioOnly: Boolean,
    status: DownloadStatus,
    size: Dp = 48.dp,
    waitingForWifi: Boolean = false,
) {
    val colors = statusColors(status, waitingForWifi)
    val icon = when {
        waitingForWifi -> R.drawable.ic_wifi
        status == DownloadStatus.COMPLETED -> R.drawable.ic_check
        status == DownloadStatus.FAILED -> R.drawable.ic_error
        audioOnly -> R.drawable.ic_music
        else -> R.drawable.ic_movie
    }
    val saved = status == DownloadStatus.COMPLETED && !waitingForWifi
    val shape = RoundedCornerShape(size / 3)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .then(
                if (saved) Modifier.background(MaterialTheme.extraColors.tile)
                else Modifier.background(colors.container)
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(icon),
            // The row's title and status say what this is; the tile is decoration.
            contentDescription = null,
            tint = if (saved) MaterialTheme.extraColors.onHero else colors.content,
            modifier = Modifier.size(size * 0.46f),
        )
    }
}

/**
 * The progress bar of an unfinished download: the sky gradient on pale sky blue while it
 * moves, grey once paused. Moves on its own (indeterminate) only while a running download
 * has no percentage yet.
 */
@Composable
fun DownloadProgressBar(download: DownloadEntity, modifier: Modifier = Modifier) {
    val paused = download.status == DownloadStatus.PAUSED
    val trackColor = MaterialTheme.colorScheme.primaryContainer
    val barModifier = modifier
        .fillMaxWidth()
        .height(8.dp)
        .clip(CircleShape)
    // A paused or queued bar must never animate, even at 0% — a moving bar reads as
    // "working on it", and nothing is: one was stopped, the other has not started.
    val progress = shownProgress(download)
    if (!progressBarMoves(download.status, progress)) {
        val fraction = (progress / 100f).coerceIn(0f, 1f)
        val fill = if (paused) SolidColor(MaterialTheme.colorScheme.outline) else MaterialTheme.extraColors.tile
        // Drawn by hand: Material's bar takes one colour, and this one is a gradient.
        // progressSemantics keeps what TalkBack reads the same as Material's bar.
        Box(
            modifier = barModifier
                .progressSemantics(fraction)
                .background(trackColor)
                .drawBehind {
                    if (fraction > 0f) {
                        val width = size.width * fraction
                        // The gradient spans the whole track, so the colour at a point
                        // does not change as the bar grows past it.
                        drawRoundRect(
                            brush = fill,
                            size = Size(width, size.height),
                            cornerRadius = CornerRadius(size.height / 2),
                        )
                    }
                },
        )
    } else {
        LinearProgressIndicator(
            modifier = barModifier,
            color = MaterialTheme.extraColors.accent,
            trackColor = trackColor,
            gapSize = 0.dp,
        )
    }
}

