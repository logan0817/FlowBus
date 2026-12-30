package com.logan.flowbus.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow

/** 发送结果只反映底层接收情况。accepted 为 true 时，仍可能没有收集者或发生策略丢弃。 */
sealed interface PublishResult {
    val accepted: Boolean
    /** 发送前采样的订阅数，不能用于等待某个接收方登记。 */
    val subscriberCount: Int
    val overflowPolicy: BufferOverflow
    val replayCount: Int
    /** 仅在 accepted 为 false 时存在。 */
    val rejectionReason: FlowBusPostOutcome?
}

sealed interface EventSource<T : Any> {
    /** 一次取流绑定一代 store。重新调用会重新解析共享来源。 */
    fun flow(onSubscribed: (() -> Unit)? = null): Flow<T>
    fun inspect(): FlowBusChannelSnapshot?

    /**
     * 查看当前实际流的进程内身份，可与诊断通知的 channel 对照。
     * 未创建或已移除的流返回 null。显式查询可分配身份，不会创建流、安装观察器或追溯旧订阅。
     * 共享作用域重建后请重新查询。输出日志时避免直接打印事件名和作用域名。
     */
    fun diagnosticChannel(): FlowBusDiagnosticChannel?

    /** 按来源的异常策略串行处理。原生 flow() 的下游操作符仍由调用方处理。 */
    @JvmSynthetic
    suspend fun collect(
        dispatcher: CoroutineDispatcher? = null,
        onSubscribed: (() -> Unit)? = null,
        onReceived: suspend (T) -> Unit
    )
}

sealed interface EventPublisher<T : Any> {
    /** 立即尝试发送。需要等待缓冲空位时，选择 SUSPEND 并调用 [emit]。 */
    fun tryPublish(value: T): PublishResult
    /** 按通道策略发送。普通事件在没有订阅者时不会等待下一个订阅者。 */
    @JvmSynthetic suspend fun emit(value: T)
}

sealed interface EventStream<T : Any> : EventSource<T>, EventPublisher<T> {
    /** 返回独立只读视图。只把流的静态类型改为 EventSource 不会隔离发布能力。 */
    fun asSource(): EventSource<T>
}

sealed interface SignalStream : EventStream<Unit> {
    fun tryPublish(): PublishResult = tryPublish(Unit)
    @JvmSynthetic suspend fun emit() = emit(Unit)
}

sealed interface ReplayEventSource<T : Any> : EventSource<T> {
    fun peekLatest(): T?
    fun replayCache(): List<T>
    /** 只影响每次订阅建立时的历史，之后的实时事件原样转发。 */
    fun withReplay(mode: ReplayMode): EventSource<T>
}

sealed interface ReplayEventStream<T : Any> : EventStream<T>, ReplayEventSource<T> {
    override fun asSource(): ReplayEventSource<T>
    /** 取出最近有效值并清空整份历史，不撤回在途的实时投递。 */
    fun consumeLatest(): T?
    fun clearReplay()
}

/** 跨重组按来源和声明比较。只读视图和发送端是独立对象。 */
internal open class BoundSource<T : Any>(
    protected val binding: Binding<T>, private val mode: ReplayMode = ReplayMode.ALL
) : EventSource<T> {
    override fun flow(onSubscribed: (() -> Unit)?): Flow<T> = binding.write { store ->
        store.flow(binding, onSubscribed, mode)
    }

    override fun inspect(): FlowBusChannelSnapshot? = binding.read { it.inspectChannel(binding.spec.key) }

    override fun diagnosticChannel(): FlowBusDiagnosticChannel? = binding.read {
        it.diagnosticChannel(binding.spec.name, binding.sticky)
    }

    override suspend fun collect(dispatcher: CoroutineDispatcher?, onSubscribed: (() -> Unit)?, onReceived: suspend (T) -> Unit) {
        collectFlowBusSuspendingSequentially(
            flow(onSubscribed), binding.spec.key, binding.scopeName, binding.sticky, dispatcher,
            binding.config.logger, binding.config.errorHandler, onReceived
        )
    }

    final override fun equals(other: Any?): Boolean = other is BoundSource<*> && javaClass == other.javaClass &&
        binding.sourceIdentity === other.binding.sourceIdentity && binding.scopeName == other.binding.scopeName &&
        binding.spec.key == other.binding.spec.key &&
        binding.sticky == other.binding.sticky && binding.policy == other.binding.policy &&
        binding.ttlNanos == other.binding.ttlNanos && mode == other.mode

    final override fun hashCode(): Int = 31 * (31 * binding.sourceIdentity.hashCode() + binding.spec.key.hashCode()) + mode.hashCode()
}

internal open class BoundStream<T : Any>(binding: Binding<T>) : BoundSource<T>(binding), EventStream<T> {
    override fun tryPublish(value: T): PublishResult {
        binding.validate(value)
        return binding.write { it.postResult(binding, value) }
    }
    override suspend fun emit(value: T) = binding.emit(value)
    override fun asSource(): EventSource<T> = BoundSource(binding)
}

internal class BoundSignal(binding: Binding<Unit>) : BoundStream<Unit>(binding), SignalStream

private class ReadReplay<T : Any>(binding: Binding<T>) : BoundSource<T>(binding), ReplayEventSource<T> {
    override fun peekLatest(): T? = binding.read { it.peekStickyLatest(binding.spec.key) }
    override fun replayCache(): List<T> = binding.read { store ->
        val values = store.stickyReplayCache(binding.spec.name)
        require(values.all { binding.spec.boxedType.isInstance(it) }) { "Incompatible replay values" }
        @Suppress("UNCHECKED_CAST")
        values as List<T>
    }.orEmpty()
    override fun withReplay(mode: ReplayMode): EventSource<T> = BoundSource(binding, mode)
}

internal class BoundReplay<T : Any>(binding: Binding<T>) : BoundStream<T>(binding), ReplayEventStream<T> {
    private val source = ReadReplay(binding)
    override fun asSource(): ReplayEventSource<T> = source
    override fun peekLatest(): T? = source.peekLatest()
    override fun replayCache(): List<T> = source.replayCache()
    override fun withReplay(mode: ReplayMode): EventSource<T> = source.withReplay(mode)
    override fun consumeLatest(): T? = binding.read { it.consumeStickyLatest(binding.spec.key) }
    override fun clearReplay() { binding.read { it.clearSticky(binding.spec.key) } }
}
