package com.abdullah.snapgrab.core

import com.abdullah.snapgrab.data.DownloadEntity
import com.abdullah.snapgrab.data.DownloadStatus
import java.text.BreakIterator
import java.util.Locale

/**
 * "Make MP3" from a video that is already saved: the pure half of it. The ffmpeg command
 * line, the file name, reading ffmpeg's progress and telling its failures apart. The half
 * that touches files and processes is `download/FfmpegConverter`.
 *
 * An extraction is an ordinary row in the downloads table, run by `DownloadService` like
 * any download, so it gets the same queue, notification, Cancel, Retry and duplicate
 * check. What makes it one is its [DownloadEntity.selector]: [SELECTOR_PREFIX] followed by
 * the source video's gallery uri. A yt-dlp format expression never starts with that, and
 * keeping it there means Retry finds its source on the row alone, with no new column (and
 * so no migration).
 */
object AudioExtraction {

    /** Never the start of a yt-dlp format expression. Changing it strands existing rows. */
    const val SELECTOR_PREFIX = "snapgrab:mp3-from:"

    /** Shown as the row's quality, like an MP3 download's. Not a word, so not translated. */
    const val QUALITY_LABEL = "MP3"

    /** Same budget as a download's `%(title).100B`. */
    private const val MAX_NAME_BYTES = 100

    /**
     * VBR quality 2 (about 190 kbit/s). The source is already lossy, so encoding it again
     * at a low rate would be audible; this keeps it close to what the video carries.
     */
    const val MP3_QUALITY = "2"

    /** What the size estimate assumes per second: comfortably above [MP3_QUALITY]'s rate. */
    private const val BYTES_PER_SECOND = 32_000L

    /** Spare room on top of the estimate, for the cover and the file system. */
    private const val SPARE_BYTES = 8L * 1024 * 1024

    fun selectorFor(sourceUri: String): String = SELECTOR_PREFIX + sourceUri

    fun isExtraction(selector: String?): Boolean = selector?.startsWith(SELECTOR_PREFIX) == true

    /** The source video's uri, or null for a row that is an ordinary download. */
    fun sourceOf(selector: String?): String? =
        selector?.takeIf { isExtraction(it) }?.removePrefix(SELECTOR_PREFIX)?.ifBlank { null }

    /** A finished video row the menu offers "Make MP3" for. */
    fun canExtractFrom(row: DownloadEntity): Boolean =
        row.status == DownloadStatus.COMPLETED &&
            !row.audioOnly && !row.mediaUri.isNullOrBlank()

    /**
     * `Title.mp3`, safe for any file system the gallery may sit on: no path separators or
     * characters FAT and Windows refuse, no control characters, no leading dot, and at
     * most [MAX_NAME_BYTES] bytes of UTF-8 before the extension, cut on a character
     * boundary. [fallback] when nothing usable is left.
     */
    fun fileName(title: String, fallback: String = "audio"): String {
        val cleaned = title
            .map { c -> if (c in FORBIDDEN || c.isISOControl()) ' ' else c }
            .joinToString("")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.', ' ')
        val base = cutToBytes(cleaned, MAX_NAME_BYTES).trimEnd('.', ' ').ifEmpty { fallback }
        return "$base.mp3"
    }

    private val FORBIDDEN = setOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

    /**
     * The longest start of [text] that fits [maxBytes] of UTF-8 and ends between two
     * user-perceived characters, so a Bengali name never ends on a consonant whose vowel
     * sign (কি) or conjunct (ক্ষ) was cut off, and an emoji is never halved.
     */
    private fun cutToBytes(text: String, maxBytes: Int): String {
        val boundaries = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
        var end = 0
        var used = 0
        var next = boundaries.next()
        while (next != BreakIterator.DONE) {
            val bytes = text.substring(end, next).toByteArray(Charsets.UTF_8).size
            if (used + bytes > maxBytes) break
            used += bytes
            end = next
            next = boundaries.next()
        }
        return text.substring(0, end)
    }

    /**
     * The ffmpeg arguments, the executable first. Every path goes in as a `file:` url,
     * so a title with a colon in it is never read as a protocol (`Part 2: live.mp3`).
     *
     * - only the first audio stream is taken, so a video with no sound fails with
     *   "matches no streams" instead of producing an empty file;
     * - the source's own tags (artist from the uploader, date) are kept, and the title
     *   is set to [title], the name the video has in the app;
     * - [cover], when there is one, becomes the ID3 front cover (an `APIC` frame);
     * - ID3v2.3, which far more players read than v2.4;
     * - `-progress pipe:1` reports how far it got on stdout, one `key=value` per line.
     */
    fun command(ffmpeg: String, input: String, cover: String?, output: String, title: String): List<String> =
        buildList {
            add(ffmpeg)
            addAll(listOf("-hide_banner", "-nostdin", "-y", "-loglevel", "error"))
            addAll(listOf("-progress", "pipe:1", "-nostats"))
            addAll(listOf("-i", fileUrl(input)))
            if (cover != null) addAll(listOf("-i", fileUrl(cover)))
            addAll(listOf("-map", "0:a:0"))
            if (cover != null) {
                addAll(listOf("-map", "1:v:0", "-c:v", "copy", "-disposition:v:0", "attached_pic"))
                addAll(listOf("-metadata:s:v:0", "title=Album cover"))
                addAll(listOf("-metadata:s:v:0", "comment=Cover (front)"))
            }
            addAll(listOf("-map_metadata", "0"))
            addAll(listOf("-c:a", "libmp3lame", "-q:a", MP3_QUALITY))
            addAll(listOf("-id3v2_version", "3"))
            addAll(listOf("-metadata", "title=$title"))
            addAll(listOf("-f", "mp3", fileUrl(output)))
        }

    /**
     * One frame of the video, a tenth of the way in (the opening frame is often black),
     * as a JPEG at most [COVER_MAX_PX] wide: the cover when the platform could not take
     * one itself. The seek goes before `-i`, so ffmpeg jumps there instead of decoding
     * everything up to it. An unknown length takes the first frame.
     */
    fun coverCommand(ffmpeg: String, input: String, cover: String, durationMs: Long): List<String> =
        buildList {
            add(ffmpeg)
            addAll(listOf("-hide_banner", "-nostdin", "-y", "-loglevel", "error"))
            if (durationMs > 0) addAll(listOf("-ss", "%.3f".format(java.util.Locale.ROOT, durationMs / 10 / 1000.0)))
            addAll(listOf("-i", fileUrl(input)))
            addAll(listOf("-map", "0:v:0", "-frames:v", "1"))
            addAll(listOf("-vf", "scale='min($COVER_MAX_PX,iw)':-2"))
            addAll(listOf("-q:v", "3", "-f", "image2", fileUrl(cover)))
        }

    /** Widest a cover taken from a video frame gets. Plenty for a music player. */
    const val COVER_MAX_PX = 960

    private fun fileUrl(path: String) = "file:$path"

    /**
     * Percent done from one line of ffmpeg's `-progress` output, or null when the line
     * says nothing about it. `out_time_us` and (despite its name) `out_time_ms` are both
     * microseconds; either is "N/A" until the first packet is written. Never 100 here:
     * the job is not done until the file is renamed into place.
     */
    fun progressPercent(line: String, durationMs: Long): Int? {
        if (durationMs <= 0) return null
        val value = line.trim()
        val micros = when {
            value.startsWith("out_time_us=") -> value.removePrefix("out_time_us=")
            value.startsWith("out_time_ms=") -> value.removePrefix("out_time_ms=")
            else -> return null
        }.toLongOrNull() ?: return null
        if (micros < 0) return null
        return (micros / 10 / durationMs).toInt().coerceIn(0, 99)
    }

    /**
     * Bytes an extraction needs free before it starts: the MP3 in the work directory,
     * the copy the gallery makes of it, and [copyBytes] when the source has to be copied
     * in first. An unknown duration ([durationMs] ≤ 0) assumes an hour.
     */
    fun bytesNeeded(durationMs: Long, copyBytes: Long = 0): Long {
        val seconds = if (durationMs > 0) (durationMs + 999) / 1000 else 3600
        return 2 * seconds * BYTES_PER_SECOND + copyBytes.coerceAtLeast(0) + SPARE_BYTES
    }

    /** Why an extraction did not produce a file. */
    enum class Failure {
        /** The saved video was moved, deleted, or can no longer be read. */
        SOURCE_MISSING,

        /** The video has no audio stream. */
        NO_AUDIO,

        /** The storage is full, or would be. */
        NO_SPACE,

        /** Pause or Cancel killed it; the service decides which from its own record. */
        STOPPED,

        /** Anything else; ffmpeg's own words are kept with it. */
        FAILED,
    }

    /**
     * What ffmpeg's stderr says went wrong. Matched on its exact phrases, the way
     * [DownloadError] matches yt-dlp's: "Stream map '0:a:0' matches no streams." for a
     * silent video, and errno's "No space left on device" for a full disk.
     */
    fun classify(stderr: String): Failure = when {
        stderr.contains("No space left on device", ignoreCase = true) -> Failure.NO_SPACE
        stderr.contains("matches no streams", ignoreCase = true) -> Failure.NO_AUDIO
        stderr.contains("does not contain any stream", ignoreCase = true) -> Failure.NO_AUDIO
        stderr.contains("No such file or directory", ignoreCase = true) -> Failure.SOURCE_MISSING
        else -> Failure.FAILED
    }

    /**
     * [lastLine] with file paths taken out. ffmpeg names the file it failed on
     * (`file:/storage/emulated/0/Android/data/…/work/job_12/Title.mp3.part: …`), and the
     * row's message goes into problem reports, which never carry what is on the phone.
     */
    fun clue(stderr: String): String? =
        lastLine(stderr)?.replace(PATH, "[file]")

    /** A `file:` url or an absolute path on the phone, up to where ffmpeg's message starts. */
    private val PATH = Regex("(file:)?/(storage|sdcard|data|mnt)/[^\\n]*?(?=: |$)")

    /** The last non-blank line of ffmpeg's stderr: the clue a bug report needs. */
    fun lastLine(stderr: String): String? =
        stderr.lineSequence().map { it.trim() }.lastOrNull { it.isNotEmpty() }
}

/** Thrown by an extraction that did not produce a file. */
class AudioExtractionException(
    val failure: AudioExtraction.Failure,
    /** ffmpeg's or the system's own words, for the log and for [AudioExtraction.Failure.FAILED]. */
    val detail: String? = null,
    cause: Throwable? = null,
) : Exception("${failure.name}${detail?.let { ": $it" }.orEmpty()}", cause)
