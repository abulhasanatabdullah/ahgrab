package com.abdullah.snapgrab.ui

import android.content.res.Resources
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.core.SizeEstimate
import java.util.Locale

/*
 * Sizes as the picker writes them: "245 MB", "3.2 GB", in the language's own digits and
 * unit names. Decimal units (1 MB = 1000 × 1000 bytes), as Android's own storage
 * settings and Files app count them, so "free on phone" here reads like it does there.
 */

private val UNITS = listOf(R.string.size_kb, R.string.size_mb, R.string.size_gb)

/** [bytes] as "245 MB": one decimal below 10, whole numbers above, KB at the smallest. */
internal fun formatSize(bytes: Long, resources: Resources, locale: Locale): String {
    var value = bytes.coerceAtLeast(100) / 1000.0
    var unit = 0
    // 999.6 MB would round to "1000 MB"; it is "1.0 GB".
    while (unit < UNITS.lastIndex && value >= 999.5) {
        value /= 1000
        unit++
    }
    val number = String.format(locale, if (value < 9.95) "%.1f" else "%.0f", value)
    return resources.getString(UNITS[unit], number)
}

/** "≈ 245 MB" for an estimate, "245 MB" for a size the site reported. */
internal fun SizeEstimate.text(resources: Resources, locale: Locale): String {
    val size = formatSize(bytes, resources, locale)
    return if (approximate) resources.getString(R.string.size_approx, size) else size
}

/** The same, as a screen reader should say it: "about 245 MB", not "almost equal to". */
internal fun SizeEstimate.spokenText(resources: Resources, locale: Locale): String {
    val size = formatSize(bytes, resources, locale)
    return if (approximate) resources.getString(R.string.size_approx_spoken, size) else size
}
