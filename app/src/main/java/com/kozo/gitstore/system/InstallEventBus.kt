package com.kozo.gitstore.system

import com.kozo.gitstore.domain.InstallerStatus
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

enum class InstallerOperation {
    INSTALL,
    UNINSTALL
}

data class InstallerCallback(
    val opId: Long,
    val operation: InstallerOperation,
    val status: InstallerStatus,
    val rawStatus: Int,
    val message: String?
)

object InstallEventBus {
    private val _events = MutableSharedFlow<InstallerCallback>(extraBufferCapacity = 32)
    val events: SharedFlow<InstallerCallback> = _events.asSharedFlow()

    fun emit(callback: InstallerCallback): Boolean = _events.tryEmit(callback)
}
