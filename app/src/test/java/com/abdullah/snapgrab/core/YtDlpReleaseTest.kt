package com.abdullah.snapgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** `parse` reads org.json, which is a throwing stub under plain JUnit. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YtDlpReleaseTest {

    private val root = "https://github.com/yt-dlp/yt-dlp/releases/download"

    private fun releaseJson(tag: String, urlFor: (String) -> String = { "$root/$tag/$it" }) =
        """
        {"tag_name": "$tag", "name": "yt-dlp $tag", "assets": [
          {"name": "yt-dlp", "browser_download_url": "${urlFor("yt-dlp")}"},
          {"name": "yt-dlp.exe", "browser_download_url": "${urlFor("yt-dlp.exe")}"},
          {"name": "SHA2-256SUMS", "browser_download_url": "${urlFor("SHA2-256SUMS")}"},
          {"name": "SHA2-256SUMS.sig", "browser_download_url": "${urlFor("SHA2-256SUMS.sig")}"}
        ]}
        """.trimIndent()

    @Test
    fun `the latest release names its binary, checksums and signature`() {
        val release = YtDlpRelease.parse(releaseJson("2026.10.26"))
        assertEquals("2026.10.26", release.version)
        assertEquals("$root/2026.10.26/yt-dlp", release.binaryUrl)
        assertEquals("$root/2026.10.26/SHA2-256SUMS", release.checksumsUrl)
        assertEquals("$root/2026.10.26/SHA2-256SUMS.sig", release.signatureUrl)
    }

    /** The JSON only says which release is current; it may not redirect the download. */
    @Test
    fun `an asset hosted anywhere but the release itself is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            YtDlpRelease.parse(releaseJson("2026.10.26") { "https://evil.test/$it" })
        }
        assertThrows(IllegalArgumentException::class.java) {
            YtDlpRelease.parse(releaseJson("2026.10.26") { "$root/2025.01.01/$it" })
        }
    }

    @Test
    fun `a tag that is not a release date is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            YtDlpRelease.parse(releaseJson("../../etc"))
        }
    }

    @Test
    fun `the binary checksum is read from the real signed file`() {
        val checksums = javaClass.getResourceAsStream("/ytdlp/2026.10.26/SHA2-256SUMS")!!
            .use { it.readBytes().decodeToString() }
        assertEquals(
            "e51e69e89489f199530f13d32a4342da3ddb2cf34842f364603a066db05afbf3",
            YtDlpRelease.checksumFor(checksums),
        )
    }

    @Test
    fun `only the exact file name matches`() {
        val checksums = """
            ${"1".repeat(64)}  yt-dlp.tar.gz
            ${"2".repeat(64)}  yt-dlp_linux
        """.trimIndent()
        assertNull(YtDlpRelease.checksumFor(checksums))
    }

    @Test
    fun `versions compare as dates with an optional hotfix counter`() {
        assertTrue(YtDlpRelease.isNewer("2026.10.26", "2025.11.12"))
        assertTrue(YtDlpRelease.isNewer("2026.10.26.1", "2026.10.26"))
        assertTrue(YtDlpRelease.isNewer("2026.10.26", null))
        assertFalse(YtDlpRelease.isNewer("2026.10.26", "2026.10.26"))
        assertFalse(YtDlpRelease.isNewer("2025.11.12", "2026.10.26"))
        assertFalse(YtDlpRelease.isNewer("latest", "2025.11.12"))
    }

    /** The release binary is a zip with a shebang line glued to the front. */
    @Test
    fun `the version is read out of a zipapp with a shebang prefix`() {
        val zipapp = zipapp("__version__ = '2026.10.26'\nRELEASE_GIT_HEAD = 'abc'\n")
        assertEquals("2026.10.26", YtDlpRelease.readVersion(zipapp.inputStream()))
    }

    @Test
    fun `something that is not a zipapp has no version`() {
        assertNull(YtDlpRelease.readVersion("#!/bin/sh\necho hi\n".byteInputStream()))
        assertNull(YtDlpRelease.readVersion(zipapp(source = null).inputStream()))
    }

    private fun zipapp(source: String?): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("#!/usr/bin/env python3\n".toByteArray())
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("yt_dlp/__init__.py"))
            zip.write("# not this one\n".toByteArray())
            if (source != null) {
                zip.putNextEntry(ZipEntry("yt_dlp/version.py"))
                zip.write(source.toByteArray())
            }
        }
        return out.toByteArray()
    }
}
