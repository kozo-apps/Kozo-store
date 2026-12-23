package com.kozo.gitstore.domain

import com.kozo.gitstore.data.remote.model.GitHubAssetDto
import com.kozo.gitstore.data.remote.model.GitHubReleaseDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApkReleaseFilterTest {

    private fun asset(id: Long, name: String) = GitHubAssetDto(
        id = id,
        name = name,
        size = 1024L,
        browserDownloadUrl = "https://example.com/$name"
    )

    private fun release(
        id: Long,
        tag: String,
        draft: Boolean = false,
        prerelease: Boolean = false,
        assets: List<GitHubAssetDto>
    ) = GitHubReleaseDto(
        id = id,
        tagName = tag,
        draft = draft,
        prerelease = prerelease,
        assets = assets
    )

    @Test
    fun `latestApkRelease returns null when empty or lacking apk assets`() {
        assertNull(ApkReleaseFilter.latestApkRelease(emptyList()))

        val nonApk = listOf(
            release(1, "v1.0.0", assets = listOf(asset(1, "source.zip"), asset(2, "meta.json")))
        )
        assertNull(ApkReleaseFilter.latestApkRelease(nonApk))
    }

    @Test
    fun `latestApkRelease skips drafts and returns newest non-draft apk release including prereleases`() {
        val draftWithApk = release(1, "v2.0.0", draft = true, assets = listOf(asset(1, "app.apk")))
        val zipOnly = release(2, "v1.5.0", assets = listOf(asset(2, "bundle.zip")))
        val betaWithApk = release(
            3,
            "v1.4.0-beta.1",
            prerelease = true,
            assets = listOf(asset(3, "app-beta.APK"), asset(4, "meta.json"))
        )
        val stableWithApk = release(4, "v1.3.0", assets = listOf(asset(5, "app.apk")))

        val selected = ApkReleaseFilter.latestApkRelease(
            listOf(draftWithApk, zipOnly, betaWithApk, stableWithApk)
        )
        assertEquals(betaWithApk, selected)

        val apksOnly = ApkReleaseFilter.apkAssets(betaWithApk)
        assertEquals(listOf("app-beta.APK"), apksOnly.map { it.name })
    }

    @Test
    fun `signed release apk with meta json is recognized and selected`() {
        val signedAsset = asset(10, "kozo-store-v0.1.1-beta.1-release.apk")
        val metaAsset = asset(11, "meta.json")
        val signedRelease = release(
            id = 42,
            tag = "v0.1.1-beta.1",
            prerelease = true,
            assets = listOf(metaAsset, signedAsset)
        )

        val pickedRelease = ApkReleaseFilter.latestApkRelease(listOf(signedRelease))
        assertEquals(signedRelease, pickedRelease)

        val apkAssets = ApkReleaseFilter.apkAssets(pickedRelease!!)
        assertEquals(listOf("kozo-store-v0.1.1-beta.1-release.apk"), apkAssets.map { it.name })

        val storedAssets = apkAssets.map {
            com.kozo.gitstore.data.local.model.StoredApkAsset(
                id = it.id,
                name = it.name,
                downloadUrl = it.browserDownloadUrl,
                sizeBytes = it.size,
                contentType = it.contentType
            )
        }
        val preferred = ApkAssetSelector.selectPreferredAsset(storedAssets)
        assertEquals("kozo-store-v0.1.1-beta.1-release.apk", preferred?.name)
    }
}
