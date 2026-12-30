package com.logan.flowbus.binaryconsumer

import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.FlowBusDiagnosticEvent
import com.logan.flowbus.core.eventKey

/** 用 1.4.0 编译一次，验证旧诊断观察器和关闭句柄在两版上都可用。 */
object BinaryCoreConsumer140 {
    fun verify() {
        val bus = FlowBus()
        val key = eventKey<String>("binary.diagnostic")
        val received = mutableListOf<FlowBusDiagnosticEvent>()
        val handle = bus.observeDiagnostics { received += it }
        bus.post(key, "first")
        handle.close()
        bus.post(key, "second")
        check((received.single() as FlowBusDiagnosticEvent.Published).result.accepted)
    }
}
