package com.abdullah.snapgrab.core

import android.content.Context
import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Clearing the aria2c package that versions up to 0.2.1 unpacked into app storage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LegacyAria2cTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val noBackup: File get() = context.noBackupFilesDir
    private val prefs: SharedPreferences
        get() = context.getSharedPreferences(LegacyAria2c.PREFS_NAME, Context.MODE_PRIVATE)

    private val packages: File get() = File(noBackup, "youtubedl-android/packages")
    private val aria2c: File get() = File(packages, "aria2c")

    @Before
    @After
    fun clean() {
        File(noBackup, "youtubedl-android").deleteRecursively()
        prefs.edit().clear().commit()
    }

    /** What `Aria2c.init` in 0.18.1 leaves: the unpacked package and its version record. */
    private fun leaveOldInstall() {
        File(aria2c, "usr/bin").mkdirs()
        File(aria2c, "usr/bin/aria2c").writeText("binary")
        File(aria2c, "usr/lib").mkdirs()
        File(aria2c, "usr/lib/libssl.so").writeText("lib")
        prefs.edit().putString(LegacyAria2c.VERSION_KEY, "4400000").commit()
    }

    @Test
    fun `the old package and its version record are removed`() {
        leaveOldInstall()

        assertTrue(LegacyAria2c.removeLeftovers(noBackup, prefs))

        assertFalse(aria2c.exists())
        assertFalse(prefs.contains(LegacyAria2c.VERSION_KEY))
        assertEquals(aria2c, LegacyAria2c.packageDir(noBackup))
    }

    @Test
    fun `python, yt-dlp, ffmpeg and the library's other records are left alone`() {
        leaveOldInstall()
        val python = File(packages, "python/usr/bin/python").apply { parentFile!!.mkdirs(); writeText("py") }
        val ffmpeg = File(packages, "ffmpeg/usr/bin/ffmpeg").apply { parentFile!!.mkdirs(); writeText("ff") }
        val ytdlp = File(noBackup, "youtubedl-android/yt-dlp/yt-dlp").apply { parentFile!!.mkdirs(); writeText("yt") }
        prefs.edit().putString("ffmpegLibVersion", "123").putString("pythonLibVersion", "456").commit()

        LegacyAria2c.removeLeftovers(noBackup, prefs)

        assertTrue(python.exists())
        assertTrue(ffmpeg.exists())
        assertTrue(ytdlp.exists())
        assertEquals("123", prefs.getString("ffmpegLibVersion", null))
        assertEquals("456", prefs.getString("pythonLibVersion", null))
    }

    /** The package holds symlinks; removing one must never empty what it points at. */
    @Test
    fun `a link inside the package goes, and what it points at stays`() {
        leaveOldInstall()
        val outside = File(noBackup, "youtubedl-android/packages/python/usr/lib").apply { mkdirs() }
        val kept = File(outside, "libpython.so").apply { writeText("keep me") }
        val link = File(aria2c, "usr/lib/linked").toPath()
        try {
            Files.createSymbolicLink(link, outside.toPath())
        } catch (e: Exception) {
            // Windows without Developer Mode may not let a test make a link.
            assumeTrue("cannot create symlinks here: $e", false)
        }

        assertTrue(LegacyAria2c.removeLeftovers(noBackup, prefs))

        assertFalse(aria2c.exists())
        assertEquals("keep me", kept.readText())
    }

    @Test
    fun `a fresh install has nothing to remove and that is fine`() {
        assertTrue(LegacyAria2c.removeLeftovers(noBackup, prefs))
        // Nothing created on the way, either.
        assertFalse(File(noBackup, "youtubedl-android").exists())
    }

    @Test
    fun `running it again after a clean-up does nothing`() {
        leaveOldInstall()
        LegacyAria2c.removeLeftovers(noBackup, prefs)

        var deletes = 0
        assertTrue(LegacyAria2c.removeLeftovers(noBackup, prefs, deleteTree = { deletes++ }))
        assertEquals(0, deletes)
    }

    @Test
    fun `a delete that fails never throws, and is tried again next start`() {
        leaveOldInstall()

        listOf(IOException("read-only file system"), SecurityException("denied")).forEach { failure ->
            assertFalse(LegacyAria2c.removeLeftovers(noBackup, prefs, deleteTree = { throw failure }))
            // The record stays, so nothing claims the clean-up happened.
            assertTrue(prefs.contains(LegacyAria2c.VERSION_KEY))
        }

        assertTrue(LegacyAria2c.removeLeftovers(noBackup, prefs))
        assertFalse(aria2c.exists())
    }

    @Test
    fun `the context entry point uses the app's own no-backup directory`() {
        leaveOldInstall()

        LegacyAria2c.removeLeftovers(context)

        assertFalse(aria2c.exists())
        assertFalse(prefs.contains(LegacyAria2c.VERSION_KEY))
    }
}
