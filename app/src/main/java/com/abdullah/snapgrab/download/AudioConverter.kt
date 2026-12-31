package com.abdullah.snapgrab.download

import android.annotation.SuppressLint
import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.graphics.scale
import com.abdullah.snapgrab.core.AudioExtraction
import com.abdullah.snapgrab.core.AudioExtraction.Failure
import com.abdullah.snapgrab.core.AudioExtractionException
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** One "Make MP3": which video, under what title, written where, under which process id. */
internal data class ExtractionJob(
    /** The saved video's gallery uri, as the row of the video holds it. */
    val source: Uri,
    /** The ID3 title, and the file's name. */
    val title: String,
    /** `work/job_<rowId>`, emptied by the service before it starts. */
    val workDir: File,
    /** The row id, which [AudioConverter.cancel] kills by, as for a download. */
    val processId: String,
)

/**
 * What [DownloadService] needs to turn a saved video into an MP3. An interface for the
 * same reason as [DownloadEngine]: the job handling runs on the JVM with a fake.
 */
internal interface AudioConverter {

    /**
     * Runs one extraction, blocking until it is done, and returns the finished MP3 inside
     * [ExtractionJob.workDir]. Throws [AudioExtractionException] when there is none;
     * [isStopped] is asked between steps, so a Pause or Cancel that lands before ffmpeg
     * starts still stops it.
     */
    fun convert(
        context: Context,
        job: ExtractionJob,
        isStopped: () -> Boolean,
        onProgress: (percent: Int) -> Unit,
    ): File

    /** Kills the ffmpeg started under [processId], if one is running. */
    fun cancel(processId: String): Boolean
}

/**
 * The app's own ffmpeg (app/ffmpeg), the one yt-dlp uses for every merge and every MP3.
 * It is run directly here, with the environment the library gives it
 * (`YoutubeDL.executeImpl`): the executable is `libffmpeg.so` in the native library
 * directory, its libraries are in the package `FFmpeg.init` unpacks. Whatever this
 * command needs (libmp3lame, the mjpeg encoder, the scale filter) must stay in the build;
 * the `packageFfmpeg` task checks that it does.
 * `YtDlp.ensureReady` has to have run first; the service does that.
 */
internal object FfmpegConverter : AudioConverter {

    private const val TAG = "FfmpegConverter"

    /** How much of ffmpeg's stderr is kept for the failure message. */
    private const val STDERR_KEEP = 8 * 1024

    private val running = ConcurrentHashMap<String, Process>()

    override fun cancel(processId: String): Boolean {
        val process = running[processId] ?: return false
        kill(process)
        return true
    }

    /** SIGKILL by pid; a seam only so [kill] can be tested without a real process. */
    private val sigkill: (Int) -> Unit = { pid -> android.os.Process.sendSignal(pid, android.os.Process.SIGNAL_KILL) }

    /**
     * SIGKILL, sent by pid. Verified on the API 30 emulator: `destroy()` and even
     * `destroyForcibly()` (which Android's `Process` does not override, so it is the same
     * SIGTERM) left the bundled ffmpeg running to the end, about four seconds on a
     * ten-minute video, so Cancel only took effect once the MP3 was finished. ffmpeg runs
     * as this app's user, so the app may signal it. Nothing it leaves is kept anyway, so
     * there is nothing for a graceful stop to save.
     */
    @VisibleForTesting
    internal fun kill(process: Process, signal: (Int) -> Unit = sigkill) {
        // Only a process this object started reaches here, and only while it has not been
        // seen to exit, under the same lock the platform's own destroy() takes. That is as
        // close as the platform itself gets to never signalling a pid that was reused.
        synchronized(process) {
            if (!process.isAlive) return
            pidOf(process)?.let(signal)
        }
        process.destroy()
    }

    /** Android's process prints itself as `Process[pid=1234, hasExited=false]`. */
    @VisibleForTesting
    internal fun pidOf(process: Process): Int? =
        Regex("pid=(\\d+)").find(process.toString())?.groupValues?.get(1)?.toIntOrNull()

    override fun convert(
        context: Context,
        job: ExtractionJob,
        isStopped: () -> Boolean,
        onProgress: (percent: Int) -> Unit,
    ): File {
        // Whether there is any sound at all is left to ffmpeg ("matches no streams"):
        // the platform's retriever leaves HAS_AUDIO unset for some containers it only
        // half reads, and a wrong "no sound" would be worse than a slower one.
        val probe = probe(context, job.source)
        stopIf(isStopped)

        // ffmpeg is a separate process and cannot be handed a content uri. Read the file
        // where it lies when this app may (its own files, by path, from Android 11), and
        // copy it in otherwise.
        val direct = readablePath(context, job.source)
        val copyBytes = if (direct == null) probe.sizeBytes else 0L
        val needed = AudioExtraction.bytesNeeded(probe.durationMs, copyBytes)
        val storage = context.getSystemService(StorageManager::class.java)
        val hasRoom = hasRoom(
            needed,
            allocate = { bytes -> storage.allocateBytes(storage.getUuidForPath(job.workDir), bytes) },
            // Only where allocateBytes cannot be asked (see hasRoom).
            usable = { @SuppressLint("UsableSpace") job.workDir.usableSpace },
        )
        if (!hasRoom) throw AudioExtractionException(Failure.NO_SPACE, "$needed bytes needed")
        val input = direct ?: copyIn(context, job.source, job.workDir, isStopped)
        stopIf(isStopped)

        val ffmpeg = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so").absolutePath

        // Optional, like every enhancement here: no cover is still an MP3. The platform
        // cannot decode every codec (the emulator has no AV1 decoder, so YouTube's AV1
        // streams gave it no frame); ffmpeg can, so it takes the frame when that fails.
        val cover = runCatching {
            probe.picture?.let { writeCover(it, job.workDir) }
                ?: ffmpegFrame(context, ffmpeg, input, probe.durationMs, job, isStopped)
        }.onFailure { Log.w(TAG, "no cover for ${job.processId}: ${it.message}") }.getOrNull()
        stopIf(isStopped)

        val output = File(job.workDir, AudioExtraction.fileName(job.title))
        // Written under a scratch name ([DownloadService]'s INTERMEDIATE_EXTENSIONS skips
        // `.part`) and renamed only once ffmpeg is done, so a half-written MP3 is never the
        // file anything picks up.
        val part = File(job.workDir, output.name + ".part")
        val command = AudioExtraction.command(
            ffmpeg = ffmpeg,
            input = input.absolutePath,
            cover = cover?.absolutePath,
            output = part.absolutePath,
            title = job.title,
        )
        run(context, command, job.processId, probe.durationMs, isStopped, onProgress)
        return moveIntoPlace(part, output)
    }

    /**
     * The finished MP3 under its real name. ffmpeg exiting 0 is not taken on trust: a
     * scratch file that is missing or empty is a failure, not an empty track.
     */
    @VisibleForTesting
    internal fun moveIntoPlace(part: File, output: File): File {
        if (!part.isFile || part.length() == 0L) {
            throw AudioExtractionException(Failure.FAILED, "ffmpeg wrote no audio")
        }
        if (!part.renameTo(output)) {
            throw AudioExtractionException(Failure.FAILED, "could not rename the finished file")
        }
        return output
    }

    /**
     * Whether [needed] bytes can be written. `allocateBytes` asks the system to clear other
     * apps' cache until there is that much and fails when it cannot, which is a real
     * answer; merely counting what could be cleared (`getAllocatableBytes`) promised room
     * that might never be freed. Where it cannot be asked at all, the plain free space
     * decides.
     */
    @VisibleForTesting
    internal fun hasRoom(needed: Long, allocate: (Long) -> Unit, usable: () -> Long): Boolean =
        try {
            allocate(needed)
            true
        } catch (e: IOException) {
            false
        } catch (e: RuntimeException) {
            usable() >= needed
        }

    /** A frame of the video as `cover.jpg`, taken by ffmpeg; null when none came out. */
    private fun ffmpegFrame(
        context: Context,
        ffmpeg: String,
        input: File,
        durationMs: Long,
        job: ExtractionJob,
        isStopped: () -> Boolean,
    ): File? {
        val cover = File(job.workDir, "cover.jpg")
        val command = AudioExtraction.coverCommand(ffmpeg, input.absolutePath, cover.absolutePath, durationMs)
        run(context, command, job.processId, 0L, isStopped) {}
        return cover.takeIf { it.isFile && it.length() > 0 }
    }

    private fun stopIf(isStopped: () -> Boolean) {
        if (isStopped()) throw AudioExtractionException(Failure.STOPPED)
    }

    private fun run(
        context: Context,
        command: List<String>,
        processId: String,
        durationMs: Long,
        isStopped: () -> Boolean,
        onProgress: (Int) -> Unit,
    ) {
        val packages = File(context.noBackupFilesDir, "youtubedl-android/packages")
        val builder = ProcessBuilder(command).apply {
            environment()["LD_LIBRARY_PATH"] = listOf("python", "ffmpeg")
                .joinToString(":") { File(packages, "$it/usr/lib").absolutePath }
            environment()["TMPDIR"] = context.cacheDir.absolutePath
        }
        val process = try {
            builder.start()
        } catch (e: IOException) {
            throw AudioExtractionException(Failure.FAILED, e.message, e)
        }
        running[processId] = process
        val stderr = StringBuilder()
        try {
            // A stop that landed between the last check and the start finds no process
            // to kill, so look once more now that there is one.
            if (isStopped()) kill(process)
            val errors = Thread {
                runCatching {
                    process.errorStream.bufferedReader().forEachLine { line ->
                        synchronized(stderr) {
                            stderr.appendLine(line)
                            if (stderr.length > STDERR_KEEP) stderr.delete(0, stderr.length - STDERR_KEEP)
                        }
                    }
                }
            }.apply { start() }
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    AudioExtraction.progressPercent(line, durationMs)?.let(onProgress)
                }
            }
            val exit = process.waitFor()
            errors.join(2_000)
            val text = synchronized(stderr) { stderr.toString() }
            if (isStopped()) throw AudioExtractionException(Failure.STOPPED)
            if (exit != 0) {
                // The log keeps the line as it is; the row (and so a problem report) gets
                // it with the app's own file paths taken out.
                Log.w(TAG, "ffmpeg exited $exit: ${AudioExtraction.lastLine(text)}")
                throw AudioExtractionException(AudioExtraction.classify(text), AudioExtraction.clue(text))
            }
        } finally {
            running.remove(processId, process)
            kill(process)
        }
    }

    // ---- the source ----

    /**
     * What a refusal to read the video means. From Android 10 it is a gallery entry this
     * install no longer owns (after a reinstall), so the video is as good as gone and
     * downloading it again is the answer. Before that it is a missing storage permission,
     * which the service asks for before it gets here; saying "moved or deleted" would send
     * the user after the wrong fix, so it stays a plain failure with its own words.
     */
    @VisibleForTesting
    internal fun refusedRead(sdk: Int): Failure =
        if (sdk >= Build.VERSION_CODES.Q) Failure.SOURCE_MISSING else Failure.FAILED

    private class Probe(
        val durationMs: Long,
        val sizeBytes: Long,
        val picture: Bitmap?,
    )

    /**
     * Opens the source once to prove it is still there, and asks the platform what it
     * holds. A file that was deleted, or that this install may no longer read (after a
     * reinstall the gallery entry belongs to nobody), is [Failure.SOURCE_MISSING]. The
     * length (for progress and the space check) and the cover come from here; a file the
     * retriever cannot read just goes without them.
     */
    private fun probe(context: Context, source: Uri): Probe {
        val descriptor = try {
            context.contentResolver.openFileDescriptor(source, "r")
        } catch (e: FileNotFoundException) {
            throw AudioExtractionException(Failure.SOURCE_MISSING, e.message, e)
        } catch (e: SecurityException) {
            throw AudioExtractionException(refusedRead(Build.VERSION.SDK_INT), e.message, e)
        } catch (e: IllegalArgumentException) {
            throw AudioExtractionException(Failure.SOURCE_MISSING, e.message, e)
        } ?: throw AudioExtractionException(Failure.SOURCE_MISSING)

        return descriptor.use { fd ->
            val size = fd.statSize
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(fd.fileDescriptor)
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 0L
                Probe(duration, size, picture(retriever, duration))
            } catch (e: RuntimeException) {
                Log.w(TAG, "could not probe $source", e)
                Probe(0L, size, null)
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    /**
     * The cover: the file's own embedded picture when it has one, otherwise a frame a
     * tenth of the way in (the opening frame is often black). Video downloads carry no
     * thumbnail of their own (only audio gets `--embed-thumbnail`), so the frame is
     * what usually comes out.
     */
    private fun picture(retriever: MediaMetadataRetriever, durationMs: Long): Bitmap? = runCatching {
        retriever.embeddedPicture?.let { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
            ?: retriever.getFrameAtTime(durationMs * 1000 / 10, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
    }.getOrNull()

    private fun writeCover(picture: Bitmap, workDir: File): File {
        val scale = AudioExtraction.COVER_MAX_PX.toFloat() / maxOf(picture.width, picture.height)
        val sized = if (scale < 1f) {
            picture.scale((picture.width * scale).toInt(), (picture.height * scale).toInt())
        } else {
            picture
        }
        return File(workDir, "cover.jpg").apply {
            outputStream().use { sized.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        }
    }

    /** The source's own path, when this process (and so ffmpeg, the same user) can read it. */
    private fun readablePath(context: Context, source: Uri): File? = runCatching {
        val path = when (source.scheme) {
            ContentResolver.SCHEME_FILE -> source.path
            ContentResolver.SCHEME_CONTENT -> if (source.authority == MediaStore.AUTHORITY) {
                @Suppress("DEPRECATION") // still filled in, and the only way to a path
                context.contentResolver.query(source, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
            } else {
                null
            }
            else -> null
        } ?: return null
        File(path).takeIf { file -> file.isFile && FileInputStream(file).use { it.read() } >= 0 }
    }.getOrNull()

    /** Copies the source into the work directory, for ffmpeg to read by path. */
    private fun copyIn(context: Context, source: Uri, workDir: File, isStopped: () -> Boolean): File {
        val target = File(workDir, "source.${extensionOf(context, source)}")
        try {
            val input = context.contentResolver.openInputStream(source)
                ?: throw AudioExtractionException(Failure.SOURCE_MISSING)
            input.use { from ->
                target.outputStream().use { to ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        val read = from.read(buffer)
                        if (read < 0) break
                        to.write(buffer, 0, read)
                        stopIf(isStopped)
                    }
                }
            }
        } catch (e: FileNotFoundException) {
            throw AudioExtractionException(Failure.SOURCE_MISSING, e.message, e)
        } catch (e: SecurityException) {
            throw AudioExtractionException(Failure.SOURCE_MISSING, e.message, e)
        } catch (e: IOException) {
            val full = e.message?.contains("No space left on device", ignoreCase = true) == true ||
                e.message?.contains("ENOSPC") == true
            throw AudioExtractionException(if (full) Failure.NO_SPACE else Failure.FAILED, e.message, e)
        }
        return target
    }

    /** A name ffmpeg can guess from; it reads the container itself either way. */
    private fun extensionOf(context: Context, source: Uri): String {
        val name = runCatching {
            context.contentResolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        return name?.substringAfterLast('.', "")?.lowercase()
            ?.takeIf { it.isNotEmpty() && it.length <= 5 && it.all(Char::isLetterOrDigit) }
            ?: "mp4"
    }
}
