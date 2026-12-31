package com.abdullah.snapgrab.browser

/**
 * Files a page hands the browser to download (a link straight to a file, which the
 * WebView cannot show). Pure, so the rule is unit-tested.
 */
object PageFile {

    private val MEDIA_EXTENSIONS = setOf(
        "mp4", "webm", "mkv", "mov", "m4v", "3gp", "avi", "flv", "ts", "m3u8", "mpd",
        "mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac",
    )

    private val MEDIA_TYPES = setOf(
        "application/vnd.apple.mpegurl",
        "application/x-mpegurl",
        "application/dash+xml",
    )

    /**
     * Whether the file is a video or audio SnapGrab can save: by the type the server gave
     * ([mimeType]), or else by the extension of its name ([fileName], from the server's
     * Content-Disposition) or of the [url]'s last path segment. A server that says only
     * "application/octet-stream" is common, hence the name.
     */
    fun isMedia(url: String, mimeType: String?, fileName: String?): Boolean {
        val type = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (type.startsWith("video/") || type.startsWith("audio/") || type in MEDIA_TYPES) return true
        return extensionOf(fileName) in MEDIA_EXTENSIONS ||
            extensionOf(url.substringBefore('?').substringBefore('#').substringAfterLast('/')) in MEDIA_EXTENSIONS
    }

    private fun extensionOf(name: String?): String =
        name?.substringAfterLast('.', missingDelimiterValue = "")?.lowercase().orEmpty()
}
