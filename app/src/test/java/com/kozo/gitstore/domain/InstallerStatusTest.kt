package com.kozo.gitstore.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class InstallerStatusTest {

    @Test
    fun `fromPlatform maps documented PackageInstaller status codes and conflict messages`() {
        assertEquals(
            InstallerStatus.CONFLICT,
            InstallerStatus.fromPlatform(InstallerStatus.PLATFORM_CONFLICT, null)
        )
        assertEquals(
            InstallerStatus.ABORTED,
            InstallerStatus.fromPlatform(InstallerStatus.PLATFORM_ABORTED, null)
        )
        assertEquals(
            InstallerStatus.PENDING_USER_ACTION,
            InstallerStatus.fromPlatform(InstallerStatus.PLATFORM_PENDING_USER_ACTION, null)
        )
        assertEquals(
            InstallerStatus.SUCCESS,
            InstallerStatus.fromPlatform(InstallerStatus.PLATFORM_SUCCESS, null)
        )
        assertEquals(
            InstallerStatus.CONFLICT,
            InstallerStatus.fromPlatform(InstallerStatus.PLATFORM_INCOMPATIBLE, "INSTALL_FAILED_VERSION_DOWNGRADE")
        )
        assertEquals(
            InstallerStatus.CONFLICT,
            InstallerStatus.fromPlatform(
                InstallerStatus.PLATFORM_FAILURE,
                "INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match"
            )
        )
        assertEquals(
            InstallerStatus.FAILURE,
            InstallerStatus.fromPlatform(InstallerStatus.PLATFORM_FAILURE, "other")
        )
    }
}
