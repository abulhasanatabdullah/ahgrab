package com.abdullah.snapgrab.update

import android.os.Build
import android.util.Log
import com.abdullah.snapgrab.BuildConfig
import com.abdullah.snapgrab.core.EngineUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL

/**
 * The build this device should install, resolved from the manifest for one ABI.
 */
data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    /** The ABI [apkUrl] was built for, chosen from the device's supported ABIs. */
    val abi: String,
    val apkUrl: String,
    val notes: String,
    /** Exact lower-case hexadecimal SHA-256 of the APK. */
    val sha256: String,
    val sizeBytes: Long,
)

/** One per-ABI APK listed in the manifest. */
data class ApkArtifact(
    val url: String,
    /** Exact lower-case hexadecimal SHA-256 of the APK. */
    val sha256: String,
    val sizeBytes: Long,
)

/**
 * A published release as the manifest describes it: one version, one APK per ABI.
 * The app is built with ABI splits and no universal APK, so an APK for the wrong ABI
 * downloads fine and then fails to install with `INSTALL_FAILED_NO_MATCHING_ABIS`.
 */
data class ReleaseManifest(
    val versionCode: Int,
    val versionName: String,
    val notes: String,
    /** Keyed by ABI name as Android reports it, e.g. `arm64-v8a`. */
    val apks: Map<String, ApkArtifact>,
)

/**
 * Checks whether a newer APK has been published.
 *
 * SnapGrab cannot ship on Google Play (its policy bans YouTube downloaders), so there
 * is no store to deliver updates. Without this, an install is frozen at whatever
 * version it was sideloaded with.
 */
object UpdateChecker {

    private const val TAG = "UpdateChecker"
    private const val TIMEOUT_MS = 15_000

    /** The manifest is a few hundred bytes; this only stops a hostile server. */
    private const val MAX_MANIFEST_BYTES = 64 shl 10

    /** The ABI a manifest in the old single-`apkUrl` format was always built for. */
    internal const val LEGACY_ABI = "arm64-v8a"

    /**
     * @return the manifest when it describes a build newer than this one that this
     *         device can install, null when already current or when no published APK
     *         matches this device's ABIs, or a failure if the manifest could not be read.
     */
    suspend fun check(): Result<UpdateManifest?> = withContext(Dispatchers.IO) {
        runCatching {
            evaluate(
                json = fetch(BuildConfig.UPDATE_MANIFEST_URL),
                currentVersionCode = BuildConfig.VERSION_CODE,
                supportedAbis = Build.SUPPORTED_ABIS.toList(),
            )
        }
    }

    private fun fetch(url: String): String {
        val connection = SecureUpdateConnection.openFollowingHttpsRedirects(
            initialUrl = URL(url),
            connectTimeoutMs = TIMEOUT_MS,
            readTimeoutMs = TIMEOUT_MS,
            requestHeaders = mapOf("Accept" to "application/json"),
        )

        try {
            return connection.inputStream.use {
                EngineUpdater.readCapped(it, MAX_MANIFEST_BYTES)
            }.decodeToString()
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Reads `versionCode` first and stops there when the build is not newer, so a
     * manifest whose artifact fields are still placeholders does not turn every daily
     * check into a failure. A newer build is validated in full by [parse].
     */
    internal fun evaluate(
        json: String,
        currentVersionCode: Int,
        supportedAbis: List<String>,
    ): UpdateManifest? {
        val root = JSONObject(json)
        if (root.getInt("versionCode") <= currentVersionCode) return null

        val release = parse(root)
        val update = resolve(release, supportedAbis)
        if (update == null) {
            Log.w(
                TAG,
                "update ${release.versionName} has no APK for this device: " +
                    "supported $supportedAbis, published ${release.apks.keys}",
            )
        }
        return update
    }

    fun parse(json: String): ReleaseManifest = parse(JSONObject(json))

    private fun parse(root: JSONObject): ReleaseManifest {
        val apks = root.optJSONObject("apks")?.let { byAbi ->
            byAbi.keys().asSequence().associateWith { abi ->
                parseArtifact(byAbi.getJSONObject(abi))
            }
        } ?: mapOf(LEGACY_ABI to parseArtifact(root, urlKey = "apkUrl"))
        require(apks.isNotEmpty()) { "Update manifest lists no APKs" }

        return ReleaseManifest(
            versionCode = root.getInt("versionCode"),
            versionName = root.optString("versionName", "?"),
            notes = root.optString("notes").trim(),
            apks = apks,
        )
    }

    private fun parseArtifact(entry: JSONObject, urlKey: String = "url"): ApkArtifact {
        val url = entry.getString(urlKey)
        SecureUpdateConnection.requireHttps(URL(url))
        val sha256 = entry.getString("sha256")
        require(isValidSha256(sha256)) { "Update manifest has an invalid SHA-256" }
        val sizeBytes = entry.getLong("sizeBytes")
        require(sizeBytes > 0) { "Update manifest has an invalid artifact size" }
        return ApkArtifact(url = url, sha256 = sha256.lowercase(), sizeBytes = sizeBytes)
    }

    /**
     * Picks the APK for the first of [supportedAbis] (most preferred first, as
     * `Build.SUPPORTED_ABIS` orders them) that [release] publishes, or null if none.
     */
    fun resolve(release: ReleaseManifest, supportedAbis: List<String>): UpdateManifest? {
        val abi = supportedAbis.firstOrNull { it in release.apks } ?: return null
        val apk = release.apks.getValue(abi)
        return UpdateManifest(
            versionCode = release.versionCode,
            versionName = release.versionName,
            abi = abi,
            apkUrl = apk.url,
            notes = release.notes,
            sha256 = apk.sha256,
            sizeBytes = apk.sizeBytes,
        )
    }

    internal fun isValidSha256(value: String): Boolean = SHA_256.matches(value)

    private val SHA_256 = Regex("^[0-9a-fA-F]{64}$")
}
