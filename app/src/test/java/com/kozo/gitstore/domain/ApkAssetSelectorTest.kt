package com.kozo.gitstore.domain

import com.kozo.gitstore.data.local.model.StoredApkAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ApkAssetSelectorTest {

    @Test
    fun `selectPreferredAsset prefers arm64-v8a then universal`() {
        val x86 = StoredApkAsset(1, "app-x86_64-release.apk", "https://example.com/1", 10_000_000)
        val arm64 = StoredApkAsset(2, "app-arm64-v8a-release.apk", "https://example.com/2", 12_000_000)
        val universal = StoredApkAsset(3, "app-universal-release.apk", "https://example.com/3", 20_000_000)

        val picked = ApkAssetSelector.selectPreferredAsset(
            assets = listOf(x86, universal, arm64),
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a")
        )
        assertEquals(arm64, picked)

        val pickedUniversal = ApkAssetSelector.selectPreferredAsset(
            assets = listOf(x86, universal),
            supportedAbis = listOf("arm64-v8a")
        )
        assertEquals(universal, pickedUniversal)
    }

    @Test
    fun `selectPreferredAsset returns null for empty list`() {
        assertNull(ApkAssetSelector.selectPreferredAsset(emptyList()))
    }

    @Test
    fun `formatFileSize formats bytes into readable units`() {
        assertEquals("Unknown size", ApkAssetSelector.formatFileSize(0L))
        assertEquals("512 KB", ApkAssetSelector.formatFileSize(512 * 1024L))
        assertEquals("14.5 MB", ApkAssetSelector.formatFileSize((14.5 * 1024 * 1024).toLong()))
    }
}
