package com.abdullah.snapgrab.update

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URL
import java.io.InputStream
import java.security.MessageDigest

/**
 * Downloads a published APK and hands it to the system package installer.
 *
 * Three protections matter here, because this bypasses a store:
 *
 * - The manifest's SHA-256 is verified before the file is offered for install, so a
 *   truncated or tampered download is discarded rather than run.
 * - The APK itself must be this app: same package name, a newer version code, and signed
 *   by the key the installed app is signed with ([requireSameApp]). The manifest and the
 *   APK come from the same place, so the checksum alone says only that the file arrived
 *   as published. Whoever could change what is published could also publish an APK with
 *   another package name, which Android would offer to install as a *new* app, behind
 *   a prompt the user opened by tapping "update SnapGrab".
 * - Android itself refuses to install an APK signed with a different key over an
 *   existing app. That remains the final guarantee for an APK that is this app.
 */
object ApkInstaller {

    private const val TIMEOUT_MS = 20_000
    private const val DIR = "updates"

    /** Android 8+ requires per-app permission to install other packages. */
    fun canInstall(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    fun installPermissionIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        )

    /**
     * Streams the APK to app-private cache, verifying the digest as it goes.
     * [onProgress] receives 0..100, or -1 when the total size is unknown.
     */
    suspend fun download(
        context: Context,
        manifest: UpdateManifest,
        onProgress: (Int) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val target = File(updatesDir(context), "snapgrab-${manifest.versionCode}.apk")
            target.delete()
            val connection = SecureUpdateConnection.openFollowingHttpsRedirects(
                initialUrl = URL(manifest.apkUrl),
                connectTimeoutMs = TIMEOUT_MS,
                readTimeoutMs = TIMEOUT_MS,
            )

            try {
                verifyAndWrite(
                    target = target,
                    manifest = manifest,
                    contentLength = connection.contentLengthLong,
                    input = connection.inputStream,
                    onProgress = onProgress,
                )
            } finally {
                connection.disconnect()
            }
            val candidate = archiveIdentity(context, target)
            // Both sides from the same source: an archive read without `signingInfo` is
            // compared with the installed app's `signatures`, never with its signingInfo.
            val installed = installedIdentity(context, useSigningInfo = candidate?.source != SignerSource.Signatures)
            requireSameApp(target, candidate, installed)
            target
        }.onFailure { updatesDir(context).listFiles()?.forEach { it.delete() } }
    }

    /**
     * Keeps [apk] only if it is an update of the installed app: the same package, a
     * higher version code, and signed by a key the installed app is signed with now.
     * Anything else (another app, an older or equal build, another key, a file that is
     * not an APK at all) is deleted and refused before the installer is ever opened.
     * Unreadable signatures on either side refuse too: this fails closed.
     *
     * One signer may have rotated: the installed key must then be in the candidate's
     * lineage. Several signers never rotate, and Android wants exactly the same set, so
     * a candidate that adds a signer (or drops one) is refused here as well.
     */
    internal fun requireSameApp(apk: File, candidate: ApkIdentity?, installed: ApkIdentity?) {
        try {
            requireNotNull(installed) { "Cannot read this app's own signature" }
            requireNotNull(candidate) { "Downloaded update is not a readable APK" }
            require(candidate.packageName == installed.packageName) { "Downloaded update is a different app" }
            require(candidate.versionCode > installed.versionCode) {
                "Downloaded update is not newer than this version"
            }
            require(candidate.source == installed.source) { "Signatures were read in two different ways" }
            val sameKey = when {
                installed.signers.isEmpty() -> false
                installed.signers.size > 1 || candidate.signers.size > 1 -> candidate.signers == installed.signers
                else -> candidate.lineage.containsAll(installed.signers)
            }
            require(sameKey) { "Downloaded update is not signed with this app's key" }
        } catch (failure: Throwable) {
            apk.delete()
            throw failure
        }
    }

    private fun archiveIdentity(context: Context, apk: File): ApkIdentity? = runCatching {
        // The int overload is the one every supported Android version has.
        @Suppress("DEPRECATION")
        identityOf(context.packageManager.getPackageArchiveInfo(apk.absolutePath, signatureFlags()))
    }.getOrNull()

    private fun installedIdentity(context: Context, useSigningInfo: Boolean): ApkIdentity? = runCatching {
        @Suppress("DEPRECATION")
        identityOf(context.packageManager.getPackageInfo(context.packageName, signatureFlags()), useSigningInfo)
    }.getOrNull()

    /**
     * The same flags for both sides, so the two are compared like for like. Before
     * Android 9 there is no key rotation, and `signatures` is the whole answer. From 9 on
     * `signatures` is asked for as well, for an archive whose `signingInfo` comes back
     * empty: both sides are then compared by `signatures` instead of refusing every update.
     */
    // The signatures read are compared with the installed app's own, never trusted alone.
    @SuppressLint("PackageManagerGetSignatures")
    @Suppress("DEPRECATION")
    private fun signatureFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }

    /**
     * [useSigningInfo] false reads the older `signatures` even where `signingInfo` exists,
     * so the installed app can be read the way an archive without one was.
     */
    @Suppress("DEPRECATION")
    internal fun identityOf(info: PackageInfo?, useSigningInfo: Boolean = true): ApkIdentity? {
        if (info == null) return null
        val versionCode = PackageInfoCompat.getLongVersionCode(info)
        if (useSigningInfo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signing = info.signingInfo
            if (signing != null) {
                val current = signing.apkContentsSigners.orEmpty().map(::certificateDigest).toSet()
                // With one signer, the history is the rotation proof: the past keys it
                // may stand in for. Several signers never rotate.
                val past = if (signing.hasMultipleSigners()) {
                    emptySet()
                } else {
                    signing.signingCertificateHistory.orEmpty().map(::certificateDigest).toSet()
                }
                return ApkIdentity(info.packageName, versionCode, current, current + past, SignerSource.SigningInfo)
            }
        }
        // For a rotated key this is the original certificate, on both sides alike.
        val signers = info.signatures.orEmpty().map(::certificateDigest).toSet()
        return ApkIdentity(info.packageName, versionCode, signers, source = SignerSource.Signatures)
    }

    private fun certificateDigest(signature: Signature): String =
        MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
            .joinToString("") { "%02x".format(it) }

    /** Writes an update only when its declared length and digest both match. */
    internal fun verifyAndWrite(
        target: File,
        manifest: UpdateManifest,
        contentLength: Long,
        input: InputStream,
        onProgress: (Int) -> Unit,
    ) {
        try {
            require(UpdateChecker.isValidSha256(manifest.sha256)) { "Invalid update checksum" }
            require(manifest.sizeBytes > 0) { "Invalid update size" }
            if (contentLength >= 0) require(contentLength == manifest.sizeBytes) {
                "Downloaded file size does not match the published size"
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            var lastReported = -1
            input.use { source ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = source.read(buffer)
                        if (read == -1) break
                        // A server that keeps sending must not be able to fill the disk.
                        require(written + read <= manifest.sizeBytes) {
                            "Downloaded file size does not match the published size"
                        }
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        written += read
                        val percent = ((written * 100) / manifest.sizeBytes).toInt().coerceIn(0, 100)
                        if (percent != lastReported) {
                            lastReported = percent
                            onProgress(percent)
                        }
                    }
                }
            }
            require(written == manifest.sizeBytes) { "Downloaded file size does not match the published size" }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            require(actual.equals(manifest.sha256, ignoreCase = true)) {
                "Downloaded file does not match the published checksum"
            }
        } catch (failure: Throwable) {
            target.delete()
            throw failure
        }
    }

    /** Opens the system installer for a downloaded APK. */
    fun launchInstaller(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    /** Removes stale downloads once an update has been installed or abandoned. */
    fun clearCache(context: Context) {
        runCatching { updatesDir(context).listFiles()?.forEach { it.delete() } }
    }

    private fun updatesDir(context: Context): File =
        File(context.cacheDir, DIR).apply { mkdirs() }
}

/** Who an APK says it is: enough to tell an update of this app from anything else. */
internal data class ApkIdentity(
    val packageName: String,
    val versionCode: Long,
    /** SHA-256 of each certificate the APK is signed with now. */
    val signers: Set<String>,
    /** [signers] plus every past certificate a key rotation lets it stand in for. */
    val lineage: Set<String> = signers,
    /** Where the certificates were read from; only identities read alike are compared. */
    val source: SignerSource = SignerSource.SigningInfo,
)

/** `PackageInfo.signingInfo` (Android 9+, knows key rotation) or the older `signatures`. */
internal enum class SignerSource { SigningInfo, Signatures }
