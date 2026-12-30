package com.logan.flowbus.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 接收方持有订阅，不持有来源的关闭权。取消是请求，isCompleted 表示收集已真正退出。 */
class EventSubscription private constructor(private val job: Job, private val state: MutableStateFlow<Phase>) {
    private sealed interface Phase
    private object Waiting : Phase
    private class Active(val generation: Long, val collector: Job) : Phase
    private class Ended(val cause: Throwable?) : Phase

    val isCompleted: Boolean get() = job.isCompleted
    val isCancelled: Boolean get() = job.isCancelled
    val isSubscribed: Boolean get() = job.isActive && (state.value as? Active)?.collector?.isActive == true
    fun cancel() = job.cancel()
    @JvmSynthetic suspend fun cancelAndJoin() = job.cancelAndJoin()

    /** 返回当前或下一次真实登记的代次。取消等待不会取消订阅，登记也不保证下一次发送送达。 */
    @JvmSynthetic
    suspend fun awaitSubscribed(): Long {
        val phase = state.first { it is Ended || (it is Active && it.collector.isActive && job.isActive) }
        if (phase is Active) return phase.generation
        throw (phase as Ended).cause ?: CancellationException("Subscription ended")
    }

    internal companion object {
        suspend fun awaitGroup(subscriptions: Array<out EventSubscription>) {
            if (subscriptions.isEmpty()) return
            if (subscriptions.size == 1) {
                subscriptions.single().awaitSubscribed()
                return
            }
            val snapshot = combine(subscriptions.map { it.state }) { it }.first { phases ->
                // 任一订阅终止就结束等待，即使更靠前的订阅还从未激活。
                if (phases.any { it is Ended }) return@first true
                // combine 的缓存可能落后于生命周期变化。每次登记创建新的 Active，
                // 逐个复核同一代对象，避免把不同轮次的短暂活跃拼成一次就绪。
                phases.indices.all { i ->
                    val phase = phases[i]
                    val subscription = subscriptions[i]
                    phase is Active && subscription.state.value === phase &&
                        phase.collector.isActive && subscription.job.isActive
                }
            }
            // 在调用方协程重抛，保留单订阅返回的原始异常。
            for (phase in snapshot) {
                if (phase is Ended) throw phase.cause ?: CancellationException("Subscription ended")
            }
        }

        fun <T : Any> start(
            source: EventSource<T>, scope: CoroutineScope, dispatcher: CoroutineDispatcher?,
            repeat: suspend (suspend () -> Unit) -> Unit, onReceived: suspend (T) -> Unit
        ): EventSubscription {
            requireNotNull(scope.coroutineContext[Job]) {
                "Observing events requires a CoroutineScope with a Job."
            }
            val state = MutableStateFlow<Phase>(Waiting)
            val job = scope.launch {
                var generation = 0L
                repeat {
                    val collector = checkNotNull(currentCoroutineContext()[Job])
                    try {
                        source.collect(dispatcher, onSubscribed = {
                            state.value = Active(++generation, collector)
                        }, onReceived)
                    } finally {
                        state.value = Waiting
                    }
                }
            }
            // 父作用域已取消时 launch 的正文可能根本没有执行。
            job.invokeOnCompletion { state.value = Ended(it) }
            return EventSubscription(job, state)
        }
    }
}

/**
 * 等待所有订阅出现共同活跃的登记窗口。空组直接返回，重复传入同一订阅也只需其一次登记。
 * 任一订阅在就绪前结束会抛出其终止原因。取消等待不会取消任何订阅。
 * 返回后生命周期仍可能变化，不能据此承诺下一次发送送达。
 */
@JvmSynthetic
suspend fun awaitAllSubscribed(vararg subscriptions: EventSubscription) {
    EventSubscription.awaitGroup(subscriptions)
}

/**
 * 在 [scope] 中启动托管订阅，父 Job 取消时订阅随之结束。
 * [scope] 缺少 Job 时同步抛出 [IllegalArgumentException]，不登记通道。
 * 普通事件需要确定订阅顺序时，在发送前调用 [EventSubscription.awaitSubscribed]。
 */
fun <T : Any> EventSource<T>.observe(
    scope: CoroutineScope, dispatcher: CoroutineDispatcher? = null, onReceived: suspend (T) -> Unit
): EventSubscription = EventSubscription.start(this, scope, dispatcher, { it() }, onReceived)

/** 生命周期适配入口。repeat 必须串行调用收集块并等待其完整退出。 */
@ExperimentalFlowBusApi
@JvmSynthetic
fun <T : Any> EventSource<T>.observeWhile(
    scope: CoroutineScope, dispatcher: CoroutineDispatcher?, repeat: suspend (suspend () -> Unit) -> Unit,
    onReceived: suspend (T) -> Unit
): EventSubscription = EventSubscription.start(this, scope, dispatcher, repeat, onReceived)
