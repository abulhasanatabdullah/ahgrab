package com.abdullah.snapgrab.ui

import android.Manifest
import android.annotation.SuppressLint
import android.os.Build

/**
 * Runtime permissions both entry points (launcher and share sheet) ask for up front.
 *
 * - Notifications (Android 13+) only drive the progress UI; downloads work without them.
 * - Storage (Android 8-9 only) is what lets a finished download be copied into the public
 *   Movies/Music folders. Without it the download completes and then cannot be saved, so
 *   it is asked for before the first download rather than after one fails.
 */
// POST_NOTIFICATIONS is a string constant compiled in; it is only added when sdkInt is 33+,
// which lint cannot see through the parameter.
@SuppressLint("InlinedApi")
internal fun startupPermissions(sdkInt: Int = Build.VERSION.SDK_INT): Array<String> =
    buildList {
        if (sdkInt >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        if (sdkInt < Build.VERSION_CODES.Q) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }.toTypedArray()
