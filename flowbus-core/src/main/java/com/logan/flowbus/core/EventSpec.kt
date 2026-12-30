@file:JvmName("Events")

package com.logan.flowbus.core

import kotlinx.coroutines.channels.BufferOverflow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** 不持有总线的事件声明。相同来源内请为不同用途分配稳定且唯一的名称。 */
sealed class EventSpec<T : Any> protected constructor(
    val name: String,
    val valueType: Class<T>,
    val buffer: Int?,
    val overflow: BufferOverflow?
) {
    internal val key = eventKey(name, valueType)
    internal val boxedType = valueType.kotlin.javaObjectType
    init {
        require(buffer == null || buffer >= 0) { "buffer must be >= 0" }
    }

    internal fun resolve(config: FlowBusConfig): ResolvedFlowBusChannelConfig =
        if (this is ReplayEventSpec<*>) {
            FlowBusChannelConfig(
                stickyReplay = replay, stickyExtraBufferCapacity = buffer, stickyOverflowPolicy = overflow
            ).resolve(config).also { require(it.stickyReplay > 0) { "Replay requires a positive capacity" } }
        } else FlowBusChannelConfig(normalBufferCapacity = buffer, normalOverflowPolicy = overflow).resolve(config)
}

private class LiveSpec<T : Any>(name: String, type: Class<T>, buffer: Int?, overflow: BufferOverflow?) :
    EventSpec<T>(name, type, buffer, overflow)

class SignalSpec internal constructor(
    name: String, buffer: Int?, overflow: BufferOverflow?
) : EventSpec<Unit>(name, Unit::class.java, buffer, overflow) {
    internal constructor(name: String) : this(name, null, null)
}

/** TTL 从成功提交时起算。ttl 为 null 表示不过期，其他可选配置为 null 时继承总线默认值。 */
class ReplayEventSpec<T : Any> internal constructor(
    name: String, type: Class<T>, val replay: Int?, buffer: Int?, overflow: BufferOverflow?, val ttl: Duration?
) : EventSpec<T>(name, type, buffer, overflow) {
    init {
        require(replay == null || replay > 0) { "replay must be > 0" }
        require(ttl == null || (ttl.isPositive() && ttl.isFinite() && ttl.inWholeNanoseconds < Long.MAX_VALUE)) {
            "ttl must be a positive, finite nanosecond duration"
        }
    }
}

/** 无参普通事件。缓冲和溢出策略与 [event] 一致，不保留离线历史。 */
@JvmOverloads
fun signal(name: String, buffer: Int? = null, overflow: BufferOverflow? = null): SignalSpec =
    SignalSpec(name, buffer, overflow)

@JvmOverloads
fun <T : Any> event(name: String, type: Class<T>, buffer: Int? = null, overflow: BufferOverflow? = null): EventSpec<T> =
    LiveSpec(name, type, buffer, overflow)

/** 普通事件只分发给在线收集者。buffer 为 0 时须使用 BufferOverflow.SUSPEND。 */
inline fun <reified T : Any> event(name: String, buffer: Int? = null, overflow: BufferOverflow? = null): EventSpec<T> =
    event(name, T::class.javaObjectType, buffer, overflow)

/** Java 的 Events.replay 工厂，ttlMillis 的单位为毫秒。Kotlin 优先使用 [replayEvent]。 */
@JvmOverloads
fun <T : Any> replay(name: String, type: Class<T>, replay: Int? = null, buffer: Int? = null,
                     overflow: BufferOverflow? = null, ttlMillis: Long? = null): ReplayEventSpec<T> =
    ReplayEventSpec(name, type, replay, buffer, overflow, ttlMillis?.milliseconds)

fun <T : Any> replayEvent(name: String, type: Class<T>, replay: Int? = null, buffer: Int? = null,
                          overflow: BufferOverflow? = null, ttl: Duration? = null): ReplayEventSpec<T> =
    ReplayEventSpec(name, type, replay, buffer, overflow, ttl)

/** 订阅时先收有效历史，再收实时事件。replay 决定历史容量，buffer 只为实时收集者提供额外缓冲。 */
inline fun <reified T : Any> replayEvent(name: String, replay: Int? = null, buffer: Int? = null,
                                         overflow: BufferOverflow? = null, ttl: Duration? = null): ReplayEventSpec<T> =
    replayEvent(name, T::class.javaObjectType, replay, buffer, overflow, ttl)

enum class ReplayMode { ALL, LATEST, NONE }
