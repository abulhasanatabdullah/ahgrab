package com.abdullah.snapgrab.ui

import androidx.lifecycle.ViewModel

/**
 * Keeps Browse's tabs (their WebViews, pages, Back history and private tabs) across the
 * activity being made anew. A dark-mode switch or a new language for the app (a per-app
 * locale, see AppLocale) rebuilds the activity, and Android keeps a ViewModel through
 * that. The WebViews are let go only when the activity is finished for good.
 *
 * Chosen over adding uiMode and locale to configChanges, which would leave the activity
 * and Compose to refresh every string, theme and resource by hand, and over
 * WebView.saveState, which brings back only an address list: not a private tab's
 * profile, a half-filled form or a sign-in in progress.
 */
class BrowserModel : ViewModel() {
    val tabs = BrowserSessionHolder()

    override fun onCleared() {
        tabs.destroy()
    }
}
