package com.kozo.gitstore.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionComparatorTest {

    @Test
    fun `compareVersions orders semantic versions and prereleases correctly`() {
        assertTrue(VersionComparator.compareVersions("v0.2.0", "v0.1.0") > 0)
        assertTrue(VersionComparator.compareVersions("v1.10.0", "v1.2.0") > 0)
        assertTrue(VersionComparator.compareVersions("v0.1.0", "v0.1.0-beta.1") > 0)
        assertTrue(VersionComparator.compareVersions("v0.1.0-beta.2", "v0.1.0-beta.1") > 0)
        assertTrue(VersionComparator.compareVersions("v0.1.0-rc.1", "v0.1.0-beta.9") > 0)
        assertEquals(0, VersionComparator.compareVersions("v1.0.0", "1.0.0"))
        assertTrue(VersionComparator.compareVersions("v0.1.0-beta.1", "v0.1.0") < 0)
    }

    @Test
    fun `isUpdateAvailable prioritizes meta versionCode when present`() {
        assertTrue(
            VersionComparator.isUpdateAvailable(
                latestTag = "v1.0.0",
                metaVersionCode = 5L,
                metaVersionName = "1.0.0",
                deviceVersionCode = 4L,
                deviceVersionName = "1.0.0",
                recordedInstalledTag = "v1.0.0",
                recordedVersionCode = 4L
            )
        )
        assertFalse(
            VersionComparator.isUpdateAvailable(
                latestTag = "v2.0.0",
                metaVersionCode = 5L,
                metaVersionName = "2.0.0",
                deviceVersionCode = 5L,
                deviceVersionName = "1.9.0",
                recordedInstalledTag = "v1.9.0",
                recordedVersionCode = 5L
            )
        )
    }

    @Test
    fun `isUpdateAvailable compares recorded tag and live versionName accurately`() {
        assertTrue(
            VersionComparator.isUpdateAvailable(
                latestTag = "v0.2.0",
                metaVersionCode = null,
                metaVersionName = null,
                deviceVersionCode = 1L,
                deviceVersionName = "0.1.0-beta.1",
                recordedInstalledTag = "v0.1.0-beta.1",
                recordedVersionCode = 1L
            )
        )
        assertFalse(
            VersionComparator.isUpdateAvailable(
                latestTag = "v0.1.0-beta.1",
                metaVersionCode = null,
                metaVersionName = null,
                deviceVersionCode = 1L,
                deviceVersionName = "0.1.0-beta.1",
                recordedInstalledTag = "v0.1.0-beta.1",
                recordedVersionCode = 1L
            )
        )
    }

    @Test
    fun `isUpdateAvailable detects self-update from meta json versionCode`() {
        assertTrue(
            VersionComparator.isUpdateAvailable(
                latestTag = "v0.1.1-beta.1",
                metaVersionCode = 3L,
                metaVersionName = "0.1.1-beta.1",
                deviceVersionCode = 2L,
                deviceVersionName = "0.1.0-beta.2",
                recordedInstalledTag = "v0.1.0-beta.2",
                recordedVersionCode = 2L
            )
        )
        assertFalse(
            VersionComparator.isUpdateAvailable(
                latestTag = "v0.1.1-beta.1",
                metaVersionCode = 3L,
                metaVersionName = "0.1.1-beta.1",
                deviceVersionCode = 3L,
                deviceVersionName = "0.1.1-beta.1",
                recordedInstalledTag = "v0.1.1-beta.1",
                recordedVersionCode = 3L
            )
        )
    }
}
