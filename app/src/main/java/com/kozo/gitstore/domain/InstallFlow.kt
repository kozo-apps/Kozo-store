package com.kozo.gitstore.domain

/**
 * Pure-Kotlin representation of PackageInstaller status codes and transition helpers.
 */
enum class InstallerStatus {
    SUCCESS,
    PENDING_USER_ACTION,
    CONFLICT,
    ABORTED,
    FAILURE;

    companion object {
        // Mirrors documented android.content.pm.PackageInstaller.STATUS_* constants
        const val PLATFORM_PENDING_USER_ACTION = -1
        const val PLATFORM_SUCCESS = 0
        const val PLATFORM_FAILURE = 1
        const val PLATFORM_ABORTED = 3
        const val PLATFORM_CONFLICT = 5
        const val PLATFORM_INCOMPATIBLE = 7

        fun fromPlatform(code: Int, message: String?): InstallerStatus = when (code) {
            PLATFORM_PENDING_USER_ACTION -> PENDING_USER_ACTION
            PLATFORM_SUCCESS -> SUCCESS
            PLATFORM_ABORTED -> ABORTED
            PLATFORM_CONFLICT -> CONFLICT
            else -> if (
                message != null && (
                    message.contains("DOWNGRADE", ignoreCase = true) ||
                        message.contains("UPDATE_INCOMPATIBLE", ignoreCase = true)
                    )
            ) {
                CONFLICT
            } else {
                FAILURE
            }
        }
    }
}

data class InstallJob(
    val repoFullName: String,
    val repoName: String,
    val releaseTag: String,
    val apkPath: String,
    val packageName: String?,
    val versionCode: Long?,
    val versionName: String?,
    val isSelfUpdate: Boolean,
    val uninstallPerformed: Boolean = false
) {
    val canUninstallFirst: Boolean
        get() = !isSelfUpdate && !packageName.isNullOrBlank()
}

enum class UninstallReason {
    USER_REQUESTED,
    CONFLICT
}

sealed interface InstallFlowState {
    data object Idle : InstallFlowState

    data class AwaitingUninstallConfirm(
        val job: InstallJob,
        val reason: UninstallReason,
        val detail: String?
    ) : InstallFlowState

    data class Uninstalling(val job: InstallJob) : InstallFlowState

    data class Installing(val job: InstallJob) : InstallFlowState

    data class SelfUpdateConflict(
        val job: InstallJob,
        val detail: String?
    ) : InstallFlowState

    data class Completed(
        val job: InstallJob,
        val success: Boolean,
        val message: String
    ) : InstallFlowState
}

sealed interface InstallFlowEvent {
    data class DownloadCompleted(
        val job: InstallJob,
        val targetInstalled: Boolean,
        val cleanReinstall: Boolean,
        val skipConfirm: Boolean
    ) : InstallFlowEvent

    data object UserConfirmedUninstall : InstallFlowEvent
    data object UserCancelled : InstallFlowEvent
    data class UninstallResult(val status: InstallerStatus, val message: String?) : InstallFlowEvent
    data class InstallResult(val status: InstallerStatus, val message: String?) : InstallFlowEvent
    data object SelfUpdateExported : InstallFlowEvent
    data object Acknowledge : InstallFlowEvent
}

sealed interface InstallEffect {
    data class StartInstall(val job: InstallJob) : InstallEffect
    data class StartUninstall(val job: InstallJob) : InstallEffect
    data class DeleteApk(val path: String) : InstallEffect
    data class RecordInstalledMapping(val job: InstallJob) : InstallEffect
}

data class InstallTransition(
    val state: InstallFlowState,
    val effects: List<InstallEffect> = emptyList()
)

object InstallFlowMachine {

    fun reduce(state: InstallFlowState, event: InstallFlowEvent): InstallTransition {
        return when (state) {
            is InstallFlowState.Idle, is InstallFlowState.Completed -> when (event) {
                is InstallFlowEvent.DownloadCompleted -> {
                    val job = event.job
                    if (event.cleanReinstall && event.targetInstalled && job.canUninstallFirst) {
                        if (event.skipConfirm) {
                            InstallTransition(
                                state = InstallFlowState.Uninstalling(job),
                                effects = listOf(InstallEffect.StartUninstall(job))
                            )
                        } else {
                            InstallTransition(
                                state = InstallFlowState.AwaitingUninstallConfirm(
                                    job = job,
                                    reason = UninstallReason.USER_REQUESTED,
                                    detail = null
                                )
                            )
                        }
                    } else {
                        InstallTransition(
                            state = InstallFlowState.Installing(job),
                            effects = listOf(InstallEffect.StartInstall(job))
                        )
                    }
                }

                is InstallFlowEvent.Acknowledge -> {
                    if (state is InstallFlowState.Completed) {
                        InstallTransition(InstallFlowState.Idle)
                    } else {
                        InstallTransition(state)
                    }
                }

                else -> InstallTransition(state)
            }

            is InstallFlowState.AwaitingUninstallConfirm -> when (event) {
                is InstallFlowEvent.UserConfirmedUninstall -> {
                    val job = state.job
                    if (job.canUninstallFirst) {
                        InstallTransition(
                            state = InstallFlowState.Uninstalling(job),
                            effects = listOf(InstallEffect.StartUninstall(job))
                        )
                    } else {
                        val reason = if (job.isSelfUpdate) {
                            "Cannot uninstall Kozo Store from within itself."
                        } else {
                            "Cannot uninstall because package name is unknown."
                        }
                        InstallTransition(
                            state = InstallFlowState.Completed(
                                job = job,
                                success = false,
                                message = reason
                            ),
                            effects = listOf(InstallEffect.DeleteApk(job.apkPath))
                        )
                    }
                }

                is InstallFlowEvent.UserCancelled -> InstallTransition(
                    state = InstallFlowState.Idle,
                    effects = listOf(InstallEffect.DeleteApk(state.job.apkPath))
                )

                else -> InstallTransition(state)
            }

            is InstallFlowState.Uninstalling -> when (event) {
                is InstallFlowEvent.UninstallResult -> when (event.status) {
                    InstallerStatus.PENDING_USER_ACTION -> InstallTransition(state)
                    InstallerStatus.SUCCESS -> {
                        val nextJob = state.job.copy(uninstallPerformed = true)
                        InstallTransition(
                            state = InstallFlowState.Installing(nextJob),
                            effects = listOf(InstallEffect.StartInstall(nextJob))
                        )
                    }

                    InstallerStatus.ABORTED -> InstallTransition(
                        state = InstallFlowState.Completed(
                            job = state.job,
                            success = false,
                            message = "Uninstall cancelled"
                        ),
                        effects = listOf(InstallEffect.DeleteApk(state.job.apkPath))
                    )

                    InstallerStatus.FAILURE, InstallerStatus.CONFLICT -> {
                        val detail = event.message?.takeIf { it.isNotBlank() } ?: "Unknown error"
                        InstallTransition(
                            state = InstallFlowState.Completed(
                                job = state.job,
                                success = false,
                                message = "Uninstall failed: $detail"
                            ),
                            effects = listOf(InstallEffect.DeleteApk(state.job.apkPath))
                        )
                    }
                }

                else -> InstallTransition(state)
            }

            is InstallFlowState.Installing -> when (event) {
                is InstallFlowEvent.InstallResult -> {
                    val job = state.job
                    when (event.status) {
                        InstallerStatus.PENDING_USER_ACTION -> InstallTransition(state)
                        InstallerStatus.SUCCESS -> InstallTransition(
                            state = InstallFlowState.Completed(
                                job = job,
                                success = true,
                                message = "Installed ${job.repoName} ${job.releaseTag}"
                            ),
                            effects = listOf(
                                InstallEffect.RecordInstalledMapping(job),
                                InstallEffect.DeleteApk(job.apkPath)
                            )
                        )

                        InstallerStatus.CONFLICT -> {
                            val detail = event.message?.takeIf { it.isNotBlank() }
                            when {
                                job.isSelfUpdate -> InstallTransition(
                                    state = InstallFlowState.SelfUpdateConflict(job, detail)
                                )

                                job.uninstallPerformed || !job.canUninstallFirst -> InstallTransition(
                                    state = InstallFlowState.Completed(
                                        job = job,
                                        success = false,
                                        message = "Install conflict: ${detail ?: "Incompatible package"}"
                                    ),
                                    effects = listOf(InstallEffect.DeleteApk(job.apkPath))
                                )

                                else -> InstallTransition(
                                    state = InstallFlowState.AwaitingUninstallConfirm(
                                        job = job,
                                        reason = UninstallReason.CONFLICT,
                                        detail = detail
                                    )
                                )
                            }
                        }

                        InstallerStatus.ABORTED -> {
                            val msg = if (job.uninstallPerformed) {
                                "Installation cancelled (previous version was already removed)"
                            } else {
                                "Installation cancelled"
                            }
                            InstallTransition(
                                state = InstallFlowState.Completed(
                                    job = job,
                                    success = false,
                                    message = msg
                                ),
                                effects = listOf(InstallEffect.DeleteApk(job.apkPath))
                            )
                        }

                        InstallerStatus.FAILURE -> {
                            val detail = event.message?.takeIf { it.isNotBlank() } ?: "Unknown error"
                            InstallTransition(
                                state = InstallFlowState.Completed(
                                    job = job,
                                    success = false,
                                    message = "Installation failed: $detail"
                                ),
                                effects = listOf(InstallEffect.DeleteApk(job.apkPath))
                            )
                        }
                    }
                }

                is InstallFlowEvent.UserCancelled -> InstallTransition(
                    state = InstallFlowState.Idle,
                    effects = listOf(InstallEffect.DeleteApk(state.job.apkPath))
                )

                else -> InstallTransition(state)
            }

            is InstallFlowState.SelfUpdateConflict -> when (event) {
                is InstallFlowEvent.SelfUpdateExported, is InstallFlowEvent.UserCancelled -> InstallTransition(
                    state = InstallFlowState.Idle,
                    effects = listOf(InstallEffect.DeleteApk(state.job.apkPath))
                )

                else -> InstallTransition(state)
            }
        }
    }
}
