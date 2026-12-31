package com.abdullah.snapgrab.update

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class ApkInstallerTest {
    private val bytes = "verified artifact".encodeToByteArray()
    private val manifest = UpdateManifest(
        versionCode = 2,
        versionName = "2",
        abi = "arm64-v8a",
        apkUrl = "https://updates.test/app.apk",
        notes = "",
        sha256 = sha256(bytes),
        sizeBytes = bytes.size.toLong(),
    )

    private val arm64Bytes = "arm64 build".encodeToByteArray()
    private val v7Bytes = "armeabi-v7a build".encodeToByteArray()
    private val perAbiRelease = ReleaseManifest(
        versionCode = 2,
        versionName = "2",
        notes = "",
        apks = mapOf(
            "arm64-v8a" to artifact("https://updates.test/arm64.apk", arm64Bytes),
            "armeabi-v7a" to artifact("https://updates.test/v7.apk", v7Bytes),
        ),
    )

    /** What the legacy single-`apkUrl` manifest parses into. */
    private val legacyRelease = perAbiRelease.copy(
        apks = mapOf(UpdateChecker.LEGACY_ABI to artifact("https://updates.test/app.apk", arm64Bytes)),
    )

    @Test fun `rejects checksum mismatch and deletes artifact`() = assertInvalidArtifact(
        manifest.copy(sha256 = "0".repeat(64)), ByteArrayInputStream(bytes), bytes.size.toLong()
    )

    @Test fun `rejects incorrect size and deletes artifact`() = assertInvalidArtifact(
        manifest.copy(sizeBytes = bytes.size + 1L), ByteArrayInputStream(bytes), bytes.size.toLong()
    )

    @Test fun `deletes partial artifact after interrupted download`() = assertInvalidArtifact(
        manifest, object : InputStream() {
            private var read = false
            override fun read(): Int = if (read) throw IOException("interrupted") else {
                read = true
                bytes.first().toInt()
            }
        }, -1L
    )

    @Test fun `writes a completely verified artifact`() {
        val target = Files.createTempFile("snapgrab-update", ".apk").toFile()
        ApkInstaller.verifyAndWrite(target, manifest, bytes.size.toLong(), ByteArrayInputStream(bytes)) {}
        assertTrue(target.exists())
        target.delete()
    }

    @Test fun `per-ABI release installs the artifact for the device's ABI`() {
        val v7 = UpdateChecker.resolve(perAbiRelease, listOf("armeabi-v7a", "armeabi"))!!
        assertEquals("https://updates.test/v7.apk", v7.apkUrl)
        val target = Files.createTempFile("snapgrab-update", ".apk").toFile()
        ApkInstaller.verifyAndWrite(target, v7, v7Bytes.size.toLong(), ByteArrayInputStream(v7Bytes)) {}
        assertTrue(target.exists())
        target.delete()

        // The arm64 build is not what a v7 device was told to expect.
        assertInvalidArtifact(v7, ByteArrayInputStream(arm64Bytes), arm64Bytes.size.toLong())
    }

    @Test fun `legacy release is installable on arm64 only`() {
        val arm64 = UpdateChecker.resolve(legacyRelease, listOf("arm64-v8a", "armeabi-v7a"))!!
        val target = Files.createTempFile("snapgrab-update", ".apk").toFile()
        ApkInstaller.verifyAndWrite(target, arm64, arm64Bytes.size.toLong(), ByteArrayInputStream(arm64Bytes)) {}
        assertTrue(target.exists())
        target.delete()

        assertNull(UpdateChecker.resolve(legacyRelease, listOf("armeabi-v7a", "armeabi")))
    }

    @Test fun `nothing is offered for download when no ABI matches`() {
        assertNull(UpdateChecker.resolve(perAbiRelease, listOf("x86_64", "x86")))
    }

    @Test fun `refuses an artifact whose published checksum is not a SHA-256`() = assertInvalidArtifact(
        manifest.copy(sha256 = ""), ByteArrayInputStream(bytes), bytes.size.toLong()
    )

    @Test fun `stops reading a server that sends more than the published size`() {
        var served = 0L
        val endless = object : InputStream() {
            override fun read(): Int = 0.also { served++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = len.also { served += it }
        }
        assertInvalidArtifact(manifest, endless, -1L)
        assertTrue("read $served bytes", served <= bytes.size + 64 * 1024)
    }

    private val installed = ApkIdentity("com.abdullah.snapgrab", 4, setOf(KEY))
    private val update = installed.copy(versionCode = 5)

    @Test fun `an update of this app signed with its key is kept`() {
        val apk = tempApk()
        ApkInstaller.requireSameApp(apk, update, installed)
        assertTrue(apk.exists())
        apk.delete()
    }

    @Test fun `a key rotated from this app's key is accepted`() {
        val apk = tempApk()
        ApkInstaller.requireSameApp(apk, update.copy(signers = setOf(NEW_KEY), lineage = setOf(KEY, NEW_KEY)), installed)
        assertTrue(apk.exists())
        apk.delete()
    }

    @Test fun `an APK for another app is refused and deleted`() =
        assertNotThisApp(update.copy(packageName = "com.example.other"))

    @Test fun `an APK signed with another key is refused and deleted`() =
        assertNotThisApp(update.copy(signers = setOf(OTHER_KEY), lineage = setOf(OTHER_KEY)))

    @Test fun `the same or an older version is refused and deleted`() {
        assertNotThisApp(update.copy(versionCode = 4))
        assertNotThisApp(update.copy(versionCode = 3))
    }

    @Test fun `unreadable signatures on either side refuse`() {
        assertNotThisApp(null)
        assertNotThisApp(update, installed = null)
        assertNotThisApp(update, installed = installed.copy(signers = emptySet(), lineage = emptySet()))
    }

    /** Android wants exactly the same set of several signers; one more is not "the same key". */
    @Test fun `several signers must match exactly`() {
        val both = installed.copy(signers = setOf(KEY, NEW_KEY), lineage = setOf(KEY, NEW_KEY))
        val apk = tempApk()
        ApkInstaller.requireSameApp(apk, both.copy(versionCode = 5), both)
        assertTrue(apk.exists())
        apk.delete()

        val extra = setOf(KEY, NEW_KEY, OTHER_KEY)
        assertNotThisApp(both.copy(versionCode = 5, signers = extra, lineage = extra), installed = both)
        assertNotThisApp(update.copy(signers = setOf(KEY, OTHER_KEY), lineage = setOf(KEY, OTHER_KEY)))
        assertNotThisApp(update, installed = both)
    }

    /** `signatures` and `signingInfo` name different certificates once a key has rotated. */
    @Test fun `signatures read two different ways are never compared`() =
        assertNotThisApp(update.copy(source = SignerSource.Signatures))

    @Test fun `both sides read by signatures are compared`() {
        val legacy = installed.copy(source = SignerSource.Signatures)
        val apk = tempApk()
        ApkInstaller.requireSameApp(apk, legacy.copy(versionCode = 5), legacy)
        assertTrue(apk.exists())
        apk.delete()
    }

    private fun assertNotThisApp(candidate: ApkIdentity?, installed: ApkIdentity? = this.installed) {
        val apk = tempApk()
        assertThrows(IllegalArgumentException::class.java) {
            ApkInstaller.requireSameApp(apk, candidate, installed)
        }
        assertFalse(apk.exists())
    }

    private fun tempApk() = Files.createTempFile("snapgrab-update", ".apk").toFile().apply { writeBytes(bytes) }

    private fun assertInvalidArtifact(manifest: UpdateManifest, input: InputStream, contentLength: Long) {
        val target = Files.createTempFile("snapgrab-update", ".apk").toFile()
        assertThrows(Exception::class.java) {
            ApkInstaller.verifyAndWrite(target, manifest, contentLength, input) {}
        }
        assertFalse(target.exists())
    }

    private fun artifact(url: String, content: ByteArray) =
        ApkArtifact(url = url, sha256 = sha256(content), sizeBytes = content.size.toLong())

    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value).joinToString("") { "%02x".format(it) }

    private companion object {
        val KEY = "a".repeat(64)
        val NEW_KEY = "b".repeat(64)
        val OTHER_KEY = "c".repeat(64)
    }
}
