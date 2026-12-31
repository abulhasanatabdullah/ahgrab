package com.abdullah.snapgrab.core

import com.yausername.youtubedl_android.mapper.VideoFormat
import kotlin.math.roundToInt

/**
 * The picker's yt-dlp format expressions, held as data instead of as strings.
 *
 * One definition does two jobs: [toString] writes the `-f` argument the download runs
 * with, and [choose] predicts which of a resolved video's formats yt-dlp will take for
 * it — which is what the size shown beside each quality is worked out from. Keeping the
 * two in one place is the point: a size computed from a guess at a *different* selection
 * would be a confident wrong number.
 *
 * Only the parts of yt-dlp's format syntax the picker uses are modelled, following
 * yt-dlp's own rules (checked against `yt-dlp --load-info-json … -f …` on real resolves):
 *
 * - `formats` arrive sorted worst to best, so `b…` takes the last match and `w…` the first.
 * - `bv*`/`wv*` is any format with video (it may carry audio too); `ba` is audio only;
 *   `b`/`w` need both, except when every format lacks one of them ("incomplete formats",
 *   e.g. a video-only site), when they take any format.
 * - A filter on a field the format does not have fails (none of ours end in `?`).
 *   `aspect_ratio` is yt-dlp's `round(width / height, 2)`.
 * - `X+ba` where X already has audio downloads X alone: without
 *   `--audio-multistreams` yt-dlp drops the second audio track.
 */
internal object FormatExpression {

    enum class Pick(val token: String) {
        BEST_WITH_VIDEO("bv*"),
        WORST_WITH_VIDEO("wv*"),
        BEST("b"),
        WORST("w"),
        BEST_AUDIO("ba"),
    }

    enum class Field(val key: String) { HEIGHT("height"), WIDTH("width"), ASPECT_RATIO("aspect_ratio") }

    enum class Op(val token: String) { AT_MOST("<="), AT_LEAST(">="), BELOW("<"), ABOVE(">") }

    data class Filter(val field: Field, val op: Op, val value: Int) {
        override fun toString(): String = "[${field.key}${op.token}$value]"

        fun accepts(format: VideoFormat): Boolean {
            val actual = valueOf(format) ?: return false
            return when (op) {
                Op.AT_MOST -> actual <= value
                Op.AT_LEAST -> actual >= value
                Op.BELOW -> actual < value
                Op.ABOVE -> actual > value
            }
        }

        private fun valueOf(format: VideoFormat): Double? = when (field) {
            Field.HEIGHT -> format.height.takeIf { it > 0 }?.toDouble()
            Field.WIDTH -> format.width.takeIf { it > 0 }?.toDouble()
            Field.ASPECT_RATIO -> aspectRatio(format)
        }
    }

    /** One format: `bv*[height<=720]`. */
    data class Single(val pick: Pick, val filters: List<Filter> = emptyList()) {
        override fun toString(): String = pick.token + filters.joinToString("")
    }

    /** One `/`-separated alternative: a single format, or a video and an audio to merge. */
    data class Alternative(val parts: List<Single>) {
        override fun toString(): String = parts.joinToString("+")
    }

    /** The `-f` argument: yt-dlp tries the alternatives in order and takes the first that matches. */
    fun render(alternatives: List<Alternative>): String = alternatives.joinToString("/")

    /**
     * The formats yt-dlp would download for [alternatives], or null when none
     * matches (yt-dlp would fail with "Requested format is not available").
     */
    fun choose(formats: List<VideoFormat>, alternatives: List<Alternative>): List<VideoFormat>? {
        if (formats.isEmpty()) return null
        val incomplete = formats.all { !it.hasVideo } || formats.all { !it.hasAudio }
        for (alternative in alternatives) {
            val picked = alternative.parts.mapNotNull { pick(formats, it, incomplete) }
            if (picked.size == alternative.parts.size) return merged(picked)
        }
        return null
    }

    private fun pick(formats: List<VideoFormat>, single: Single, incomplete: Boolean): VideoFormat? {
        val filtered = formats.filter { format -> single.filters.all { it.accepts(format) } }
        val matches = when (single.pick) {
            Pick.BEST_WITH_VIDEO, Pick.WORST_WITH_VIDEO -> filtered.filter { it.hasVideo }
            Pick.BEST_AUDIO -> filtered.filter { !it.hasVideo && it.hasAudio }
            Pick.BEST, Pick.WORST ->
                filtered.filter { it.hasVideo && it.hasAudio }.ifEmpty {
                    if (incomplete) filtered.filter { it.hasVideo || it.hasAudio } else emptyList()
                }
        }
        return when (single.pick) {
            Pick.WORST_WITH_VIDEO, Pick.WORST -> matches.firstOrNull()
            else -> matches.lastOrNull()
        }
    }

    /** A video that already carries sound keeps it; the extra audio is not fetched. */
    private fun merged(picked: List<VideoFormat>): List<VideoFormat> =
        if (picked.size == 2 && picked[0].hasAudio) listOf(picked[0]) else picked

    /** yt-dlp's `aspect_ratio`: `round(width / height, 2)`, when both are known. */
    internal fun aspectRatio(format: VideoFormat): Double? {
        if (format.width <= 0 || format.height <= 0) return null
        return (format.width.toDouble() / format.height * 100).roundToInt() / 100.0
    }
}

/** yt-dlp's test: a missing codec counts as present; only `"none"` means absent. */
internal val VideoFormat.hasVideo: Boolean get() = vcodec != "none"
internal val VideoFormat.hasAudio: Boolean get() = acodec != "none"
