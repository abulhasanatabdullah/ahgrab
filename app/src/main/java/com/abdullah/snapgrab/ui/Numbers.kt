package com.abdullah.snapgrab.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import java.util.Locale

/*
 * Numbers written in code, not through a string resource, in the language's own digits
 * (Bengali: ০১২…). A `%d` in a string resource is already written that way, because
 * getString() formats with the app's locale; doing the same here keeps a badge's "৩" from
 * sitting next to a filter chip's "3" or the other way round.
 */

/** [number] as a `%d` in [locale]'s string resources would write it. */
internal fun formatNumber(number: Int, locale: Locale): String = String.format(locale, "%d", number)

/** A count of at most [max]; anything above reads "[max]+", as on a badge. */
internal fun formatCapped(number: Int, max: Int, locale: Locale): String =
    if (number > max) formatNumber(max, locale) + "+" else formatNumber(number, locale)

/** A length of time as 4:05 or 1:02:03, in [locale]'s digits. */
internal fun formatDuration(seconds: Int, locale: Locale): String {
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hours > 0) {
        String.format(locale, "%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format(locale, "%d:%02d", minutes, secs)
    }
}

/** The locale the app's strings are showing in right now. */
internal val currentLocale: Locale
    @Composable
    @ReadOnlyComposable
    get() = LocalConfiguration.current.locales[0]

@Composable
@ReadOnlyComposable
internal fun localizedNumber(number: Int): String = formatNumber(number, currentLocale)
