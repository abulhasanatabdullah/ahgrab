package com.abdullah.snapgrab.core

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Clears what versions up to 0.2.1 left behind of aria2c, which the app no longer carries.
 *
 * Those builds called `Aria2c.init`, which unzips the package into
 * `no_backup/youtubedl-android/packages/aria2c` and records the zip's size under
 * `aria2cLibVersion` in the library's `youtubedl-android` preferences. The APK update
 * removes the native libraries, but nothing removes the unpacked copy, so it would sit in
 * app storage forever. See README, "Why downloads are not multi-connection".
 *
 * Runs on every start, and costs one `exists()` once the directory is gone. Never throws:
 * a leftover that cannot be deleted only wastes space, so it is logged and tried again on
 * the next start.
 */
internal object LegacyAria2c {

    private const val TAG = "LegacyAria2c"

    /** The library's own names; see `com.yausername.aria2c.Aria2c` in 0.18.1. */
    private const val LIBRARY_DIR = "youtubedl-android"
    private const val PACKAGES_DIR = "packages"
    private const val ARIA2C_DIR = "aria2c"
    internal const val PREFS_NAME = "youtubedl-android"
    internal const val VERSION_KEY = "aria2cLibVersion"

    fun removeLeftovers(context: Context) {
        val app = context.applicationContext
        removeLeftovers(
            noBackupDir = app.noBackupFilesDir,
            prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        )
    }

    /** Where the old builds unpacked aria2c. */
    internal fun packageDir(noBackupDir: File) =
        File(File(File(noBackupDir, LIBRARY_DIR), PACKAGES_DIR), ARIA2C_DIR)

    /**
     * Deletes the unpacked package, then the version record. Returns true when nothing is
     * left. The record goes only once the files are gone, so a failed attempt stays
     * visible for the next one.
     */
    internal fun removeLeftovers(
        noBackupDir: File,
        prefs: SharedPreferences,
        deleteTree: (Path) -> Unit = ::deleteTree,
    ): Boolean = try {
        val dir = packageDir(noBackupDir)
        if (dir.exists() || Files.isSymbolicLink(dir.toPath())) {
            deleteTree(dir.toPath())
            Log.i(TAG, "removed the unpacked aria2c left by an earlier version")
        }
        if (prefs.contains(VERSION_KEY)) prefs.edit { remove(VERSION_KEY) }
        true
    } catch (e: Exception) {
        // IOException from the walk, SecurityException from a locked-down file system.
        Log.w(TAG, "could not remove the old aria2c files; will try again next start", e)
        false
    }

    /**
     * Deletes [root] and everything under it without following symbolic links: the
     * package holds links (`ZipUtils` recreates them with `Os.symlink`), and a link must
     * go as a link, never by emptying whatever it points at.
     */
    private fun deleteTree(root: Path) {
        Files.walkFileTree(
            root,
            object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(dir)
                    return FileVisitResult.CONTINUE
                }
            },
        )
    }
}
