package com.abdullah.snapgrab.ui

import android.content.res.Resources
import com.abdullah.snapgrab.core.DownloadOption

/** What the quality picker shows for [this], in the user's language. */
internal fun DownloadOption.labelText(resources: Resources): String =
    labelRes?.let(resources::getString) ?: label

internal fun DownloadOption.detailText(resources: Resources): String =
    detailRes?.let(resources::getString) ?: detail
