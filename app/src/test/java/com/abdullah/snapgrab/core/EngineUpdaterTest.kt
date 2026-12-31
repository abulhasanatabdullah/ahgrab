package com.abdullah.snapgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.NoSuchFileException

/**
 * The pieces that keep an engine update from installing something it did not verify, and
 * that make a failed one say why.
 */
class EngineUpdaterTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun `sha256 is of the file on disk`() {
        val file = temp.newFile("yt-dlp").apply { writeText("abc") }
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            EngineUpdater.sha256Of(file),
        )
    }

    @Test
    fun `stale staging files are cleared, the engine and anything else are kept`() {
        val dir = temp.newFolder("yt-dlp")
        val installed = File(dir, "yt-dlp").apply { writeText("engine") }
        val perRun = File(dir, "yt-dlp-8812734.staged").apply { writeText("half") }
        val legacy = File(dir, "yt-dlp.staged").apply { writeText("old build") }
        val unrelated = File(dir, "notes.staged").apply { writeText("not ours") }

        EngineUpdater.clearStaleStaging(installed)

        assertTrue(installed.exists())
        assertTrue(unrelated.exists())
        assertFalse(perRun.exists())
        assertFalse(legacy.exists())
    }

    /** The exact shape of the failure that used to reach the log as two paths and nothing else. */
    @Test
    fun `a file failure keeps its type and reason and drops the directories`() {
        val dir = "/data/user/0/com.abdullah.snapgrab/no_backup/youtubedl-android/yt-dlp"
        val error = NoSuchFileException("$dir/yt-dlp-8812734.staged", "$dir/yt-dlp", "No such file or directory")

        assertEquals(
            "NoSuchFileException: yt-dlp-8812734.staged -> yt-dlp: No such file or directory",
            EngineUpdater.describeFailure(error),
        )
    }

    @Test
    fun `urls are still redacted and causes are named`() {
        val error = IOException(
            "HTTP 403 for https://github.com/yt-dlp/yt-dlp/releases/latest",
            IllegalStateException("inner"),
        )

        assertEquals(
            "IOException: HTTP 403 for <redacted-url> (caused by IllegalStateException)",
            EngineUpdater.describeFailure(error),
        )
    }
}
