package com.logan.flowbus.core

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.transform
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

internal class FlowBusStore(
    private val config: FlowBusConfig
) {
    private val normalEventFlows = ConcurrentHashMap<String, NormalEventFlow>()
    private val stickyEventFlows = ConcurrentHashMap<String, StickyEventFlow>()
    private val channelBindings = ChannelRegistry(config, ::stickyReplayCache)
    internal var nanoTime: () -> Long = System::nanoTime

    fun checkBinding(binding: Binding<*>) = channelBindings.check(binding)

    private val eventMetrics = ConcurrentHashMap<EventFlowIdentity, FlowBusMetrics>()
    private val stickyReplayLock = Any()
    private var diagnostics: FlowBusDiagnosticRuntime? = null
    private var diagnosticScopeName: String? = null
    @Volatile private var diagnosticStoreId = 0L

    // 只在 store 发布给调用方之前注入，保留既有内部构造器描述符。
    fun withDiagnostics(runtime: FlowBusDiagnosticRuntime, scopeName: String?): FlowBusStore = apply {
        diagnostics = runtime
        diagnosticScopeName = scopeName
    }

    fun <T : Any> configureChannel(key: EventKey<T>, channelConfig: FlowBusChannelConfig) {
        bindChannel(key, channelConfig.resolve(config))
    }

    fun <T : Any> post(key: EventKey<T>, value: T, isSticky: Boolean): Boolean {
        return postResult(key = key, value = value, isSticky = isSticky, scopeName = diagnosticScopeName).accepted
    }

    fun <T : Any> postResult(
        key: EventKey<T>,
        value: T,
        isSticky: Boolean,
        scopeName: String?
    ): FlowBusPostResult {
        if (key.valueType == null) return channelBindings.publishUntyped(key, value) { policy ->
            publish(key, value, isSticky, scopeName, policy)
        }
        return publish(key, value, isSticky, scopeName, channelBindings.bindPublication(key, value))
    }

    fun <T : Any> postResult(binding: Binding<T>, value: T): FlowBusPostResult =
        publish(binding.spec.key, value, binding.sticky, binding.scopeName, channelBindings.bind(binding))

    private fun <T : Any> publish(
        key: EventKey<T>, value: T, isSticky: Boolean, scopeName: String?, channelConfig: ResolvedFlowBusChannelConfig
    ): FlowBusPostResult {
        val overflowPolicy = if (isSticky) channelConfig.stickyOverflowPolicy else channelConfig.normalOverflowPolicy
        var stickyReplayCount = 0
        val subscriptionCount: Int
        val stream: DiagnosticStream
        val accepted = if (isSticky) {
            val (flow, stickyValue) = synchronized(stickyReplayLock) {
                val flow = getStickyEventFlow(key.name, channelConfig)
                subscriptionCount = flow.subscriptionCount
                flow to flow.prepare(value)
            }
            stream = flow
            val accepted = flow.tryEmit(stickyValue)
            stickyReplayCount = flow.replaySize
            accepted
        } else {
            val flow = getNormalEventFlow(key.name, channelConfig)
            stream = flow
            subscriptionCount = flow.subscriptionCount.value
            flow.tryEmit(value)
        }
        return finishPublication(
            stream, key.name, scopeName, isSticky, accepted, subscriptionCount,
            stickyReplayCount, overflowPolicy, FlowBusDiagnosticPublishMode.TryPost
        )
    }

    suspend fun <T : Any> emit(
        key: EventKey<T>,
        value: T,
        isSticky: Boolean,
        scopeName: String? = null
    ) {
        if (key.valueType == null) return emitUntyped(key, value, isSticky, scopeName)
        emitBound(key, value, isSticky, scopeName, channelBindings.bindPublication(key, value))
    }

    // 只有旧无类型发送需要跨挂起登记在途类型。单独实现以免常规 emit 创建额外的 continuation。
    private suspend fun <T : Any> emitUntyped(key: EventKey<T>, value: T, isSticky: Boolean, scopeName: String?) =
        channelBindings.publishUntyped(key, value) { policy -> emitBound(key, value, isSticky, scopeName, policy) }

    suspend fun <T : Any> emit(binding: Binding<T>, value: T) =
        emitBound(binding.spec.key, value, binding.sticky, binding.scopeName, channelBindings.bind(binding))

    private suspend fun <T : Any> emitBound(
        key: EventKey<T>, value: T, isSticky: Boolean, scopeName: String?, channelConfig: ResolvedFlowBusChannelConfig
    ) {
        if (isSticky) {
            emitSticky(key = key, value = value, scopeName = scopeName, channelConfig = channelConfig)
            return
        }

        val flow = getNormalEventFlow(key.name, channelConfig)
        val subscriptionCount = flow.subscriptionCount.value
        val overflow = channelConfig.normalOverflowPolicy
        // 只有需要等待缓冲空位时才建立挂起状态。首次尝试失败不算拒绝。
        val accepted = try {
            flow.tryEmit(value)
        } catch (error: Throwable) {
            streamDiagnostics(flow, key.name, isSticky = false)?.emitFailed(error)
            throw error
        }
        if (!accepted) return emitPending(flow, value, key.name, scopeName, subscriptionCount, overflow)
        finishNormalEmit(flow, key.name, scopeName, subscriptionCount, overflow)
    }

    private suspend fun emitPending(
        flow: NormalEventFlow, value: Any, eventName: String, scopeName: String?,
        subscriptionCount: Int, overflow: BufferOverflow
    ) {
        try {
            flow.emit(value)
        } catch (error: Throwable) {
            streamDiagnostics(flow, eventName, isSticky = false)?.emitFailed(error)
            throw error
        }
        finishNormalEmit(flow, eventName, scopeName, subscriptionCount, overflow)
    }

    private fun finishNormalEmit(
        flow: NormalEventFlow, eventName: String, scopeName: String?,
        subscriptionCount: Int, overflow: BufferOverflow
    ) {
        if (diagnostics?.isEnabled != true) {
            metricsFor(flow.metricsKey).recordAccepted()
            return
        }
        finishPublication(
            flow, eventName, scopeName, isSticky = false, accepted = true, subscriptionCount,
            0, overflow, FlowBusDiagnosticPublishMode.Emit
        )
    }

    private suspend fun <T : Any> emitSticky(
        key: EventKey<T>,
        value: T,
        scopeName: String?,
        channelConfig: ResolvedFlowBusChannelConfig
    ) {
        val (flow, stickyValue) = synchronized(stickyReplayLock) {
            val flow = getStickyEventFlow(key.name, channelConfig)
            flow to flow.prepare(value)
        }
        val subscriptionCount = flow.subscriptionCount
        try {
            flow.emit(stickyValue)
        } catch (error: Throwable) {
            streamDiagnostics(flow, key.name, isSticky = true)?.emitFailed(error)
            throw error
        }
        finishPublication(
            flow, key.name, scopeName, isSticky = true, accepted = true, subscriptionCount,
            flow.replaySize, channelConfig.stickyOverflowPolicy, FlowBusDiagnosticPublishMode.Emit
        )
    }

    // 保留发送时的实际流，避免挂起期间同名流重建后将结果归入新流的诊断记录。
    private fun finishPublication(
        stream: DiagnosticStream, eventName: String, scopeName: String?, isSticky: Boolean,
        accepted: Boolean, subscriptionCount: Int, stickyReplayCount: Int,
        overflowPolicy: BufferOverflow, mode: FlowBusDiagnosticPublishMode
    ): FlowBusPostResult {
        val result = FlowBusPostResult(
            eventName = eventName,
            scopeName = scopeName,
            isSticky = isSticky,
            accepted = accepted,
            outcome = resolvePostOutcome(accepted, subscriptionCount, overflowPolicy),
            subscriptionCount = subscriptionCount,
            stickyReplayCount = stickyReplayCount,
            overflowPolicy = overflowPolicy
        )
        metricsFor(stream.metricsKey).record(result)
        streamDiagnostics(stream, eventName, isSticky)?.published(result, mode)
        return result
    }

    @Deprecated(
        message = "Use emit(key, value, isSticky, scopeName) so inspector metrics can include scope information.",
        level = DeprecationLevel.HIDDEN
    )
    suspend fun <T : Any> emit(key: EventKey<T>, value: T, isSticky: Boolean) {
        emit(key = key, value = value, isSticky = isSticky, scopeName = null)
    }

    fun <T : Any> flow(key: EventKey<T>, isSticky: Boolean): Flow<T> {
        return flow(key, isSticky, onSubscribed = null)
    }

    fun <T : Any> flow(key: EventKey<T>, isSticky: Boolean, onSubscribed: (() -> Unit)?): Flow<T> =
        boundFlow(key, isSticky, onSubscribed, ReplayMode.ALL, bindChannel(key))

    fun <T : Any> flow(binding: Binding<T>, onSubscribed: (() -> Unit)?, mode: ReplayMode): Flow<T> =
        boundFlow(binding.spec.key, binding.sticky, onSubscribed, mode, channelBindings.bind(binding))

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> boundFlow(
        key: EventKey<T>, isSticky: Boolean, onSubscribed: (() -> Unit)?, mode: ReplayMode,
        channelConfig: ResolvedFlowBusChannelConfig
    ): Flow<T> {
        return if (isSticky) {
            val flow = getStickyEventFlow(key.name, channelConfig)
            val stream = streamDiagnostics(flow, key.name, isSticky = true)
            if (stream != null) {
                FlowBusDiagnosticFlow(stream, onSubscribed) { flow.asFlow(it, mode) } as Flow<T>
            } else flow.asFlow(onSubscribed, mode) as Flow<T>
        } else {
            val flow = getNormalEventFlow(key.name, channelConfig)
            val stream = streamDiagnostics(flow, key.name, isSticky = false)
            if (stream != null) {
                FlowBusDiagnosticFlow(stream, onSubscribed) { flow.withSubscription(it) } as Flow<T>
            } else flow.withSubscription(onSubscribed) as Flow<T>
        }
    }

    fun inspectChannel(key: EventKey<*>): FlowBusChannelSnapshot? {
        val binding = channelBindings.checkType(key) ?: return null
        val channelConfig = binding.config
        val normalFlow = normalEventFlows[key.name]
        val stickyFlow = stickyEventFlows[key.name]
        return FlowBusChannelSnapshot(
            eventName = key.name,
            valueTypeName = binding.valueType?.qualifiedName,
            normalBufferCapacity = channelConfig.normalBufferCapacity,
            normalOverflowPolicy = channelConfig.normalOverflowPolicy,
            stickyReplay = channelConfig.stickyReplay,
            stickyExtraBufferCapacity = channelConfig.stickyExtraBufferCapacity,
            stickyOverflowPolicy = channelConfig.stickyOverflowPolicy,
            hasNormalFlow = normalFlow != null,
            hasStickyFlow = stickyFlow != null,
            normalSubscriptionCount = normalFlow?.subscriptionCount?.value ?: 0,
            stickySubscriptionCount = stickyFlow?.subscriptionCount ?: 0
        )
    }

    fun <T : Any> clearSticky(key: EventKey<T>) {
        if (!prepareCleanupKey(key, stickyEventFlows.containsKey(key.name))) return
        synchronized(stickyReplayLock) {
            stickyEventFlows[key.name]?.resetReplayCache()
        }
    }

    fun <T : Any> removeSticky(key: EventKey<T>) {
        if (!prepareCleanupKey(key, stickyEventFlows.containsKey(key.name))) return
        synchronized(stickyReplayLock) {
            val flow = stickyEventFlows[key.name] ?: return
            stickyEventFlows.remove(key.name, flow)
            flow.resetReplayCache()
        }
    }

    fun <T : Any> removeEvent(key: EventKey<T>) {
        val flow = normalEventFlows[key.name]
        if (flow == null) {
            requireKnownKeyTypeMatches(key)
            return
        }
        bindChannel(key)
        normalEventFlows.remove(key.name, flow)
    }

    fun clearAll() {
        synchronized(channelBindings) {
            normalEventFlows.clear()
            synchronized(stickyReplayLock) {
                stickyEventFlows.values.forEach { it.resetReplayCache() }
                stickyEventFlows.clear()
            }
            channelBindings.clear()
            eventMetrics.clear()
        }
    }

    fun hasEventFlow(eventName: String, isSticky: Boolean): Boolean {
        val targetMap = if (isSticky) stickyEventFlows else normalEventFlows
        return targetMap.containsKey(eventName)
    }

    fun stickyReplayCache(eventName: String): List<Any> {
        return synchronized(stickyReplayLock) {
            stickyEventFlows[eventName]?.replayCache.orEmpty()
        }
    }

    fun <T : Any> peekStickyLatest(key: EventKey<T>): T? {
        requireKnownKeyTypeMatches(key)
        val latest = synchronized(stickyReplayLock) {
            stickyEventFlows[key.name]?.peekLatest()
        } ?: return null
        require(key.valueType == null || key.valueType.isInstance(latest)) {
            "Sticky event '${key.name}' does not match ${key.valueType?.qualifiedName}."
        }
        @Suppress("UNCHECKED_CAST")
        return latest as T
    }

    fun <T : Any> consumeStickyLatest(key: EventKey<T>): T? {
        if (!prepareCleanupKey(key, stickyEventFlows.containsKey(key.name))) return null
        return synchronized(stickyReplayLock) {
            val flow = stickyEventFlows[key.name] ?: return@synchronized null
            val latest = flow.consumeLatestAndReset() ?: return@synchronized null
            @Suppress("UNCHECKED_CAST")
            latest as T
        }
    }

    fun snapshot(): List<FlowBusEventSnapshot> {
        val eventNames = buildSet {
            addAll(channelBindings.keys)
            addAll(normalEventFlows.keys)
            addAll(stickyEventFlows.keys)
        }
        return eventNames
            .map { eventName ->
                val normalMetrics = eventMetrics[EventFlowIdentity(eventName, isSticky = false)]
                    ?.snapshot()
                    ?: emptyFlowBusEventMetricsSnapshot()
                val stickyMetrics = eventMetrics[EventFlowIdentity(eventName, isSticky = true)]
                    ?.snapshot()
                    ?: emptyFlowBusEventMetricsSnapshot()
                FlowBusEventSnapshot(
                    eventName = eventName,
                    valueTypeName = channelBindings[eventName]?.valueType?.qualifiedName,
                    hasNormalFlow = normalEventFlows.containsKey(eventName),
                    hasStickyFlow = stickyEventFlows.containsKey(eventName),
                    stickyReplayCount = stickyReplayCount(eventName),
                    subscriptionCount = subscriptionCount(eventName),
                    metrics = combineFlowBusEventMetricsSnapshots(normalMetrics, stickyMetrics),
                    normalMetrics = normalMetrics,
                    stickyMetrics = stickyMetrics
                )
            }
            .sortedBy { it.eventName }
    }

    private fun stickyReplayCount(eventName: String): Int {
        return synchronized(stickyReplayLock) {
            stickyEventFlows[eventName]?.replaySize ?: 0
        }
    }

    fun subscriptionCount(eventName: String): Int {
        val normalCount = normalEventFlows[eventName]?.subscriptionCount?.value ?: 0
        val stickyCount = stickyEventFlows[eventName]?.subscriptionCount ?: 0
        return normalCount + stickyCount
    }

    private fun metricsFor(key: EventFlowIdentity): FlowBusMetrics =
        eventMetrics.getOrPut(key) { FlowBusMetrics() }

    fun diagnosticChannel(eventName: String, isSticky: Boolean): FlowBusDiagnosticChannel? {
        val stream = (if (isSticky) stickyEventFlows[eventName] else normalEventFlows[eventName]) ?: return null
        return resolveDiagnostics(diagnostics ?: return null, stream, eventName, isSticky).channel
    }

    private fun streamDiagnostics(
        stream: DiagnosticStream,
        eventName: String,
        isSticky: Boolean
    ): FlowBusStreamDiagnostics? {
        val runtime = diagnostics ?: return null
        if (!runtime.isEnabled) return null
        return resolveDiagnostics(runtime, stream, eventName, isSticky)
    }

    private fun resolveDiagnostics(
        runtime: FlowBusDiagnosticRuntime, stream: DiagnosticStream, eventName: String, isSticky: Boolean
    ): FlowBusStreamDiagnostics {
        stream.diagnostics?.let { return it }
        // 元数据仅在启用后首次观察时创建。只发布不可变身份，回调在全部锁释放后执行。
        return synchronized(stream) {
            stream.diagnostics ?: run {
                val storeId = synchronized(this) {
                    if (diagnosticStoreId == 0L) diagnosticStoreId = FlowBusDiagnosticRuntime.nextId()
                    diagnosticStoreId
                }
                FlowBusStreamDiagnostics(
                    runtime,
                    FlowBusDiagnosticChannel(
                        runtime.busId, storeId, FlowBusDiagnosticRuntime.nextId(),
                        eventName, diagnosticScopeName, isSticky
                    )
                ).also { stream.diagnostics = it }
            }
        }
    }

    private fun bindChannel(key: EventKey<*>, requestedConfig: ResolvedFlowBusChannelConfig? = null) =
        channelBindings.bind(key, requestedConfig)

    private fun prepareCleanupKey(key: EventKey<*>, hasFlow: Boolean): Boolean {
        if (hasFlow) bindChannel(key) else requireKnownKeyTypeMatches(key)
        return hasFlow
    }

    private fun requireKnownKeyTypeMatches(key: EventKey<*>) {
        channelBindings.checkType(key)
    }

    private fun getNormalEventFlow(
        eventName: String,
        channelConfig: ResolvedFlowBusChannelConfig
    ): NormalEventFlow {
        // ConcurrentMap.getOrPut 用 putIfAbsent 保证最终只返回获胜的实例，兼容 Android API 21。
        return normalEventFlows.getOrPut(eventName) {
            NormalEventFlow(
                EventFlowIdentity(eventName, isSticky = false),
                MutableSharedFlow(
                    replay = 0,
                    extraBufferCapacity = channelConfig.normalBufferCapacity,
                    onBufferOverflow = channelConfig.normalOverflowPolicy
                )
            )
        }
    }

    private fun getStickyEventFlow(
        eventName: String,
        channelConfig: ResolvedFlowBusChannelConfig
    ): StickyEventFlow {
        return stickyEventFlows.getOrPut(eventName) {
            StickyEventFlow(
                metricsKey = EventFlowIdentity(eventName, isSticky = true),
                replay = channelConfig.stickyReplay,
                extraBufferCapacity = channelConfig.stickyExtraBufferCapacity,
                onBufferOverflow = channelConfig.stickyOverflowPolicy,
                ttlNanos = channelBindings[eventName]?.ttlNanos,
                nanoTime = nanoTime
            )
        }
    }

    private fun resolvePostOutcome(
        accepted: Boolean,
        subscriptionCount: Int,
        overflowPolicy: BufferOverflow
    ): FlowBusPostOutcome {
        if (!accepted) return FlowBusPostOutcome.RejectedByBuffer
        if (subscriptionCount == 0) return FlowBusPostOutcome.AcceptedWithoutActiveSubscriber
        if (overflowPolicy == BufferOverflow.DROP_OLDEST) {
            return FlowBusPostOutcome.AcceptedWithDropOldestPolicy
        }
        if (overflowPolicy == BufferOverflow.DROP_LATEST) {
            return FlowBusPostOutcome.AcceptedWithDropLatestPolicy
        }
        return FlowBusPostOutcome.Accepted
    }

    private data class EventFlowIdentity(
        val eventName: String,
        val isSticky: Boolean
    )

    // 保留旧 JVM 嵌套类型名，历史和实时投递共用同一条记录。
    internal class StickyValue(val generation: Long, val value: Any) {
        var order: Long = -1L
        var committedAt: Long = 0L

        // 唯一写入方 ReplayHistory.commitIfCurrent 已在历史锁内串行检查和提交。
        // 实时收集者会在锁外读取提交状态，仍需保证可见性。
        @Volatile private var committed = false

        fun commit(): Boolean {
            if (committed) return false
            committed = true
            return true
        }

        fun isCommitted(): Boolean = committed
    }

    private interface DiagnosticStream {
        // 仅复用不可变键。单流重建仍按名称与模式累计，清空 store 后重新解析计数器。
        val metricsKey: EventFlowIdentity
        var diagnostics: FlowBusStreamDiagnostics?
    }

    private class NormalEventFlow(
        override val metricsKey: EventFlowIdentity,
        private val backing: MutableSharedFlow<Any>
    ) : DiagnosticStream {
        @Volatile override var diagnostics: FlowBusStreamDiagnostics? = null
        private val readOnly = backing.asSharedFlow()
        val subscriptionCount get() = backing.subscriptionCount

        fun tryEmit(value: Any): Boolean = backing.tryEmit(value)

        suspend fun emit(value: Any) = backing.emit(value)

        fun withSubscription(onSubscribed: (() -> Unit)?): Flow<Any> =
            if (onSubscribed == null) readOnly
            else backing.onSubscription {
                currentCoroutineContext().ensureActive()
                onSubscribed()
            }
    }

    private class StickyEventFlow(
        override val metricsKey: EventFlowIdentity,
        replay: Int,
        extraBufferCapacity: Int,
        onBufferOverflow: BufferOverflow,
        ttlNanos: Long?,
        nanoTime: () -> Long
    ) : DiagnosticStream {
        @Volatile override var diagnostics: FlowBusStreamDiagnostics? = null
        private val history = ReplayHistory(replay, ttlNanos, nanoTime)
        private val generation get() = history.generation
        private val backing = MutableSharedFlow<StickyDelivery>(
            replay = 0,
            extraBufferCapacity = replay + extraBufferCapacity,
            onBufferOverflow = onBufferOverflow
        )
        private var nextOrder = 0L
        private var publicationDepth = 0
        private var deferredResumptions: MutableList<() -> Unit>? = null
        val replayCache get() = history.values()
        val replaySize get() = history.size()

        val subscriptionCount: Int
            get() = backing.subscriptionCount.value

        suspend fun emit(stickyValue: StickyValue) {
            suspendCoroutineUninterceptedOrReturn<Unit> { caller ->
                withPublicationLock {
                    stickyValue.order = nextOrder++
                    // 在锁内启动到底层首次挂起，序号与 SharedFlow 入队一致；不跨挂起持锁。
                    val result = (suspend { backing.emit(StickyDelivery.live(stickyValue)) })
                        .startCoroutineUninterceptedOrReturn(object : Continuation<Unit> {
                            override val context = caller.context

                            override fun resumeWith(result: Result<Unit>) {
                                withPublicationLock {
                                    if (result.isSuccess) history.commitIfCurrent(stickyValue)
                                    deferResumption { caller.resumeWith(result) }
                                }
                            }
                        })
                    if (result !== COROUTINE_SUSPENDED) history.commitIfCurrent(stickyValue)
                    result
                }
            }
        }

        fun tryEmit(stickyValue: StickyValue): Boolean = withPublicationLock {
            stickyValue.order = nextOrder++
            backing.tryEmit(StickyDelivery.live(stickyValue)).also { accepted ->
                if (accepted) history.commitIfCurrent(stickyValue)
            }
        }

        fun resetReplayCache() = history.clear()
        fun peekLatest() = history.peekLatest()
        fun consumeLatestAndReset() = history.consumeLatestAndReset()
        fun prepare(value: Any) = history.prepare(value)

        fun asFlow(onSubscribed: (() -> Unit)?, mode: ReplayMode): Flow<Any> = flow {
            // 每次 collect 的 slot 登记和历史快照同属一个临界区，live 不会重复进入本次 replay。
            suspendCoroutineUninterceptedOrReturn<Unit> { caller ->
                withPublicationLock {
                    (suspend {
                        backing.onSubscription {
                            val replaySnapshot = history.snapshot(mode)
                            awaitPublicationUnlock()
                            currentCoroutineContext().ensureActive()
                            if (onSubscribed != null) {
                                onSubscribed()
                            }
                            replaySnapshot.values.forEach { stickyValue ->
                                if (replaySnapshot.generation == generation) {
                                    emit(StickyDelivery.replay(stickyValue, replaySnapshot.generation))
                                }
                            }
                        }.transform { delivery ->
                            awaitPublicationUnlock()
                            currentCoroutineContext().ensureActive()
                            val stickyValue = delivery.stickyValue
                            val replayGeneration = delivery.replayGeneration
                            val shouldEmit = if (replayGeneration == null) {
                                stickyValue.generation == generation || stickyValue.isCommitted()
                            } else {
                                replayGeneration == generation &&
                                    stickyValue.generation == generation &&
                                    stickyValue.isCommitted() &&
                                    history.isFresh(stickyValue)
                            }
                            if (shouldEmit) emit(stickyValue.value)
                        }.collect { emit(it) }
                    }).startCoroutineUninterceptedOrReturn(object : Continuation<Unit> {
                        override val context = caller.context

                        override fun resumeWith(result: Result<Unit>) {
                            withPublicationLock { deferResumption { caller.resumeWith(result) } }
                        }
                    })
                }
            }
        }

        private suspend fun awaitPublicationUnlock() {
            synchronized(history) {
                if (publicationDepth == 0) return
            }
            // 延后到当前临界区退出，但保留 UNDISPATCHED 建立订阅时的同步通知语义。
            suspendCoroutineUninterceptedOrReturn<Unit> { continuation ->
                deferResumption {
                    val result = runCatching { continuation.context.ensureActive() }
                    continuation.resumeWith(result)
                }
                COROUTINE_SUSPENDED
            }
        }

        private fun deferResumption(resume: () -> Unit) {
            val pending = deferredResumptions ?: mutableListOf<() -> Unit>().also { deferredResumptions = it }
            pending.add(resume)
        }

        private inline fun <T> withPublicationLock(block: () -> T): T {
            var resumptions: List<() -> Unit>? = null
            var failure: Throwable? = null
            return try {
                synchronized(history) {
                    publicationDepth++
                    try {
                        block()
                    } finally {
                        publicationDepth--
                        if (publicationDepth == 0) {
                            resumptions = deferredResumptions
                            deferredResumptions = null
                        }
                    }
                }
            } catch (error: Throwable) {
                failure = error
                throw error
            } finally {
                // SharedFlow 可以立即恢复 Unconfined 协程；用户回调与发送调用者都在解锁后继续。
                var resumeFailure: Throwable? = null
                resumptions?.forEach { resume ->
                    try {
                        resume()
                    } catch (error: Throwable) {
                        if (resumeFailure == null) resumeFailure = error
                        else if (resumeFailure !== error) resumeFailure!!.addSuppressed(error)
                    }
                }
                resumeFailure?.let { error ->
                    if (failure == null) throw error
                    if (failure !== error) failure.addSuppressed(error)
                }
            }
        }

        private class StickyDelivery(
            val stickyValue: StickyValue,
            val replayGeneration: Long?
        ) {
            companion object {
                fun live(stickyValue: StickyValue): StickyDelivery {
                    return StickyDelivery(stickyValue = stickyValue, replayGeneration = null)
                }

                fun replay(stickyValue: StickyValue, replayGeneration: Long): StickyDelivery {
                    return StickyDelivery(stickyValue = stickyValue, replayGeneration = replayGeneration)
                }
            }
        }
    }
}
