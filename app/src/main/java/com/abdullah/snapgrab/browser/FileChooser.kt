package com.abdullah.snapgrab.browser

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts

/**
 * The one waiting answer to a page's "choose a file" request.
 *
 * A WebView that was handed a callback and never gets an answer will not ask again: the
 * button on the page is dead until the page is reloaded. So every request ends in exactly
 * one answer, a file or "nothing", however it ends: chosen, cancelled, a newer request,
 * the page left, the tab closed. [T] is what the page is given; plain so it is unit-tested.
 */
internal class FileChooserHold<T : Any> {
    private var waiting: ((T?) -> Unit)? = null

    val isWaiting: Boolean get() = waiting != null

    /** Starts waiting for [reply]. A request still waiting is answered "nothing" first. */
    fun begin(reply: (T?) -> Unit) {
        cancel()
        waiting = reply
    }

    /** Answers the waiting request with [chosen] (null for nothing). A no-op when none waits. */
    fun finish(chosen: T?) {
        val reply = waiting ?: return
        waiting = null
        reply(chosen)
    }

    fun cancel() = finish(null)
}

/**
 * The system's file picker for a page's `<input type=file>`. The WebView's own request
 * ([WebChromeClient.FileChooserParams.createIntent]) carries the page's `accept` types and
 * whether more than one file may be chosen. A page asking for the camera (`capture`) gets
 * the same plain file picker: the camera is a permission of its own, not asked for here.
 *
 * The picker is started through the activity's result registry rather than from
 * composition, because the WebView outlives the screen that showed it.
 */
internal class FileChooser(private val contextOf: () -> Context) {

    private val hold = FileChooserHold<Array<Uri>>()
    private var launcher: ActivityResultLauncher<Intent>? = null

    /** What [WebChromeClient.onShowFileChooser] returns: false leaves the WebView to cancel. */
    fun show(
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams,
    ): Boolean {
        cancel()
        val activity = contextOf().findComponentActivity() ?: return false
        val intent = runCatching { params.createIntent() }.getOrNull() ?: return false
        hold.begin { callback.onReceiveValue(it) }
        val key = "snapgrab-file-chooser-${nextKey++}"
        val registered = activity.activityResultRegistry.register(
            key,
            ActivityResultContracts.StartActivityForResult(),
        ) { result ->
            val chosen = WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data)
            release()
            hold.finish(chosen)
        }
        launcher = registered
        try {
            registered.launch(intent)
        } catch (e: Exception) {
            // No app to pick files with, or the activity is going: nothing chosen.
            Log.w(TAG, "could not open the file picker", e)
            cancel()
        }
        return true
    }

    /** The page was left, the tab closed or the screen replaced: nothing is chosen. */
    fun cancel() {
        release()
        hold.cancel()
    }

    private fun release() {
        launcher?.unregister()
        launcher = null
    }

    private companion object {
        const val TAG = "FileChooser"
        var nextKey = 0
    }
}

internal fun Context.findComponentActivity(): ComponentActivity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is ComponentActivity) return current
        current = current.baseContext
    }
    return null
}
