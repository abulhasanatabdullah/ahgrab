package com.abdullah.snapgrab.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException

/** Sharing a saved download: the file itself, its type, the read grant, and a gone file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MediaShareTest {

    /** Stands in for the gallery: "gone" has no file, "foreign" is not ours to read. */
    class FakeGallery : ContentProvider() {
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
            when (uri.lastPathSegment) {
                "gone" -> throw FileNotFoundException()
                "foreign" -> throw SecurityException()
                else -> ParcelFileDescriptor.open(
                    File.createTempFile("saved", ".mp3"),
                    ParcelFileDescriptor.MODE_READ_ONLY,
                )
            }

        override fun getType(uri: Uri) = "audio/mpeg"

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME)).apply { addRow(arrayOf("Song.mp3")) }

        override fun onCreate() = true
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

    @Before
    fun gallery() {
        Robolectric.buildContentProvider(FakeGallery::class.java)
            .create(ProviderInfo().apply { authority = AUTHORITY })
    }

    private fun share(name: String?) = MediaOpener.share(activity, name?.let { "content://$AUTHORITY/$it" }, true)

    private fun started(): Intent? = shadowOf(activity).nextStartedActivity

    @Test
    fun `the chooser gets the file with its type and a read grant`() {
        assertEquals(MediaOpener.ShareResult.SHARED, share("song"))

        val chooser = started()!!
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        val uri = Uri.parse("content://$AUTHORITY/song")
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("audio/mpeg", send.type)
        assertEquals(uri, IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(uri, send.clipData!!.getItemAt(0).uri)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertNull("the file, not the link", send.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun `a deleted file opens nothing`() {
        assertEquals(MediaOpener.ShareResult.MISSING, share("gone"))
        assertEquals(MediaOpener.ShareResult.MISSING, share(null))
        assertNull(started())
    }

    @Test
    fun `a file the app may no longer read is not offered`() {
        assertEquals(MediaOpener.ShareResult.NOT_READABLE, share("foreign"))
        assertNull(started())
    }

    @Test
    fun `the type follows the file when the provider is vague or disagrees`() {
        assertEquals("video/mp4", MediaOpener.shareMime("video/mp4", "Clip.mp4", audioOnly = false))
        assertEquals("video/x-matroska", MediaOpener.shareMime("application/octet-stream", "Clip.mkv", false))
        assertEquals("audio/webm", MediaOpener.shareMime("video/webm", "Song.webm", audioOnly = true))
        assertEquals("audio/mpeg", MediaOpener.shareMime(null, "Song.MP3", audioOnly = true))
        assertEquals("video/*", MediaOpener.shareMime(null, null, audioOnly = false))
    }

    private companion object {
        const val AUTHORITY = "test.gallery"
    }
}
