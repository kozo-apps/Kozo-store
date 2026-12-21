package com.kozo.gitstore.domain

import com.kozo.gitstore.data.remote.model.GitHubAssetDto
import com.kozo.gitstore.data.remote.model.GitHubReleaseDto

/**
 * Filters GitHub releases and assets to retain only non-draft releases containing `.apk` assets.
 */
object ApkReleaseFilter {

    fun isApkAsset(name: String): Boolean = name.endsWith(".apk", ignoreCase = true)

    /**
     * Returns the first non-draft release containing at least one `.apk` asset (prereleases allowed),
     * or `null` when no release publishes an APK.
     */
    fun latestApkRelease(releases: List<GitHubReleaseDto>): GitHubReleaseDto? {
        return releases
            .asSequence()
            .filter { !it.draft }
            .firstOrNull { release -> release.assets.any { isApkAsset(it.name) } }
    }

    /**
     * Returns only `.apk` assets from the given release (excludes `meta.json`, `.zip`, etc.).
     */
    fun apkAssets(release: GitHubReleaseDto): List<GitHubAssetDto> {
        return release.assets.filter { isApkAsset(it.name) }
    }
}
