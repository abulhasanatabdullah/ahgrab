package com.abdullah.snapgrab.core

/**
 * The yt-dlp options that depend on the user's download settings, and how to read back
 * what happened to the subtitles. Pure, so the rules are testable without a device.
 */
object JobOptions {

    /**
     * HLS and DASH arrive as many small fragments, and fetching them one at a time
     * leaves most of the connection idle waiting on round trips.
     */
    const val CONCURRENT_FRAGMENTS = 8

    /** Manual subtitles in every language, minus YouTube's live-chat replay. */
    const val SUBTITLE_LANGS = "all,-live_chat"

    /**
     * A speed limit is a limit on the *total*: with one, fragments are fetched one at a
     * time (so parallel fragments cannot multiply it) and the service also runs limited
     * jobs one after another (see DownloadService).
     */
    fun transferOptions(speedLimitKib: Int): List<Pair<String, String?>> =
        if (speedLimitKib > 0) {
            listOf(
                "--limit-rate" to "${speedLimitKib}K",
                "--concurrent-fragments" to "1",
            )
        } else {
            listOf("--concurrent-fragments" to CONCURRENT_FRAGMENTS.toString())
        }

    fun wantsSubtitles(subtitlesSetting: Boolean, audioOnly: Boolean): Boolean =
        subtitlesSetting && !audioOnly

    /**
     * Subtitles are a separate request per language, and when one failed (YouTube's
     * timedtext endpoint answering "HTTP Error 429") yt-dlp used to fail the whole job
     * and throw away a finished video. `--ignore-errors` makes yt-dlp report a subtitle
     * failure as a warning and carry on; warnings stay on (no `--no-warnings`) so the
     * outcome can be read back with [subtitleOutcome]. A real download failure still
     * ends with a non-zero exit, and the job checks the output for an unmerged result.
     */
    fun subtitleOptions(): List<Pair<String, String?>> = listOf(
        "--write-subs" to null,
        "--sub-langs" to SUBTITLE_LANGS,
        "--embed-subs" to null,
        "--ignore-errors" to null,
    )

    enum class SubtitleOutcome { NOT_REQUESTED, EMBEDDED, NONE_AVAILABLE, FAILED }

    /** Reads yt-dlp's stdout/stderr from a run that finished with a video. */
    fun subtitleOutcome(requested: Boolean, stdout: String, stderr: String): SubtitleOutcome {
        if (!requested) return SubtitleOutcome.NOT_REQUESTED
        if ("[EmbedSubtitle] Embedding subtitles" in stdout) return SubtitleOutcome.EMBEDDED
        val all = (stdout + "\n" + stderr).lowercase()
        if ("unable to download video subtitles" in all || "unable to embed" in all) {
            return SubtitleOutcome.FAILED
        }
        if ("there are no subtitles" in all || "has no subtitles" in all) {
            return SubtitleOutcome.NONE_AVAILABLE
        }
        // Asked for, not embedded, and no explanation: say it did not work rather than
        // pretend there were none.
        return SubtitleOutcome.FAILED
    }

    private val FORMAT_PART = Regex("""^(.+)\.f[0-9A-Za-z_-]+\.([0-9A-Za-z]+)$""")

    /**
     * Subtitle files sit next to the streams as `Title.<lang>.<ext>`, and a language
     * code can look like a format id (`Title.fr.vtt`, `Title.fa.vtt`, `Title.fil.srt`),
     * so a file with one of these extensions is never a stream.
     */
    private val SUBTITLE_EXTENSIONS = setOf(
        "vtt", "srt", "ass", "ssa", "ttml", "dfxp", "sbv", "lrc",
        "srv1", "srv2", "srv3", "json3", "json",
    )

    /**
     * True when yt-dlp left separate video and audio streams (`Title.f137.mp4` and
     * `Title.f140.m4a`) instead of one merged file. A successful merge deletes them, so
     * two of them sharing a name means the merge failed — which `--ignore-errors` would
     * otherwise let pass as a success, and the newest stream would be saved as "the video".
     * A single file whose title happens to contain ".f…" is not flagged, nor are
     * subtitle files whose language code starts with "f" (`Title.fr.vtt`).
     */
    fun hasUnmergedStreams(fileNames: List<String>): Boolean =
        fileNames.mapNotNull { name ->
            FORMAT_PART.matchEntire(name)
                ?.takeIf { it.groupValues[2].lowercase() !in SUBTITLE_EXTENSIONS }
                ?.groupValues?.get(1)
        }
            .groupingBy { it }
            .eachCount()
            .values
            .any { it >= 2 }
}
