package com.abdullah.snapgrab.download

import com.abdullah.snapgrab.core.JobOptions
import com.abdullah.snapgrab.core.YtDlp
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File

/**
 * Everything one download's yt-dlp command line depends on. The settings are the ones
 * read when the job started; a running download keeps them.
 */
internal data class DownloadSpec(
    val url: String,
    /** A format *expression*, as stored on the row, so Retry re-runs the same request. */
    val selector: String,
    val audioOnly: Boolean,
    /** `work/job_<rowId>`: where yt-dlp writes, and where a resume finds its partial file. */
    val workDir: File,
    /** 0 when unlimited. */
    val speedLimitKib: Int,
    val wantsSubtitles: Boolean,
    /** The row's captured request headers, replayed so Retry rebuilds the same request. */
    val headers: Map<String, String> = emptyMap(),
    /** The in-app browser's cookie snapshot for the URL's site, if it has one. */
    val cookieFile: File? = null,
    /**
     * A private tab's cookies for this download, in memory only (see PrivateCookies):
     * sent as a request header, never written down. Never set together with [cookieFile].
     */
    val cookieHeader: String? = null,
    /** A title for the file in place of the URL's own, which may say nothing. */
    val title: String? = null,
)

/** Builds a download's yt-dlp request. Pure, so which option goes in when is testable. */
internal object DownloadRequest {

    /** Under [DownloadSpec.workDir]; the title is cut to 100 bytes for the file system. */
    const val OUTPUT_TEMPLATE = "%(title).100B.%(ext)s"

    /**
     * `--parse-metadata` that sets the title to [title] word for word, before the file is
     * named. yt-dlp splits FROM:TO at the first unescaped colon and reads FROM as an
     * output template, so `:` and `%` are escaped. A bare ASCII word would be read as a
     * field name instead; such a title is left to yt-dlp (null).
     */
    internal fun titleOverride(title: String?): String? {
        val clean = title?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        if (clean.isEmpty() || Regex("[a-zA-Z_]+").matches(clean)) return null
        return clean.replace("%", "%%").replace(":", "\\:") + ":%(title)s"
    }

    fun build(spec: DownloadSpec): YoutubeDLRequest = YtDlp.requestFor(spec.url).apply {
        addOption("--no-playlist")
        // --no-playlist says nothing about a link that is only a collection (a post with
        // several videos, a page or profile not known as a playlist): all of it came down
        // and all but the last file was thrown away. A row is one file, so only the first
        // entry, the one the quality sheet showed.
        addOption("--playlist-items", "1")
        // Subtitle problems arrive as warnings, which is how the outcome is
        // read back, so warnings stay on when subtitles were asked for.
        if (!spec.wantsSubtitles) addOption("--no-warnings")
        addOption("--no-mtime")
        // Pick up any .part file left by an earlier attempt instead of
        // starting the transfer again from byte zero.
        addOption("--continue")

        // Parallel fragments for HLS/DASH, or a speed limit (which also
        // fetches fragments one at a time, so the limit is the total).
        JobOptions.transferOptions(spec.speedLimitKib).forEach { (name, value) ->
            if (value == null) addOption(name) else addOption(name, value)
        }

        // Multi-connection downloading via aria2c is deliberately NOT set
        // up here, and the app no longer carries aria2c at all (removed
        // after 0.2.1). The library's binary could never start: it needs
        // libz.so.1, which the artifact does not
        // ship and Android does not provide (the system copy has no .1
        // SONAME), so it dies with "CANNOT LINK EXECUTABLE" and takes the
        // download with it. Verified on device against youtubedl-android
        // 0.18.1, arm64. What adding it back would take is in the README
        // (the aria2c section) -- and note --no-warnings hides yt-dlp's own
        // complaint, so a broken downloader looks like a plain download failure.

        // More connections means more chances for one of them to drop.
        // Retrying a fragment is far cheaper than losing a download that
        // is most of the way done.
        addOption("--retries", "10")
        addOption("--fragment-retries", "10")
        // yt-dlp's default leaves a fragment it cannot get out and carries on, so a
        // video with a hole in it was saved as complete. Fail instead: the partial
        // files stay, and the automatic retry or Retry goes on from them.
        addOption("--abort-on-unavailable-fragments")
        addOption("--socket-timeout", "30")

        addOption("-f", spec.selector)
        addOption("-o", File(spec.workDir, OUTPUT_TEMPLATE).absolutePath)
        with(YtDlp) {
            applyHeaders(spec.headers)
            applyCookieFile(spec.cookieFile)
            applyCookieHeader(spec.cookieHeader)
        }
        // Title, uploader and date written into the container itself.
        // Cheap, and the difference between a file a player can describe
        // and one that shows up as its filename.
        addOption("--embed-metadata")
        titleOverride(spec.title)?.let { addOption("--parse-metadata", it) }

        if (spec.audioOnly) {
            addOption("-x")
            addOption("--audio-format", "mp3")
            // Cover art is the single most visible difference between a
            // download and a track that looks at home in a music library.
            addOption("--embed-thumbnail")
            // YouTube serves thumbnails as webp, which an ID3 tag cannot
            // carry — without this the embed silently does nothing and the
            // track ends up with no art at all. Verified on device: the
            // file had proper title/artist tags but no APIC frame until
            // the thumbnail was converted first.
            addOption("--convert-thumbnails", "jpg")
        } else {
            // YouTube serves video and audio as separate streams; ffmpeg
            // muxes them back into one playable file.
            addOption("--merge-output-format", "mp4")
            addOption("--embed-chapters")

            // Subtitles are opt-in (Settings) and must never cost the video:
            // a subtitle fetch is a separate request to YouTube's timedtext
            // endpoint, and when it came back "HTTP Error 429" yt-dlp used to
            // fail the whole job. See JobOptions.subtitleOptions for how the
            // failure is kept to the subtitles, and DownloadService.transfer for
            // how a real failure is still caught.
            if (spec.wantsSubtitles) {
                JobOptions.subtitleOptions().forEach { (name, value) ->
                    if (value == null) addOption(name) else addOption(name, value)
                }
            }
        }
    }
}
