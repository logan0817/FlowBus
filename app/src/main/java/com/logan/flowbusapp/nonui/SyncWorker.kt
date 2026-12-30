package com.logan.flowbusapp.nonui

import com.logan.flowbus.core.FlowBusScope
import com.logan.flowbus.core.observe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay

internal class SyncWorker(private val session: FlowBusScope) {
    fun start(scope: CoroutineScope) = session[command].observe(scope, Dispatchers.Default) { id ->
        delay(950) // 模拟后台处理，结束后通过同一会话回传结果。
        session[progress].emit(WorkerSyncLog(session.scopeName, id, Thread.currentThread().name))
    }
}
