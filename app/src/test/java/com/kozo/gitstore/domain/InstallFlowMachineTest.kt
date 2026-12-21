package com.kozo.gitstore.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallFlowMachineTest {

    private fun job(
        isSelf: Boolean = false,
        pkg: String? = "com.example.app",
        uninstallPerformed: Boolean = false
    ): InstallJob = InstallJob(
        repoFullName = if (isSelf) "kozo-apps/Kozo-store" else "kozo-apps/SampleApp",
        repoName = if (isSelf) "Kozo-store" else "SampleApp",
        releaseTag = "v0.1.0-beta.2",
        apkPath = "/cache/apks/sample.apk",
        packageName = if (isSelf) "com.kozo.gitstore" else pkg,
        versionCode = 2L,
        versionName = "0.1.0-beta.2",
        isSelfUpdate = isSelf,
        uninstallPerformed = uninstallPerformed
    )

    @Test
    fun `standard install path records mapping and deletes cached apk on success`() {
        val j = job()
        val start = InstallFlowMachine.reduce(
            InstallFlowState.Idle,
            InstallFlowEvent.DownloadCompleted(
                job = j,
                targetInstalled = false,
                cleanReinstall = false,
                skipConfirm = false
            )
        )
        assertEquals(InstallFlowState.Installing(j), start.state)
        assertEquals(listOf(InstallEffect.StartInstall(j)), start.effects)

        val done = InstallFlowMachine.reduce(
            start.state,
            InstallFlowEvent.InstallResult(InstallerStatus.SUCCESS, null)
        )
        assertTrue(done.state is InstallFlowState.Completed)
        val completed = done.state as InstallFlowState.Completed
        assertTrue(completed.success)
        assertTrue(done.effects.contains(InstallEffect.RecordInstalledMapping(j)))
        assertTrue(done.effects.contains(InstallEffect.DeleteApk(j.apkPath)))

        val ack = InstallFlowMachine.reduce(completed, InstallFlowEvent.Acknowledge)
        assertEquals(InstallFlowState.Idle, ack.state)
    }

    @Test
    fun `conflict recovery chains download conflict uninstall install and cleanup`() {
        val j = job()
        val installing = InstallFlowMachine.reduce(
            InstallFlowState.Idle,
            InstallFlowEvent.DownloadCompleted(j, targetInstalled = true, cleanReinstall = false, skipConfirm = false)
        )
        assertEquals(InstallFlowState.Installing(j), installing.state)

        val conflict = InstallFlowMachine.reduce(
            installing.state,
            InstallFlowEvent.InstallResult(InstallerStatus.CONFLICT, "INSTALL_FAILED_UPDATE_INCOMPATIBLE")
        )
        assertTrue(conflict.state is InstallFlowState.AwaitingUninstallConfirm)
        val awaiting = conflict.state as InstallFlowState.AwaitingUninstallConfirm
        assertEquals(UninstallReason.CONFLICT, awaiting.reason)
        assertEquals("INSTALL_FAILED_UPDATE_INCOMPATIBLE", awaiting.detail)
        assertTrue(conflict.effects.isEmpty())

        val uninstalling = InstallFlowMachine.reduce(awaiting, InstallFlowEvent.UserConfirmedUninstall)
        assertEquals(InstallFlowState.Uninstalling(j), uninstalling.state)
        assertEquals(listOf(InstallEffect.StartUninstall(j)), uninstalling.effects)

        val reinstalled = InstallFlowMachine.reduce(
            uninstalling.state,
            InstallFlowEvent.UninstallResult(InstallerStatus.SUCCESS, null)
        )
        val expectedJob = j.copy(uninstallPerformed = true)
        assertEquals(InstallFlowState.Installing(expectedJob), reinstalled.state)
        assertEquals(listOf(InstallEffect.StartInstall(expectedJob)), reinstalled.effects)

        val success = InstallFlowMachine.reduce(
            reinstalled.state,
            InstallFlowEvent.InstallResult(InstallerStatus.SUCCESS, null)
        )
        assertTrue((success.state as InstallFlowState.Completed).success)
        assertTrue(success.effects.contains(InstallEffect.RecordInstalledMapping(expectedJob)))
        assertTrue(success.effects.contains(InstallEffect.DeleteApk(j.apkPath)))
    }

    @Test
    fun `direct clean reinstall respects skipConfirm flag`() {
        val j = job()
        val withPrompt = InstallFlowMachine.reduce(
            InstallFlowState.Idle,
            InstallFlowEvent.DownloadCompleted(j, targetInstalled = true, cleanReinstall = true, skipConfirm = false)
        )
        assertTrue(withPrompt.state is InstallFlowState.AwaitingUninstallConfirm)
        assertEquals(
            UninstallReason.USER_REQUESTED,
            (withPrompt.state as InstallFlowState.AwaitingUninstallConfirm).reason
        )
        assertTrue(withPrompt.effects.isEmpty())

        val skipPrompt = InstallFlowMachine.reduce(
            InstallFlowState.Idle,
            InstallFlowEvent.DownloadCompleted(j, targetInstalled = true, cleanReinstall = true, skipConfirm = true)
        )
        assertEquals(InstallFlowState.Uninstalling(j), skipPrompt.state)
        assertEquals(listOf(InstallEffect.StartUninstall(j)), skipPrompt.effects)
    }

    @Test
    fun `self update guard never emits StartUninstall and routes conflict to export`() {
        val self = job(isSelf = true)
        val direct = InstallFlowMachine.reduce(
            InstallFlowState.Idle,
            InstallFlowEvent.DownloadCompleted(self, targetInstalled = true, cleanReinstall = true, skipConfirm = true)
        )
        assertEquals(InstallFlowState.Installing(self), direct.state)
        assertEquals(listOf(InstallEffect.StartInstall(self)), direct.effects)

        val conflict = InstallFlowMachine.reduce(
            direct.state,
            InstallFlowEvent.InstallResult(InstallerStatus.CONFLICT, "signatures differ")
        )
        assertEquals(InstallFlowState.SelfUpdateConflict(self, "signatures differ"), conflict.state)
        assertTrue(conflict.effects.isEmpty())

        val exported = InstallFlowMachine.reduce(conflict.state, InstallFlowEvent.SelfUpdateExported)
        assertEquals(InstallFlowState.Idle, exported.state)
        assertEquals(listOf(InstallEffect.DeleteApk(self.apkPath)), exported.effects)

        // Exhaustive guard: no combination of state and event may ever emit StartUninstall for self-update
        val states = listOf(
            InstallFlowState.Idle,
            InstallFlowState.AwaitingUninstallConfirm(self, UninstallReason.USER_REQUESTED, null),
            InstallFlowState.AwaitingUninstallConfirm(self, UninstallReason.CONFLICT, "conflict"),
            InstallFlowState.Uninstalling(self),
            InstallFlowState.Installing(self),
            InstallFlowState.SelfUpdateConflict(self, "conflict"),
            InstallFlowState.Completed(self, false, "done")
        )
        val events = listOf(
            InstallFlowEvent.DownloadCompleted(self, true, true, true),
            InstallFlowEvent.DownloadCompleted(self, true, true, false),
            InstallFlowEvent.DownloadCompleted(self, false, false, false),
            InstallFlowEvent.UserConfirmedUninstall,
            InstallFlowEvent.UserCancelled,
            InstallFlowEvent.UninstallResult(InstallerStatus.SUCCESS, null),
            InstallFlowEvent.InstallResult(InstallerStatus.CONFLICT, "mismatch"),
            InstallFlowEvent.SelfUpdateExported,
            InstallFlowEvent.Acknowledge
        )
        for (state in states) {
            for (event in events) {
                val tx = InstallFlowMachine.reduce(state, event)
                assertFalse(
                    "StartUninstall must never be emitted for self-update from $state on $event",
                    tx.effects.any { it is InstallEffect.StartUninstall }
                )
            }
        }
    }

    @Test
    fun `conflict after uninstall does not loop`() {
        val j = job(uninstallPerformed = true)
        val result = InstallFlowMachine.reduce(
            InstallFlowState.Installing(j),
            InstallFlowEvent.InstallResult(InstallerStatus.CONFLICT, "still incompatible")
        )
        assertTrue(result.state is InstallFlowState.Completed)
        val completed = result.state as InstallFlowState.Completed
        assertFalse(completed.success)
        assertEquals(listOf(InstallEffect.DeleteApk(j.apkPath)), result.effects)
    }

    @Test
    fun `cancel and aborted uninstall clean up cached apk`() {
        val j = job()
        val cancelled = InstallFlowMachine.reduce(
            InstallFlowState.AwaitingUninstallConfirm(j, UninstallReason.USER_REQUESTED, null),
            InstallFlowEvent.UserCancelled
        )
        assertEquals(InstallFlowState.Idle, cancelled.state)
        assertEquals(listOf(InstallEffect.DeleteApk(j.apkPath)), cancelled.effects)

        val aborted = InstallFlowMachine.reduce(
            InstallFlowState.Uninstalling(j),
            InstallFlowEvent.UninstallResult(InstallerStatus.ABORTED, null)
        )
        assertTrue(aborted.state is InstallFlowState.Completed)
        assertFalse((aborted.state as InstallFlowState.Completed).success)
        assertEquals(listOf(InstallEffect.DeleteApk(j.apkPath)), aborted.effects)

        val abortedAfterUninstall = InstallFlowMachine.reduce(
            InstallFlowState.Installing(j.copy(uninstallPerformed = true)),
            InstallFlowEvent.InstallResult(InstallerStatus.ABORTED, null)
        )
        val msg = (abortedAfterUninstall.state as InstallFlowState.Completed).message
        assertTrue(msg.contains("previous version was already removed"))
    }

    @Test
    fun `pending user action leaves state unchanged`() {
        val j = job()
        val installing = InstallFlowState.Installing(j)
        val uninstalling = InstallFlowState.Uninstalling(j)

        val installTx = InstallFlowMachine.reduce(
            installing,
            InstallFlowEvent.InstallResult(InstallerStatus.PENDING_USER_ACTION, null)
        )
        assertEquals(installing, installTx.state)
        assertTrue(installTx.effects.isEmpty())

        val uninstallTx = InstallFlowMachine.reduce(
            uninstalling,
            InstallFlowEvent.UninstallResult(InstallerStatus.PENDING_USER_ACTION, null)
        )
        assertEquals(uninstalling, uninstallTx.state)
        assertTrue(uninstallTx.effects.isEmpty())
    }
}
