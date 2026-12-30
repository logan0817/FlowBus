package com.logan.flowbus.composeconsumer

import android.os.Build
import android.util.Log
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.logan.flowbus.core.EventKey
import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.FlowBusConfig
import com.logan.flowbus.core.FlowBusDiagnosticEndReason
import com.logan.flowbus.core.FlowBusDiagnosticFailurePhase
import com.logan.flowbus.core.FlowBusErrorContext
import com.logan.flowbus.core.FlowBusErrorHandler
import com.logan.flowbus.core.FlowBusErrorPhase
import com.logan.flowbus.core.FlowBusLogger
import com.logan.flowbus.core.eventKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CountDownLatch
import kotlin.coroutines.CoroutineContext

private class PolicyOwner(initialState: Lifecycle.State = Lifecycle.State.RESUMED) : LifecycleOwner {
    val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    init { registry.currentState = initialState }
}

private class PolicyProbe(val failure: Exception? = null) {
    val entered = CompletableDeferred<Unit>()
    val finished = CompletableDeferred<Unit>()
}

private class PolicyLogger : FlowBusLogger {
    val warnings = mutableListOf<Throwable?>()
    override fun warn(tag: String, message: String, throwable: Throwable?) { warnings.add(throwable) }
}

/** 此组合只包含 effect，没有 UI 节点；结果由外层真实 Activity 的组合呈现。 */
private class EffectOnlyApplier : AbstractApplier<Unit>(Unit) {
    override fun insertTopDown(index: Int, instance: Unit) = error("Unexpected UI node")
    override fun insertBottomUp(index: Int, instance: Unit) = error("Unexpected UI node")
    override fun remove(index: Int, count: Int) = Unit
    override fun move(from: Int, to: Int, count: Int) = Unit
    override fun onClear() = Unit
}

/**
 * 测试专用独立 Recomposer：记录预期 effect 异常及 runner 终止原因，隔离外层结果组合。
 * 不修改 FlowBusEffect 或其错误策略；普通接入的 Rethrow 仍传播到调用方的组合上下文。
 */
private class PolicyComposition(
    context: CoroutineContext,
    val owner: PolicyOwner = PolicyOwner()
) {
    val failure = CompletableDeferred<Throwable>()
    val started = CompletableDeferred<Unit>()
    private val supervisor = SupervisorJob(context[Job])
    private val scope = CoroutineScope(context + supervisor + CoroutineExceptionHandler { _, error ->
        failure.complete(error)
    })
    private val recomposer = Recomposer(scope.coroutineContext)
    private val runner = scope.launch { recomposer.runRecomposeAndApplyChanges() }.also { job ->
        job.invokeOnCompletion { cause ->
            // Recomposer 会把 effect 失败包装为 runner 的取消原因，不保证交给异常处理器。
            var error = cause
            while (error is CancellationException) error = error.cause
            if (error != null) failure.complete(error)
        }
    }
    private val composition = Composition(EffectOnlyApplier(), recomposer)

    // 先由调用方登记资源，再组合内容，保证同步参数异常也能进入 finally 清理。
    fun start(
        source: FlowBus,
        key: EventKey<PolicyProbe>,
        sticky: Boolean = false,
        minState: Lifecycle.State = Lifecycle.State.STARTED,
        onSubscribed: (() -> Unit)? = null,
        callback: suspend (PolicyProbe) -> Unit = { it.failure?.let { failure -> throw failure } }
    ) {
        composition.setContent {
            FlowBusEffect(source, key, owner, minState, sticky, onSubscribed) { probe ->
                probe.entered.complete(Unit)
                try { callback(probe) } finally { probe.finished.complete(Unit) }
            }
            LaunchedEffect(Unit) { started.complete(Unit) }
        }
    }

    suspend fun close() {
        if (owner.registry.currentState == Lifecycle.State.INITIALIZED) {
            owner.registry.currentState = Lifecycle.State.CREATED
        }
        owner.registry.currentState = Lifecycle.State.DESTROYED
        composition.dispose()
        recomposer.cancel()
        runner.cancelAndJoin()
        supervisor.cancelAndJoin()
    }

    suspend fun awaitFailure(): Throwable {
        val error = failure.await()
        recomposer.join()
        check(runner.isCancelled)
        return error
    }
}

/** 真实 Compose runtime 的错误策略及受控非协作取消验收，不强制终止回调。 */
@Composable
internal fun ComposePolicyVerification(runId: String) {
    var status by remember { mutableStateOf("RUNNING runId=$runId") }
    val phases = remember { mutableListOf<String>() }
    LaunchedEffect(runId) {
        val key = eventKey<PolicyProbe>("consumer.policy")
        val sessions = mutableListOf<PolicyComposition>()
        val diagnostics = mutableListOf<ConsumerDiagnostics>()
        var step = "default-subscription"

        fun passed(name: String) {
            phases.add(name)
            status = "RUNNING runId=$runId phases=${phases.joinToString(",")}"
            step = "$name/next"
        }

        suspend fun subscribers(source: FlowBus, expected: Int) {
            while (source.inspect().root.events.firstOrNull { it.eventName == key.name }
                    ?.subscriptionCount != expected) withFrameNanos { }
        }

        suspend fun receive(source: FlowBus, failure: Exception? = null): PolicyProbe {
            subscribers(source, 1)
            val probe = PolicyProbe(failure)
            check(source.post(key, probe))
            step += "/entered"
            probe.entered.await()
            step += "/finished"
            probe.finished.await()
            return probe
        }

        fun observe(source: FlowBus): ConsumerDiagnostics =
            ConsumerDiagnostics(source).also { diagnostics.add(it) }

        suspend fun ended(recorder: ConsumerDiagnostics, expected: Int) {
            while (recorder.ended().size < expected) withFrameNanos { }
            val ended = recorder.ended()
            val started = recorder.started()
            check(ended.size == expected && started.size >= expected)
            check(ended.map { it.subscriptionId }.toSet().size == expected)
            check(ended.all { end ->
                started.any { it.channel == end.channel && it.subscriptionId == end.subscriptionId }
            })
        }

        fun assertCallbackFailure(recorder: ConsumerDiagnostics, error: Throwable) {
            val failure = recorder.failures().single()
            val started = recorder.started().single()
            check(failure.phase == FlowBusDiagnosticFailurePhase.SubscriberCallback)
            check(failure.exceptionType == error.javaClass.name)
            check(failure.channel == started.channel && failure.subscriptionId == started.subscriptionId)
        }

        try {
            withTimeout(30_000) {
                suspend fun session(source: FlowBus, sticky: Boolean = false,
                                    callback: suspend (PolicyProbe) -> Unit = {
                                        it.failure?.let { failure -> throw failure }
                                    }): PolicyComposition = PolicyComposition(currentCoroutineContext()).also {
                    sessions.add(it)
                    it.start(source, key, sticky = sticky, callback = callback)
                }

                for (state in listOf(Lifecycle.State.INITIALIZED, Lifecycle.State.DESTROYED)) {
                    val source = FlowBus()
                    val recorder = observe(source)
                    val composition = PolicyComposition(currentCoroutineContext()).also { sessions.add(it) }
                    var subscriptions = 0
                    var callbacks = 0
                    try {
                        val rejection = try {
                            composition.start(source, key, minState = state,
                                onSubscribed = { subscriptions++ }, callback = { callbacks++ })
                            null
                        } catch (error: IllegalArgumentException) {
                            error
                        }
                        check(rejection != null && rejection.message.orEmpty().contains(state.name)) {
                            "Expected synchronous threshold rejection for $state"
                        }
                        check(source.inspectChannel(key) == null && subscriptions == 0 && callbacks == 0)
                        check(!composition.started.isCompleted)
                        check(recorder.started().isEmpty() && recorder.ended().isEmpty() && recorder.failures().isEmpty())
                    } finally {
                        composition.close()
                    }
                }
                passed("invalid-lifecycle-thresholds-rejected")

                for (state in listOf(Lifecycle.State.CREATED, Lifecycle.State.STARTED, Lifecycle.State.RESUMED)) {
                    val source = FlowBus()
                    val recorder = observe(source)
                    val owner = PolicyOwner(Lifecycle.State.INITIALIZED)
                    val composition = PolicyComposition(currentCoroutineContext(), owner).also { sessions.add(it) }
                    var notifications = 0
                    try {
                        val below = when (state) {
                            Lifecycle.State.CREATED -> Lifecycle.State.INITIALIZED
                            Lifecycle.State.STARTED -> Lifecycle.State.CREATED
                            else -> Lifecycle.State.STARTED
                        }
                        owner.registry.currentState = below
                        composition.start(source, key, minState = state, onSubscribed = { notifications++ })
                        composition.started.await()
                        check(notifications == 0 && source.inspectChannel(key) == null)
                        check(recorder.started().isEmpty())
                        owner.registry.currentState = state
                        subscribers(source, 1)
                        check(notifications == 1)
                        check(recorder.started().size == 1 && recorder.ended().isEmpty())
                        receive(source)
                        if (state == Lifecycle.State.CREATED) {
                            owner.registry.currentState = Lifecycle.State.STARTED
                            owner.registry.currentState = Lifecycle.State.RESUMED
                            withFrameNanos { }
                            check(notifications == 1)
                            check(recorder.started().size == 1 && recorder.ended().isEmpty())
                        } else {
                            owner.registry.currentState = below
                            subscribers(source, 0)
                            ended(recorder, 1)
                            val missed = PolicyProbe()
                            check(source.post(key, missed))
                            owner.registry.currentState = state
                            subscribers(source, 1)
                            check(notifications == 2)
                            check(recorder.started().size == 2)
                            receive(source)
                            check(!missed.entered.isCompleted)
                        }
                        owner.registry.currentState = Lifecycle.State.DESTROYED
                        subscribers(source, 0)
                        ended(recorder, notifications)
                        check(recorder.failures().isEmpty())
                        check(!composition.failure.isCompleted)
                    } finally {
                        composition.close()
                    }
                }
                passed("supported-lifecycle-thresholds")

                for (state in listOf(Lifecycle.State.CREATED, Lifecycle.State.STARTED, Lifecycle.State.RESUMED)) {
                    val source = FlowBus()
                    val recorder = observe(source)
                    val owner = PolicyOwner(Lifecycle.State.CREATED)
                    owner.registry.currentState = Lifecycle.State.DESTROYED
                    val composition = PolicyComposition(currentCoroutineContext(), owner).also { sessions.add(it) }
                    var callbacks = 0
                    try {
                        composition.start(source, key, minState = state,
                            onSubscribed = { callbacks++ }, callback = { callbacks++ })
                        composition.started.await()
                        check(callbacks == 0 && source.inspectChannel(key) == null)
                        check(!composition.failure.isCompleted)
                        check(recorder.started().isEmpty() && recorder.ended().isEmpty() && recorder.failures().isEmpty())
                    } finally {
                        composition.close()
                    }
                }
                passed("destroyed-owner-does-not-subscribe")

                // 不覆盖默认 errorHandler；最外层测试 Recomposer 观察传播后的同一异常。
                val defaultLogger = PolicyLogger()
                val defaultSource = FlowBus(FlowBusConfig(logger = defaultLogger))
                val defaultDiagnostics = observe(defaultSource)
                val defaultSession = session(defaultSource)
                val callbackFailure = IllegalStateException("expected default failure")
                receive(defaultSource, callbackFailure)
                step = "default-error-propagation"
                check(defaultSession.awaitFailure() === callbackFailure)
                step = "default-unsubscribe"
                subscribers(defaultSource, 0)
                ended(defaultDiagnostics, 1)
                assertCallbackFailure(defaultDiagnostics, callbackFailure)
                check(defaultDiagnostics.ended().single().reason == FlowBusDiagnosticEndReason.Failed)
                check(defaultDiagnostics.ended().single().failureType == callbackFailure.javaClass.name)
                val missed = PolicyProbe()
                check(defaultSource.post(key, missed))
                check(!missed.entered.isCompleted)
                check(defaultLogger.warnings.single() === callbackFailure)
                defaultSession.close()
                step = "default-replacement"
                val replacement = session(defaultSource)
                receive(defaultSource)
                check(defaultDiagnostics.started().size == 2)
                replacement.close()
                ended(defaultDiagnostics, 2)
                passed("default-rethrow-terminates-source-retained")

                val ignoreLogger = PolicyLogger()
                val ignoreSource = FlowBus(FlowBusConfig(logger = ignoreLogger,
                    errorHandler = FlowBusErrorHandler.Ignore))
                val ignoreDiagnostics = observe(ignoreSource)
                val ignoreSession = session(ignoreSource)
                receive(ignoreSource, callbackFailure)
                receive(ignoreSource)
                check(ignoreLogger.warnings.single() === callbackFailure)
                check(!ignoreSession.failure.isCompleted)
                assertCallbackFailure(ignoreDiagnostics, callbackFailure)
                check(ignoreDiagnostics.ended().isEmpty())
                ignoreSession.close()
                ended(ignoreDiagnostics, 1)
                passed("ignore-logs-and-continues")

                val contexts = mutableListOf<FlowBusErrorContext>()
                val handled = mutableListOf<Throwable>()
                val customSource = FlowBus(FlowBusConfig(errorHandler = FlowBusErrorHandler { context, error ->
                    contexts.add(context)
                    handled.add(error)
                }))
                val customDiagnostics = observe(customSource)
                val customSession = session(customSource)
                receive(customSource, callbackFailure)
                receive(customSource)
                val context = contexts.single()
                check(handled.single() === callbackFailure)
                check(context.phase == FlowBusErrorPhase.SubscriberCallback && context.eventName == key.name)
                check(context.expectedValueType == PolicyProbe::class && context.actualValueType == PolicyProbe::class)
                check(context.scopeName == null && !context.isSticky && context.dispatcher == null)
                check(!customSession.failure.isCompleted)
                assertCallbackFailure(customDiagnostics, callbackFailure)
                check(customDiagnostics.ended().isEmpty())
                customSession.close()
                ended(customDiagnostics, 1)
                passed("custom-handler-context-and-continue")

                val legacyErrors = mutableListOf<Throwable>()
                val legacySource = FlowBus(FlowBusConfig(errorHandler =
                    FlowBusErrorHandler.fromThrowableHandler { legacyErrors.add(it) }))
                val legacyDiagnostics = observe(legacySource)
                val legacySession = session(legacySource)
                receive(legacySource, callbackFailure)
                receive(legacySource)
                check(legacyErrors.single() === callbackFailure && !legacySession.failure.isCompleted)
                assertCallbackFailure(legacyDiagnostics, callbackFailure)
                check(legacyDiagnostics.ended().isEmpty())
                legacySession.close()
                ended(legacyDiagnostics, 1)
                passed("legacy-handler-continues")

                val handlerFailure = IllegalArgumentException("expected handler failure")
                val throwingErrors = mutableListOf<Throwable>()
                val throwingSource = FlowBus(FlowBusConfig(errorHandler = FlowBusErrorHandler { _, error ->
                    throwingErrors.add(error)
                    throw handlerFailure
                }))
                val throwingDiagnostics = observe(throwingSource)
                val throwingSession = session(throwingSource)
                receive(throwingSource, callbackFailure)
                check(throwingSession.awaitFailure() === handlerFailure)
                check(throwingErrors.single() === callbackFailure)
                subscribers(throwingSource, 0)
                ended(throwingDiagnostics, 1)
                assertCallbackFailure(throwingDiagnostics, callbackFailure)
                check(throwingDiagnostics.ended().single().reason == FlowBusDiagnosticEndReason.Failed)
                check(throwingDiagnostics.ended().single().failureType == handlerFailure.javaClass.name)
                throwingSession.close()
                passed("handler-failure-propagates")

                val cancellationLogger = PolicyLogger()
                val cancellationErrors = mutableListOf<Throwable>()
                val cancellationSource = FlowBus(FlowBusConfig(logger = cancellationLogger,
                    errorHandler = FlowBusErrorHandler { _, error -> cancellationErrors.add(error) }))
                val cancellationDiagnostics = observe(cancellationSource)
                val cancellationSession = session(cancellationSource)
                receive(cancellationSource, CancellationException("expected callback cancellation"))
                subscribers(cancellationSource, 0)
                ended(cancellationDiagnostics, 1)
                check(cancellationDiagnostics.failures().isEmpty())
                check(cancellationDiagnostics.ended().single().reason == FlowBusDiagnosticEndReason.Cancelled)
                check(cancellationLogger.warnings.isEmpty() && cancellationErrors.isEmpty())
                check(!cancellationSession.failure.isCompleted)
                cancellationSession.owner.registry.currentState = Lifecycle.State.CREATED
                cancellationSession.owner.registry.currentState = Lifecycle.State.RESUMED
                receive(cancellationSource)
                check(cancellationDiagnostics.started().size == 2)
                cancellationSession.close()
                ended(cancellationDiagnostics, 2)
                passed("cancellation-bypasses-error-handler")

                suspend fun nonCooperative(blockingWorker: Boolean, injectedFailure: IllegalStateException? = null) {
                    val suspendGate = CompletableDeferred<Unit>()
                    val workerGate = CountDownLatch(1)
                    val logger = PolicyLogger()
                    val errors = mutableListOf<Throwable>()
                    val source = FlowBus(FlowBusConfig(logger = logger,
                        errorHandler = FlowBusErrorHandler { _, error -> errors.add(error) }))
                    val recorder = observe(source)
                    val holding = PolicyProbe()
                    val originalJob = CompletableDeferred<Job>()
                    val workFinished = CompletableDeferred<Unit>()
                    val next = PolicyProbe()
                    var activeCallbacks = 0
                    val composition = session(source, sticky = true) { probe ->
                        check(activeCallbacks == 0) { "Overlapping lifecycle callbacks" }
                        activeCallbacks++
                        try {
                            if (probe === holding) {
                                val job = checkNotNull(currentCoroutineContext()[Job])
                                if (blockingWorker) {
                                    withContext(Dispatchers.Default) {
                                        originalJob.complete(job)
                                        workerGate.await()
                                        workFinished.complete(Unit)
                                    }
                                } else {
                                    withContext(NonCancellable) {
                                        originalJob.complete(job)
                                        suspendGate.await()
                                        workFinished.complete(Unit)
                                    }
                                }
                            } else {
                                // 新一次生命周期收集必须等旧回调结束，不与其并发。
                                check(probe === next && holding.finished.isCompleted)
                            }
                        } finally {
                            activeCallbacks--
                        }
                    }
                    try {
                        subscribers(source, 1)
                        check(source.postSticky(key, holding))
                        val job = originalJob.await()
                        if (injectedFailure != null) throw injectedFailure
                        composition.owner.registry.currentState = Lifecycle.State.CREATED
                        while (!job.isCancelled) withFrameNanos { }
                        composition.owner.registry.currentState = Lifecycle.State.RESUMED
                        check(source.inspect().root.events.single { it.eventName == key.name }.subscriptionCount == 1)
                        check(source.postSticky(key, next))
                        check(!job.isCompleted && !holding.finished.isCompleted && !next.entered.isCompleted)
                        check(!workFinished.isCompleted)
                        check(recorder.started().size == 1 && recorder.ended().isEmpty()) {
                            "Cancellation request must not report the held callback as finished"
                        }
                        // 取消请求已到达，但工作只在显式释放后才能结束。
                        if (blockingWorker) workerGate.countDown() else suspendGate.complete(Unit)
                        workFinished.await()
                        holding.finished.await()
                        next.entered.await()
                        next.finished.await()
                        ended(recorder, 1)
                        check(recorder.started().size == 2)
                        check(recorder.ended().single().subscriptionId == recorder.started().first().subscriptionId)
                        check(recorder.ended().single().reason == FlowBusDiagnosticEndReason.Cancelled)
                        check(recorder.failures().isEmpty())
                        check(logger.warnings.isEmpty() && errors.isEmpty() && !composition.failure.isCompleted)
                    } finally {
                        // 在退出 withTimeout 前释放，否则父任务等待子协程，外层 finally 无法进入。
                        suspendGate.complete(Unit)
                        workerGate.countDown()
                        withContext(NonCancellable) {
                            composition.close()
                            if (originalJob.isCompleted) {
                                check(originalJob.await().isCompleted && holding.finished.isCompleted)
                                check(workFinished.isCompleted && activeCallbacks == 0)
                            }
                        }
                    }
                    ended(recorder, 2)
                }
                // 两种非协作等待均须在释放前失败后完成清理，并保留原始异常。
                for (blockingWorker in listOf(false, true)) {
                    val expected = IllegalStateException("Injected failure before gate release: blocking=$blockingWorker")
                    val observed = try {
                        nonCooperative(blockingWorker, injectedFailure = expected)
                        null
                    } catch (error: IllegalStateException) {
                        error
                    }
                    check(observed === expected)
                }
                nonCooperative(blockingWorker = false)
                passed("noncancellable-restart-waits-for-callback")
                nonCooperative(blockingWorker = true)
                passed("blocking-worker-restart-waits-for-callback")
                status = "PASS API=${Build.VERSION.SDK_INT} checks=${phases.size} runId=$runId"
                Log.i("FlowBusComposePolicy", status)
            }
        } catch (error: CancellationException) {
            if (error !is TimeoutCancellationException) throw error
            status = "FAIL runId=$runId phase=${phases.lastOrNull()} step=$step"
            Log.e("FlowBusComposePolicy", status, error)
        } catch (error: Exception) {
            status = "FAIL runId=$runId phase=${phases.lastOrNull()} step=$step"
            Log.e("FlowBusComposePolicy", status, error)
        } finally {
            withContext(NonCancellable) { sessions.forEach { it.close() } }
            diagnostics.forEach { it.close() }
        }
    }
    VerificationResult(status + System.lineSeparator() + phases.joinToString(","))
}
