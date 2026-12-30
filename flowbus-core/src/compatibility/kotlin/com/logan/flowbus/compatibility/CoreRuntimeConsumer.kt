package com.logan.flowbus.compatibility

import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.FlowBusChannelConfig
import com.logan.flowbus.core.FlowBusConfig
import com.logan.flowbus.core.FlowBusDiagnosticEndReason
import com.logan.flowbus.core.FlowBusDiagnosticEvent
import com.logan.flowbus.core.FlowBusDiagnosticFailurePhase
import com.logan.flowbus.core.FlowBusDiagnosticPublishMode
import com.logan.flowbus.core.FlowBusErrorHandler
import com.logan.flowbus.core.PublishResult
import kotlinx.coroutines.channels.BufferOverflow
import com.logan.flowbus.core.collectSuspendingOn
import com.logan.flowbus.core.collectStickySuspending
import com.logan.flowbus.core.collectSuspending
import com.logan.flowbus.core.emitOn
import com.logan.flowbus.core.eventChannel
import com.logan.flowbus.core.eventKey
import com.logan.flowbus.core.event
import com.logan.flowbus.core.observe
import com.logan.flowbus.core.awaitAllSubscribed
import com.logan.flowbus.core.signal
import com.logan.flowbus.core.replayEvent
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

/**
 * 可由独立 Kotlin 编译器复用的真实消费者；仅依赖公开 core API 与 Coroutines。
 * 通过 flowbus.consumer.expectedJava 系统属性检查 JVM，不改变库的编译工具链。
 */
object CoreRuntimeConsumer {
    @JvmStatic
    fun main(args: Array<String>) {
        val runtimeVersion = System.getProperty("java.specification.version")
        System.getProperty("flowbus.consumer.expectedJava")?.let { expected ->
            check(runtimeVersion == expected) {
                "Expected Java $expected, but consumer runs on Java $runtimeVersion"
            }
        }
        CoreJavaConsumer.verify()
        runBlocking {
            withTimeout(5_000) {
                val login = FlowBus.global[event<String>("consumer.login")]
                val received = CompletableDeferred<String>()
                val subscription = login.asSource().observe(this) { received.complete(it) }
                try {
                    check(subscription.awaitSubscribed() == 1L)
                    val identity = checkNotNull(login.asSource().diagnosticChannel())
                    check(!identity.isSticky && identity == login.diagnosticChannel())
                    check(login.tryPublish("signed-in").accepted)
                    check(received.await() == "signed-in")
                } finally {
                    subscription.cancelAndJoin()
                }
                val updates = FlowBus()[signal("consumer.signal", buffer = 0, overflow = BufferOverflow.SUSPEND)]
                val first = CompletableDeferred<Unit>()
                val second = CompletableDeferred<Unit>()
                val a = updates.observe(this) { first.complete(Unit) }
                val b = updates.asSource().observe(this) { second.complete(Unit) }
                try {
                    awaitAllSubscribed(a, b)
                    check(!updates.tryPublish().accepted)
                    val notify: () -> PublishResult = updates::tryPublish
                    check(!notify().accepted)
                    updates.emit()
                    first.await()
                    second.await()
                } finally {
                    a.cancelAndJoin()
                    b.cancelAndJoin()
                }
                val sync = FlowBus()[replayEvent<Int>("sync", replay = 2, ttl = 5.minutes)]
                sync.emit(1)
                sync.emit(2)
                check(sync.replayCache() == listOf(1, 2))
                check(sync.consumeLatest() == 2 && sync.peekLatest() == null)
                val publish: (Int) -> PublishResult = sync::tryPublish
                check(publish(3).accepted && sync.consumeLatest() == 3)
                verifyNormalAndSticky()
                verifyScopedOwnership()
                verifyCollectorsAndChannel()
                verifyChannelConfig()
                verifyDiagnostics()
            }
        }
        println("Core consumer passed on Java $runtimeVersion")
    }

    private suspend fun verifyDiagnostics() = coroutineScope {
        val bus = FlowBus(FlowBusConfig(errorHandler = FlowBusErrorHandler.Ignore))
        val key = eventKey<Int>("consumer.diagnostics")
        val records = mutableListOf<FlowBusDiagnosticEvent>()
        val registration = bus.observeDiagnostics { records += it }
        val received = CompletableDeferred<Int>()
        val collecting = launch(start = CoroutineStart.UNDISPATCHED) {
            bus.collectSuspending(key) {
                if (it == 1) throw IllegalStateException("Expected consumer callback failure")
                yield()
                received.complete(it)
            }
        }
        try {
            val started = records.filterIsInstance<FlowBusDiagnosticEvent.SubscriptionStarted>().single()
            check(started.channel.eventName == key.name && !started.channel.isSticky)
            bus.emit(key, 1)
            bus.emit(key, 2)
            check(received.await() == 2)
            val failure = records.filterIsInstance<FlowBusDiagnosticEvent.Failure>().single()
            check(failure.subscriptionId == started.subscriptionId && failure.channel == started.channel)
            check(failure.phase == FlowBusDiagnosticFailurePhase.SubscriberCallback)
            check(failure.exceptionType == IllegalStateException::class.java.name)
            val publications = records.filterIsInstance<FlowBusDiagnosticEvent.Published>()
            check(publications.size == 2)
            check(publications.all {
                it.channel == started.channel && it.mode == FlowBusDiagnosticPublishMode.Emit && it.result.accepted
            })
            check(records.filterIsInstance<FlowBusDiagnosticEvent.SubscriptionEnded>().isEmpty())
            collecting.cancelAndJoin()
            val ended = records.filterIsInstance<FlowBusDiagnosticEvent.SubscriptionEnded>().single()
            check(ended.channel == started.channel && ended.subscriptionId == started.subscriptionId)
            check(ended.reason == FlowBusDiagnosticEndReason.Cancelled && ended.failureType == null)
            registration.close()
            registration.close()
            val recordCount = records.size
            bus.emitSticky(key, 3)
            check(bus.stickyFlow(key).first() == 3)
            check(records.size == recordCount)
        } finally {
            collecting.cancelAndJoin()
            registration.close()
        }
    }

    private suspend fun verifyChannelConfig() = coroutineScope {
        val bus = FlowBus()
        val key = eventKey<Int>("consumer.config")
        val config = FlowBusChannelConfig(
            normalBufferCapacity = 0,
            normalOverflowPolicy = BufferOverflow.SUSPEND,
            stickyReplay = 2,
            stickyOverflowPolicy = BufferOverflow.DROP_LATEST
        )
        bus.configureChannel(key, config)
        bus.configureChannel(key, config)
        val normal = async(start = CoroutineStart.UNDISPATCHED) { bus.flow(key).first() }
        try {
            check(!bus.post(key, 1))
            bus.emit(key, 2)
            check(normal.await() == 2)
            check(bus.tryPostResult(key, 3).overflowPolicy == BufferOverflow.SUSPEND)
            bus.postSticky(key, 4)
            bus.postSticky(key, 5)
            check(bus.stickyFlow(key).take(2).toList() == listOf(4, 5))
            check(bus.tryPostStickyResult(key, 6).overflowPolicy == BufferOverflow.DROP_LATEST)
        } finally {
            normal.cancelAndJoin()
        }
        val scope = bus.openScope("consumer.config.scope")
        scope.configureChannel(key, config)
        scope.closeSuspending()
        val reopened = bus.openScope(scope.scopeName)
        try {
            check(reopened.tryPostResult(key, 7).overflowPolicy == BufferOverflow.DROP_OLDEST)
        } finally {
            reopened.close()
        }
    }

    private suspend fun verifyNormalAndSticky() = coroutineScope {
        val bus = FlowBus()
        val key = eventKey<Int>("consumer.key")
        // UNDISPATCHED 确保普通订阅先就绪，避免用任意延时掩盖发送竞态。
        val normal = async(start = CoroutineStart.UNDISPATCHED) { bus.flow(key).first() }
        try {
            check(bus.post(key, 11))
            check(normal.await() == 11)
        } finally {
            normal.cancelAndJoin()
        }
        check(bus.postSticky(key, 12))
        check(bus.stickyFlow(key).first() == 12)
        check(bus.consumeStickyLatest(key) == 12)
        check(bus.consumeStickyLatest(key) == null)
    }

    private suspend fun verifyScopedOwnership() = coroutineScope {
        val bus = FlowBus()
        val key = eventKey<String>("consumer.scope")
        val scoped = bus.scoped("shared")
        val owned = bus.openScope("owned")
        try {
            check(bus.postSticky(key, "root"))
            check(scoped.postSticky(key, "shared"))
            check(owned.postSticky(key, "owned"))
            check(bus.stickyFlow(key).first() == "root")
            check(scoped.stickyFlow(key).first() == "shared")
            check(owned.stickyFlow(key).first() == "owned")
            check(owned.closeSuspending().closed)
            check(owned.isClosed)
            val reopened = bus.openScope("owned")
            try {
                check(reopened.consumeStickyLatest(key) == null)
                check(reopened.postSticky(key, "new"))
                check(reopened.stickyFlow(key).first() == "new")
            } finally {
                reopened.close()
            }
            check(scoped.consumeStickyLatest(key) == "shared")
            scoped.removeScope()
            check(scoped.consumeStickyLatest(key) == null)
        } finally {
            owned.close()
            scoped.removeScope()
        }
    }

    private suspend fun verifyCollectorsAndChannel() = coroutineScope {
        val bus = FlowBus()
        val key = eventKey<Int>("consumer.old.collect")
        val oldReceived = CompletableDeferred<Int>()
        val oldCollector = launch(start = CoroutineStart.UNDISPATCHED) {
            bus.collect(key) { oldReceived.complete(it) }
        }
        try {
            bus.emit(key, 21)
            check(oldReceived.await() == 21)
        } finally {
            oldCollector.cancelAndJoin()
        }

        val channel = eventChannel<Int>("consumer.suspending.channel")
        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val bothHandled = CompletableDeferred<Unit>()
        val received = mutableListOf<Int>()
        val channelCollector = launch(start = CoroutineStart.UNDISPATCHED) {
            channel.collectSuspendingOn(bus) {
                if (it == 22) {
                    firstStarted.complete(Unit)
                    releaseFirst.await()
                }
                received += it
                if (received.size == 2) bothHandled.complete(Unit)
            }
        }
        try {
            channel.emitOn(bus, 22)
            firstStarted.await()
            channel.emitOn(bus, 23)
            check(received.isEmpty())
            releaseFirst.complete(Unit)
            bothHandled.await()
            check(received == listOf(22, 23))
        } finally {
            channelCollector.cancelAndJoin()
        }

        val reifiedReceived = CompletableDeferred<String>()
        val reifiedCollector = launch(start = CoroutineStart.UNDISPATCHED) {
            bus.collectSuspending<String>(eventName = "consumer.reified") {
                yield()
                reifiedReceived.complete(it)
            }
        }
        try {
            bus.emit(eventKey<String>("consumer.reified"), "reified")
            check(reifiedReceived.await() == "reified")
        } finally {
            reifiedCollector.cancelAndJoin()
        }

        val stickyReceived = CompletableDeferred<String>()
        val stickyKey = eventKey<String>("consumer.reified.sticky")
        check(bus.postSticky(stickyKey, "sticky"))
        val stickyCollector = launch(start = CoroutineStart.UNDISPATCHED) {
            bus.collectStickySuspending<String>(eventName = stickyKey.name) {
                yield()
                stickyReceived.complete(it)
            }
        }
        try {
            check(stickyReceived.await() == "sticky")
        } finally {
            stickyCollector.cancelAndJoin()
        }
    }
}
