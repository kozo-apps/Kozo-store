package com.kozo.gitstore.data.local.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "http_cache")
data class HttpCacheEntity(
    @PrimaryKey val url: String,
    val etag: String?,
    val bodyJson: String,
    val nextPageUrl: String?,
    val updatedAtMs: Long
)

@Entity(tableName = "cached_apps")
data class CachedAppEntity(
    @PrimaryKey val repoFullName: String,
    val owner: String,
    val repoName: String,
    val description: String?,
    val htmlUrl: String,
    val latestTag: String,
    val releaseName: String?,
    val releaseNotes: String?,
    val isPrerelease: Boolean,
    val publishedAt: String?,
    val assetsJson: String,
    val metaPackageName: String?,
    val metaVersionCode: Long?,
    val metaVersionName: String?,
    val updatedAtMs: Long
)

@Entity(tableName = "installed_mappings")
data class InstalledMappingEntity(
    @PrimaryKey val repoFullName: String,
    val packageName: String,
    val installedVersionCode: Long?,
    val installedVersionName: String?,
    val installedTag: String?,
    val linkedManually: Boolean,
    val updatedAtMs: Long
)
