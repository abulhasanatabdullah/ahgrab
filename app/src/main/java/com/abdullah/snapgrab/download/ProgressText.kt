package com.abdullah.snapgrab.download

import android.content.res.Resources
import com.abdullah.snapgrab.R
import com.abdullah.snapgrab.ui.formatDuration
import java.util.Locale

/**
 * yt-dlp's progress line ("41.7% of   29.28MiB at  579.87KiB/s ETA 00:30") in the app's
 * language and digits, for the downloads list and the notification. A line it does not
 * recognise is shown as yt-dlp wrote it, as before.
 */
internal object ProgressText {

    private val PATTERN = Regex(
        """^(\d+(?:\.\d+)?)%\s+of\s+~?\s*(\d+(?:\.\d+)?)\s*([KMGT]?)i?B""" +
            """(?:\s+\(est\))?(?:\s+at\s+(\d+(?:\.\d+)?)\s*([KMGT]?)i?B/s)?(?:\s+ETA\s+(\d+(?::\d+){1,2}))?"""
    )

    /** [line] is what follows yt-dlp's "[download]" tag. */
    fun localize(line: String, resources: Resources): String {
        val match = PATTERN.find(line.trim()) ?: return line
        val (percent, size, sizeUnit, speed, speedUnit, eta) = match.destructured
        val locale = resources.configuration.locales[0]
        val parts = mutableListOf(
            resources.getString(
                R.string.status_progress,
                percent.toDouble().toInt(),
                amount(size, sizeUnit, locale),
            )
        )
        // A word joiner after the slash: a narrow row broke "MB/s" into "MB/" and "s".
        if (speed.isNotEmpty()) parts += amount(speed, speedUnit, locale) + "/⁠s"
        if (eta.isNotEmpty()) {
            val seconds = eta.split(':').fold(0) { total, part -> total * 60 + part.toInt() }
            parts += resources.getString(R.string.status_progress_left, formatDuration(seconds, locale))
        }
        return parts.joinToString(" · ")
    }

    /** "29.28", "M" → "29.3 MB"; whole numbers from 100 up, as the quality sizes are. */
    private fun amount(value: String, unit: String, locale: Locale): String {
        val number = value.toDouble()
        val digits = String.format(locale, if (number >= 100) "%.0f" else "%.1f", number)
        return "$digits ${unit}B"
    }
}
