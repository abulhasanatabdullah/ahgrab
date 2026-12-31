package com.abdullah.snapgrab.ui

import android.content.res.Configuration
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.core.ThemeMode
import com.abdullah.snapgrab.core.ThemePrefs

/*
 * "Sea & Sky", SnapGrab's own look, taken from the launcher icon (a blue-to-turquoise sky,
 * a white arrow in a glass circle, a lime tray):
 *
 * - The sky is the brand: Home's header, the icon tiles, the progress bars and the open
 *   tab are its blue-to-turquoise gradients. Read through [SnapGrabColors].
 * - Lime, the icon's tray, is kept for the one thing the app is for — starting or opening
 *   a download — so that button is always the first thing the eye lands on. Its text is
 *   always the deep navy: white on lime is unreadable.
 * - Everything else is calm: a pale blue-white page, white cards with a faint blue shadow,
 *   navy text; at night a deep night-blue page with raised navy cards.
 *
 * The app always uses these, not the wallpaper's Material You colours, so it looks the
 * same on every phone.
 *
 * Material roles: a text-safe sea blue is `primary` (so switches, radio buttons, text
 * buttons, text fields and dialogs pick it up on their own), the pale sky blue is
 * `primaryContainer`, lime is `tertiary`. Text colours keep WCAG AA contrast (4.5:1) on
 * the surface they are used on, which is why a few are a shade deeper than the icon's own
 * colours.
 */

// Light
private val Navy = Color(0xFF14213D)
// Page and Night are also the window colours in res/values/colors.xml.
private val Page = Color(0xFFF3F7FC)
private val Slate = Color(0xFF5D6D8E)
private val SeaBlue = Color(0xFF2F62E6)
private val PaleSky = Color(0xFFE6F3FF)
private val OnPaleSky = Color(0xFF1A63D0)

// Dark
private val Night = Color(0xFF0A1430)
private val NightCard = Color(0xFF13214A)
private val NightEdge = Color(0xFF22356B)
private val NightText = Color(0xFFEAF2FF)
private val NightSky = Color(0xFF1C3366)
private val NightOnSky = Color(0xFF8EC2FF)

// Both
private val Lime = Color(0xFFD9FF7A)
/** The icon's own bright blue, for marks that carry no text: switch tracks, bars. */
private val IconBlue = Color(0xFF4F7BFF)
private val IconTurquoise = Color(0xFF39D5D0)

private val LightScheme = lightColorScheme(
    primary = SeaBlue,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = PaleSky,
    onPrimaryContainer = OnPaleSky,
    inversePrimary = NightOnSky,
    secondary = Color(0xFF3D5A80),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = PaleSky,
    onSecondaryContainer = Navy,
    tertiary = Lime,
    onTertiary = Navy,
    tertiaryContainer = Color(0xFFF0FFC9),
    onTertiaryContainer = Color(0xFF3A4A0A),
    error = Color(0xFFC9262C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFDE7E7),
    onErrorContainer = Color(0xFF7A1015),
    background = Page,
    onBackground = Navy,
    surface = Page,
    onSurface = Navy,
    surfaceVariant = Color(0xFFEDF3FA),
    onSurfaceVariant = Slate,
    surfaceTint = SeaBlue,
    inverseSurface = Navy,
    inverseOnSurface = Page,
    outline = Color(0xFF7A8AA8),
    outlineVariant = Color(0xFFDCE6F2),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFE3EAF4),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    // Cards and sheets are plain white on the pale page.
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF7FAFE),
    surfaceContainerHigh = Color(0xFFEDF3FA),
    surfaceContainerHighest = Color(0xFFE3EAF4),
)

private val DarkScheme = darkColorScheme(
    primary = NightOnSky,
    onPrimary = Night,
    primaryContainer = NightSky,
    onPrimaryContainer = NightOnSky,
    inversePrimary = SeaBlue,
    secondary = Color(0xFF9FB6DD),
    onSecondary = Night,
    secondaryContainer = NightSky,
    onSecondaryContainer = NightText,
    tertiary = Lime,
    onTertiary = Navy,
    tertiaryContainer = Color(0xFF2E3D0A),
    onTertiaryContainer = Color(0xFFE4FFA0),
    error = Color(0xFFFF6B6F),
    onError = Color(0xFF3A0508),
    errorContainer = Color(0xFF3A1A2A),
    onErrorContainer = Color(0xFFFFC9CB),
    background = Night,
    onBackground = NightText,
    surface = Night,
    onSurface = NightText,
    surfaceVariant = NightSky,
    onSurfaceVariant = Color(0xFF8FA3C8),
    surfaceTint = NightOnSky,
    inverseSurface = NightText,
    inverseOnSurface = Navy,
    outline = Color(0xFF6B7FA6),
    outlineVariant = NightEdge,
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF1C2C5C),
    surfaceDim = Night,
    surfaceContainerLowest = Color(0xFF071027),
    surfaceContainerLow = NightCard,
    surfaceContainer = Color(0xFF162650),
    surfaceContainerHigh = Color(0xFF1A2C5C),
    surfaceContainerHighest = NightEdge,
)

/** The colours and gradients Material's scheme has no role for. Read through [MaterialTheme.extraColors]. */
@Immutable
data class SnapGrabColors(
    /** Home's header: the icon's sky, corner to corner. */
    val sky: Brush,
    /** The sky's top edge, behind the status bar once the header has scrolled away. */
    val skyTop: Brush,
    /** Text and icons on [sky]. */
    val onHero: Color,
    val onHeroMuted: Color,
    /** The glass on [sky]: the app mark's tile, the settings button. */
    val heroGlass: Color,
    val heroGlassEdge: Color,
    /** Home's link field, on [sky]. */
    val linkField: Color,
    val linkFieldEdge: Color,
    /**
     * Blue to turquoise, for marks with no text on them: icon tiles, progress bars. White
     * icons on it, as on the launcher icon.
     */
    val tile: Brush,
    /** A deeper blue gradient that keeps white text readable: the open tab, chosen chips, the update card. */
    val pill: Brush,
    /** [pill]'s end, for a ring that sits on it. */
    val pillEdge: Color,
    val onPill: Color,
    /** The icon's bright blue, solid: switch tracks, a bar with no percentage yet. */
    val accent: Color,
    /** The headings above cards: "DOWNLOADS", "TODAY". */
    val sectionTitle: Color,
    /** A card's edge (dark only) and its soft blue shadow (light only). */
    val cardEdge: Color,
    val cardShadow: Color,
    /** The third kind of icon tile, turquoise. */
    val turquoiseContainer: Color,
    /**
     * Behind a site's own icon on Browse: light in both themes, which site icons are drawn
     * for (white in light, a soft off-white in dark, so it does not glare).
     */
    val faviconTile: Color,
    /** The thin edge of that tile, so a white tile still shows on a white card. */
    val faviconTileEdge: Color,
    val onTurquoiseContainer: Color,
    val success: Color,
    val successContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
)

private val TileBrush = Brush.linearGradient(listOf(IconBlue, IconTurquoise))
private val PillStart = Color(0xFF3B63F2)
private val PillEnd = Color(0xFF1F74E0)
private val PillBrush = Brush.horizontalGradient(listOf(PillStart, PillEnd))

/*
 * The icon's sky, a shade deeper in light mode than the icon itself so the white heading
 * on it stays readable; deeper again at night.
 */
private val LightSkyColors = listOf(Color(0xFF3A66F0), Color(0xFF2C86EA), Color(0xFF22B8B2))
private val DarkSkyColors = listOf(Color(0xFF2F55D9), Color(0xFF1E86E0), Color(0xFF18A9A4))

private fun skyBrush(colors: List<Color>) =
    Brush.linearGradient(0f to colors[0], 0.55f to colors[1], 1f to colors[2])

// Along the top edge the diagonal sky only gets about halfway, to its middle colour.
private fun skyTopBrush(colors: List<Color>) = Brush.horizontalGradient(colors.take(2))

private val LightExtra = SnapGrabColors(
    sky = skyBrush(LightSkyColors),
    skyTop = skyTopBrush(LightSkyColors),
    onHero = Color(0xFFFFFFFF),
    onHeroMuted = Color(0xFFF2F7FF),
    heroGlass = Color(0x33FFFFFF),
    heroGlassEdge = Color(0x59FFFFFF),
    linkField = Color(0xFFFFFFFF),
    linkFieldEdge = Color.Transparent,
    tile = TileBrush,
    pill = PillBrush,
    pillEdge = PillEnd,
    onPill = Color(0xFFFFFFFF),
    accent = IconBlue,
    sectionTitle = Color(0xFF3D5A80),
    cardEdge = Color.Transparent,
    cardShadow = Color(0x404F7BFF),
    turquoiseContainer = Color(0xFFE0FAF6),
    faviconTile = Color(0xFFFFFFFF),
    faviconTileEdge = Color(0xFFD9E2EF),
    onTurquoiseContainer = Color(0xFF0E8A82),
    success = Color(0xFF15803D),
    successContainer = Color(0xFFDCF5E5),
    warning = Color(0xFF9A6312),
    warningContainer = Color(0xFFFDF0D5),
    onWarningContainer = Color(0xFF5C3B05),
)

private val DarkExtra = SnapGrabColors(
    sky = skyBrush(DarkSkyColors),
    skyTop = skyTopBrush(DarkSkyColors),
    onHero = Color(0xFFFFFFFF),
    onHeroMuted = Color(0xFFEAF2FF),
    heroGlass = Color(0x29FFFFFF),
    heroGlassEdge = Color(0x40FFFFFF),
    linkField = Color(0xFF0F1C40),
    linkFieldEdge = Color(0x2EFFFFFF),
    tile = TileBrush,
    pill = PillBrush,
    pillEdge = PillEnd,
    onPill = Color(0xFFFFFFFF),
    accent = IconBlue,
    sectionTitle = Color(0xFF9FB6DD),
    cardEdge = NightEdge,
    cardShadow = Color.Transparent,
    turquoiseContainer = Color(0xFF123F45),
    faviconTile = Color(0xFFE9EEF6),
    faviconTileEdge = Color(0x00000000),
    onTurquoiseContainer = Color(0xFF4FE0D6),
    success = Color(0xFF4ADE80),
    successContainer = Color(0xFF143326),
    warning = Color(0xFFF5C04A),
    warningContainer = Color(0xFF3A2E12),
    onWarningContainer = Color(0xFFFBE3AE),
)

private val LocalSnapGrabColors = staticCompositionLocalOf { LightExtra }
private val LocalDarkTheme = staticCompositionLocalOf { false }

val MaterialTheme.extraColors: SnapGrabColors
    @Composable
    @ReadOnlyComposable
    get() = LocalSnapGrabColors.current

/** Whether the app is showing its dark theme, by the user's choice or the phone's. */
val MaterialTheme.isDark: Boolean
    @Composable
    @ReadOnlyComposable
    get() = LocalDarkTheme.current

/** Round everywhere: cards at 18dp, sheets at 28dp, buttons and chips as pills. */
private val SnapGrabShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/*
 * Plus Jakarta Sans, a single variable font file (SIL Open Font License; the licence text
 * ships in assets/licenses). It has no Bengali letters, so Bengali text falls back to the
 * phone's own Bengali font, letter by letter, with no extra setup.
 */
// Setting a variable font's weight on a resource font is still marked experimental in
// Compose; it has worked unchanged since API 26, which is this app's minimum.
@OptIn(ExperimentalTextApi::class)
private val Jakarta = FontFamily(
    listOf(
        FontWeight.Normal,
        FontWeight.Medium,
        FontWeight.SemiBold,
        FontWeight.Bold,
        FontWeight.ExtraBold,
    ).map { weight ->
        Font(
            R.font.plus_jakarta_sans,
            weight = weight,
            variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
        )
    }
)

/** Material's type scale in Plus Jakarta Sans, with heavy headings so every screen has a clear top. */
private val SnapGrabTypography = Typography().let { base ->
    fun TextStyle.jakarta(weight: FontWeight? = null) =
        copy(fontFamily = Jakarta, fontWeight = weight ?: fontWeight)
    base.copy(
        displayLarge = base.displayLarge.jakarta(FontWeight.ExtraBold),
        displayMedium = base.displayMedium.jakarta(FontWeight.ExtraBold),
        displaySmall = base.displaySmall.jakarta(FontWeight.ExtraBold),
        headlineLarge = base.headlineLarge.jakarta(FontWeight.ExtraBold),
        headlineMedium = base.headlineMedium.jakarta(FontWeight.ExtraBold),
        headlineSmall = base.headlineSmall.jakarta(FontWeight.ExtraBold),
        titleLarge = base.titleLarge.jakarta(FontWeight.Bold),
        titleMedium = base.titleMedium.jakarta(FontWeight.SemiBold),
        titleSmall = base.titleSmall.jakarta(FontWeight.SemiBold),
        bodyLarge = base.bodyLarge.jakarta(),
        bodyMedium = base.bodyMedium.jakarta(),
        bodySmall = base.bodySmall.jakarta(),
        labelLarge = base.labelLarge.jakarta(FontWeight.Bold),
        labelMedium = base.labelMedium.jakarta(FontWeight.SemiBold),
        labelSmall = base.labelSmall.jakarta(FontWeight.SemiBold),
    )
}

/**
 * Whether the app should be dark right now: the [ThemeMode] chosen in Settings, applied to
 * the phone's own setting. Changes as soon as either does.
 */
@Composable
fun rememberDarkTheme(): Boolean {
    val mode by ThemePrefs.mode(LocalContext.current).collectAsStateWithLifecycle()
    return mode.isDark(LocalConfiguration.current.isNight)
}

@Composable
fun SnapGrabTheme(
    darkTheme: Boolean = rememberDarkTheme(),
    content: @Composable () -> Unit,
) {
    // Anything that asks isSystemInDarkTheme() — Material's own bottom sheet, for its
    // status bar icons — gets the app's answer, not the phone's.
    val configuration = LocalConfiguration.current
    val themedConfiguration = remember(configuration, darkTheme) {
        configuration.withNight(darkTheme)
    }
    CompositionLocalProvider(
        LocalConfiguration provides themedConfiguration,
        LocalDarkTheme provides darkTheme,
        LocalSnapGrabColors provides if (darkTheme) DarkExtra else LightExtra,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            shapes = SnapGrabShapes,
            typography = SnapGrabTypography,
            content = content,
        )
    }
}

internal val Configuration.isNight: Boolean
    get() = (uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

/** This configuration with its night bit set to [night]; itself when it already is. */
internal fun Configuration.withNight(night: Boolean): Configuration {
    if (isNight == night) return this
    val nightBits = if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
    return Configuration(this).apply {
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightBits
    }
}

/** [ThemeMode.isDark] for a platform [Configuration], for code outside Compose. */
internal fun ThemeMode.isDark(configuration: Configuration): Boolean = isDark(configuration.isNight)

/*
 * A private (incognito) tab's own colours: a deep violet night, unlike either of the
 * app's themes, so it is never mistaken for an ordinary tab. The same in light and dark.
 */
private val IncognitoScheme = DarkScheme.copy(
    primary = Color(0xFFC9B8FF),
    onPrimary = Color(0xFF221A45),
    primaryContainer = Color(0xFF3A3160),
    onPrimaryContainer = Color(0xFFE3DAFF),
    secondary = Color(0xFFC3B9E6),
    background = Color(0xFF17132A),
    onBackground = Color(0xFFEEEAFF),
    surface = Color(0xFF17132A),
    onSurface = Color(0xFFEEEAFF),
    surfaceVariant = Color(0xFF2C2650),
    onSurfaceVariant = Color(0xFFB9B0DA),
    outline = Color(0xFF7D73A8),
    outlineVariant = Color(0xFF3A3360),
    surfaceContainerLowest = Color(0xFF110E20),
    surfaceContainerLow = Color(0xFF221D3C),
    surfaceContainer = Color(0xFF282246),
    surfaceContainerHigh = Color(0xFF2E2850),
    surfaceContainerHighest = Color(0xFF3A3360),
)

private val IncognitoExtra = DarkExtra.copy(
    sectionTitle = Color(0xFFC3B9E6),
    cardEdge = Color(0xFF3A3360),
    turquoiseContainer = Color(0xFF233A45),
)

/** Wraps a private tab's screen in [IncognitoScheme], whatever the app's theme. */
@Composable
fun IncognitoTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalDarkTheme provides true,
        LocalSnapGrabColors provides IncognitoExtra,
    ) {
        MaterialTheme(
            colorScheme = IncognitoScheme,
            shapes = MaterialTheme.shapes,
            typography = MaterialTheme.typography,
        ) {
            // Text with no colour of its own takes this, not the app theme's navy, which
            // would vanish on the violet.
            CompositionLocalProvider(LocalContentColor provides IncognitoScheme.onBackground, content = content)
        }
    }
}
