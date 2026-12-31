package com.abdullah.snapgrab.core

import androidx.annotation.StringRes
import com.abdullah.snapgrab.R
import com.yausername.youtubedl_android.mapper.VideoInfo
import com.abdullah.snapgrab.core.FormatExpression.Field
import com.abdullah.snapgrab.core.FormatExpression.Op
import com.abdullah.snapgrab.core.FormatExpression.Pick
import java.util.Locale

/**
 * One row in the quality picker.
 *
 * [selector] is a yt-dlp format expression rather than a concrete format id. That
 * matters: format ids differ per site (and per video), but a selector like
 * `bv*[height<=720]+ba/b[height<=720]/…` is understood everywhere, so the same
 * picker works for YouTube, Facebook, Instagram, TikTok and the rest.
 *
 * [label] and [detail] are the English text, which is what tests and the stored row see.
 * Where that text is a word rather than a format name ("1080p", "MP3"), [labelRes] /
 * [detailRes] carry the translatable version for the screen: see `ui/OptionText.kt`.
 *
 * [size] is what the download is expected to weigh, when the resolve said enough to
 * tell (see [SizeEstimator]); the picker shows it in place of [detail]. [spaceNeeded] is
 * the most room it takes at once while being saved, which free space is checked against.
 */
data class DownloadOption(
    val label: String,
    val detail: String,
    val selector: String,
    val audioOnly: Boolean = false,
    @StringRes val labelRes: Int? = null,
    @StringRes val detailRes: Int? = null,
    val size: SizeEstimate? = null,
    val spaceNeeded: SizeEstimate? = null,
) {
    fun withSize(estimate: DownloadSize?) =
        copy(size = estimate?.shown, spaceNeeded = estimate?.spaceNeeded)
}

object OptionBuilder {

    private val LADDER = listOf(2160, 1440, 1080, 720, 480, 360)

    // Declared before the expressions built from it: an object's properties are set in order.
    private val BEST_AUDIO = FormatExpression.Single(Pick.BEST_AUDIO)

    /**
     * A format's "p": its shorter side, whichever way up the video is. 1280×720 and
     * 720×1280 are both 720p. Height alone is right only for landscape; for the upright
     * videos of Reels, Shorts and TikTok it made "720p" mean 360×640, or, when nothing was
     * that short, the biggest file there was.
     */
    internal fun shortSide(width: Int, height: Int): Int =
        if (width > 0 && height > 0) minOf(width, height) else height

    /**
     * The format expression for one rung, either way up.
     *
     * yt-dlp's filters cannot take the smaller of two fields, so orientation is split on
     * `aspect_ratio` (width / height, known whenever both are): a landscape video is capped
     * by height, an upright one by width. When nothing is that small, the nearest size
     * above is taken (the worst of the sized formats), not the best; only when no format
     * has a size at all does it fall back to the best there is.
     */
    internal fun videoSelector(p: Int): String = FormatExpression.render(videoAlternatives(p))

    /** [videoSelector] as data, so the picker can tell which formats it will fetch. */
    internal fun videoAlternatives(p: Int): List<FormatExpression.Alternative> {
        val landscape = filter(Field.ASPECT_RATIO, Op.AT_LEAST, 1)
        val upright = filter(Field.ASPECT_RATIO, Op.BELOW, 1)
        val sized = filter(Field.ASPECT_RATIO, Op.ABOVE, 0)
        val byHeight = filter(Field.HEIGHT, Op.AT_MOST, p)
        val byWidth = filter(Field.WIDTH, Op.AT_MOST, p)
        return listOf(
            alt(single(Pick.BEST_WITH_VIDEO, byHeight, landscape), BEST_AUDIO),
            alt(single(Pick.BEST_WITH_VIDEO, byWidth, upright), BEST_AUDIO),
            alt(single(Pick.BEST, byHeight, landscape)),
            alt(single(Pick.BEST, byWidth, upright)),
            alt(single(Pick.WORST_WITH_VIDEO, sized), BEST_AUDIO),
            alt(single(Pick.WORST, sized)),
        ) + BEST_ANY
    }

    /** `bv*+ba/b`: the best there is, for a video whose formats carry no sizes. */
    private val BEST_ANY = listOf(alt(single(Pick.BEST_WITH_VIDEO), BEST_AUDIO), alt(single(Pick.BEST)))

    /** `ba/b`: the audio for MP3, or the whole file when there is no separate audio. */
    private val AUDIO = listOf(alt(BEST_AUDIO), alt(single(Pick.BEST)))

    fun build(info: VideoInfo): List<DownloadOption> {
        val videoSizes = info.formats.orEmpty()
            .filter { it.vcodec != null && it.vcodec != "none" && it.height > 0 }
            .map { shortSide(it.width, it.height) }

        // Only offer rungs the source actually has, so we never promise 4K on a 720p clip.
        val rungs = LADDER.filter { rung -> videoSizes.any { it >= rung } }

        val video = when {
            rungs.isNotEmpty() -> rungs.take(4).map { p ->
                DownloadOption(
                    label = "${p}p",
                    detail = "MP4",
                    selector = videoSelector(p),
                ).withSize(SizeEstimator.forVideo(info, videoAlternatives(p)))
            }
            // Some extractors (many Instagram/Facebook posts) report no height at all.
            else -> listOf(
                DownloadOption(
                    label = "Best quality",
                    detail = "MP4",
                    labelRes = R.string.option_best_quality,
                    selector = FormatExpression.render(BEST_ANY),
                ).withSize(SizeEstimator.forVideo(info, BEST_ANY))
            )
        }

        return video + mp3().withSize(SizeEstimator.forMp3(info, AUDIO))
    }

    /**
     * The same ladder without a specific video behind it, for batch downloads where
     * probing every entry's formats up front would mean one network call per video.
     * yt-dlp resolves the best match per video at download time.
     */
    fun generic(): List<DownloadOption> =
        listOf(1080, 720, 480, 360).map { p ->
            DownloadOption(
                label = "${p}p",
                detail = "MP4",
                selector = videoSelector(p),
            )
        } + mp3()

    private fun mp3() = DownloadOption(
        label = "MP3",
        detail = "Audio only",
        selector = FormatExpression.render(AUDIO),
        audioOnly = true,
        detailRes = R.string.option_audio_only,
    )

    private fun filter(field: Field, op: Op, value: Int) = FormatExpression.Filter(field, op, value)

    private fun single(pick: Pick, vararg filters: FormatExpression.Filter) =
        FormatExpression.Single(pick, filters.toList())

    private fun alt(vararg parts: FormatExpression.Single) = FormatExpression.Alternative(parts.toList())

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0) return "—"
        val units = arrayOf("B", "KB", "MB", "GB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(Locale.US, if (value >= 100) "%.0f %s" else "%.1f %s", value, units[unit])
    }
}
