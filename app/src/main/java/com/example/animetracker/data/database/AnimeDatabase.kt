package com.example.animetracker.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [AnimeEntity::class, FranchiseNodeEntity::class], version = 4, exportSchema = true)
abstract class AnimeDatabase : RoomDatabase() {
    abstract fun animeDao(): AnimeDao
    abstract fun franchiseDao(): FranchiseDao

    companion object {
        @Volatile
        private var INSTANCE: AnimeDatabase? = null

        /** v3: AniList sync bookkeeping columns. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE saved_anime ADD COLUMN remoteEntryId INTEGER")
                db.execSQL("ALTER TABLE saved_anime ADD COLUMN pendingSync INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE saved_anime ADD COLUMN localUpdatedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v4: cached AniList relation graph for franchise grouping. */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `franchise_node` (`id` INTEGER NOT NULL, `format` TEXT, " +
                        "`status` TEXT, `episodes` INTEGER, `titleRomaji` TEXT, `titleEnglish` TEXT, " +
                        "`startYear` INTEGER, `startMonth` INTEGER, `startDay` INTEGER, " +
                        "`relations` TEXT NOT NULL, `fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
            }
        }

        fun getDatabase(context: Context): AnimeDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AnimeDatabase::class.java,
                    "anime_tracker_database"
                )
                    .addMigrations(MIGRATION_2_3, MIGRATION_3_4)
                    // Never wipe the user's list on an app update. Only version 1 (an early
                    // pre-release schema with no migration) may be rebuilt. Every future schema
                    // change must add a Migration here (see app/schemas for the exported history),
                    // otherwise Room fails loudly instead of silently deleting data.
                    .fallbackToDestructiveMigrationFrom(1)
                    .fallbackToDestructiveMigrationOnDowngrade()
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
