package com.logan.flowbusapp.nonui

import com.logan.flowbus.core.event

internal val command = event<Long>("sync.run")
internal val progress = event<SyncLog>("sync.progress")

internal sealed interface SyncLog {
    val scopeName: String
    val requestId: Long
    val message: String
}

internal data class ViewModelSyncLog(
    override val scopeName: String,
    override val requestId: Long,
    override val message: String
) : SyncLog

internal data class RepositorySyncLog(
    override val scopeName: String,
    override val requestId: Long,
    override val message: String
) : SyncLog

internal data class WorkerSyncLog(
    override val scopeName: String,
    override val requestId: Long,
    override val message: String
) : SyncLog

internal data class Receipt(val log: SyncLog, val elapsedMs: Long)

internal data class SyncState(
    val ready: Boolean = false,
    val requestId: Long = 0,
    val receipts: List<Receipt> = emptyList()
) {
    val complete get() = receipts.any { it.log is RepositorySyncLog } && receipts.any { it.log is WorkerSyncLog }
    val running get() = requestId != 0L && !complete

    fun append(log: SyncLog, elapsedMs: Long): SyncState {
        if (!running || log.requestId != requestId || receipts.any { it.log.javaClass == log.javaClass }) return this
        return copy(receipts = receipts + Receipt(log, elapsedMs))
    }
}
