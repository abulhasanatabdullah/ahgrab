package com.abdullah.snapgrab.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.net.toUri

/**
 * What the in-app browser does with a link the page navigates to.
 *
 * The WebView only knows how to load web pages; a link to `intent://`, `market://`,
 * `tel:`, `mailto:` or `whatsapp://` left to it ends on an ERR_UNKNOWN_URL_SCHEME page.
 * Those are handed to whichever app on the phone handles them instead.
 */
internal sealed interface LinkTarget {
    /** A web page, or something the WebView handles itself. */
    data object InWebView : LinkTarget

    /** Opened in another app, falling back to [fallbackUrl] in the WebView if none can. */
    data class OtherApp(val intent: Intent, val fallbackUrl: String?) : LinkTarget

    /** Neither loaded nor opened: a malformed link, or one that could reach this app. */
    data object Dropped : LinkTarget
}

/** Loaded by the WebView itself; none of these can open another app. */
private val WEBVIEW_SCHEMES = setOf("http", "https", "about", "data", "blob", "javascript")

/**
 * Never handed to another app: a `file:` URI throws FileUriExposedException, and a
 * `content:` one would offer other apps a path into a provider.
 */
private val LOCAL_SCHEMES = setOf("file", "content")

/**
 * Decides what [url] is. An intent is built the way browsers make it safe to open from
 * untrusted pages: no explicit component, no selector (which can smuggle one back in),
 * no flags (which could grant URI permissions) and CATEGORY_BROWSABLE, so only
 * activities that declared themselves safe to open from a web link can receive it. A
 * link addressed to [ownPackage] is dropped: nothing in this app is meant to be reached
 * from a web page, and a non-exported component least of all.
 */
internal fun linkTarget(url: String, ownPackage: String): LinkTarget {
    val scheme = url.substringBefore(':', missingDelimiterValue = "").lowercase()
    if (scheme.isEmpty() || scheme in WEBVIEW_SCHEMES) return LinkTarget.InWebView
    if (scheme in LOCAL_SCHEMES) return LinkTarget.Dropped

    val intent = if (scheme == "intent") {
        runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }.getOrNull()
            ?: return LinkTarget.Dropped
    } else {
        Intent(Intent.ACTION_VIEW, url.toUri())
    }
    val fallbackUrl = intent.getStringExtra(EXTRA_BROWSER_FALLBACK_URL)?.takeIf(::isWebUrl)

    intent.selector = null
    intent.component = null
    intent.flags = 0
    intent.addCategory(Intent.CATEGORY_BROWSABLE)
    if (intent.`package` == ownPackage) return LinkTarget.Dropped
    // An intent: URI can name any scheme for its data, including the ones handled here.
    val dataScheme = intent.data?.scheme?.lowercase()
    if (dataScheme in LOCAL_SCHEMES) return LinkTarget.Dropped

    return LinkTarget.OtherApp(intent, fallbackUrl)
}

/**
 * Whether a navigation to a [LinkTarget.OtherApp] may actually leave for that app.
 *
 * Only when the user asked for it: a tap ([hasGesture]), or a server redirect of the page
 * itself (an "open in app" link that bounces through a tracker first, which loses the
 * gesture on the way). Anything else — a page's script navigating on load, an ad iframe
 * — would let a page throw the user into the Play Store or another app unprompted, as
 * browsers refuse to. A redirect inside an iframe is not enough: the iframe is exactly
 * the part of the page the user never chose.
 */
internal fun mayOpenOtherApp(hasGesture: Boolean, isRedirect: Boolean, isForMainFrame: Boolean): Boolean =
    hasGesture || (isRedirect && isForMainFrame)

/**
 * Whether the fallback page of an intent link that no app took may be loaded. Only for
 * the main frame: the fallback replaces the whole page, so honouring it for an iframe
 * would let an embedded ad navigate the top page anywhere it liked.
 */
internal fun mayLoadFallback(isForMainFrame: Boolean): Boolean = isForMainFrame

private fun isWebUrl(url: String): Boolean {
    val scheme = url.substringBefore(':', missingDelimiterValue = "").lowercase()
    return scheme == "http" || scheme == "https"
}

/**
 * Opens [target] in another app. Returns the page to load instead when no app can take
 * it, or null when it was opened (or there is nothing to load).
 */
// QueryPermissionsNeeded warns that other apps may be invisible to resolveActivity without
// a <queries> entry. Only this app's own package matters to the check below, and an app
// always sees itself; a link for an app we cannot see still goes to startActivity.
@SuppressLint("QueryPermissionsNeeded")
internal fun openInOtherApp(context: Context, target: LinkTarget.OtherApp): String? {
    val intent = Intent(target.intent)
    // Checked against what would actually receive it, since an implicit intent can still
    // match one of this app's own activities.
    val receiver = intent.resolveActivity(context.packageManager)
    if (receiver?.packageName == context.packageName) return target.fallbackUrl
    if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return try {
        context.startActivity(intent)
        null
    } catch (_: ActivityNotFoundException) {
        target.fallbackUrl
    } catch (e: SecurityException) {
        // A receiver that requires a permission this app does not hold.
        Log.w(TAG, "no permission to open link in another app", e)
        target.fallbackUrl
    }
}

private const val EXTRA_BROWSER_FALLBACK_URL = "browser_fallback_url"
private const val TAG = "ExternalLink"
