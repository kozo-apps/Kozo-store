package com.kozo.gitstore.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

@Database(
    entities = [
        HttpCacheEntity::class,
        CachedAppEntity::class,
        InstalledMappingEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class StoreDatabase : RoomDatabase() {
    abstract fun storeDao(): StoreDao

    companion object {
        private const val DATABASE_NAME = "kozo_store.db"

        /**
         * Explicit migrations list. Per AGENTS.md invariants, never enable
         * fallbackToDestructiveMigration() in production builds.
         */
        val MIGRATIONS: Array<Migration> = emptyArray()

        fun create(context: Context): StoreDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                StoreDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(*MIGRATIONS)
                .build()
        }
    }
}
