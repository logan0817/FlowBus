package com.logan.flowbus.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow

/**
 * [FlowBus] 的局部作用域视图。
 *
 * 一个 [ScopedFlowBus] 只操作自己的 [scopeName] 对应的数据，不会影响根总线或其他 scope。
 * 它本身不负责生命周期关闭；如果你需要显式 close，请改用 [FlowBusScope]。
 */
class ScopedFlowBus internal constructor(
    val scopeName: String,
    private val storeProvider: (String) -> FlowBusStore,
    private val removeScopeAction: (String) -> Unit,
    private val configProvider: () -> FlowBusConfig = { FlowBusConfig() }
) : EventBus {
    private var lookup: (() -> FlowBusStore?)? = null
    internal var sourceIdentity: Any = this
        private set
    internal fun withStoreLookup(identity: Any, provider: () -> FlowBusStore?) = apply {
        sourceIdentity = identity
        lookup = provider
    }
    internal fun existingStore() = lookup?.invoke()
    internal fun eventStore() = storeProvider(scopeName)

    private var channelInspector: ((EventKey<*>) -> FlowBusChannelSnapshot?)? = null

    /** 最近的有效 sticky replay。跳过已永久关闭、仍在清理的旧代，不创建 store。 */
    fun <T : Any> peekStickyLatest(key: EventKey<T>): T? = existingStore()?.peekStickyLatest(key)

    // 独立只读 lookup 避免查询时调用会创建 store 的 provider，并保留既有构造描述符。
    internal fun withChannelInspector(inspector: (EventKey<*>) -> FlowBusChannelSnapshot?): ScopedFlowBus {
        channelInspector = inspector
        return this
    }

    /** 查询当前已存在 store 的通道；未知 key/scope 返回 null，不创建 store 或通道。 */
    fun <T : Any> inspectChannel(key: EventKey<T>): FlowBusChannelSnapshot? {
        return channelInspector?.invoke(key)
    }

    /** 绑定当前 store 的通道策略；同名 store 重建后需重新配置。 */
    fun <T : Any> configureChannel(key: EventKey<T>, config: FlowBusChannelConfig) {
        storeProvider(scopeName).configureChannel(key, config)
    }

    /**
     * 尝试向当前 scoped bus 发送普通事件。
     */
    fun <T : Any> post(key: EventKey<T>, value: T): Boolean {
        return storeProvider(scopeName).post(key = key, value = value, isSticky = false)
    }

    /**
     * 尝试向当前 scoped bus 发送普通事件，并返回总线层面的诊断结果。
     */
    fun <T : Any> tryPostResult(key: EventKey<T>, value: T): FlowBusPostResult {
        return storeProvider(scopeName).postResult(key = key, value = value, isSticky = false, scopeName = scopeName)
    }

    /**
     * 按既定溢出策略发送普通事件到当前 scoped bus；SUSPEND 下有慢订阅者时才挂起，不代表业务处理完成。
     */
    suspend fun <T : Any> emit(key: EventKey<T>, value: T) {
        storeProvider(scopeName).emit(key = key, value = value, isSticky = false, scopeName = scopeName)
    }

    /**
     * 尝试向当前 scoped bus 发送粘性事件。
     */
    fun <T : Any> postSticky(key: EventKey<T>, value: T): Boolean {
        return storeProvider(scopeName).post(key = key, value = value, isSticky = true)
    }

    /**
     * 尝试向当前 scoped bus 发送粘性事件，并返回总线层面的诊断结果。
     */
    fun <T : Any> tryPostStickyResult(key: EventKey<T>, value: T): FlowBusPostResult {
        return storeProvider(scopeName).postResult(key = key, value = value, isSticky = true, scopeName = scopeName)
    }

    /**
     * 按既定溢出策略发送粘性事件到当前 scoped bus；SUSPEND 下有慢订阅者时才挂起，不代表业务处理完成。
     */
    suspend fun <T : Any> emitSticky(key: EventKey<T>, value: T) {
        storeProvider(scopeName).emit(key = key, value = value, isSticky = true, scopeName = scopeName)
    }

    /** 返回当前 scoped bus 中的普通事件流。 */
    fun <T : Any> flow(key: EventKey<T>): Flow<T> {
        return storeProvider(scopeName).flow(key = key, isSticky = false)
    }

    /** 每次实际订阅登记后通知；通知不保证业务完成、持续活跃或后续无丢弃。 */
    fun <T : Any> flow(key: EventKey<T>, onSubscribed: () -> Unit): Flow<T> {
        return storeProvider(scopeName).flow(key = key, isSticky = false, onSubscribed = onSubscribed)
    }

    /** 返回当前 scoped bus 中的粘性事件流。 */
    fun <T : Any> stickyFlow(key: EventKey<T>): Flow<T> {
        return storeProvider(scopeName).flow(key = key, isSticky = true)
    }

    /** 每次 sticky 订阅登记并捕获历史快照后、回放前通知。 */
    fun <T : Any> stickyFlow(key: EventKey<T>, onSubscribed: () -> Unit): Flow<T> {
        return storeProvider(scopeName).flow(key = key, isSticky = true, onSubscribed = onSubscribed)
    }

    /**
     * 按顺序收集当前 scoped bus 中的普通事件，并自动使用所属 [FlowBus] 的日志和错误处理策略。
     */
    suspend fun <T : Any> collect(
        key: EventKey<T>,
        dispatcher: CoroutineDispatcher? = null,
        onReceived: (T) -> Unit
    ) {
        val config = currentConfig()
        collectFlowBusSequentially(
            flow = flow(key),
            eventKey = key,
            scopeName = scopeName,
            dispatcher = dispatcher,
            logger = config.logger,
            errorHandler = config.errorHandler,
            onReceived = onReceived
        )
    }

    /** 按顺序执行可挂起回调，沿用当前总线的类型校验、日志和错误策略。 */
    suspend fun <T : Any> collectSuspending(
        key: EventKey<T>,
        dispatcher: CoroutineDispatcher? = null,
        onReceived: suspend (T) -> Unit
    ) {
        val config = currentConfig()
        collectFlowBusSuspendingSequentially(
            flow = flow(key),
            eventKey = key,
            scopeName = scopeName,
            dispatcher = dispatcher,
            logger = config.logger,
            errorHandler = config.errorHandler,
            onReceived = onReceived
        )
    }

    /** 顺序收集并通知本次订阅建立；通知异常直接传播。 */
    suspend fun <T : Any> collectSuspending(
        key: EventKey<T>,
        onSubscribed: () -> Unit,
        dispatcher: CoroutineDispatcher? = null,
        onReceived: suspend (T) -> Unit
    ) {
        val config = currentConfig()
        collectFlowBusSuspendingSequentially(
            flow = flow(key, onSubscribed),
            eventKey = key,
            scopeName = scopeName,
            dispatcher = dispatcher,
            logger = config.logger,
            errorHandler = config.errorHandler,
            onReceived = onReceived
        )
    }

    /**
     * 按顺序收集当前 scoped bus 中的粘性事件，并自动使用所属 [FlowBus] 的日志和错误处理策略。
     */
    suspend fun <T : Any> collectSticky(
        key: EventKey<T>,
        dispatcher: CoroutineDispatcher? = null,
        onReceived: (T) -> Unit
    ) {
        val config = currentConfig()
        collectFlowBusSequentially(
            flow = stickyFlow(key),
            eventKey = key,
            scopeName = scopeName,
            isSticky = true,
            dispatcher = dispatcher,
            logger = config.logger,
            errorHandler = config.errorHandler,
            onReceived = onReceived
        )
    }

    /** 按顺序执行可挂起回调，沿用当前总线的类型校验、日志和错误策略。 */
    suspend fun <T : Any> collectStickySuspending(
        key: EventKey<T>,
        dispatcher: CoroutineDispatcher? = null,
        onReceived: suspend (T) -> Unit
    ) {
        val config = currentConfig()
        collectFlowBusSuspendingSequentially(
            flow = stickyFlow(key),
            eventKey = key,
            scopeName = scopeName,
            isSticky = true,
            dispatcher = dispatcher,
            logger = config.logger,
            errorHandler = config.errorHandler,
            onReceived = onReceived
        )
    }

    /** 顺序收集 sticky，并在历史回放前通知本次订阅建立；通知异常直接传播。 */
    suspend fun <T : Any> collectStickySuspending(
        key: EventKey<T>,
        onSubscribed: () -> Unit,
        dispatcher: CoroutineDispatcher? = null,
        onReceived: suspend (T) -> Unit
    ) {
        val config = currentConfig()
        collectFlowBusSuspendingSequentially(
            flow = stickyFlow(key, onSubscribed),
            eventKey = key,
            scopeName = scopeName,
            isSticky = true,
            dispatcher = dispatcher,
            logger = config.logger,
            errorHandler = config.errorHandler,
            onReceived = onReceived
        )
    }

    internal fun currentConfig(): FlowBusConfig {
        return configProvider()
    }

    /** 从当前 scoped bus 的当前 store 中移除指定普通事件。 */
    fun <T : Any> removeEvent(key: EventKey<T>) {
        storeProvider(scopeName).removeEvent(key)
    }

    /** 清空当前 scoped bus 中指定粘性事件的 replay 缓存。 */
    fun <T : Any> clearSticky(key: EventKey<T>) {
        storeProvider(scopeName).clearSticky(key)
    }

    /** 从当前 scoped bus 的当前 store 中移除指定粘性事件，并清空现有 replay 缓存。 */
    fun <T : Any> removeSticky(key: EventKey<T>) {
        storeProvider(scopeName).removeSticky(key)
    }

    /**
     * 读取当前 scoped bus 中指定粘性事件的最新 replay 值，并清空该 sticky replay 缓存。
     */
    fun <T : Any> consumeStickyLatest(key: EventKey<T>): T? {
        return storeProvider(scopeName).consumeStickyLatest(key)
    }

    /**
     * 移除当前同名 scope 的内部 store，并清空其中缓存。
     *
     * 后续再次访问同名 scope 时，会按需创建新的 store。
     * 已经拿到手的旧 [Flow] 引用不会被主动 cancel。
     */
    fun removeScope() {
        removeScopeAction(scopeName)
    }
}
