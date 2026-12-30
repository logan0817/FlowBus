package com.logan.flowbus.composeconsumer

import android.os.Build
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.EventKey
import com.logan.flowbus.core.FlowBusConfig
import com.logan.flowbus.core.FlowBusDiagnosticEndReason
import com.logan.flowbus.core.FlowBusDiagnosticEvent
import com.logan.flowbus.core.FlowBusDiagnosticFailurePhase
import com.logan.flowbus.core.FlowBusErrorHandler
import com.logan.flowbus.core.eventKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

private class VerificationOwner : LifecycleOwner {
    val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    init {
        registry.currentState = Lifecycle.State.RESUMED
    }
}

private class EffectProbe(val hold: Boolean = false, val fail: Boolean = false) {
    val entered = CompletableDeferred<Unit>()
    val cancelled = CompletableDeferred<Unit>()
    var callbackRevision = 0
    var deliveryCount = 0
}

private class EffectSubscription(
    val source: FlowBus,
    val key: EventKey<EffectProbe>,
    val owner: VerificationOwner,
    val minState: Lifecycle.State,
    val callbackRevision: Int,
    val diagnostic: FlowBusDiagnosticEvent.SubscriptionStarted
)

/** 仅消费者自检：通过真实组合重建与回调屏障验证，不用固定延时推断订阅就绪。 */
@Composable
internal fun ComposeEffectVerification(runId: String) {
    val errors = remember { mutableListOf<Throwable>() }
    val errorHandled = remember { CompletableDeferred<Unit>() }
    val sources = remember {
        List(2) {
            FlowBus(FlowBusConfig(errorHandler = FlowBusErrorHandler { _, error ->
                errors.add(error)
                errorHandled.complete(Unit)
            }))
        }
    }
    val keys = remember { List(2) { eventKey<EffectProbe>("consumer.effect.$it") } }
    val diagnostics = remember { sources.map(::ConsumerDiagnostics) }
    val initialReplay = remember {
        EffectProbe().also { check(sources[0].postSticky(keys[0], it)) }
    }
    val owners = remember { List(3) { VerificationOwner() } }
    val subscriptions = remember { Channel<EffectSubscription>(Channel.UNLIMITED) }
    val subscriptionHistory = remember { mutableListOf<EffectSubscription>() }
    val callbackUpdated = remember { CompletableDeferred<Unit>() }
    var source by remember { mutableStateOf(sources[0]) }
    var key by remember { mutableStateOf(keys[0]) }
    var owner by remember { mutableStateOf(owners[0]) }
    var minState by remember { mutableStateOf(Lifecycle.State.STARTED) }
    var visible by remember { mutableStateOf(true) }
    var callbackRevision by remember { mutableStateOf(1) }
    var status by remember { mutableStateOf("RUNNING runId=$runId") }
    val phases = remember { mutableListOf<String>() }
    val legacySource = remember { FlowBus() }
    val legacyKey = remember { eventKey<EffectProbe>("consumer.binary.130.compose") }
    val legacyOwner = remember { VerificationOwner() }
    val legacySubscriptions = remember { Channel<Unit>(Channel.UNLIMITED) }
    val legacyCallbackUpdated = remember { CompletableDeferred<Unit>() }
    var legacyCallbackRevision by remember { mutableStateOf(1) }
    var legacyVisible by remember { mutableStateOf(true) }
    val legacyCallbackTag = legacyCallbackRevision
    if (legacyVisible) {
        Legacy130FlowBusEffect(legacySource, legacyKey, legacyOwner,
            onSubscribed = { check(legacySubscriptions.trySend(Unit).isSuccess) }) { probe ->
            probe.callbackRevision = legacyCallbackTag
            probe.deliveryCount += 1
            probe.entered.complete(Unit)
            if (probe.hold) {
                try {
                    awaitCancellation()
                } finally {
                    probe.cancelled.complete(Unit)
                }
            }
        }
    }
    SideEffect {
        if (legacyCallbackTag == 2) legacyCallbackUpdated.complete(Unit)
    }

    // 每次重组重建只读视图，验证新入口的默认 owner、LATEST 和回调更新。
    val spec = remember { com.logan.flowbus.core.replayEvent<Int>("consumer.bound", replay = 2) }
    val observations = remember { Channel<Pair<Int, Int>>(Channel.UNLIMITED) }
    val registrations = remember { mutableListOf<Int>() }
    val boundReady = remember { Channel<Int>(Channel.UNLIMITED) }
    val bound = remember {
        FlowBus().also {
            check(it[spec].tryPublish(10).accepted)
            check(it[spec].tryPublish(20).accepted)
        }
    }
    var selectedBus by remember { mutableStateOf(bound) }
    var replayMode by remember { mutableStateOf(com.logan.flowbus.core.ReplayMode.LATEST) }
    val callbackTag = callbackRevision
    com.logan.flowbus.compose.FlowBusEffect(
        selectedBus[spec].asSource(), replay = replayMode,
        onSubscribed = {
            registrations.add(callbackTag)
            check(boundReady.trySend(registrations.size).isSuccess)
        }
    ) { observations.send(it to callbackTag) }
    val sourceAtComposition = source
    val keyAtComposition = key
    val ownerAtComposition = owner
    val minStateAtComposition = minState
    if (visible) {
        FlowBusEffect(source, key, owner, minState, isSticky = true, onSubscribed = {
            val diagnostic = diagnostics[sources.indexOf(sourceAtComposition)].started().last()
            check(diagnostic.channel.eventName == keyAtComposition.name && diagnostic.channel.isSticky)
            val subscription = EffectSubscription(
                sourceAtComposition, keyAtComposition, ownerAtComposition, minStateAtComposition, callbackTag, diagnostic
            )
            subscriptionHistory.add(subscription)
            check(subscriptions.trySend(subscription).isSuccess)
        }) { probe ->
            probe.callbackRevision = callbackTag
            probe.deliveryCount += 1
            probe.entered.complete(Unit)
            if (probe.fail) error("expected consumer callback failure")
            if (probe.hold) {
                try {
                    awaitCancellation()
                } finally {
                    probe.cancelled.complete(Unit)
                }
            }
        }
    }
    SideEffect {
        if (callbackTag == 2) callbackUpdated.complete(Unit)
    }

    LaunchedEffect(runId) {
        fun passed(name: String) {
            phases.add(name)
            status = "RUNNING runId=$runId phases=${phases.joinToString(",")}"
        }

        suspend fun receive(hold: Boolean = false, fail: Boolean = false): EffectProbe {
            val probe = EffectProbe(hold, fail)
            check(source.postSticky(key, probe))
            probe.entered.await()
            check(probe.callbackRevision == callbackRevision)
            check(probe.deliveryCount == 1)
            return probe
        }

        fun assertSubscriptionCount(expected: Int) {
            check(subscriptionHistory.size == expected) {
                "Expected $expected subscriptions, got ${subscriptionHistory.size}"
            }
            check(subscriptions.tryReceive().isFailure) { "Unexpected extra subscription notification" }
            check(diagnostics.sumOf { it.started().size } == expected) {
                "Diagnostic start count disagrees with actual subscription notifications"
            }
        }

        suspend fun expectEnded(expected: Int) {
            while (diagnostics.sumOf { it.ended().size } < expected) withFrameNanos { }
            val ended = diagnostics.flatMap { it.ended() }
            check(ended.size == expected)
            check(ended.all { it.reason == FlowBusDiagnosticEndReason.Cancelled && it.failureType == null })
            check(ended.map { it.channel.busId to it.subscriptionId }.toSet().size == expected)
            val previous = subscriptionHistory.take(expected).map { it.diagnostic }
            check(previous.all { started ->
                ended.any { it.channel == started.channel && it.subscriptionId == started.subscriptionId }
            })
        }

        suspend fun expectSubscription(expected: Int) {
            val subscription = subscriptions.receive()
            check(subscription.source === source)
            check(subscription.key == key)
            check(subscription.owner === owner)
            check(subscription.minState == minState)
            check(subscription.callbackRevision == callbackRevision)
            assertSubscriptionCount(expected)
            expectEnded(expected - 1)
        }

        try {
            withTimeout(30_000) {
                expectSubscription(1)
                initialReplay.entered.await()
                check(initialReplay.callbackRevision == 1 && initialReplay.deliveryCount == 1)
                check(boundReady.receive() == 1)
                check(observations.receive() == (20 to 1))
                passed("initial-replay")
                passed("subscription-established")

                callbackRevision = 2
                callbackUpdated.await()
                bound[spec].emit(30)
                check(observations.receive() == (30 to 2))
                check(registrations == listOf(1))
                receive()
                assertSubscriptionCount(1)
                check(diagnostics.all { it.ended().isEmpty() })
                passed("callback-updated-without-resubscribe")

                // 与旧入口的来源切换共用这一阶段，分别验证新入口的历史选择和注销。
                replayMode = com.logan.flowbus.core.ReplayMode.NONE
                Log.i("FlowBusCompose", "runId=$runId waiting for NONE")
                check(boundReady.receive() == 2)
                Log.i("FlowBusCompose", "runId=$runId NONE subscribed")
                bound[spec].emit(31)
                check(observations.receive() == (31 to 2))
                val replacement = FlowBus()
                replacement[spec].emit(40)
                selectedBus = replacement
                Log.i("FlowBusCompose", "runId=$runId waiting for source replacement")
                check(boundReady.receive() == 3)
                Log.i("FlowBusCompose", "runId=$runId replacement subscribed")
                while (bound[spec].inspect()?.stickySubscriptionCount != 0) {
                    androidx.compose.runtime.withFrameNanos { }
                }
                check(replacement[spec].inspect()?.stickySubscriptionCount == 1)
                bound[spec].emit(32)
                replacement[spec].emit(41)
                check(observations.receive() == (41 to 2))
                replayMode = com.logan.flowbus.core.ReplayMode.ALL
                Log.i("FlowBusCompose", "runId=$runId waiting for ALL")
                check(boundReady.receive() == 4)
                Log.i("FlowBusCompose", "runId=$runId ALL subscribed")
                check(observations.receive() == (40 to 2))
                check(observations.receive() == (41 to 2))
                check(registrations == listOf(1, 2, 2, 2))
                Log.i("FlowBusCompose", "runId=$runId bound checks complete")

                var pending = receive(hold = true)
                val nextSource = EffectProbe()
                check(sources[1].postSticky(keys[0], nextSource))
                source = sources[1]
                pending.cancelled.await()
                expectSubscription(2)
                nextSource.entered.await()
                check(nextSource.callbackRevision == 2 && nextSource.deliveryCount == 1)
                check(subscriptionHistory[0].diagnostic.channel.busId != subscriptionHistory[1].diagnostic.channel.busId)
                passed("source-replaced")

                pending = receive(hold = true)
                val nextKey = EffectProbe()
                check(source.postSticky(keys[1], nextKey))
                key = keys[1]
                pending.cancelled.await()
                expectSubscription(3)
                nextKey.entered.await()
                val sourceDiagnostic = subscriptionHistory[1].diagnostic.channel
                val keyDiagnostic = subscriptionHistory[2].diagnostic.channel
                check(sourceDiagnostic.busId == keyDiagnostic.busId && sourceDiagnostic.flowId != keyDiagnostic.flowId)
                passed("key-replaced")

                pending = receive(hold = true)
                val nextOwner = EffectProbe()
                check(source.postSticky(key, nextOwner))
                owner = owners[1]
                pending.cancelled.await()
                expectSubscription(4)
                nextOwner.entered.await()
                owners[0].registry.currentState = Lifecycle.State.DESTROYED
                receive()
                passed("owner-replaced")

                pending = receive(hold = true)
                owner.registry.currentState = Lifecycle.State.STARTED
                minState = Lifecycle.State.RESUMED
                pending.cancelled.await()
                assertSubscriptionCount(4)
                expectEnded(4)
                val resumeProbe = EffectProbe()
                check(source.postSticky(key, resumeProbe))
                check(!resumeProbe.entered.isCompleted)
                owner.registry.currentState = Lifecycle.State.RESUMED
                expectSubscription(5)
                resumeProbe.entered.await()
                passed("min-state-replaced")

                pending = receive(hold = true)
                visible = false
                pending.cancelled.await()
                assertSubscriptionCount(5)
                expectEnded(5)
                val restored = EffectProbe()
                check(source.postSticky(key, restored))
                check(!restored.entered.isCompleted)
                visible = true
                expectSubscription(6)
                restored.entered.await()
                passed("composition-disposed-restored")

                pending = receive(hold = true)
                owner.registry.currentState = Lifecycle.State.CREATED
                pending.cancelled.await()
                assertSubscriptionCount(6)
                expectEnded(6)
                val restarted = EffectProbe()
                check(source.postSticky(key, restarted))
                check(!restarted.entered.isCompleted)
                owner.registry.currentState = Lifecycle.State.RESUMED
                expectSubscription(7)
                restarted.entered.await()
                passed("lifecycle-stopped-restarted")

                receive(fail = true)
                errorHandled.await()
                check(errors.size == 1 && errors.single() is IllegalStateException)
                val failure = diagnostics.flatMap { it.failures() }.single()
                val active = subscriptionHistory.last().diagnostic
                check(failure.channel == active.channel && failure.subscriptionId == active.subscriptionId)
                check(failure.phase == FlowBusDiagnosticFailurePhase.SubscriberCallback)
                check(failure.exceptionType == IllegalStateException::class.java.name)
                receive()
                assertSubscriptionCount(7)
                passed("callback-error-continued")

                pending = receive(hold = true)
                owner.registry.currentState = Lifecycle.State.DESTROYED
                pending.cancelled.await()
                assertSubscriptionCount(7)
                expectEnded(7)
                val afterDestroy = EffectProbe()
                check(source.postSticky(key, afterDestroy))
                check(!afterDestroy.entered.isCompleted)
                owner = owners[2]
                expectSubscription(8)
                afterDestroy.entered.await()
                check(errors.size == 1) // 协作式取消不能交给普通异常策略。
                check(diagnostics.sumOf { it.failures().size } == 1)
                passed("destroyed-source-retained")
                visible = false
                expectEnded(8)

                legacySubscriptions.receive()
                val legacyFirst = EffectProbe()
                check(legacySource.post(legacyKey, legacyFirst))
                legacyFirst.entered.await()
                check(legacyFirst.callbackRevision == 1 && legacyFirst.deliveryCount == 1)
                legacyCallbackRevision = 2
                legacyCallbackUpdated.await()
                check(legacySubscriptions.tryReceive().isFailure)
                val legacyPending = EffectProbe(hold = true)
                check(legacySource.post(legacyKey, legacyPending))
                legacyPending.entered.await()
                check(legacyPending.callbackRevision == 2 && legacyPending.deliveryCount == 1)
                legacyOwner.registry.currentState = Lifecycle.State.CREATED
                legacyPending.cancelled.await()
                val legacyOffline = EffectProbe()
                check(legacySource.post(legacyKey, legacyOffline))
                check(!legacyOffline.entered.isCompleted)
                legacyOwner.registry.currentState = Lifecycle.State.STARTED
                legacySubscriptions.receive()
                val legacyResumed = EffectProbe(hold = true)
                check(legacySource.post(legacyKey, legacyResumed))
                legacyResumed.entered.await()
                check(legacyResumed.callbackRevision == 2 && legacyResumed.deliveryCount == 1)
                legacyVisible = false
                legacyResumed.cancelled.await()
                while (legacySource.inspectChannel(legacyKey)?.normalSubscriptionCount != 0) yield()
                check(!legacyOffline.entered.isCompleted)
                passed("binary-1.3.0-composable")
                status = "PASS API=${Build.VERSION.SDK_INT} checks=${phases.size} runId=$runId"
                Log.i("FlowBusCompose", status)
            }
        } catch (error: CancellationException) {
            if (error !is TimeoutCancellationException) throw error
            status = "FAIL runId=$runId phase=${phases.lastOrNull()}"
            Log.e("FlowBusCompose", status, error)
        } catch (error: Exception) {
            status = "FAIL runId=$runId phase=${phases.lastOrNull()}"
            Log.e("FlowBusCompose", status, error)
        } finally {
            visible = false
            legacyVisible = false
            legacyOwner.registry.currentState = Lifecycle.State.DESTROYED
            legacySubscriptions.close()
            owners.forEach { it.registry.currentState = Lifecycle.State.DESTROYED }
            subscriptions.close()
            diagnostics.forEach { it.close() }
        }
    }

    VerificationResult(status + System.lineSeparator() + phases.joinToString(","))
}
