package com.abdullah.snapgrab.core

import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * The gallery export's pending entry, and what happens when publishing it fails. Found on
 * an Android 11 emulator after a reinstall: a stale MediaStore row for the same path made
 * clearing IS_PENDING throw `UNIQUE constraint failed: files._data`, which nothing caught,
 * and the whole app crashed. `Uri` needs Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaExporterPendingTest {

    /** A gallery whose every step the test decides, and which remembers what is left. */
    private class Gallery(
        /** Names whose publish throws, as a stale row for that path makes it. */
        val staleNames: Set<String> = emptySet(),
        val failWrite: Boolean = false,
        val publishUpdatesNothing: Boolean = false,
        val failInsert: Boolean = false,
        val failDelete: Boolean = false,
    ) : MediaExporter.PendingEntries {
        val entries = linkedMapOf<Uri, String>()
        val published = mutableListOf<String>()
        private var next = 1

        override fun insert(name: String): Uri? {
            if (failInsert) throw IllegalArgumentException("MediaStore refused")
            val uri = Uri.parse("content://media/external/video/media/${next++}")
            entries[uri] = name
            return uri
        }

        override fun write(entry: Uri) {
            if (failWrite) throw IOException("No space left on device")
        }

        override fun publish(entry: Uri): Boolean {
            val name = entries.getValue(entry)
            if (name in staleNames) throw SQLiteConstraintException("UNIQUE constraint failed: files._data (code 2067)")
            if (publishUpdatesNothing) return false
            published += name
            return true
        }

        override fun delete(entry: Uri) {
            if (failDelete) throw IllegalStateException("cannot delete")
            entries.remove(entry)
        }
    }

    @Test
    fun `a clean export publishes the file under its own name`() {
        val gallery = Gallery()
        val uri = MediaExporter.saveAsPending(gallery, "Clip.mp4")
        assertEquals(listOf("Clip.mp4"), gallery.published)
        assertEquals(mapOf(uri to "Clip.mp4"), gallery.entries)
    }

    @Test
    fun `a stale row for the same path does not crash, and the file is saved under the next name`() {
        val gallery = Gallery(staleNames = setOf("Clip.mp4"))
        val uri = MediaExporter.saveAsPending(gallery, "Clip.mp4")

        assertEquals(listOf("Clip (1).mp4"), gallery.published)
        assertEquals("the failed pending entry is gone", mapOf(uri to "Clip (1).mp4"), gallery.entries)
    }

    @Test
    fun `when every name fails nothing is saved, nothing pending is left, and nothing throws`() {
        val names = (0 until MediaExporter.NAME_ATTEMPTS)
            .map { if (it == 0) "Clip.mp4" else MediaExporter.numbered("Clip.mp4", it) }
            .toSet()
        val gallery = Gallery(staleNames = names)

        assertNull(MediaExporter.saveAsPending(gallery, "Clip.mp4"))
        assertTrue(gallery.entries.isEmpty())
    }

    @Test
    fun `an update that changes no row counts as a failure, not a save`() {
        val gallery = Gallery(publishUpdatesNothing = true)
        assertNull(MediaExporter.saveAsPending(gallery, "Clip.mp4"))
        assertTrue(gallery.entries.isEmpty())
    }

    @Test
    fun `a failed copy is not retried under another name`() {
        val gallery = Gallery(failWrite = true)
        assertNull(MediaExporter.saveAsPending(gallery, "Clip.mp4"))
        assertTrue(gallery.entries.isEmpty())
    }

    @Test
    fun `a refused insert or a failed cleanup does not throw either`() {
        assertNull(MediaExporter.saveAsPending(Gallery(failInsert = true), "Clip.mp4"))
        assertNull(MediaExporter.saveAsPending(Gallery(staleNames = setOf("Clip.mp4"), failWrite = true, failDelete = true), "Clip.mp4"))
    }

    @Test
    fun `names are numbered the way MediaStore numbers them`() {
        assertEquals("Clip (1).mp4", MediaExporter.numbered("Clip.mp4", 1))
        assertEquals("My.Song (2).mp3", MediaExporter.numbered("My.Song.mp3", 2))
        assertEquals("noext (3)", MediaExporter.numbered("noext", 3))
    }
}
