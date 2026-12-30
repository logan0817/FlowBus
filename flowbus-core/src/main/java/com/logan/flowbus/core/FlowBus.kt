package com.logan.flowbus.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import java.util.concurrent.ConcurrentHashMap

/**
 * FlowBus 的核心入口。
 *
 * 它同时管理：
 * - 根总线（全局事件）
 * - 多个 scoped bus（局部事件）
 *
 * 新代码用 [event]、[signal] 或 [replayEvent] 声明名称和类型，再通过 bus[spec] 获取流。
 * 旧的按类型收发入口仍可通过 eventName、[EventChannel] 或 [EventKey] 区分同类型事件。
 */
class FlowBus(
    val config: FlowBusConfig = FlowBusConfig()
) : EventBus {
    companion object {
        /** 与 DefaultFlowBus 共享。Android 1.x 的全局入口仍然独立。 */
        @get:JvmStatic
        @get:JvmName("global")
        val global: FlowBus get() = DefaultFlowBus.raw()
    }

    internal fun eventStore() = rootStore
    /** 共享具名来源，与 [scoped] 相同。要在会话结束时关闭独占句柄，请使用 [openScope]。 */
    fun scope(name: String): ScopedFlowBus = scoped(name)

    init {
        require(config.normalBufferCapacity >= 0) { "normalBufferCapacity must be >= 0" }
        require(config.stickyReplay >= 0) { "stickyReplay must be >= 0" }
        require(config.stickyExtraBufferCapacity >= 0) { "stickyExtraBufferCapacity must be >= 0" }
        require(config.normalBufferCapacity > 0 || config.overflowPolicy == BufferOverflow.SUSPEND) {
            "normalBufferCapacity must be > 0 when overflowPolicy is not SUSPEND."
        }
        require(
            config.stickyReplay > 0 ||
                config.stickyExtraBufferCapacity > 0 ||
                config.overflowPolicy == BufferOverflow.SUSPEND
        ) {
            "stickyReplay or stickyExtraBufferCapacity must be > 0 when overflowPolicy is not SUSPEND."
        }
    }

    private val diagnostics = FlowBusDiagnosticRuntime()
    private val rootStore = FlowBusStore(config).withDiagnostics(diagnostics, scopeName = null)
    private val scopedStores = ConcurrentHashMap<String, ScopedStoreEntry>()
    private val openScopes = ConcurrentHashMap<String, FlowBusScope>()
    private val scopeRegistryLock = Any()
    // API 21–23 没有 ConcurrentHashMap.compute*；仅在此锁内更新 store 映射和 closing 状态。
    // 持有此锁时不获取 registry/operation 锁，避免关闭与新操作形成反向锁顺序。
    private val scopedStoreLock = Any()

    /**
     * 安装实例级排障观察器，返回可幂等关闭的句柄。
     *
     * 发送记录立即生效；完整订阅记录需先安装，再取得并收集 Flow。
     * 已返回的 Flow 不补历史。通知同步执行且可能并发，不作为业务就绪/处理确认。
     * 详见 [FlowBusDiagnosticObserver]。
     */
    fun observeDiagnostics(observer: FlowBusDiagnosticObserver): FlowBusDiagnosticRegistration =
        diagnostics.observe(observer)

    /**
     * 在首次发送或取流前绑定根总线通道的缓冲策略，不创建 Flow。
     * 相同有效配置可重复调用；类型冲突抛 IllegalArgumentException，策略冲突抛 IllegalStateException。
     */
    fun <T : Any> configureChannel(key: EventKey<T>, config: FlowBusChannelConfig) {
        rootStore.configureChannel(key, config)
    }

    /**
     * 尝试向根总线发送普通事件。
     *
     * 返回 `false` 表示当前共享流未能立刻接收该事件；如果你需要按既定溢出策略执行挂起发送，
     * 请改用 [emit]。
     */
    fun <T : Any> post(key: EventKey<T>, value: T): Boolean {
        return rootStore.post(key = key, value = value, isSticky = false)
    }

    /**
     * 尝试向根总线发送普通事件，并返回总线层面的诊断结果。
     */
    fun <T : Any> tryPostResult(key: EventKey<T>, value: T): FlowBusPostResult {
        return rootStore.postResult(key = key, value = value, isSticky = false, scopeName = null)
    }

    /**
     * 按既定溢出策略发送普通事件到根总线；SUSPEND 下有慢订阅者时才挂起，不代表业务处理完成。
     */
    suspend fun <T : Any> emit(key: EventKey<T>, value: T) {
        rootStore.emit(key = key, value = value, isSticky = false)
    }

    /**
     * 尝试向根总线发送粘性事件。
     *
     * 返回 `false` 表示当前共享流未能立刻接收该事件；如果你需要按既定溢出策略执行挂起发送，
     * 请改用 [emitSticky]。
     */
    fun <T : Any> postSticky(key: EventKey<T>, value: T): Boolean {
        return rootStore.post(key = key, value = value, isSticky = true)
    }

    /**
     * 尝试向根总线发送粘性事件，并返回总线层面的诊断结果。
     */
    fun <T : Any> tryPostStickyResult(key: EventKey<T>, value: T): FlowBusPostResult {
        return rootStore.postResult(key = key, value = value, isSticky = true, scopeName = null)
    }

    /**
     * 按既定溢出策略发送粘性事件到根总线；SUSPEND 下有慢订阅者时才挂起，不代表业务处理完成。
     */
    suspend fun <T : Any> emitSticky(key: EventKey<T>, value: T) {
        rootStore.emit(key = key, value = value, isSticky = true)
    }

    /** 返回根总线中的普通事件流。 */
    fun <T : Any> flow(key: EventKey<T>): Flow<T> {
        return rootStore.flow(key = key, isSticky = false)
    }

    /**
     * 返回普通事件流，每次实际订阅登记后、接收事件前调用 [onSubscribed]。
     *
     * 通知不代表业务完成或持续活跃，不改变缓冲、丢弃和取消行为。
     * 回调在收集协程中执行，适合发出短通知；异常直接终止该次收集。
     */
    fun <T : Any> flow(key: EventKey<T>, onSubscribed: () -> Unit): Flow<T> {
        return rootStore.flow(key = key, isSticky = false, onSubscribed = onSubscribed)
    }

    /** 返回根总线中的粘性事件流。 */
    fun <T : Any> stickyFlow(key: EventKey<T>): Flow<T> {
        return rootStore.flow(key = key, isSticky = true)
    }

    /** 返回 sticky 流，每次订阅登记并捕获历史快照后、回放前通知；历史值尚未处理完成。 */
    fun <T : Any> stickyFlow(key: EventKey<T>, onSubscribed: () -> Unit): Flow<T> {
        return rootStore.flow(key = key, isSticky = true, onSubscribed = onSubscribed)
    }

    /** 只读查询已绑定通道的有效配置及分流订阅数；未知 key 返回 null，不创建通道。 */
    fun <T : Any> inspectChannel(key: EventKey<T>): FlowBusChannelSnapshot? {
        return rootStore.inspectChannel(key)
    }

    /**
     * 按顺序收集根总线中的普通事件，并自动使用当前 [config] 的日志和错误处理策略。
     */
    suspend fun <T : Any> collect(
        key: EventKey<T>,
        dispatcher: CoroutineDispatcher? = null,
        onReceived: (T) -> Unit
    ) {
        collectFlowBusSequentially(
            flow = flow(key),
            eventKey = key,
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
        collectFlowBusSuspendingSequentially(
            flow = flow(key),
            eventKey = key,
            dispatcher = dispatcher,
            logger = config.logger,
            errorHandler = config.errorHandler,
            onReceived = onReceived
        )
    }

    /** 顺序收集并通知本次订阅建立；通知自身的异常直接传播，不进入事件回调错误策略。 */
    suspend fun <T : Any> collectSuspending(
        key: EventKey<T>,
        onSubscribed: () -> Unit,
        dispatcher: CoroutineDispatcher? = null,
        onReceived: suspend (T) -> Unit
    ) {
        collectFlowBusSuspendingSequentially(
            flow = flow(key, onSubscribed),
            eventKey = key,
            dispatcher = dispatcher,
            logger = config.logger,
            errorHandler = config.errorHandler,
            onReceived = onReceived
        )
    }

    /**
     * 按顺序收集根总线中的粘性事件，并自动使用当前 [config] 的日志和错误处理策略。
     */
    suspend fun <T : Any> collectSticky(
        key: EventKey<T>,
        dispatcher: CoroutineDispatcher? = null,
        onReceived: (T) -> Unit
    ) {
        collectFlowBusSequentially(
            flow = stickyFlow(key),
            eventKey = key,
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
        collectFlowBusSuspendingSequentially(
            flow = stickyFlow(key),
            eventKey = key,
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
        collectFlowBusSuspendingSequentially(
            flow = stickyFlow(key, onSubscribed),
            eventKey = key,
            isSticky = true,
            dispatcher = dispatcher,
            logger = config.logger,
            errorHandler = config.errorHandler,
            onReceived = onReceived
        )
    }

    /** 从根总线中移除指定普通事件的当前 store 条目。 */
    fun <T : Any> removeEvent(key: EventKey<T>) {
        rootStore.removeEvent(key)
    }

    /** 清空根总线中指定粘性事件的 replay 缓存。 */
    fun <T : Any> clearSticky(key: EventKey<T>) {
        rootStore.clearSticky(key)
    }

    /** 从根总线中移除指定粘性事件的当前 store 条目，并清空现有 replay 缓存。 */
    fun <T : Any> removeSticky(key: EventKey<T>) {
        rootStore.removeSticky(key)
    }

    /**
     * 读取根总线中指定粘性事件的最新 replay 值，并清空该 sticky replay 缓存。
     */
    fun <T : Any> consumeStickyLatest(key: EventKey<T>): T? {
        return rootStore.consumeStickyLatest(key)
    }

    /**
     * 同步读取最近的 sticky replay，不清空缓存、不订阅，也不创建或绑定通道。
     * 无缓存时返回 null；类型冲突抛 IllegalArgumentException。结果是当前快照，
     * 读取后其他线程仍可更新或清理缓存；需要读取并清空时使用 [consumeStickyLatest]。
     */
    fun <T : Any> peekStickyLatest(key: EventKey<T>): T? {
        return rootStore.peekStickyLatest(key)
    }

    /**
     * 返回指定名称对应的 scoped bus。
     *
     * 同名 [scopeName] 会复用同一个 scoped store，直到该 store 被 [removeScope] 或
     * [FlowBusScope.close] 移除。
     */
    fun scoped(scopeName: String): ScopedFlowBus {
        require(scopeName.isNotBlank()) { "scopeName must not be blank" }
        return ScopedFlowBus(
            scopeName = scopeName,
            storeProvider = ::getScopedStore,
            removeScopeAction = ::removeScope,
            configProvider = { config }
        ).withStoreLookup(this) { activeScopedStore(scopeName) }
            .withChannelInspector { key -> activeScopedStore(scopeName)?.inspectChannel(key) }
    }

    // 旧代仍可能有挂起发送。所有按名称的只读查询与新写入遵循相同的代次边界。
    private fun activeScopedStore(scopeName: String): FlowBusStore? =
        scopedStores[scopeName]?.takeUnless { it.isClosing }?.store

    /**
     * 返回指定 [FlowBusOwner] 对应的 scoped bus。
     *
     * 这里只复用 [FlowBusOwner.busScopeName]，不会自动跟随 owner 的生命周期。
     */
    fun scoped(owner: FlowBusOwner): ScopedFlowBus {
        require(owner !is FlowBusScope || !owner.isClosed) {
            "FlowBusScope '${owner.busScopeName}' is already closed."
        }
        return scoped(owner.busScopeName)
    }

    /**
     * 打开一个需要显式关闭的 scope 句柄。
     *
     * 适合 Session、任务链路、Repository、后台 Worker 等需要显式控制生命周期的场景。
     * 关闭后会移除该 scope 对应的内部 store，并阻止该句柄继续被误用。
     * 同一个 [scopeName] 同一时间只能有一个可关闭句柄；只想共享同名 scope 时请使用 [scoped]。
     * 已经拿到手的旧 [Flow] 引用不会被主动 cancel，但后续通过同名 scope 获取的通道会重新创建。
     */
    fun openScope(scopeName: String): FlowBusScope {
        require(scopeName.isNotBlank()) { "scopeName must not be blank" }
        return synchronized(scopeRegistryLock) {
            val existingScope = openScopes[scopeName]
            if (existingScope != null) {
                if (existingScope.isClosed) {
                    openScopes.remove(scopeName, existingScope)
                } else {
                    throw IllegalArgumentException(
                        "FlowBusScope '$scopeName' is already open. Use scoped('$scopeName') for a shared non-owning view."
                    )
                }
            }

            FlowBusScope(
                busScopeName = scopeName,
                scopedBus = scoped(scopeName),
                closeAction = ::closeOpenScope,
                operationScopedBusProvider = { scopedWithStore(scopeName, getScopedStore(scopeName)) },
                prepareCloseAction = ::prepareScopeClose
            ).also { scope ->
                openScopes[scopeName] = scope
            }
        }
    }

    /**
     * 打开一个会跟随 [Job] 生命周期自动关闭的 scope。
     */
    fun openScope(scopeName: String, closeWhen: Job): FlowBusScope {
        return openScope(scopeName).bindTo(closeWhen)
    }

    /**
     * 打开一个会跟随 [CoroutineScope] 生命周期自动关闭的 scope。
     *
     * [closeWhen] 必须包含 [Job]；校验失败不会登记新句柄或修改同名共享 store。
     */
    fun openScope(scopeName: String, closeWhen: CoroutineScope): FlowBusScope {
        require(scopeName.isNotBlank()) { "scopeName must not be blank" }
        val job = requireNotNull(closeWhen.coroutineContext[Job]) {
            "CoroutineScope must contain a Job to bind FlowBusScope '$scopeName'."
        }
        return openScope(scopeName, job)
    }

    /**
     * 基于已有 [FlowBusOwner] 的 [FlowBusOwner.busScopeName] 打开一个需要显式关闭的 scope 句柄。
     *
     * 这里只会复用名称，不会自动跟随 owner 的生命周期。
     */
    fun openScope(owner: FlowBusOwner): FlowBusScope {
        require(owner !is FlowBusScope || !owner.isClosed) {
            "FlowBusScope '${owner.busScopeName}' is already closed."
        }
        return openScope(owner.busScopeName)
    }

    /**
     * 基于已有 [FlowBusOwner] 的 [FlowBusOwner.busScopeName] 打开一个会跟随 [Job] 生命周期自动关闭的 scope。
     */
    fun openScope(owner: FlowBusOwner, closeWhen: Job): FlowBusScope {
        return openScope(owner).bindTo(closeWhen)
    }

    /**
     * 基于已有 [FlowBusOwner] 的 [FlowBusOwner.busScopeName] 打开一个会跟随 [CoroutineScope] 生命周期自动关闭的 scope。
     *
     * owner 与 [closeWhen] 在登记前完成校验；校验失败不会取得或清理同名 scope 的所有权。
     */
    fun openScope(owner: FlowBusOwner, closeWhen: CoroutineScope): FlowBusScope {
        require(owner !is FlowBusScope || !owner.isClosed) {
            "FlowBusScope '${owner.busScopeName}' is already closed."
        }
        require(owner.busScopeName.isNotBlank()) { "scopeName must not be blank" }
        val job = requireNotNull(closeWhen.coroutineContext[Job]) {
            "CoroutineScope must contain a Job to bind FlowBusScope '${owner.busScopeName}'."
        }
        return openScope(owner, job)
    }

    /**
     * 移除指定名称对应 scope 的当前内部 store，并清空其中缓存。
     *
     * 后续再次访问同名 scope 时，会按需创建新的 store。
     * 如果同名 [FlowBusScope] 句柄仍处于打开状态，这里会先关闭该句柄并释放名称。
     * 已经拿到手的旧 [Flow] 引用不会被主动 cancel。
     */
    fun removeScope(scopeName: String) {
        require(scopeName.isNotBlank()) { "scopeName must not be blank" }
        val scopeToClose = synchronized(scopeRegistryLock) {
            val openScope = openScopes[scopeName]
            when {
                openScope == null -> {
                    removeScopedStore(scopeName)
                    null
                }
                openScope.isCloseCompletedForRemoval() -> {
                    openScopes.remove(scopeName, openScope)
                    removeScopedStore(scopeName)
                    null
                }
                else -> openScope
            }
        }
        scopeToClose?.close()
    }

    /**
     * [FlowBusScope] 只关闭本总线登记的同一代句柄，过期或其他总线的句柄无效。
     * 其他 [FlowBusOwner] 按名称清理。要明确移除同名的新会话，请传入名称。
     */
    fun removeScope(owner: FlowBusOwner) {
        if (owner is FlowBusScope) {
            // 即使查找后立刻发生同名重建，close 也只会作用于这个句柄。
            if (openScopes[owner.scopeName] === owner) owner.close()
        } else {
            removeScope(owner.busScopeName)
        }
    }

    /** 返回当前总线的只读诊断入口。 */
    fun inspector(): FlowBusInspector {
        return FlowBusInspector { inspect() }
    }

    /** 返回当前总线的只读诊断快照。 */
    fun inspect(): FlowBusSnapshot {
        return FlowBusSnapshot(
            config = config.toSnapshot(),
            root = FlowBusScopeSnapshot(
                scopeName = null,
                events = rootStore.snapshot()
            ),
            scopes = buildSet {
                addAll(scopedStores.keys)
                addAll(openScopes.keys)
            }
                .map { scopeName ->
                    val openScope = openScopes[scopeName]
                    FlowBusScopeSnapshot(
                        scopeName = scopeName,
                        events = activeScopedStore(scopeName)?.snapshot().orEmpty(),
                        hasOpenScopeHandle = openScope?.isClosed == false,
                        isClosed = openScope?.isClosed == true
                    )
                }
                .sortedBy { it.scopeName.orEmpty() }
        )
    }

    /** 返回指定 scope 的只读诊断快照；scope 尚未创建时返回 `null`。 */
    fun inspectScope(scopeName: String): FlowBusScopeSnapshot? {
        require(scopeName.isNotBlank()) { "scopeName must not be blank" }
        val openScope = openScopes[scopeName]
        return if (scopedStores.containsKey(scopeName) || openScope != null) {
            FlowBusScopeSnapshot(
                scopeName = scopeName,
                events = activeScopedStore(scopeName)?.snapshot().orEmpty(),
                hasOpenScopeHandle = openScope?.isClosed == false,
                isClosed = openScope?.isClosed == true
            )
        } else {
            null
        }
    }

    internal fun hasScope(scopeName: String): Boolean {
        return scopedStores.containsKey(scopeName)
    }

    internal fun hasEventFlow(eventName: String, isSticky: Boolean): Boolean {
        return rootStore.hasEventFlow(eventName = eventName, isSticky = isSticky)
    }

    internal fun stickyReplayCache(eventName: String): List<Any> {
        return rootStore.stickyReplayCache(eventName)
    }

    internal fun subscriptionCount(eventName: String): Int {
        return rootStore.subscriptionCount(eventName)
    }

    private fun getScopedStore(scopeName: String): FlowBusStore {
        require(scopeName.isNotBlank()) { "scopeName must not be blank" }
        val entry = synchronized(scopedStoreLock) {
            val existing = scopedStores[scopeName]
            if (existing == null || existing.isClosing) {
                ScopedStoreEntry(FlowBusStore(config).withDiagnostics(diagnostics, scopeName))
                    .also { scopedStores[scopeName] = it }
            } else {
                existing
            }
        }
        return entry.store
    }

    private fun scopedWithStore(scopeName: String, store: FlowBusStore): ScopedFlowBus {
        return ScopedFlowBus(
            scopeName = scopeName,
            storeProvider = { store },
            removeScopeAction = ::removeScope,
            configProvider = { config }
        ).withStoreLookup(store) { store }
            .withChannelInspector(store::inspectChannel)
    }

    private fun closeOpenScope(scopeName: String, scope: FlowBusScope) {
        synchronized(scopeRegistryLock) {
            removeScopedStore(scopeName)
            openScopes.remove(scopeName, scope)
        }
    }

    private fun prepareScopeClose(scopeName: String, scope: FlowBusScope): () -> Unit {
        require(scopeName.isNotBlank()) { "scopeName must not be blank" }
        val closingEntry = synchronized(scopedStoreLock) {
            scopedStores[scopeName]?.also { it.isClosing = true }
        }
        return {
            closingEntry?.let { entry ->
                synchronized(scopedStoreLock) {
                    scopedStores.remove(scopeName, entry)
                }
                entry.store.clearAll()
            }
            synchronized(scopeRegistryLock) {
                openScopes.remove(scopeName, scope)
            }
        }
    }

    private fun removeScopedStore(scopeName: String) {
        val entry = synchronized(scopedStoreLock) { scopedStores.remove(scopeName) }
        entry?.store?.clearAll()
    }

    private data class ScopedStoreEntry(
        val store: FlowBusStore,
        @Volatile var isClosing: Boolean = false
    )
}
