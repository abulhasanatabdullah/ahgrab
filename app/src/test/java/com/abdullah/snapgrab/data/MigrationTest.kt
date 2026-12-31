package com.abdullah.snapgrab.data

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.junit.After
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Runs the migrations' SQL against a real (Robolectric) SQLite table shaped like v2.
 * room-testing's MigrationTestHelper needs exported schemas, which this project does
 * not keep, so the migration is exercised directly.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {

    private lateinit var helper: SupportSQLiteOpenHelper
    private lateinit var db: SupportSQLiteDatabase

    @Before
    fun open() {
        val config = SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
            .name(null) // in memory
            .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE downloads (id INTEGER PRIMARY KEY, status TEXT NOT NULL, statusLine TEXT NOT NULL)")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        helper = FrameworkSQLiteOpenHelperFactory().create(config)
        db = helper.writableDatabase
    }

    @After
    fun close() = helper.close()

    @Test
    fun `2 to 3 clears the stale progress line on completed rows only`() {
        db.execSQL("INSERT INTO downloads VALUES (1, 'COMPLETED', 'Saving to gallery…')")
        db.execSQL("INSERT INTO downloads VALUES (2, 'PAUSED', 'Waiting for Wi-Fi.')")
        db.execSQL("INSERT INTO downloads VALUES (3, 'RUNNING', '45%')")

        SnapGrabDatabase.MIGRATION_2_3.migrate(db)

        val lines = buildMap {
            db.query("SELECT id, statusLine FROM downloads ORDER BY id").use { c ->
                while (c.moveToNext()) put(c.getLong(0), c.getString(1))
            }
        }
        assertEquals(mapOf(1L to "", 2L to "Waiting for Wi-Fi.", 3L to "45%"), lines)
    }

    /**
     * 3 to 4 adds indexes only. Rather than check the SQL in isolation, a database built
     * exactly as version 3 left it is opened through Room with the migration: Room then
     * validates the result against [DownloadEntity], so an index whose name or columns
     * differ from what the entity declares fails here instead of on someone's phone.
     */
    @Test
    fun `3 to 4 adds the indexes Room expects and keeps every row`() {
        val app = RuntimeEnvironment.getApplication()
        val name = "migration-3-4.db"
        app.deleteDatabase(name)

        val v3 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(app)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        // Version 3's table, as Room created it.
                        db.execSQL(V3_DOWNLOADS)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        v3.writableDatabase.execSQL(
            """
            INSERT INTO downloads (id, url, title, selector, audioOnly, qualityLabel, status,
                progress, statusLine, httpHeaders, createdAt)
            VALUES (7, 'https://example.test/v', 'Kept', 'b', 0, '720p', 'PAUSED', 40, 'Paused', '', 123)
            """
        )
        v3.close()

        val room = Room.databaseBuilder(app, SnapGrabDatabase::class.java, name)
            .addMigrations(SnapGrabDatabase.MIGRATION_3_4, SnapGrabDatabase.MIGRATION_4_5)
            .allowMainThreadQueries()
            .build()
        try {
            val kept = runBlocking { room.downloadDao().find(7) }!!
            assertEquals("Kept", kept.title)
            assertEquals(DownloadStatus.PAUSED, kept.status)
            assertEquals(40, kept.progress)

            val indexes = buildSet {
                room.openHelper.readableDatabase
                    .query("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'downloads' AND name LIKE 'index_%'")
                    .use { c -> while (c.moveToNext()) add(c.getString(0)) }
            }
            assertEquals(setOf("index_downloads_createdAt", "index_downloads_status_createdAt"), indexes)
        } finally {
            room.close()
            app.deleteDatabase(name)
        }
    }

    /**
     * 4 to 5 adds the interrupted flag. As for 3 to 4, Room opens the migrated database and
     * validates it against [DownloadEntity]; every existing row comes out unmarked.
     */
    @Test
    fun `4 to 5 adds the interrupted flag, unset on every existing row`() {
        val app = RuntimeEnvironment.getApplication()
        val name = "migration-4-5.db"
        app.deleteDatabase(name)

        val v4 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(app)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(V3_DOWNLOADS)
                        db.execSQL("CREATE INDEX IF NOT EXISTS `index_downloads_createdAt` ON `downloads` (`createdAt`)")
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_downloads_status_createdAt` " +
                                "ON `downloads` (`status`, `createdAt`)"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        v4.writableDatabase.execSQL(
            """
            INSERT INTO downloads (id, url, title, selector, audioOnly, qualityLabel, status,
                progress, statusLine, httpHeaders, createdAt)
            VALUES (7, 'https://example.test/v', 'Kept', 'b', 0, '720p', 'PAUSED', 40, 'Paused when the app closed', '', 123)
            """
        )
        v4.close()

        val room = Room.databaseBuilder(app, SnapGrabDatabase::class.java, name)
            .addMigrations(SnapGrabDatabase.MIGRATION_4_5)
            .allowMainThreadQueries()
            .build()
        try {
            val kept = runBlocking { room.downloadDao().find(7) }!!
            assertEquals("Kept", kept.title)
            assertEquals(DownloadStatus.PAUSED, kept.status)
            assertEquals(40, kept.progress)
            // A row an older build paused is not started behind the user's back.
            assertEquals(false, kept.interrupted)
            assertEquals(emptyList<Long>(), runBlocking { room.downloadDao().interruptedIds() })
        } finally {
            room.close()
            app.deleteDatabase(name)
        }
    }

    private companion object {
        const val V3_DOWNLOADS = "CREATE TABLE IF NOT EXISTS `downloads` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`url` TEXT NOT NULL, `title` TEXT NOT NULL, `selector` TEXT NOT NULL, `audioOnly` INTEGER NOT NULL, " +
            "`qualityLabel` TEXT NOT NULL, `status` TEXT NOT NULL, `progress` INTEGER NOT NULL, " +
            "`statusLine` TEXT NOT NULL, `httpHeaders` TEXT NOT NULL, `mediaUri` TEXT, `errorMessage` TEXT, " +
            "`createdAt` INTEGER NOT NULL, `completedAt` INTEGER)"
    }
}
