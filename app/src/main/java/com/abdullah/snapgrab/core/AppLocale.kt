package com.abdullah.snapgrab.core

import android.annotation.SuppressLint
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList

/**
 * The app's strings in the language the user picked for SnapGrab.
 *
 * On Android 13+ a per-app language (Settings → Apps → SnapGrab → Language, or the app's
 * own Language row) is meant to reach every context in the process. On an Android 14
 * phone (Realme, phone in English, SnapGrab in Bengali) the download service's resources
 * still went back to the phone's language part way through a job: its notification showed
 * "ইঞ্জিন চালু হচ্ছে…" and then "Downloading…" and "Saved to …" from the same running
 * service, and those English lines were stored on the row too. An Android 16 emulator did
 * not show it (rotating, or leaving the app mid-download). So code that runs without a
 * screen reads the choice from [LocaleManager] itself instead of trusting its context.
 *
 * Below Android 13 there is no per-app language: the phone's language is the app's, and
 * the context's own resources are returned unchanged.
 */
object AppLocale {

    /** The languages picked for this app, or null to follow the phone. */
    fun picked(context: Context): LocaleList? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val locales = runCatching {
            context.getSystemService(LocaleManager::class.java)?.applicationLocales
        }.getOrNull()
        return locales?.takeUnless { it.isEmpty }
    }

    /**
     * [base] (by default [context]'s own resources), or the same resources in the picked
     * language when [base] has lost it. A service passes `super.getResources()` as [base]
     * from its own `getResources()` override, so this never asks [context] for resources.
     *
     * The app ships as APKs, not split by language, so every language's strings are present.
     */
    @SuppressLint("AppBundleLocaleChanges")
    fun resources(context: Context, base: Resources = context.resources): Resources {
        val picked = picked(context) ?: return base
        // The configuration carries the phone's languages after the picked one, so only
        // the first is compared.
        if (base.configuration.locales[0] == picked[0]) return base
        val config = Configuration(base.configuration).apply { setLocales(picked) }
        return context.createConfigurationContext(config).resources
    }
}
