package com.abdullah.snapgrab.download

import android.os.Build
import com.abdullah.snapgrab.core.AudioExtraction.Failure
import com.abdullah.snapgrab.core.AudioExtractionException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The decisions inside [FfmpegConverter] that do not need a real ffmpeg: the space check,
 * the finished file, how a kill is sent, and what a refused read means.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FfmpegConverterTest {

    @get:Rule
    val dir = TemporaryFolder()

    private fun failureOf(block: () -> Unit): Failure {
        try {
            block()
        } catch (e: AudioExtractionException) {
            return e.failure
        }
        fail("no AudioExtractionException")
        throw AssertionError()
    }

    // ---- space ----

    @Test
    fun `room is what the system agrees to allocate`() {
        val asked = mutableListOf<Long>()
        assertTrue(FfmpegConverter.hasRoom(500, allocate = { asked += it }, usable = { 0 }))
        assertEquals("asks for exactly what is needed", listOf(500L), asked)
    }

    @Test
    fun `a refused allocation is no room, whatever the free space says`() {
        assertFalse(FfmpegConverter.hasRoom(500, allocate = { throw IOException("no") }, usable = { 10_000 }))
    }

    @Test
    fun `where allocation cannot be asked, the plain free space decides`() {
        val cannotAsk: (Long) -> Unit = { throw IllegalArgumentException("no uuid for this path") }
        assertTrue(FfmpegConverter.hasRoom(500, allocate = cannotAsk, usable = { 500 }))
        assertFalse(FfmpegConverter.hasRoom(500, allocate = cannotAsk, usable = { 499 }))
    }

    // ---- the finished file ----

    @Test
    fun `the finished mp3 is renamed into place and the scratch name is gone`() {
        val part = dir.newFile("Song.mp3.part").apply { writeText("mp3") }
        val output = java.io.File(dir.root, "Song.mp3")
        assertEquals(output, FfmpegConverter.moveIntoPlace(part, output))
        assertEquals("mp3", output.readText())
        assertFalse(part.exists())
    }

    @Test
    fun `a missing or empty scratch file is a failure, not an empty track`() {
        val output = java.io.File(dir.root, "Song.mp3")
        assertEquals(Failure.FAILED, failureOf { FfmpegConverter.moveIntoPlace(java.io.File(dir.root, "none.part"), output) })
        assertEquals(Failure.FAILED, failureOf { FfmpegConverter.moveIntoPlace(dir.newFile("empty.part"), output) })
        assertFalse(output.exists())
    }

    // ---- kill ----

    private class FakeProcess(private val text: String, @Volatile var alive: Boolean = true) : Process() {
        var destroyed = 0
        override fun getOutputStream(): OutputStream = java.io.ByteArrayOutputStream()
        override fun getInputStream(): InputStream = java.io.ByteArrayInputStream(ByteArray(0))
        override fun getErrorStream(): InputStream = java.io.ByteArrayInputStream(ByteArray(0))
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = if (alive) throw IllegalThreadStateException() else 0
        override fun isAlive(): Boolean = alive
        override fun destroy() {
            destroyed++
        }
        override fun toString() = text
    }

    @Test
    fun `a live process gets SIGKILL by its pid, then destroy`() {
        val process = FakeProcess("Process[pid=4242, hasExited=false]")
        val signalled = mutableListOf<Int>()
        FfmpegConverter.kill(process) { signalled += it }
        assertEquals(listOf(4242), signalled)
        assertEquals(1, process.destroyed)
    }

    @Test
    fun `a process that has exited is never signalled, so a reused pid is safe`() {
        val process = FakeProcess("Process[pid=4242, hasExited=true]", alive = false)
        val signalled = mutableListOf<Int>()
        FfmpegConverter.kill(process) { signalled += it }
        assertTrue(signalled.isEmpty())
        assertEquals(0, process.destroyed)
    }

    @Test
    fun `without a pid to read, destroy is still called`() {
        val process = FakeProcess("java.lang.ProcessImpl@1a2b")
        val signalled = mutableListOf<Int>()
        FfmpegConverter.kill(process) { signalled += it }
        assertTrue(signalled.isEmpty())
        assertEquals(1, process.destroyed)
        assertNull(FfmpegConverter.pidOf(process))
        assertEquals(7, FfmpegConverter.pidOf(FakeProcess("Process[pid=7, hasExited=false]")))
    }

    // ---- a refused read ----

    @Test
    fun `a refused read is a gone video from Android 10, and a plain failure before`() {
        assertEquals(Failure.SOURCE_MISSING, FfmpegConverter.refusedRead(Build.VERSION_CODES.Q))
        assertEquals(Failure.SOURCE_MISSING, FfmpegConverter.refusedRead(Build.VERSION_CODES.UPSIDE_DOWN_CAKE))
        assertEquals(Failure.FAILED, FfmpegConverter.refusedRead(Build.VERSION_CODES.P))
        assertEquals(Failure.FAILED, FfmpegConverter.refusedRead(Build.VERSION_CODES.O))
    }
}
