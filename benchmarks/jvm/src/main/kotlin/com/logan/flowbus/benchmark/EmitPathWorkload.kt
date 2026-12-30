package com.logan.flowbus.benchmark

import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.FlowBusConfig
import com.logan.flowbus.core.event
import com.logan.flowbus.core.eventKey
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** 默认四种场景兼容 1.4.0。只有显式指定 bound 时才加载使用 2.0 符号的工作负载。 */
class EmitPathWorkload(private val adapter: String, private val scenario: String) {
    private val batch = when (scenario) {
        "active1", "inlineBatch" -> Workload(adapter, scenario)
        else -> null
    }
    private val bus = FlowBus(FlowBusConfig(overflowPolicy = BufferOverflow.SUSPEND))
    private val key = eventKey<Int>("benchmark.event")
    private val probe = if (scenario == "steady") ActiveStreamProbe(bus.flow(key)) else null
    private val bound = if (scenario == "bound") BoundEmitWorkload(bus) else null

    init {
        require(adapter == "bus")
        if (scenario == "subscribe") bus.flow(key)
    }

    fun run(): Workload.Result = when (scenario) {
        "bound" -> checkNotNull(bound).run()
        "steady" -> runBlocking {
            repeat(128) { bus.emit(key, it) }
            checkNotNull(probe).verifyBatch(128)
            Workload.Result(128, 128, 8128)
        }
        "subscribe" -> runBlocking {
            var registrations = 0L
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                bus.flow(key) { registrations++ }.collect { error("Unexpected event") }
            }
            check(collector.isActive && registrations == 1L)
            collector.cancelAndJoin()
            Workload.Result(0, 0, registrations)
        }
        else -> checkNotNull(batch).run().also {
            check(it.sent == 128L && it.received == 128L && it.digest == 8128L)
        }
    }

    fun close() {
        probe?.close()
        bound?.close()
    }
}

/** 和 steady 采用相同的缓冲策略、订阅与逐条校验，仅替换发布入口。 */
private class BoundEmitWorkload(bus: FlowBus) {
    private val stream = bus[event<Int>("benchmark.event")]
    private val probe = ActiveStreamProbe(stream.flow())

    fun run(): Workload.Result = runBlocking {
        repeat(128) { stream.emit(it) }
        probe.verifyBatch(128)
        Workload.Result(128, 128, 8128)
    }

    fun close() = probe.close()
}
