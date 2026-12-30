package com.logan.flowbus.core

/** Kotlin 使用 bus[spec]，Java 使用 stream(spec)。取得句柄不登记通道，也不转移关闭权限。 */
sealed interface EventBus {
    fun <T : Any> stream(spec: EventSpec<T>): EventStream<T> = when (spec) {
        is ReplayEventSpec<T> -> stream(spec)
        // SignalSpec 固定继承 EventSpec<Unit>，泛型转发也必须保留信号视图。
        is SignalSpec -> {
            @Suppress("UNCHECKED_CAST")
            stream(spec) as EventStream<T>
        }
        else -> BoundStream(Binding(this, spec))
    }

    fun <T : Any> stream(spec: ReplayEventSpec<T>): ReplayEventStream<T> = BoundReplay(Binding(this, spec))
    fun stream(spec: SignalSpec): SignalStream = BoundSignal(Binding(this, spec))

    @JvmSynthetic
    operator fun <T : Any> get(spec: EventSpec<T>): EventStream<T> = stream(spec)
    @JvmSynthetic
    operator fun <T : Any> get(spec: ReplayEventSpec<T>): ReplayEventStream<T> = stream(spec)
    @JvmSynthetic
    operator fun get(spec: SignalSpec): SignalStream = stream(spec)
}

/** 每次实际操作只解析一次来源。独占句柄在挂起发送结束前始终保留在途计数。 */
internal class Binding<T : Any>(val bus: EventBus, val spec: EventSpec<T>) {
    val sticky = spec is ReplayEventSpec<*>
    fun validate(value: T) {
        require(spec.boxedType.isInstance(value)) { "Unexpected value for '$scopeName/${spec.name}'" }
    }
    val scopeName = when (bus) {
        is FlowBus -> null
        is ScopedFlowBus -> bus.scopeName
        is FlowBusScope -> bus.scopeName
    }
    // 同一实例的共享视图可反复获取。独占句柄和新开的同名句柄必须保持隔离。
    val sourceIdentity = if (bus is ScopedFlowBus) bus.sourceIdentity else bus
    val config = when (bus) {
        is FlowBus -> bus.config
        is ScopedFlowBus -> bus.currentConfig()
        is FlowBusScope -> bus.currentConfig()
    }
    val policy = spec.resolve(config)
    val ttlNanos = (spec as? ReplayEventSpec<*>)?.ttl?.inWholeNanoseconds

    inline fun <R> write(action: (FlowBusStore) -> R): R = when (bus) {
        is FlowBus -> action(bus.eventStore())
        is ScopedFlowBus -> action(bus.eventStore())
        is FlowBusScope -> bus.withOpenOperation { action(it.eventStore()) }
    }

    suspend fun emit(value: T) {
        validate(value)
        when (bus) {
            is FlowBus -> bus.eventStore().emit(this, value)
            is ScopedFlowBus -> bus.eventStore().emit(this, value)
            is FlowBusScope -> emitOwned(bus, value)
        }
    }

    // 只有独占作用域需要跨挂起保留在途计数，避免普通发送也为 finally 创建协程状态对象。
    private suspend fun emitOwned(owner: FlowBusScope, value: T) {
        owner.withOpenOperation { it.eventStore().emit(this, value) }
    }

    inline fun <R> read(action: (FlowBusStore) -> R): R? {
        val store = when (bus) {
            is FlowBus -> bus.eventStore()
            is ScopedFlowBus -> bus.existingStore()
            is FlowBusScope -> return bus.readExisting { store ->
                store.checkBinding(this)
                action(store)
            }
        } ?: return null
        store.checkBinding(this)
        return action(store)
    }
}
