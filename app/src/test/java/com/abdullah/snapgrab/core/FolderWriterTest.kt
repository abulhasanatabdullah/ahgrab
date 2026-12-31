package com.abdullah.snapgrab.core

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * The copy into a picked folder: written under a hidden temporary name, renamed only
 * when complete, and cleaned up when anything fails halfway. `Uri` needs Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FolderWriterTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val folder = Uri.parse("content://com.android.externalstorage.documents/tree/0000-0000%3AMovies/document/0000-0000%3AMovies")

    /** A folder in memory: documents by name, with each step able to fail. */
    private class Store : DocumentStore {
        val files = linkedMapOf<String, ByteArrayOutputStream>()
        var failCreate: Exception? = null
        var failWriteAfterBytes: Int? = null
        var failWriteWith: () -> Exception = { IOException("No space left on device") }
        var canRename = true
        var canDelete = true
        val creates = mutableListOf<Pair<String, String>>()

        private fun uri(name: String) = Uri.parse("content://test/doc/" + Uri.encode(name))
        private fun name(uri: Uri) = Uri.decode(uri.lastPathSegment)

        override fun create(folder: Uri, mimeType: String, name: String): Uri? {
            failCreate?.let { throw it }
            creates += name to mimeType
            files[name] = ByteArrayOutputStream()
            return uri(name)
        }

        override fun openForWrite(document: Uri): OutputStream? {
            val target = files.getValue(name(document))
            val limit = failWriteAfterBytes ?: return target
            return object : OutputStream() {
                override fun write(b: Int) {
                    if (target.size() >= limit) throw failWriteWith()
                    target.write(b)
                }
            }
        }

        override fun rename(document: Uri, name: String): Uri? {
            if (!canRename) throw UnsupportedOperationException("Rename not supported")
            files[name] = files.remove(name(document))!!
            return uri(name)
        }

        override fun delete(document: Uri): Boolean {
            if (!canDelete) throw IllegalStateException("Failed to delete: the SD card is gone")
            return files.remove(name(document)) != null
        }
    }

    private fun source(name: String = "Clip.mp4", text: String = "the whole film") =
        File(temp.root, name).apply { writeText(text) }

    @Test
    fun `a finished copy is renamed to the real name and nothing else is left`() {
        val store = Store()
        val result = FolderWriter.write(store, folder, source(), "video/mp4", onSdCard = true)

        assertTrue(result is WriteResult.Written)
        assertEquals(listOf("Clip.mp4"), store.files.keys.toList())
        assertEquals("the whole film", store.files.getValue("Clip.mp4").toString())
        assertEquals("written under the hidden temporary name first", ".Clip.mp4.snapgrab-part", store.creates.single().first)
    }

    @Test
    fun `a stream that fails halfway leaves no file, under either name`() {
        val store = Store().apply { failWriteAfterBytes = 4 }
        val result = FolderWriter.write(store, folder, source(), "video/mp4", onSdCard = true)

        assertEquals(WriteResult.Failed(FolderProblem.WRITE_FAILED), result)
        assertTrue("half-written copy deleted: ${store.files.keys}", store.files.isEmpty())
    }

    @Test
    fun `a copy cut off where it cannot be deleted is left only under the temporary name`() {
        // The SD card pulled out mid-copy: neither the write nor the cleanup can finish.
        val store = Store().apply {
            failWriteAfterBytes = 4
            canDelete = false
        }
        FolderWriter.write(store, folder, source(), "video/mp4", onSdCard = true)

        assertEquals(listOf(".Clip.mp4.snapgrab-part"), store.files.keys.toList())
        assertTrue("the startup sweep recognises it", FolderWriter.isPart(store.files.keys.single()))
    }

    @Test
    fun `a provider that cannot rename gets the file under its real name, and no leftover`() {
        val store = Store().apply { canRename = false }
        val result = FolderWriter.write(store, folder, source(), "video/mp4", onSdCard = false)

        assertTrue(result is WriteResult.Written)
        assertEquals(listOf("Clip.mp4"), store.files.keys.toList())
        assertEquals("video/mp4", store.creates.last().second)
        assertEquals("the whole film", store.files.getValue("Clip.mp4").toString())
    }

    @Test
    fun `a lost grant is told apart from a full folder`() {
        val denied = Store().apply { failCreate = SecurityException("Permission Denial") }
        assertEquals(
            WriteResult.Failed(FolderProblem.PERMISSION_LOST),
            FolderWriter.write(denied, folder, source(), "video/mp4", onSdCard = true),
        )
        val revokedMidCopy = Store().apply {
            failWriteAfterBytes = 2
            failWriteWith = { SecurityException("Permission Denial") }
        }
        assertEquals(
            WriteResult.Failed(FolderProblem.PERMISSION_LOST),
            FolderWriter.write(revokedMidCopy, folder, source(), "video/mp4", onSdCard = true),
        )
    }

    @Test
    fun `a file over 4 GB that fails on an SD card is blamed on the card's size limit`() {
        val failure = IOException("File too large")
        val big = FolderWriter.FAT32_MAX_BYTES + 1
        assertEquals(FolderProblem.TOO_LARGE, FolderWriter.problemFor(failure, big, onSdCard = true))
        assertEquals("the phone's own storage has no such limit", FolderProblem.WRITE_FAILED,
            FolderWriter.problemFor(failure, big, onSdCard = false))
        assertEquals(FolderProblem.WRITE_FAILED,
            FolderWriter.problemFor(failure, FolderWriter.FAT32_MAX_BYTES, onSdCard = true))
    }

    @Test
    fun `only our own temporary copies are swept`() {
        assertTrue(FolderWriter.isPart(".Clip.mp4.snapgrab-part"))
        assertTrue("made unique by the provider", FolderWriter.isPart(".Clip.mp4 (1).snapgrab-part"))
        assertFalse(FolderWriter.isPart("Clip.mp4"))
        assertFalse(FolderWriter.isPart("Clip.mp4.snapgrab-part"))
        assertFalse(FolderWriter.isPart(".nomedia"))
    }
}
