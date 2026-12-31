package com.abdullah.snapgrab.core

import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo

/**
 * How big a download will be. [approximate] is true when any part of [bytes] is a guess
 * (yt-dlp's own estimate, or a bitrate times the length) rather than a size the site
 * reported; the picker then writes it "≈ 245 MB".
 */
data class SizeEstimate(val bytes: Long, val approximate: Boolean) {
    operator fun plus(other: SizeEstimate) =
        SizeEstimate(bytes + other.bytes, approximate || other.approximate)

    operator fun times(factor: Int) = SizeEstimate(bytes * factor, approximate)
}

/**
 * One choice's numbers: [shown] beside it in the picker, and [spaceNeeded], the most
 * room it takes at once while it is being saved, which is what the free space is
 * checked against.
 */
data class DownloadSize(val shown: SizeEstimate, val spaceNeeded: SizeEstimate)

/**
 * Sizes for the quality picker, from what the resolve already returned — no extra
 * request, no extra yt-dlp process. When a size cannot be worked out it is null and the
 * picker shows none: no number beats a wrong one, for someone paying for every megabyte.
 */
internal object SizeEstimator {

    /**
     * `--audio-format mp3` with yt-dlp's default `--audio-quality 5` is LAME's VBR -V5,
     * nominally about 130 kbit/s whatever the source was. Measured lower in practice:
     * 117 kbit/s for a film soundtrack (Big Buck Bunny) and 113 for a Facebook talk, so
     * 120 is used. Music runs higher; the size is always shown as an estimate.
     */
    internal const val MP3_BITS_PER_SECOND = 120_000L

    /**
     * One format's size: what the site reported, else yt-dlp's estimate, else its
     * average bitrate (`tbr`, kbit/s) over the video's length. Null when none is known.
     */
    fun of(format: VideoFormat, durationSeconds: Int): SizeEstimate? = when {
        format.fileSize > 0 -> SizeEstimate(format.fileSize, approximate = false)
        format.fileSizeApproximate > 0 -> SizeEstimate(format.fileSizeApproximate, approximate = true)
        format.tbr > 0 && durationSeconds > 0 ->
            SizeEstimate(format.tbr * 1000L / 8 * durationSeconds, approximate = true)
        else -> null
    }

    /**
     * Saving a download briefly holds two copies: yt-dlp keeps the video and audio streams
     * until ffmpeg has written the merged file, and the finished file is then copied out
     * of the app's work folder into the gallery before the work copy is deleted.
     */
    const val PEAK_FACTOR = 2

    /**
     * What downloading [alternatives] would fetch: the formats yt-dlp would pick for them,
     * video and audio added together when they come as two streams. Null when any part's
     * size is unknown — half a sum would look like a whole one. A merged file is never
     * exactly the sum of its streams (the container differs), so a sum is an estimate.
     */
    fun forSelection(info: VideoInfo, alternatives: List<FormatExpression.Alternative>): SizeEstimate? {
        val chosen = FormatExpression.choose(info.formats.orEmpty(), alternatives) ?: return null
        val sizes = chosen.map { of(it, info.duration) ?: return null }
        val sum = sizes.reduce(SizeEstimate::plus)
        return if (sizes.size > 1) sum.copy(approximate = true) else sum
    }

    /** A video quality: what it fetches, and twice that while it is saved. */
    fun forVideo(info: VideoInfo, alternatives: List<FormatExpression.Alternative>): DownloadSize? =
        forSelection(info, alternatives)?.let { DownloadSize(shown = it, spaceNeeded = it * PEAK_FACTOR) }

    /**
     * The MP3 option. What yt-dlp downloads for it decides everything:
     *
     * - **Audio only** (YouTube): it is re-encoded, so the MP3's size follows the MP3
     *   bitrate and the length, not the source. Both sit on disk during the conversion.
     * - **Already MP3**: kept as it is; its own size.
     * - **A whole video**, on sites with no separate audio (many Facebook, TikTok and
     *   Instagram posts): the full video is downloaded and the audio taken out of it. The
     *   size shown is then the video's, since that is the data it costs, and the space it
     *   needs is the video plus the MP3. When the video's size is unknown there is no
     *   size at all: the MP3 alone would understate both by the size of the video.
     */
    fun forMp3(info: VideoInfo, alternatives: List<FormatExpression.Alternative>): DownloadSize? {
        val source = FormatExpression.choose(info.formats.orEmpty(), alternatives)?.singleOrNull()
            ?: return null
        val sourceSize = of(source, info.duration)
        val mp3 = info.duration.takeIf { it > 0 }
            ?.let { SizeEstimate(MP3_BITS_PER_SECOND / 8 * it, approximate = true) }

        if (source.hasVideo) {
            val video = sourceSize ?: return null
            // With no length the MP3's size is unknown; it is never bigger than its video.
            return DownloadSize(shown = video, spaceNeeded = video + (mp3 ?: video))
        }
        if (source.acodec == "mp3") {
            val kept = sourceSize ?: return null
            return DownloadSize(shown = kept, spaceNeeded = kept * PEAK_FACTOR)
        }
        mp3 ?: return null
        return DownloadSize(shown = mp3, spaceNeeded = peak(sourceSize ?: mp3, mp3))
    }

    /** Source and MP3 together during the conversion, or two MP3s while it is saved. */
    private fun peak(source: SizeEstimate, mp3: SizeEstimate): SizeEstimate {
        val converting = source + mp3
        val saving = mp3 * PEAK_FACTOR
        return if (converting.bytes >= saving.bytes) converting else saving
    }
}
