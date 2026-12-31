package com.abdullah.snapgrab.core

import androidx.core.net.toUri

/** Whether typed or pasted text is a link worth handing to yt-dlp. */
object LinkCheck {

    /**
     * An http or https address with a host: "https://youtu.be/x" is, "http" alone,
     * "https://" and "httpfoo" are not. Surrounding spaces are ignored; spaces inside are
     * not a link. This only rules out what cannot work; whether the site has a video is
     * for yt-dlp to say.
     */
    fun isDownloadable(text: String): Boolean {
        val link = text.trim()
        if (link.isEmpty() || link.any { it.isWhitespace() }) return false
        val uri = runCatching { link.toUri() }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }
}
