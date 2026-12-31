package com.abdullah.snapgrab.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

class Converters {
    @TypeConverter
    fun toStatus(value: String): DownloadStatus = DownloadStatus.valueOf(value)

    @TypeConverter
    fun fromStatus(status: DownloadStatus): String = status.name
}

@Database(entities = [DownloadEntity::class], version = 5, exportSchema = false)
@TypeConverters(Converters::class)
abstract class SnapGrabDatabase : RoomDatabase() {

    abstract fun downloadDao(): DownloadDao

    companion object {
        @Volatile
        private var instance: SnapGrabDatabase? = null

        /**
         * Adds the captured request headers used to replay a sniffed stream.
         *
         * There is deliberately no `fallbackToDestructiveMigration` anywhere here: that
         * would trade a crash for silently wiping someone's entire download history on
         * upgrade, which is worse. Existing rows get an empty string, which decodes to
         * "no headers" and behaves exactly as before.
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE downloads ADD COLUMN httpHeaders TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        /**
         * No schema change. A completed row's statusLine now carries a note for the user
         * (for example that its subtitles could not be fetched), but rows finished by
         * older builds still hold their last progress line, "Saving to gallery…", which
         * would suddenly show up as that note. Clear it once.
         */
        internal val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE downloads SET statusLine = '' WHERE status = 'COMPLETED'")
            }
        }

        /**
         * Indexes for the queries the UI observes while progress is being written (see
         * [DownloadEntity]). Names and columns must be exactly what Room derives from the
         * entity's `indices`, or opening the migrated database fails schema validation.
         */
        internal val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_downloads_createdAt` ON `downloads` (`createdAt`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_downloads_status_createdAt` " +
                        "ON `downloads` (`status`, `createdAt`)"
                )
            }
        }

        /**
         * Marks rows paused because the app closed under them ([DownloadEntity.interrupted]),
         * so they can start again by themselves. Existing rows get 0: whatever an older build
         * left paused stays paused until the user resumes it.
         */
        internal val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE downloads ADD COLUMN interrupted INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun get(context: Context): SnapGrabDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    SnapGrabDatabase::class.java,
                    "snapgrab.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build()
                    .also { instance = it }
            }
    }
}
