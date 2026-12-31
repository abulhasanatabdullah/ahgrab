package com.abdullah.snapgrab.data

import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The status guards on the two writes that race the job's own outcome. Real Room SQL on
 * an in-memory database; Robolectric supplies SQLite.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadDaoTest {

    private lateinit var db: SnapGrabDatabase
    private lateinit var dao: DownloadDao

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), SnapGrabDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.downloadDao()
    }

    @After
    fun close() = db.close()

    private fun row(status: DownloadStatus, progress: Int = 0, createdAt: Long = 0): Long = runBlocking {
        dao.insert(
            DownloadEntity(
                url = "https://example.test/v",
                title = "Video",
                selector = "b",
                audioOnly = false,
                qualityLabel = "720p",
                status = status,
                progress = progress,
                createdAt = createdAt,
            )
        )
    }

    private fun status(id: Long) = runBlocking { dao.find(id)!!.status }

    @Test
    fun `progress moves a queued job to running`() = runBlocking {
        val id = row(DownloadStatus.QUEUED)
        dao.updateProgress(id, DownloadStatus.RUNNING, 10, "10%")
        assertEquals(DownloadStatus.RUNNING, status(id))
        assertEquals(10, dao.find(id)!!.progress)
    }

    /** The reported race: a fire-and-forget write landing after the pause. */
    @Test
    fun `a late progress write does not reopen a paused download`() = runBlocking {
        val id = row(DownloadStatus.RUNNING, progress = 40)
        dao.pause(id, "Paused")
        dao.updateProgress(id, DownloadStatus.RUNNING, 41, "41%")

        val after = dao.find(id)!!
        assertEquals(DownloadStatus.PAUSED, after.status)
        assertEquals(40, after.progress)
        assertEquals("Paused", after.statusLine)
    }

    @Test
    fun `a late progress write does not touch a finished download`() = runBlocking {
        listOf(DownloadStatus.COMPLETED, DownloadStatus.FAILED, DownloadStatus.CANCELLED).forEach { finished ->
            val id = row(finished, progress = 100)
            dao.updateProgress(id, DownloadStatus.RUNNING, 99, "99%")
            assertEquals(finished, status(id))
        }
    }

    /** A stop that races a successful save must not hide the file behind Resume. */
    @Test
    fun `pausing never pulls back a completed download`() = runBlocking {
        val id = row(DownloadStatus.COMPLETED, progress = 100)
        dao.pause(id, "Paused")
        assertEquals(DownloadStatus.COMPLETED, status(id))
    }

    @Test
    fun `pausing an already paused row updates why it is paused`() = runBlocking {
        val id = row(DownloadStatus.RUNNING)
        dao.pause(id, "Paused")
        dao.pause(id, "Paused: time limit")
        val after = dao.find(id)!!
        assertEquals(DownloadStatus.PAUSED, after.status)
        assertEquals("Paused: time limit", after.statusLine)
    }

    @Test
    fun `a queued download can be paused before it starts`() = runBlocking {
        val id = row(DownloadStatus.QUEUED)
        dao.pause(id, "Paused")
        assertEquals(DownloadStatus.PAUSED, status(id))
    }

    /** What the playlist duplicate check treats as "already downloading". */
    @Test
    fun `in progress means queued, running or paused`() = runBlocking {
        val inFlight = DownloadStatus.entries.associateWith { row(it) }
        val found = dao.inProgress().map { it.status }.toSet()
        assertEquals(setOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING, DownloadStatus.PAUSED), found)
        assertEquals(DownloadStatus.entries.size, inFlight.size)
    }

    /**
     * A finished row used to keep its last progress line ("Saving to gallery…"). Now
     * finishing replaces it, with a note when there is one.
     */
    @Test
    fun `finishing replaces the last progress line with the note`() = runBlocking {
        val id = row(DownloadStatus.RUNNING)
        dao.updateProgress(id, DownloadStatus.RUNNING, 100, "Saving to gallery…")
        dao.finish(id, DownloadStatus.COMPLETED, "content://media/1", null, 1L, 100, "no subtitles available")
        assertEquals("no subtitles available", dao.find(id)!!.statusLine)
    }

    /** The badge: queued and running, never paused — and the same set as [DownloadStatus.isActive]. */
    @Test
    fun `active count is queued and running only`() = runBlocking {
        DownloadStatus.entries.forEach { row(it) }
        row(DownloadStatus.RUNNING)
        val expected = DownloadStatus.entries.count { it.isActive } + 1
        assertEquals(expected, dao.observeActiveCount().first())
    }

    @Test
    fun `active count follows a pause`() = runBlocking {
        val id = row(DownloadStatus.RUNNING)
        assertEquals(1, dao.observeActiveCount().first())
        dao.pause(id, "Paused")
        assertEquals(0, dao.observeActiveCount().first())
    }

    /**
     * The case seen on the emulator: two links queued after the one that was downloading
     * came first in the newest-first list, and the running one was hidden behind
     * "1 more in progress".
     */
    @Test
    fun `running downloads come before queued ones`() = runBlocking {
        val running = row(DownloadStatus.RUNNING, createdAt = 1)
        val olderQueued = row(DownloadStatus.QUEUED, createdAt = 2)
        val newerQueued = row(DownloadStatus.QUEUED, createdAt = 3)
        assertEquals(listOf(running, newerQueued, olderQueued), dao.observeActive(10).first().map { it.id })
    }

    @Test
    fun `newest first is kept within each group`() = runBlocking {
        val r1 = row(DownloadStatus.RUNNING, createdAt = 1)
        val q2 = row(DownloadStatus.QUEUED, createdAt = 2)
        val r3 = row(DownloadStatus.RUNNING, createdAt = 3)
        val q4 = row(DownloadStatus.QUEUED, createdAt = 4)
        assertEquals(listOf(r3, r1, q4, q2), dao.observeActive(10).first().map { it.id })
    }

    @Test
    fun `active rows leave out paused and finished ones`() = runBlocking {
        DownloadStatus.entries.forEach { row(it) }
        val found = dao.observeActive(10).first().map { it.status }.toSet()
        assertEquals(setOf(DownloadStatus.QUEUED, DownloadStatus.RUNNING), found)
    }

    /** What Home's card shows; the rest are only counted. */
    @Test
    fun `active rows stop at the limit with the running one kept`() = runBlocking {
        (1L..5L).forEach { row(DownloadStatus.QUEUED, createdAt = it) }
        val running = row(DownloadStatus.RUNNING, createdAt = 0)
        val shown = dao.observeActive(2).first()
        assertEquals(2, shown.size)
        assertEquals(running, shown.first().id)
        assertEquals(6, dao.observeActiveCount().first())
    }

    /** Home's Recent: everything not active, PAUSED included, newest first. */
    @Test
    fun `recent rows are the newest that are not queued or running`() = runBlocking {
        val paused = row(DownloadStatus.PAUSED, createdAt = 5)
        row(DownloadStatus.RUNNING, createdAt = 6)
        row(DownloadStatus.QUEUED, createdAt = 7)
        val completed = row(DownloadStatus.COMPLETED, createdAt = 4)
        val failed = row(DownloadStatus.FAILED, createdAt = 3)
        row(DownloadStatus.CANCELLED, createdAt = 2)

        assertEquals(listOf(paused, completed, failed), dao.observeRecentInactive(3).first().map { it.id })
    }

    /** Recent and In progress together hold every row exactly once, whatever the status. */
    @Test
    fun `recent and active split the table between them`() = runBlocking {
        DownloadStatus.entries.forEachIndexed { i, status -> row(status, createdAt = i.toLong()) }
        val active = dao.observeActive(100).first().map { it.id }
        val recent = dao.observeRecentInactive(100).first().map { it.id }
        assertEquals(emptySet<Long>(), active.toSet() intersect recent.toSet())
        assertEquals(DownloadStatus.entries.size, active.size + recent.size)
        recent.forEach { assertEquals(false, dao.find(it)!!.status.isActive) }
    }

    // ---- rows the app's closing paused ----

    private fun interrupted(id: Long) = runBlocking { dao.find(id)!!.interrupted }

    @Test
    fun `the startup repair marks the rows it pauses, and only those`() = runBlocking {
        val queued = row(DownloadStatus.QUEUED)
        val running = row(DownloadStatus.RUNNING, progress = 30)
        val paused = row(DownloadStatus.QUEUED).also { dao.pause(it, "Paused") }
        val failed = row(DownloadStatus.FAILED)

        dao.pauseStranded("Paused when the app closed")

        assertEquals(DownloadStatus.PAUSED, status(queued))
        assertEquals(DownloadStatus.PAUSED, status(running))
        assertEquals(30, dao.find(running)!!.progress)
        assertEquals(true, interrupted(queued))
        assertEquals(true, interrupted(running))
        assertEquals("a pause of the user's is not the app closing", false, interrupted(paused))
        assertEquals(false, interrupted(failed))
        assertEquals(listOf(queued, running), dao.interruptedIds())
    }

    @Test
    fun `any later change of status takes the mark away`() = runBlocking {
        val ids = List(5) { row(DownloadStatus.RUNNING) }
        dao.pauseStranded("Paused when the app closed")
        assertEquals(ids, dao.interruptedIds())

        dao.requeue(ids[0], "Waiting…")
        dao.pause(ids[1], "Paused")
        dao.fail(ids[2], "dropped", 1)
        dao.finish(ids[3], DownloadStatus.CANCELLED, null, "Cancelled", 1, 0, "")

        ids.take(4).forEach { assertEquals("row $it", false, interrupted(it)) }
        assertEquals(listOf(ids[4]), dao.interruptedIds())
    }

    @Test
    fun `a marked row that is running again is not listed`() = runBlocking {
        val id = row(DownloadStatus.RUNNING)
        dao.pauseStranded("Paused when the app closed")
        dao.requeue(id, "Waiting…")
        dao.updateProgress(id, DownloadStatus.RUNNING, 50, "50%")
        assertEquals(emptyList<Long>(), dao.interruptedIds())
    }

    @Test
    fun `a saved video does not count as its MP3`(): Unit = runBlocking {
        row(DownloadStatus.COMPLETED)
        val repository = DownloadRepository(RuntimeEnvironment.getApplication(), dao)

        assertEquals(1, repository.knownKeys(audioOnly = false).saved.size)
        assertTrue(repository.knownKeys(audioOnly = true).saved.isEmpty())
    }
}
