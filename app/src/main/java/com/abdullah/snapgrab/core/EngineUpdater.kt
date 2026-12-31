package com.abdullah.snapgrab.core

import android.content.Context
import com.abdullah.snapgrab.update.SecureUpdateConnection
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Replaces the bundled yt-dlp with the newest release, but only one that yt-dlp's own
 * maintainers signed.
 *
 * youtubedl-android ships an updater, and SnapGrab no longer uses it: it downloads
 * whatever the GitHub API names and executes it with no signature or checksum check.
 * This one accepts a release only when every link of the chain holds:
 *
 * 1. `SHA2-256SUMS.sig` is a valid signature over `SHA2-256SUMS` by the pinned yt-dlp
 *    signing key ([SIGNING_KEY_FINGERPRINT]), checked with [OpenPgpSignature].
 * 2. The downloaded `yt-dlp` hashes to exactly what that signed file lists.
 * 3. The archive's own `__version__` equals the release tag, and that version is
 *    strictly newer than the one installed — so an old, genuinely signed release cannot
 *    be replayed to roll the engine back.
 *
 * Any failure leaves the installed engine untouched. If yt-dlp ever rotates its key,
 * updates stop (they fail closed) until an app release pins the new one.
 */
object EngineUpdater {

    sealed interface Outcome {
        data class Updated(val version: String) : Outcome
        data class AlreadyCurrent(val version: String?) : Outcome

        /** A yt-dlp process was running; nothing was changed. Try again later. */
        data object Busy : Outcome
    }

    private const val LATEST_RELEASE = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000

    private const val MAX_RELEASE_JSON = 1 shl 20
    private const val MAX_CHECKSUMS = 64 shl 10
    private const val MAX_SIGNATURE = 16 shl 10

    /** The release zipapp is ~3 MB; this only stops a hostile server filling the disk. */
    private const val MAX_BINARY = 64L shl 20

    /**
     * yt-dlp's release signing key ("Simon Sawicki (yt-dlp signing key)", RSA-4096), as
     * published at https://github.com/yt-dlp/yt-dlp/blob/master/public.key. This is the
     * v4 public-key packet body only; the fingerprint below is re-derived from it at
     * runtime, so a damaged constant fails loudly instead of verifying against nothing.
     */
    internal const val SIGNING_KEY_FINGERPRINT = "AC0CBBE6848D6A873464AF4E57CF65933B5A7581"

    private const val SIGNING_KEY_PACKET =
        "BGP78C4BEAD0rF9zjGPAt0thlt5C1ebzccAVX7Nb1v+eqQjk+WEZdTETVCg3WAM5ngArlHdm/fZq" +
            "zUgO+pAYrB60GKeg7ffUDf+S0XFKEZdeRLYeAaqqKhSibValDjvOBOztu3W607HLETQAqA7wTPuI" +
            "t2WqmpL60NIcyr27LxqmgdN3mNvZ2iLO+bP0nKR/C+PgE9H4ytywDa12zMx6PmZCnVOOOu6XZEFm" +
            "dUxxdQ9fFDqd9LcBKY2LDOcSYo1saY0YWiZWHtzVoZu1kOzjnS5Fjq/yBHJLImDH7pNxHm7s/Pna" +
            "urpmQFtDFrukt+2lhDnpKUmGr/I/3IHqH/X+9nPoS4uiqQ5HpblB8BK+4WfpaiEg75LnvuOPfZIP" +
            "KYyXa/0A7QojMwgOrD88ozT+VCkKkkJ+ijXZ7gHNjmcBaUdKK7fDIEOYI63Lyc6QWkGQTigFffSU" +
            "XWHDCO9aXNhP3ejqFWgGMtCUsrbkcJkWuWY7q5ARy/05HbSM3K4DU9eqtnxmiV1WQ8nXuI9JgJQR" +
            "vh5PTkny5LtxqzcmqvWO9TjHBbrs14BPEO9fcXxKL/CFBbzXDSvvAgArdqqlMoncQ/yicTlfL6qz" +
            "J8EKFiqW14QMTdAn6SuuZTodXCTiInwoT7WjjuFPKKdvfH1GP4bnqdzTnzLxCSDIEtfyfPsIX+9G" +
            "I7Jkk/zZjQARAQAB"

    internal val signingKey: OpenPgpSignature by lazy {
        OpenPgpSignature.fromBase64(SIGNING_KEY_PACKET, SIGNING_KEY_FINGERPRINT)
    }

    /** Where youtubedl-android keeps the yt-dlp zipapp it runs (see `YoutubeDL.init`). */
    fun installedEngine(context: Context): File =
        File(
            File(File(context.noBackupFilesDir, YoutubeDL.baseName), YoutubeDL.ytdlpDirName),
            YoutubeDL.ytdlpBin,
        )

    /** The version of the engine on disk right now, read from the file itself. */
    fun installedVersion(context: Context): String? =
        YtDlpRelease.readVersion(installedEngine(context.applicationContext))

    /**
     * One update at a time, process-wide.
     *
     * Two can easily be asked for at once: on a fresh or dormant install the scheduler
     * enqueues the periodic job (whose first run has no delay) and the catch-up job together,
     * with the same constraints, and Settings' Update now adds a third. Run concurrently,
     * they raced on one staging file: one moved it into place while the other was still
     * writing into it, so the engine installed could be a half-written file that was never
     * the one verified — and the loser failed with "yt-dlp.staged -> yt-dlp".
     */
    private val updateLock = Mutex()

    suspend fun update(context: Context): Result<Outcome> = updateLock.withLock { updateLocked(context) }

    private suspend fun updateLocked(context: Context): Result<Outcome> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        EnginePrefs.recordAttempt(app)
        // Unpacks the bundled engine on a first run, so there is always a file to compare
        // against and a directory to stage the new one in.
        YtDlp.ensureReady(app).exceptionOrNull()?.let { return@withContext Result.failure(it) }

        val installed = installedEngine(app)
        var staged: File? = null
        runCatching {
            // Under the lock nothing else stages a file, so anything left over is from a
            // run that was killed part way.
            clearStaleStaging(installed)
            val current = YtDlpRelease.readVersion(installed)

            val release = YtDlpRelease.parse(
                fetch(LATEST_RELEASE, MAX_RELEASE_JSON, "application/vnd.github+json").decodeToString(),
            )
            if (!YtDlpRelease.isNewer(release.version, current)) {
                current?.let { EnginePrefs.recordSuccess(app, it) }
                return@runCatching Outcome.AlreadyCurrent(current)
            }
            // Not worth pulling 3 MB that would only be thrown away.
            if (YtDlp.isEngineBusy()) return@runCatching Outcome.Busy

            val checksums = fetch(release.checksumsUrl, MAX_CHECKSUMS)
            val signature = fetch(release.signatureUrl, MAX_SIGNATURE)
            check(signingKey.verify(checksums, signature)) {
                "yt-dlp checksums are not signed by the pinned key"
            }
            val expected = checkNotNull(YtDlpRelease.checksumFor(checksums.decodeToString())) {
                "signed checksums do not list ${YtDlpRelease.BINARY}"
            }

            // A name of its own per run, so no other writer can ever share this file.
            val file = File.createTempFile("${installed.name}-", STAGED_SUFFIX, installed.parentFile)
                .also { staged = it }
            val actual = download(release.binaryUrl, file)
            check(actual == expected) { "yt-dlp does not match its signed checksum" }
            check(YtDlpRelease.readVersion(file) == release.version) {
                "yt-dlp reports a different version than its release"
            }
            // The checksum above is of the bytes that arrived; what gets installed is the
            // file on disk. They must be the same bytes.
            check(sha256Of(file) == expected) { "staged yt-dlp changed on disk after it was verified" }

            val swapped = YtDlp.whileEngineIdle {
                Files.move(
                    file.toPath(),
                    installed.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
            if (swapped == null) return@runCatching Outcome.Busy

            EnginePrefs.recordSuccess(app, release.version)
            Outcome.Updated(release.version)
        }.also { staged?.delete() }
    }

    private const val STAGED_SUFFIX = ".staged"

    /**
     * Deletes staging files next to [installed]: this build's per-run ones
     * (`yt-dlp-<n>.staged`) and the single shared name older builds used (`yt-dlp.staged`).
     * Only safe while holding [updateLock].
     */
    internal fun clearStaleStaging(installed: File) {
        installed.parentFile?.listFiles()
            ?.filter { it.isFile && it.name.startsWith(installed.name) && it.name.endsWith(STAGED_SUFFIX) }
            ?.forEach { it.delete() }
    }

    /** Lower-case hex SHA-256 of a file's contents. */
    internal fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * A failure as the log should show it: the exception's type and its whole reason.
     *
     * The reason used to be lost: file errors read "<path> -> <path>: <reason>", the two
     * app-private paths alone ran past the redactor's length cap, and the reason after them
     * never reached the log. Directory parts of absolute paths are dropped (they say nothing
     * the file name does not); URLs are left for the redactor, which hides them.
     */
    internal fun describeFailure(error: Throwable): String {
        val message = error.message.orEmpty().replace(ABSOLUTE_DIRS, "")
        val cause = error.cause?.let { " (caused by ${it.javaClass.simpleName})" }.orEmpty()
        return "${error.javaClass.simpleName}: ${SensitiveDataRedactor.redact(message)}$cause"
    }

    /** The directory part of an absolute path that does not belong to a URL. */
    private val ABSOLUTE_DIRS = Regex("""(?<![:/\w])(/[^\s/]+)+/""")

    private fun open(url: String, accept: String?) =
        SecureUpdateConnection.openFollowingHttpsRedirects(
            initialUrl = URL(url),
            connectTimeoutMs = CONNECT_TIMEOUT_MS,
            readTimeoutMs = READ_TIMEOUT_MS,
            requestHeaders = accept?.let { mapOf("Accept" to it) }.orEmpty(),
        )

    private fun fetch(url: String, maxBytes: Int, accept: String? = null): ByteArray {
        val connection = open(url, accept)
        try {
            return connection.inputStream.use { readCapped(it, maxBytes) }
        } finally {
            connection.disconnect()
        }
    }

    /** Streams [url] into [target], returning the lower-case SHA-256 of what was written. */
    private fun download(url: String, target: File): String {
        val connection = open(url, accept = null)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        written += read
                        check(written <= MAX_BINARY) { "yt-dlp download is implausibly large" }
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                    }
                    output.fd.sync()
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        } finally {
            connection.disconnect()
        }
    }

    internal fun readCapped(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            check(out.size() + read <= maxBytes) { "response is larger than expected" }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
