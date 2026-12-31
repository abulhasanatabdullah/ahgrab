package com.abdullah.snapgrab.download

import android.content.Context
import android.net.Uri
import com.abdullah.snapgrab.core.FolderProblem
import com.abdullah.snapgrab.core.SaveFolder
import com.abdullah.snapgrab.core.SaveOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The real publisher on Android 9, where the default folders are written directly and
 * need storage access the app does not have here. A picked folder that fails must not
 * be followed by a save into the default folders that is bound to fail too, and the
 * outcome has to say which of the two to fix. Robolectric has no storage provider, so a
 * picked folder is always unreachable — exactly a pulled SD card.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class GalleryPublisherTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val sdTree = Uri.parse("content://com.android.externalstorage.documents/tree/1A2B-3C4D%3AMovies")

    @Test
    fun `a picked folder that cannot be used, with no storage access, names both problems`() {
        assertTrue(SaveFolder.choose(context, sdTree))
        val source = temp.newFile("Clip.mp4").apply { writeText("film") }

        assertEquals(
            SaveOutcome.NotSaved("SD card › Movies", FolderProblem.UNREACHABLE, needsStoragePermission = true),
            GalleryPublisher.export(context, source, audioOnly = false),
        )
        assertTrue("the service asks for access before saving", GalleryPublisher.needsStoragePermission(context))
    }

    @Test
    fun `with no folder picked, missing storage access is all there is to say`() {
        val source = temp.newFile("Clip.mp4").apply { writeText("film") }
        assertEquals(
            SaveOutcome.NotSaved(needsStoragePermission = true),
            GalleryPublisher.export(context, source, audioOnly = false),
        )
    }
}
