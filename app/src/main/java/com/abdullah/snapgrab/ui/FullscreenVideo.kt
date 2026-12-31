package com.abdullah.snapgrab.ui

import android.app.Activity
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * A page's video playing fullscreen: the view the WebView hands over in
 * [WebChromeClient.onShowCustomView], until the page or the user ends it.
 */
class FullscreenVideo internal constructor() {
    /** The view to show over the whole screen, or null when nothing is fullscreen. */
    var view: View? by mutableStateOf(null)
        private set

    private var callback: WebChromeClient.CustomViewCallback? = null

    internal fun show(view: View, callback: WebChromeClient.CustomViewCallback) {
        // One at a time. A second request is turned down the way the WebView expects:
        // by telling it that view is already hidden.
        if (this.view != null) {
            callback.onCustomViewHidden()
            return
        }
        this.view = view
        this.callback = callback
    }

    /** The page left fullscreen itself ([WebChromeClient.onHideCustomView]). */
    internal fun onHidden() {
        view = null
        callback = null
    }

    /** The user left fullscreen (Back): the page is told, so its player leaves it too. */
    fun exit() {
        val pending = callback
        onHidden()
        pending?.onCustomViewHidden()
    }
}

/**
 * Puts [video] over everything in [activity]'s window, the tab bar included, and hides
 * the system bars. Returns what undoes it.
 */
internal fun showFullscreenVideo(activity: Activity, video: View): () -> Unit {
    val content = activity.findViewById<ViewGroup>(android.R.id.content)
    val frame = FrameLayout(activity).apply {
        setBackgroundColor(Color.BLACK)
        addView(video, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }
    content.addView(frame, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    activity.setSystemBarsHidden(true)
    return {
        frame.removeView(video)
        content.removeView(frame)
        activity.setSystemBarsHidden(false)
    }
}

private const val MATCH_PARENT = ViewGroup.LayoutParams.MATCH_PARENT
