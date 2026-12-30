package com.logan.flowbus.core

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.nanoseconds

@OptIn(ExperimentalCoroutinesApi::class)
class EventStreamTest {
    @Test fun ownedEmitKeepsItsGenerationUntilDeliveryOrCancellation() = runTest {
        val bus = FlowBus()
        val spec = event<Int>("message", buffer = 0, overflow = BufferOverflow.SUSPEND)
        for (cancel in listOf(false, true)) {
            val owner = bus.openScope("room")
            val stream = owner[spec]
            val release = CompletableDeferred<Unit>()
            val received = mutableListOf<Int>()
            val receiver = stream.observe(this) {
                received += it
                if (it == 1) release.await()
            }
            try {
                receiver.awaitSubscribed()
                stream.emit(1)
                runCurrent()
                assertEquals(listOf(1), received)
                val pending = launch(start = CoroutineStart.UNDISPATCHED) { stream.emit(2) }
                assertTrue(pending.isActive)
                owner.close()
                assertEquals(1, owner.tryClose(0).inFlightOperationCount)
                val closed = async(start = CoroutineStart.UNDISPATCHED) { owner.closeSuspending() }
                assertFalse(closed.isCompleted)
                val next = bus.openScope("room")
                try {
                    val replacement = next[spec]
                    assertEquals(0, replacement.tryPublish(3).subscriberCount)
                    if (cancel) pending.cancelAndJoin()
                    release.complete(Unit)
                    pending.join()
                    assertTrue(closed.await().closed)
                    runCurrent()
                    assertEquals(if (cancel) listOf(1) else listOf(1, 2), received)
                    assertFalse(next.isClosed)
                    assertTrue(replacement.tryPublish(4).accepted)
                } finally {
                    next.close()
                }
            } finally {
                release.complete(Unit)
                receiver.cancelAndJoin()
                owner.close()
            }
        }
    }

    @Test fun wideningSignalAndReplaySpecsPreservesStreamIdentity() {
        val bus: EventBus = FlowBus()
        val refresh = signal("refresh")
        val sync = replayEvent<Int>("sync")
        fun <T : Any> bind(spec: EventSpec<T>) = bus[spec]
        assertEquals(bus[sync], bind(sync))
        assertEquals(bus[refresh], bind(refresh))
        assertTrue(bind(refresh) is SignalStream)
        assertNull(bus[refresh].inspect())
    }

    @Test fun diagnosticChannelTracksOnlyTheSelectedStreamAndCurrentGeneration() = runTest {
        val bus = FlowBus()
        val shared = bus.scope("account")
        val spec = replayEvent<Int>("sync")
        val stream = shared[spec]
        val reader = stream.asSource().withReplay(ReplayMode.NONE)
        assertNull(reader.diagnosticChannel())
        assertFalse(bus.hasScope("account"))
        shared.post(spec.key, 0) // 旧 API 的同名普通流不应被误认成回放流。
        assertNull(reader.diagnosticChannel())
        assertFalse(checkNotNull(stream.inspect()).hasStickyFlow)
        stream.tryPublish(1)
        val first = checkNotNull(reader.diagnosticChannel())
        assertTrue(first.isSticky)
        assertEquals(first, stream.diagnosticChannel())
        assertEquals(0, checkNotNull(stream.inspect()).stickySubscriptionCount)
        val before = reader.flow()
        val events = mutableListOf<FlowBusDiagnosticEvent>()
        val registration = bus.observeDiagnostics { events += it }
        try {
            val old = launch(start = CoroutineStart.UNDISPATCHED) { before.collect {} }
            old.cancelAndJoin()
            assertTrue(events.isEmpty())
            val sub = reader.observe(this) {}
            sub.awaitSubscribed()
            stream.emit(2)
            sub.cancelAndJoin()
            assertEquals(3, events.size)
            assertTrue(events.all { it.channel == first })
            stream.clearReplay()
            assertEquals(first, reader.diagnosticChannel())
            shared.removeSticky(spec.key)
            assertNull(reader.diagnosticChannel())
            stream.tryPublish(3)
            val second = checkNotNull(reader.diagnosticChannel())
            assertEquals(first.storeId, second.storeId)
            assertNotEquals(first.flowId, second.flowId)
            bus.removeScope("account")
            assertNull(reader.diagnosticChannel())
            stream.tryPublish(4)
            val third = checkNotNull(reader.diagnosticChannel())
            assertEquals(first.busId, third.busId)
            assertNotEquals(second.storeId, third.storeId)
            assertEquals(third, events.last().channel)
        } finally {
            registration.close()
        }
    }

    @Test fun removingStaleHandleNeverClearsAReplacementStoreOrAnotherBus() {
        val bus = FlowBus()
        val key = replayEvent<Int>("state")
        val old = bus.openScope("room")
        bus.removeScope(old)
        assertTrue(old.isClosed)
        val shared = bus.scope("room")[key]
        shared.tryPublish(1)
        bus.removeScope(old)
        assertEquals(1, shared.peekLatest())
        val current = bus.openScope("room")
        val foreign = FlowBus().openScope("room")
        try {
            current[key].tryPublish(2)
            bus.removeScope(old)
            bus.removeScope(foreign)
            assertFalse(current.isClosed)
            assertFalse(foreign.isClosed)
            assertEquals(2, current[key].peekLatest())
            bus.removeScope(flowBusOwner("room"))
            assertTrue(current.isClosed)
            assertNull(shared.peekLatest())
        } finally {
            current.close()
            foreign.close()
        }
    }

    @Test fun liveDiagnosticChannelDistinguishesInstancesAndRejectsClosedHandles() {
        val spec = signal("refresh")
        val bus = FlowBus()
        val stream = bus[spec]
        val other = FlowBus()[spec]
        stream.tryPublish()
        other.tryPublish()
        val channel = checkNotNull(stream.asSource().diagnosticChannel())
        assertFalse(channel.isSticky)
        assertNotEquals(channel.busId, checkNotNull(other.diagnosticChannel()).busId)
        val owned = bus.openScope("fixed")
        val source = owned[spec].asSource()
        try {
            source.flow()
            val fixed = checkNotNull(source.diagnosticChannel())
            assertEquals(channel.busId, fixed.busId)
            assertNotEquals(channel.storeId, fixed.storeId)
        } finally {
            owned.close()
        }
        assertThrows(IllegalStateException::class.java) { source.diagnosticChannel() }
    }

    @Test fun sourcesRemainIsolatedAndQueriesAreLazy() = runTest {
        val bus = FlowBus()
        val spec = replayEvent<Int>("sync")
        val shared = bus.scope("shared")[spec]
        assertEquals(shared, bus.scope("shared")[replayEvent<Int>("sync")])
        assertNotEquals(shared, bus.scope("other")[spec])
        assertNotEquals(shared, FlowBus().scope("shared")[spec])
        val owned = bus.openScope("owned")
        val fixed = owned[spec]
        assertNull(shared.inspect())
        assertNull(fixed.peekLatest())
        assertNull(shared.consumeLatest())
        shared.clearReplay()
        assertFalse(bus.hasScope("shared"))
        val views = listOf(bus[spec], shared, fixed)
        views.forEachIndexed { i, stream -> stream.emit(i) }
        assertEquals(listOf(0, 1, 2), views.map { it.peekLatest() })
        val old = async(start = CoroutineStart.UNDISPATCHED) { shared.withReplay(ReplayMode.NONE).flow().first() }
        bus.removeScope("shared")
        assertNull(shared.peekLatest())
        shared.tryPublish(4)
        runCurrent()
        assertFalse(old.isCompleted)
        old.cancelAndJoin()
        assertEquals(4, shared.asSource().peekLatest())
        owned.close()
        val next = bus.openScope("owned")
        try {
            assertNotEquals(fixed, next[spec])
            next[spec].tryPublish(6)
            assertThrows(IllegalStateException::class.java) { fixed.tryPublish(7) }
            assertThrows(IllegalStateException::class.java) { fixed.peekLatest() }
            assertEquals(6, next[spec].peekLatest())
        } finally { next.close() }
    }

    @Test fun sameDeclarationWorksWithOldEntriesAndReadOnlyViews() = runTest {
        val bus = FlowBus()
        val key = eventKey<String>("message")
        val spec = event<String>(key.name)
        val stream = bus[spec]
        val readOnly = stream.asSource()
        assertFalse(readOnly is EventPublisher<*>)
        assertFalse(readOnly.flow() is MutableSharedFlow<*>)
        assertFalse(bus.flow(key) is MutableSharedFlow<*>)
        val got = async(start = CoroutineStart.UNDISPATCHED) { readOnly.flow().take(2).toList() }
        bus.post(key, "old")
        val result = stream.tryPublish("new")
        assertTrue(result.accepted)
        assertEquals(1, result.subscriberCount)
        assertEquals(listOf("old", "new"), got.await())
        assertEquals(2L, bus.inspect().root.events.single().normalMetrics.acceptedPostCount)
        bus.postSticky(key, "separate")
        assertEquals("separate", bus.peekStickyLatest(key))
        assertThrows(IllegalStateException::class.java) { bus[replayEvent<String>(key.name)].flow() }
        assertThrows(IllegalArgumentException::class.java) { bus[event<Int>(key.name)].flow() }
        assertThrows(IllegalStateException::class.java) { bus[event<String>(key.name, buffer = 7)].flow() }
        assertEquals(64, stream.inspect()?.normalBufferCapacity)
    }

    @Test fun observeRejectsUnownedScopeBeforeRegistering() = runTest {
        val bus = FlowBus()
        val source = bus.scope("unowned")[signal("refresh")].asSource()
        val unowned = object : CoroutineScope {
            override val coroutineContext = Dispatchers.Unconfined
        }
        var escaped: EventSubscription? = null
        try {
            val error = assertThrows(IllegalArgumentException::class.java) {
                escaped = source.observe(unowned) { fail("unexpected signal") }
            }
            assertTrue(error.message.orEmpty().contains("Job"))
            assertFalse(bus.hasScope("unowned"))
        } finally {
            escaped?.cancelAndJoin()
        }
    }

    @Test fun actualSubscriptionIsReadyBeforeSendingAndTerminationWakesWaiters() = runTest {
        val bus = FlowBus()
        val stream = bus[signal("refresh")]
        val received = CompletableDeferred<Unit>()
        val subscription = stream.observe(this) { received.complete(Unit) }
        assertFalse(subscription.isSubscribed)
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) { subscription.awaitSubscribed() }
        cancelled.cancel()
        assertEquals(1L, subscription.awaitSubscribed())
        assertTrue(subscription.isSubscribed)
        stream.emit()
        received.await()
        subscription.cancelAndJoin()
        assertTrue(subscription.isCompleted)
        assertFalse(subscription.isSubscribed)
        assertTrue(runCatching { subscription.awaitSubscribed() }.exceptionOrNull() is CancellationException)
        val neverStarted = stream.observe(CoroutineScope(Job().apply { cancel() })) { fail() }
        assertTrue(runCatching { neverStarted.awaitSubscribed() }.exceptionOrNull() is CancellationException)
    }

    @Test fun historySelectionDoesNotDropNewEventsOrMergeEqualValues() = runTest {
        for (mode in ReplayMode.values()) {
            val spec = replayEvent<Int>("sync", replay = 3)
            val bus = FlowBus()
            val stream = bus[spec]
            stream.emit(1)
            stream.emit(1)
            stream.emit(2)
            val expected = when (mode) {
                ReplayMode.ALL -> listOf(1, 1, 2, 3)
                ReplayMode.LATEST -> listOf(2, 3)
                ReplayMode.NONE -> listOf(3)
            }
            val values = stream.withReplay(mode).flow { stream.tryPublish(3) }.take(expected.size).toList()
            assertEquals(expected, values)
            assertEquals(listOf(1, 2, 3), stream.replayCache())
            assertEquals(3, stream.consumeLatest())
            assertNull(stream.consumeLatest())
            assertTrue(stream.replayCache().isEmpty())
        }
    }

    @Test fun expirationIsPerCommitAndAppliesToLegacyReadsAndSlowReplay() = runTest {
        var time = 0L
        val bus = FlowBus()
        bus.eventStore().nanoTime = { time }
        val stream = bus[replayEvent<Int>("ttl", replay = 3, ttl = 10.nanoseconds)]
        val key = eventKey<Int>("ttl")
        stream.tryPublish(1)
        time = 5
        bus.postSticky(key, 2)
        time = 9
        assertEquals(listOf(1, 2), stream.replayCache())
        time = 10
        assertEquals(listOf(2), stream.replayCache())
        stream.emit(3)
        val values = mutableListOf<Int>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            stream.collect { values += it; time = 20 }
        }
        runCurrent()
        collector.cancelAndJoin()
        assertEquals(listOf(2), values)
        assertNull(bus.peekStickyLatest(key))
        assertNull(stream.consumeLatest())
        assertEquals(0, bus.inspect().root.events.single().stickyReplayCount)
        assertThrows(IllegalStateException::class.java) { bus[replayEvent<Int>("ttl", replay = 3)].flow() }
    }

    @Test fun signalUsesLiveBufferPolicyAndPreservesReadOnlyAccess() = runTest {
        val bus = FlowBus()
        val spec = signal("refresh", buffer = 0, overflow = BufferOverflow.SUSPEND)
        val signal = bus[spec]
        val received = CompletableDeferred<Unit>()
        val sub = signal.asSource().observe(this) { received.complete(Unit) }
        try {
            awaitAllSubscribed(sub, sub)
            assertEquals(1, signal.inspect()?.normalSubscriptionCount)
            assertEquals(FlowBusPostOutcome.RejectedByBuffer, signal.tryPublish().rejectionReason)
            assertFalse(received.isCompleted)
            assertThrows(IllegalStateException::class.java) { bus[signal("refresh")].tryPublish() }
            signal.emit()
            received.await()
        } finally { sub.cancelAndJoin() }
        assertThrows(IllegalArgumentException::class.java) { signal("negative", buffer = -1) }
    }

    @Test fun cancellingGroupWaitLeavesSubscriptionsOwnedByTheirOriginalScope() = runTest {
        awaitAllSubscribed()
        val stream = FlowBus()[signal("test")]
        val first = stream.observe(this) {}
        val second = stream.observe(this) {}
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) { awaitAllSubscribed(first, second) }
        waiting.cancelAndJoin()
        try {
            awaitAllSubscribed(first, second)
            awaitAllSubscribed(first)
            assertTrue(first.isSubscribed && second.isSubscribed)
            assertEquals(2, stream.tryPublish().subscriberCount)
        } finally {
            first.cancelAndJoin()
            second.cancelAndJoin()
        }
    }

    @Test fun normalBackpressureAndReplayRejectionRemainDistinct() = runTest {
        val bus = FlowBus()
        val normal = bus[event<Int>("unbuffered", 0, BufferOverflow.SUSPEND)]
        assertTrue(normal.tryPublish(1).accepted)
        val registered = normal.observe(this) { fail("rejected or historical delivery") }
        registered.awaitSubscribed()
        assertEquals(FlowBusPostOutcome.RejectedByBuffer, normal.tryPublish(2).rejectionReason)
        registered.cancelAndJoin()
        assertThrows(IllegalArgumentException::class.java) { bus[event<Int>("empty", 0)] }
        assertNull(bus.inspectChannel(eventKey<Int>("empty")))
        val legacy = rawEventKey("legacy")
        bus.postSticky(legacy, "bad")
        val stream = bus[replayEvent<Int>(legacy.name)]
        assertThrows(IllegalArgumentException::class.java) { stream.tryPublish(1) }
        assertEquals("bad", bus.peekStickyLatest(legacy))
    }

    @Test fun suspendedPublicationStartsTtlAtCommitAndLiveDeliveryNeverExpires() = runTest {
        var now = 0L
        val bus = FlowBus()
        bus.eventStore().nanoTime = { now }
        val stream = bus[replayEvent<Int>("late", replay = 1, buffer = 0,
            overflow = BufferOverflow.SUSPEND, ttl = 10.nanoseconds)]
        val gate = CompletableDeferred<Unit>()
        val values = mutableListOf<Int>()
        val subscription = stream.observe(this) {
            values += it
            if (it == 1) gate.await()
        }
        subscription.awaitSubscribed()
        stream.emit(1)
        runCurrent()
        stream.emit(2)
        val pending = launch(start = CoroutineStart.UNDISPATCHED) { stream.emit(3) }
        try {
            assertFalse(pending.isCompleted)
            now = 100
            assertNull(stream.peekLatest())
            gate.complete(Unit)
            pending.join()
            runCurrent()
            assertEquals(listOf(1, 2, 3), values)
            assertEquals(3, stream.peekLatest())
            now = 110
            assertNull(stream.peekLatest())
        } finally {
            gate.complete(Unit)
            subscription.cancelAndJoin()
            pending.cancelAndJoin()
        }
    }

    @Test fun closedScopeRejectsNewCollectionAndPropagatesFailureToWaiters() = runTest {
        val scope = FlowBus().openScope("test")
        val source = scope[event<Int>("closed")]
        scope.close()
        val failed = CompletableDeferred<Throwable>()
        val parent = SupervisorJob()
        val observing = CoroutineScope(coroutineContext + parent + CoroutineExceptionHandler { _, e -> failed.complete(e) })
        try {
            val subscription = source.observe(observing) { fail() }
            val error = runCatching { subscription.awaitSubscribed() }.exceptionOrNull()
            assertTrue(error is IllegalStateException)
            assertSame(failed.await(), error)
            val live = FlowBus()[signal("live")].observe(this) {}
            try {
                val groupError = runCatching { awaitAllSubscribed(live, subscription) }.exceptionOrNull()
                assertSame(error, groupError)
                assertTrue(live.isSubscribed)
            } finally { live.cancelAndJoin() }
            assertTrue(subscription.isCompleted)
        } finally { parent.cancel() }
    }

    @Test fun concurrentFirstUseFixesTypeAndModeWithoutRegisteringTheLoser() {
        val pool = Executors.newFixedThreadPool(2)
        try {
            for (differentType in listOf(false, true)) {
                val bus = FlowBus()
                val barrier = CyclicBarrier(2)
                val name = "first.use"
                val live = bus[event<Int>(name)]
                val attempts = listOf<() -> PublishResult>(
                    { live.tryPublish(1) },
                    if (differentType) ({ bus[event<String>(name)].tryPublish("other") })
                    else ({ bus[replayEvent<Int>(name)].tryPublish(2) })
                )
                val results = attempts.map { send ->
                    pool.submit<Result<PublishResult>> {
                        barrier.await(5, TimeUnit.SECONDS)
                        runCatching(send)
                    }
                }.map { it.get(5, TimeUnit.SECONDS) }
                assertTrue(results.single { it.isSuccess }.getOrThrow().accepted)
                val failure = results.single { it.isFailure }.exceptionOrNull()
                if (differentType) assertTrue(failure is IllegalArgumentException)
                else assertTrue(failure is IllegalStateException)
                val winner = results.indexOfFirst { it.isSuccess }
                val snapshot = bus.inspect().root.events.single()
                assertEquals(1L, snapshot.metrics.acceptedPostCount)
                assertEquals(if (!differentType && winner == 1) 1 else 0, snapshot.stickyReplayCount)
                assertTrue(attempts[winner]().accepted)
                assertEquals(failure?.javaClass, runCatching(attempts[1 - winner]).exceptionOrNull()?.javaClass)
            }
        } finally { pool.shutdownNow() }
    }

    @Test fun reusedStreamChecksCurrentScopeAndRecreatedChannel() = runTest {
        val bus = FlowBus()
        val scope = bus.scope("session")
        val spec = replayEvent<Int>("result", replay = 2, ttl = 10.nanoseconds)
        val stream = scope[spec]
        var now = 0L
        scope.eventStore().nanoTime = { now }
        stream.tryPublish(1)
        val same = scope[replayEvent<Int>(spec.name, replay = 2, ttl = 10.nanoseconds)]
        same.emit(2)
        assertEquals(listOf(1, 2), stream.replayCache())
        scope.removeSticky(spec.key)
        assertNull(stream.peekLatest())
        stream.tryPublish(3)
        assertEquals(listOf(3), same.replayCache())
        now = 10
        assertNull(stream.peekLatest())

        bus.removeScope("session")
        val replacement = scope[replayEvent<Int>(spec.name, replay = 2)]
        replacement.emit(4)
        assertThrows(IllegalStateException::class.java) { stream.tryPublish(5) }
        assertThrows(IllegalStateException::class.java) { stream.flow() }
        assertTrue(runCatching { stream.emit(6) }.exceptionOrNull() is IllegalStateException)
        assertEquals(listOf(4), replacement.replayCache())
        assertEquals(1L, bus.inspectScope("session")!!.events.single().metrics.acceptedPostCount)
        bus.removeScope("session")
        scope.eventStore().nanoTime = { now }
        stream.emit(7)
        assertEquals(7, stream.peekLatest())
        now = 20
        assertNull(stream.peekLatest())
    }

    @Test fun typeConflictNamesScopeAndBothTypesWithoutPayload() {
        val room = FlowBus().scope("room-7")
        val stream = room[replayEvent<String>("account.sync")]
        stream.tryPublish("private-value")
        val other = room[replayEvent<Int>("account.sync")]
        for (action in listOf<() -> Unit>({ other.inspect() }, { other.tryPublish(12345) })) {
            val error = assertThrows(IllegalArgumentException::class.java) { action() }
            val message = error.message.orEmpty()
            assertTrue(message, "room-7" in message && "account.sync" in message)
            assertTrue(message, "kotlin.String -> kotlin.Int" in message)
            assertFalse(message, "private-value" in message || "12345" in message)
        }
        assertEquals(listOf("private-value"), stream.replayCache())
    }

    @Test fun conflictIdentifiesOnlyTheMismatchedFieldAndPreservesHistory() {
        val bus = FlowBus()
        val scope = bus.scope("account")
        scope.eventStore().nanoTime = { 0L }
        val name = "sync.result"
        val ttl = 10.nanoseconds
        val original = scope[replayEvent<String>(name, replay = 2, ttl = ttl)]
        original.tryPublish("private-value")
        val conflicts = mapOf(
            "mode" to event<String>(name),
            "replay" to replayEvent<String>(name, replay = 1, ttl = ttl),
            "buffer" to replayEvent<String>(name, replay = 2, buffer = 1, ttl = ttl),
            "overflow" to replayEvent<String>(name, replay = 2, overflow = BufferOverflow.SUSPEND, ttl = ttl),
            "ttl" to replayEvent<String>(name, replay = 2)
        )
        val values = mapOf(
            "mode" to "replay -> live", "replay" to "2 -> 1", "buffer" to "0 -> 1",
            "overflow" to "DROP_OLDEST -> SUSPEND", "ttl" to "10ns -> none"
        )
        for ((field, spec) in conflicts) {
            val failure = assertThrows(IllegalStateException::class.java) { scope[spec].tryPublish("rejected-value") }
            val message = failure.message.orEmpty()
            assertTrue(message, name in message && "account" in message && "'$field'" in message)
            assertTrue(message, values.getValue(field) in message)
            assertFalse(message, "private-value" in message || "rejected-value" in message)
        }
        assertEquals(listOf("private-value"), original.replayCache())
    }

    @Test fun conflictingConcurrentDeclarationsLeaveExactlyOnePolicy() {
        val bus = FlowBus()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val barrier = CyclicBarrier(2)
            val results = listOf(3, 7).map { capacity ->
                pool.submit<Int?> {
                    barrier.await(5, TimeUnit.SECONDS)
                    val stream = bus[event<Int>("race", buffer = capacity)]
                    try { stream.tryPublish(capacity); capacity } catch (_: IllegalStateException) { null }
                }
            }.mapNotNull { it.get(5, TimeUnit.SECONDS) }
            assertEquals(results.single(), bus.inspectChannel(eventKey<Int>("race"))?.normalBufferCapacity)
            assertEquals(1L, bus.inspect().root.events.single().metrics.acceptedPostCount)
        } finally { pool.shutdownNow() }
    }
}
