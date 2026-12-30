package com.logan.flowbus

import androidx.annotation.MainThread
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.logan.flowbus.core.EventKey
import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.FlowBusChannelConfig
import com.logan.flowbus.core.FlowBusChannelSnapshot
import com.logan.flowbus.core.FlowBusDiagnosticObserver
import com.logan.flowbus.core.FlowBusDiagnosticRegistration
import com.logan.flowbus.core.FlowBusPostResult
import com.logan.flowbus.core.collectFlowBusSequentially
import com.logan.flowbus.core.collectFlowBusSuspendingSequentially
import com.logan.flowbus.core.eventKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlin.reflect.KClass

/**
 * Android 层对 [FlowBus] 的 `ViewModel` 适配。
 *
 * 每个 [FlowEventBus] 实例都绑定在某个 `ViewModelStoreOwner` 上，因此不同 owner
 * 会天然得到不同的总线实例；[GlobalViewModelStore] 则提供全局总线。
 *
 * Android 层创建总线时所用的 [com.logan.flowbus.core.FlowBusConfig] 由 [FlowBusAndroid]
 * 提供。如果你需要自定义 logger、错误处理或缓冲策略，请在首次获取总线之前调用
 * [FlowBusAndroid.configure]。
 */
class FlowEventBus : ViewModel() {
    internal val bus = FlowBusAndroid.createFlowBus()

    /**
     * 观察当前来源的排障元数据，可在来源创建后安装；关闭句柄不取消业务订阅。
     * 完整订阅记录仅覆盖安装后新取得的 Flow，不补发旧 Flow 或已发事件的历史。
     * 观察器须快速返回且可被并发调用，数据与异常隔离契约见 [FlowBusDiagnosticObserver]。
     */
    fun observeDiagnostics(observer: FlowBusDiagnosticObserver): FlowBusDiagnosticRegistration =
        bus.observeDiagnostics(observer)

    /** 在当前来源首次使用通道前绑定缓冲策略；重复相同有效配置为幂等。 */
    fun <T : Any> configureChannel(key: EventKey<T>, config: FlowBusChannelConfig) {
        bus.configureChannel(key, config)
    }

    /** 只读查询已绑定通道的实际策略及普通/sticky 活跃订阅数；未知通道不创建登记。 */
    fun <T : Any> inspectChannel(key: EventKey<T>): FlowBusChannelSnapshot? {
        return bus.inspectChannel(key)
    }

    /**
     * 使用显式 key 订阅，在每次活跃阶段的底层订阅建立后通知 [onSubscribed]。
     * 通知异常直接传播；事件回调仍使用当前来源的日志与错误策略。
     */
    @MainThread
    fun <T : Any> subscribeEventSuspending(
        lifecycleOwner: LifecycleOwner,
        key: EventKey<T>,
        onSubscribed: () -> Unit,
        startState: Lifecycle.State = Lifecycle.State.STARTED,
        dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
        isSticky: Boolean = false,
        onReceived: suspend (T) -> Unit
    ): Job {
        return lifecycleOwner.collectEventFromSuspending(
            from = bus,
            key = key,
            onSubscribed = onSubscribed,
            dispatcher = dispatcher,
            minLifecycleState = startState,
            isSticky = isSticky,
            onReceived = onReceived
        )
    }

    /**
     * 以 `LifecycleOwner` 感知的方式订阅当前总线中的事件。
     *
     * - 当前 [FlowEventBus] 决定从哪个总线实例收事件
     * - [lifecycleOwner] 决定订阅生命周期
     *
     * @param lifecycleOwner 负责托管订阅生命周期的宿主。
     * @param eventName 事件名。
     * @param valueType 事件值类型。
     * @param startState 开始收集的最小生命周期状态。
     * @param dispatcher 回调执行所在的协程调度器。
     * @param isSticky 是否订阅粘性事件。
     * @param onReceived 收到事件后的回调。
     */
    @MainThread
    fun <T : Any> subscribeEvent(
        lifecycleOwner: LifecycleOwner,
        eventName: String,
        valueType: KClass<T>,
        startState: Lifecycle.State = Lifecycle.State.STARTED,
        dispatcher: CoroutineDispatcher,
        isSticky: Boolean,
        onReceived: (T) -> Unit
    ): Job {
        require(startState.isAtLeast(Lifecycle.State.CREATED)) {
            "Invalid lifecycle threshold $startState. Use CREATED, STARTED, or RESUMED."
        }
        return lifecycleOwner.lifecycleScope.launch {
            lifecycleOwner.repeatOnLifecycle(startState) {
                val eventKey = eventKey(name = eventName, valueType = valueType)
                collectFlowBusSequentially(
                    flow = if (isSticky) {
                        bus.stickyFlow(eventKey)
                    } else {
                        bus.flow(eventKey)
                    },
                    eventKey = eventKey,
                    isSticky = isSticky,
                    dispatcher = dispatcher,
                    logger = bus.config.logger,
                    errorHandler = bus.config.errorHandler,
                    onReceived = onReceived
                )
            }
        }
    }

    /**
     * 返回当前总线里指定事件对应的 [Flow]。
     *
     * 该方法只负责暴露 Flow，本身不处理生命周期；你可以在任意 `LifecycleOwner`、
     * `CoroutineScope` 或其他协程环境中自行收集。
     *
     * @param eventName 事件名。
     * @param valueType 事件值类型。
     * @param isSticky 是否读取粘性事件流。
     */
    fun <T : Any> eventFlow(
        eventName: String,
        valueType: KClass<T>,
        isSticky: Boolean = false
    ): Flow<T> {
        val eventKey = eventKey(name = eventName, valueType = valueType)
        return if (isSticky) {
            bus.stickyFlow(eventKey)
        } else {
            bus.flow(eventKey)
        }
    }

    /**
     * 在调用方管理的协程中持续订阅当前总线中的事件。
     *
     * 适用于 `ViewModel`、Repository、Worker 或任意非 UI 协程环境。
     * 该挂起函数会一直收集，直到外部协程被取消。
     *
     * @param eventName 事件名。
     * @param valueType 事件值类型。
     * @param isSticky 是否订阅粘性事件。
     * @param onReceived 收到事件后的回调。
     */
    suspend fun <T : Any> subscribeEvent(
        eventName: String,
        valueType: KClass<T>,
        isSticky: Boolean,
        onReceived: (T) -> Unit
    ) {
        val eventKey = eventKey(name = eventName, valueType = valueType)
        collectFlowBusSequentially(
            flow = if (isSticky) {
                bus.stickyFlow(eventKey)
            } else {
                bus.flow(eventKey)
            },
            eventKey = eventKey,
            isSticky = isSticky,
            logger = bus.config.logger,
            errorHandler = bus.config.errorHandler,
            onReceived = onReceived
        )
    }

    /**
     * 按生命周期顺序执行挂起订阅回调，使用当前实例的日志与错误策略。
     * 离开活跃阶段会请求取消当前处理；阻塞或 NonCancellable 工作仍需自行结束。取消异常继续传播，不作为订阅错误报告。
     */
    @MainThread
    fun <T : Any> subscribeEventSuspending(
        lifecycleOwner: LifecycleOwner,
        eventName: String,
        valueType: KClass<T>,
        startState: Lifecycle.State = Lifecycle.State.STARTED,
        dispatcher: CoroutineDispatcher,
        isSticky: Boolean,
        onReceived: suspend (T) -> Unit
    ): Job {
        require(startState.isAtLeast(Lifecycle.State.CREATED)) {
            "Invalid lifecycle threshold $startState. Use CREATED, STARTED, or RESUMED."
        }
        return lifecycleOwner.lifecycleScope.launch {
            lifecycleOwner.repeatOnLifecycle(startState) {
                subscribeEventSuspending(eventName, valueType, isSticky, dispatcher, onReceived)
            }
        }
    }

    /** 在调用方协程内顺序执行挂起回调；调用方负责订阅生命周期。 */
    suspend fun <T : Any> subscribeEventSuspending(
        eventName: String,
        valueType: KClass<T>,
        isSticky: Boolean = false,
        dispatcher: CoroutineDispatcher? = null,
        onReceived: suspend (T) -> Unit
    ) {
        val key = eventKey(name = eventName, valueType = valueType)
        collectFlowBusSuspendingSequentially(
            flow = if (isSticky) bus.stickyFlow(key) else bus.flow(key),
            eventKey = key,
            isSticky = isSticky,
            dispatcher = dispatcher,
            logger = bus.config.logger,
            errorHandler = bus.config.errorHandler,
            onReceived = onReceived
        )
    }

    /**
     * 向当前总线发送事件。
     *
     * 这是 best-effort 发送：如果底层缓冲无法立即接收，当前调用不会挂起等待。
     * 返回 `true` 表示事件已被当前总线接收；返回 `false` 表示事件被丢弃并记录 warning。
     * 需要严格遵循背压时请改用 [emit]。
     *
     * 当 [delayMillis] 大于 0 时，事件会通过异步任务延迟发送。此时当前调用只表示“已成功安排发送任务”，
     * 因而会直接返回 `true`；真正的发送结果会在延迟结束后由日志反映。
     *
     * @param eventName 事件名。
     * @param value 事件数据。
     * @param valueType 事件值类型。
     * @param isSticky 是否发送为粘性事件。
     * @param delayMillis 延迟发送时间，单位毫秒。
     */
    fun <T : Any> post(
        eventName: String,
        value: T,
        valueType: KClass<T>,
        isSticky: Boolean = false,
        delayMillis: Long = 0
    ): Boolean {
        requireDelayMillis(delayMillis)
        val eventKey = eventKey(name = eventName, valueType = valueType)
        if (delayMillis > 0) {
            if (isSticky) {
                bus.stickyFlow(eventKey)
            } else {
                bus.flow(eventKey)
            }
            viewModelScope.launch {
                try {
                    delay(delayMillis)
                    postOrWarn(eventKey = eventKey, value = value, isSticky = isSticky)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    warnSafely(
                        message = "Delayed event '${eventKey.name}' failed before it could be posted.",
                        throwable = e
                    )
                }
            }
            return true
        }

        return postOrWarn(eventKey = eventKey, value = value, isSticky = isSticky)
    }

    /**
     * 向当前总线发送事件，并返回总线层面的诊断结果。
     *
     * 该方法不提供延迟发送参数，避免把“已安排延迟任务”误读为“事件已被总线接收”。
     */
    fun <T : Any> postResult(
        eventName: String,
        value: T,
        valueType: KClass<T>,
        isSticky: Boolean = false
    ): FlowBusPostResult {
        val eventKey = eventKey(name = eventName, valueType = valueType)
        val result = if (isSticky) {
            bus.tryPostStickyResult(eventKey, value)
        } else {
            bus.tryPostResult(eventKey, value)
        }
        warnIfRejected(result)
        return result
    }

    /**
     * 按既定溢出策略发送事件到当前总线；SUSPEND 下有慢订阅者时才挂起，不代表业务处理完成。
     *
     * 与 [post] 不同，该方法会遵循底层缓冲与背压策略，SUSPEND 下可等待慢订阅者；DROP 策略仍允许丢弃，普通事件无订阅者时不保留。
     */
    suspend fun <T : Any> emit(
        eventName: String,
        value: T,
        valueType: KClass<T>,
        isSticky: Boolean = false,
        delayMillis: Long = 0
    ) {
        requireDelayMillis(delayMillis)
        val eventKey = eventKey(name = eventName, valueType = valueType)
        if (delayMillis > 0) {
            delay(delayMillis)
        }

        if (isSticky) {
            bus.emitSticky(eventKey, value)
        } else {
            bus.emit(eventKey, value)
        }
    }

    /**
     * 从当前总线中彻底移除指定粘性事件，包括其 Flow 实例和重放缓存。
     */
    fun <T : Any> removeStickyEvent(eventName: String, valueType: KClass<T>) {
        bus.removeSticky(eventKey(name = eventName, valueType = valueType))
    }

    /**
     * 清空指定粘性事件的重放缓存，但保留 Flow 实例本身。
     */
    fun <T : Any> clearStickyEvent(eventName: String, valueType: KClass<T>) {
        bus.clearSticky(eventKey(name = eventName, valueType = valueType))
    }

    /**
     * 读取当前总线中指定粘性事件的最新 replay 值，并清空该 sticky replay 缓存。
     */
    fun <T : Any> consumeStickyLatestEvent(eventName: String, valueType: KClass<T>): T? {
        return bus.consumeStickyLatest(eventKey(name = eventName, valueType = valueType))
    }

    /** 只读取得最近的 sticky replay；无缓存返回 null，不清空缓存或创建通道。 */
    fun <T : Any> peekStickyLatestEvent(eventName: String, valueType: KClass<T>): T? {
        return bus.peekStickyLatest(eventKey(name = eventName, valueType = valueType))
    }

    private fun requireDelayMillis(delayMillis: Long) {
        require(delayMillis >= 0) { "delayMillis must be >= 0." }
    }

    private fun warnSafely(message: String, throwable: Throwable? = null) {
        try {
            bus.config.logger.warn(tag = "FlowBus", message = message, throwable = throwable)
        } catch (_: Exception) {
            // 日志是辅助路径，不得覆盖拒绝结果或使延迟发送因日志失败而终止。
        }
    }

    private fun <T : Any> postOrWarn(eventKey: EventKey<T>, value: T, isSticky: Boolean): Boolean {
        val accepted = if (isSticky) {
            bus.postSticky(eventKey, value)
        } else {
            bus.post(eventKey, value)
        }

        if (!accepted) {
            warnSafely(
                message = "Dropped event '${eventKey.name}' because the buffer is full. Use emitEvent(...) with SUSPEND for backpressure; delivery is not guaranteed."
            )
        }
        return accepted
    }

    private fun warnIfRejected(result: FlowBusPostResult) {
        if (!result.accepted) {
            warnSafely(
                message = "Dropped event '${result.eventName}' because the buffer is full. Use emitEvent(...) with SUSPEND for backpressure; delivery is not guaranteed."
            )
        }
    }
}
