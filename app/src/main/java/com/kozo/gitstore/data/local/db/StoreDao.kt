package com.kozo.gitstore.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface StoreDao {

    // HTTP ETag Cache
    @Query("SELECT * FROM http_cache WHERE url = :url")
    suspend fun getHttpCache(url: String): HttpCacheEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putHttpCache(entry: HttpCacheEntity)

    @Query("DELETE FROM http_cache")
    suspend fun clearHttpCache()

    // Cached APK Apps
    @Query("SELECT * FROM cached_apps ORDER BY repoName COLLATE NOCASE ASC")
    fun observeCachedApps(): Flow<List<CachedAppEntity>>

    @Query("SELECT * FROM cached_apps ORDER BY repoName COLLATE NOCASE ASC")
    suspend fun getCachedApps(): List<CachedAppEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCachedApps(apps: List<CachedAppEntity>)

    @Query("DELETE FROM cached_apps WHERE repoFullName NOT IN (:activeRepoFullNames)")
    suspend fun deleteStaleCachedApps(activeRepoFullNames: List<String>)

    @Query("DELETE FROM cached_apps")
    suspend fun clearCachedApps()

    // Repo -> Installed Package Mappings
    @Query("SELECT * FROM installed_mappings")
    fun observeInstalledMappings(): Flow<List<InstalledMappingEntity>>

    @Query("SELECT * FROM installed_mappings")
    suspend fun getInstalledMappings(): List<InstalledMappingEntity>

    @Query("SELECT * FROM installed_mappings WHERE repoFullName = :repoFullName")
    suspend fun getInstalledMapping(repoFullName: String): InstalledMappingEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertInstalledMapping(mapping: InstalledMappingEntity)

    @Query("DELETE FROM installed_mappings WHERE repoFullName = :repoFullName")
    suspend fun deleteInstalledMapping(repoFullName: String)
}
