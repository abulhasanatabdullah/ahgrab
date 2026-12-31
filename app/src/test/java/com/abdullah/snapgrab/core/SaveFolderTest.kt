package com.abdullah.snapgrab.core

import android.content.Context
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The picked save folder: the setting, the grant behind it, and where a finished file
 * goes when the folder works and when it does not. `Uri` and `DocumentsContract` need
 * the Android framework, hence Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SaveFolderTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private val sdTree = Uri.parse("content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AMovies")
    private val phoneTree = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ADownload%2FVideos")
    private val defaultUri = Uri.parse("content://media/external/video/media/7")
    private val inSdTree = "$sdTree/document/1A2B-3C4D%3AMovies%2FClip.mp4"
    private val names = FolderNames(phone = "Phone storage", sdCard = "SD card")

    /** A picked folder whose every answer the test decides, and which counts its writes. */
    private class Folder(
        val permission: Boolean = true,
        val reachable: Boolean = true,
        val writes: Uri? = null,
        val fails: FolderProblem = FolderProblem.WRITE_FAILED,
    ) : FolderAccess {
        var written = 0
        override fun hasPermission(tree: Uri) = permission
        override fun isReachable(tree: Uri) = reachable
        override fun label(tree: Uri) = "SD card › Movies"
        override fun write(tree: Uri): WriteResult {
            written++
            return writes?.let { WriteResult.Written(it) } ?: WriteResult.Failed(fails)
        }
    }

    // ---- the setting and its grant ----

    @Test
    fun `no folder is chosen until one is, and it can be put back to the default`() {
        assertNull(DownloadPrefs.saveFolder(context))
        DownloadPrefs.setSaveFolder(context, sdTree)
        assertEquals(sdTree, DownloadPrefs.saveFolder(context))
        assertEquals(sdTree, SaveFolder.current(context))
        SaveFolder.reset(context)
        assertNull(DownloadPrefs.saveFolder(context))
    }

    @Test
    fun `choosing a folder keeps a write grant to it`() {
        assertTrue(SaveFolder.choose(context, sdTree))
        assertEquals(sdTree, SaveFolder.current(context))
        assertTrue(SaveFolder.hasPermission(context, sdTree))
        assertFalse(SaveFolder.hasPermission(context, phoneTree))
    }

    @Test
    fun `an old folder keeps its grant while saved downloads are in it`() {
        SaveFolder.choose(context, sdTree)
        SaveFolder.choose(context, phoneTree)

        SaveFolder.releaseIfUnused(context, sdTree, listOf(inSdTree))
        assertTrue("files there still need it", SaveFolder.hasPermission(context, sdTree))

        SaveFolder.releaseIfUnused(context, sdTree, listOf(defaultUri.toString()))
        assertFalse(SaveFolder.hasPermission(context, sdTree))
    }

    @Test
    fun `an old folder loses its grant once nothing in the list points into it`() {
        SaveFolder.choose(context, sdTree)
        SaveFolder.choose(context, phoneTree)

        SaveFolder.releaseUnused(context, listOf(inSdTree))
        assertTrue(SaveFolder.hasPermission(context, sdTree))
        assertTrue("the current folder stays", SaveFolder.hasPermission(context, phoneTree))

        SaveFolder.releaseUnused(context, emptyList())
        assertFalse(SaveFolder.hasPermission(context, sdTree))
        assertTrue("the current folder stays", SaveFolder.hasPermission(context, phoneTree))
    }

    @Test
    fun `a folder being saved into keeps its grant even after the setting moved on`() {
        SaveFolder.choose(context, sdTree)
        SaveFolder.reset(context)
        val source = java.io.File.createTempFile("clip", ".mp4").apply { writeText("film") }
        // Robolectric has no provider, so the copy fails; what matters is the release
        // attempted from inside it, as a tap on Use default during Saving would.
        var releasedDuringCopy = true
        val store = object : DocumentStore {
            override fun create(folder: Uri, mimeType: String, name: String): Uri? {
                SaveFolder.releaseIfUnused(context, sdTree, emptyList())
                releasedDuringCopy = !SaveFolder.hasPermission(context, sdTree)
                return null
            }
            override fun openForWrite(document: Uri) = null
            override fun rename(document: Uri, name: String): Uri? = null
            override fun delete(document: Uri) = true
        }
        SaveFolder.holding(sdTree) { FolderWriter.write(store, sdTree, source, "video/mp4", onSdCard = true) }
        assertFalse("released under a running copy", releasedDuringCopy)

        SaveFolder.releaseIfUnused(context, sdTree, emptyList())
        assertFalse("released once the copy is done", SaveFolder.hasPermission(context, sdTree))
    }

    @Test
    fun `the folder a saved file lives in is found from its uri`() {
        assertEquals(sdTree, SaveFolder.treeOf(Uri.parse(inSdTree)))
        assertNull("a gallery entry is in no picked folder", SaveFolder.treeOf(defaultUri))
    }

    @Test
    fun `an SD card is anything on the storage provider but the phone's own volume`() {
        assertTrue(SaveFolder.isOnSdCard(sdTree))
        assertFalse(SaveFolder.isOnSdCard(phoneTree))
        assertFalse(SaveFolder.isOnSdCard(Uri.parse("content://com.example.files/tree/abc123")))
    }

    @Test
    fun `the folder in use is never released`() {
        SaveFolder.choose(context, sdTree)
        SaveFolder.releaseIfUnused(context, sdTree, emptyList())
        assertTrue(SaveFolder.hasPermission(context, sdTree))
    }

    @Test
    fun `a folder is in use while a saved download is inside it`() {
        assertTrue(SaveFolder.isUsedBy(sdTree, listOf(null, defaultUri.toString(), inSdTree)))
        assertFalse(SaveFolder.isUsedBy(sdTree, listOf(null, defaultUri.toString())))
        assertFalse("another folder's files do not count", SaveFolder.isUsedBy(phoneTree, listOf(inSdTree)))
        assertFalse(SaveFolder.isUsedBy(sdTree, emptyList()))
    }

    @Test
    fun `a folder whose name only starts the same is not the same folder`() {
        val sibling = "content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AMovies2/document/1A2B-3C4D%3AMovies2%2FClip.mp4"
        assertFalse(SaveFolder.isUsedBy(sdTree, listOf(sibling)))
    }

    // ---- where a file goes ----

    @Test
    fun `with no folder chosen the file goes to the default folders and the folder is never asked`() {
        val folder = Folder()
        assertEquals(SaveOutcome.Saved(defaultUri, SavedIn.Default), SaveRouter.publish(null, folder) { defaultUri })
        assertEquals(0, folder.written)
    }

    @Test
    fun `a working folder gets the file, named for the user`() {
        val saved = Uri.parse(inSdTree)
        var defaultUsed = false
        val published = SaveRouter.publish(sdTree, Folder(writes = saved)) {
            defaultUsed = true
            defaultUri
        }
        assertEquals(SaveOutcome.Saved(saved, SavedIn.Chosen("SD card › Movies")), published)
        assertFalse("nothing is saved twice", defaultUsed)
    }

    @Test
    fun `a lost grant falls back to the default folders without trying to write`() {
        val folder = Folder(permission = false, writes = Uri.parse(inSdTree))
        assertEquals(
            SaveOutcome.Saved(defaultUri, SavedIn.DefaultInstead("SD card › Movies", FolderProblem.PERMISSION_LOST)),
            SaveRouter.publish(sdTree, folder) { defaultUri },
        )
        assertEquals(0, folder.written)
    }

    @Test
    fun `a removed SD card or deleted folder falls back to the default folders`() {
        val folder = Folder(reachable = false, writes = Uri.parse(inSdTree))
        assertEquals(
            SaveOutcome.Saved(defaultUri, SavedIn.DefaultInstead("SD card › Movies", FolderProblem.UNREACHABLE)),
            SaveRouter.publish(sdTree, folder) { defaultUri },
        )
        assertEquals(0, folder.written)
    }

    @Test
    fun `a write that fails partway falls back to the default folders`() {
        val folder = Folder(writes = null)
        assertEquals(
            SaveOutcome.Saved(defaultUri, SavedIn.DefaultInstead("SD card › Movies", FolderProblem.WRITE_FAILED)),
            SaveRouter.publish(sdTree, folder) { defaultUri },
        )
        assertEquals(1, folder.written)
    }

    @Test
    fun `when the default folders fail too nothing is saved, so the download is kept for Retry`() {
        assertEquals(
            SaveOutcome.NotSaved("SD card › Movies", FolderProblem.UNREACHABLE),
            SaveRouter.publish(sdTree, Folder(reachable = false)) { null },
        )
        assertEquals(
            SaveOutcome.NotSaved("SD card › Movies", FolderProblem.WRITE_FAILED),
            SaveRouter.publish(sdTree, Folder(writes = null)) { null },
        )
        assertEquals(SaveOutcome.NotSaved(), SaveRouter.publish(null, Folder()) { null })
    }

    @Test
    fun `without storage access on Android 8-9 a failed folder is not followed by a save bound to fail`() {
        var defaultTried = false
        val outcome = SaveRouter.publish(sdTree, Folder(fails = FolderProblem.TOO_LARGE), defaultNeedsPermission = true) {
            defaultTried = true
            defaultUri
        }
        assertEquals(SaveOutcome.NotSaved("SD card › Movies", FolderProblem.TOO_LARGE, needsStoragePermission = true), outcome)
        assertFalse(defaultTried)
    }

    @Test
    fun `without storage access a working folder still saves, and no folder says what is missing`() {
        val saved = Uri.parse(inSdTree)
        assertEquals(
            SaveOutcome.Saved(saved, SavedIn.Chosen("SD card › Movies")),
            SaveRouter.publish(sdTree, Folder(writes = saved), defaultNeedsPermission = true) { null },
        )
        assertEquals(
            SaveOutcome.NotSaved(needsStoragePermission = true),
            SaveRouter.publish(null, Folder(), defaultNeedsPermission = true) { defaultUri },
        )
    }

    @Test
    fun `the reason a write failed is carried to the fallback`() {
        val outcome = SaveRouter.publish(sdTree, Folder(fails = FolderProblem.PERMISSION_LOST)) { defaultUri }
        assertEquals(
            SaveOutcome.Saved(defaultUri, SavedIn.DefaultInstead("SD card › Movies", FolderProblem.PERMISSION_LOST)),
            outcome,
        )
    }

    @Test
    fun `a folder is usable only when chosen, granted and there`() {
        assertFalse(SaveRouter.usable(null, Folder()))
        assertTrue(SaveRouter.usable(sdTree, Folder()))
        assertFalse(SaveRouter.usable(sdTree, Folder(permission = false)))
        assertFalse(SaveRouter.usable(sdTree, Folder(reachable = false)))
    }

    @Test
    fun `the real folder check fails safe when no provider answers`() {
        // Robolectric has no ExternalStorageProvider: exactly what a removed SD card
        // looks like from here. Neither check may throw.
        assertFalse(SaveFolder.isReachable(context, sdTree))
        DownloadPrefs.setSaveFolder(context, sdTree)
        assertEquals(FolderStatus("SD card › Movies", usable = false), SaveFolder.status(context))
        assertNull("default folders have no status to show", run {
            SaveFolder.reset(context)
            SaveFolder.status(context)
        })
    }

    // ---- names ----

    @Test
    fun `the phone's storage and an SD card are told apart, with the path inside`() {
        assertEquals("SD card › Movies", FolderLabel.forTree(sdTree, names))
        assertEquals("Phone storage › Download/Videos", FolderLabel.forTree(phoneTree, names))
    }

    @Test
    fun `a storage root is named without a path`() {
        assertEquals("SD card", FolderLabel.forDocumentId("1A2B-3C4D:", names))
        assertEquals("Phone storage", FolderLabel.forDocumentId("primary:", names))
    }

    @Test
    fun `another provider's folder is left to its display name`() {
        val other = Uri.parse("content://com.example.files/tree/abc123")
        assertNull(FolderLabel.forTree(other, names))
        assertNull(FolderLabel.forDocumentId("abc123", names))
        // No provider answers for it here, so the tree's own last segment is all there is.
        assertEquals("abc123", SaveFolder.label(context, other))
    }
}
