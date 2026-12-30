package com.logan.flowbus

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.ReplayMode
import com.logan.flowbus.core.awaitAllSubscribed
import com.logan.flowbus.core.event
import com.logan.flowbus.core.replayEvent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EventSourceAndroidTest {
    private class Owner : LifecycleOwner, ViewModelStoreOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
        override val viewModelStore = ViewModelStore()
    }

    @Test fun groupRequiresOverlappingRegistrationsAcrossIndependentOwners() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val a = Owner()
        val b = Owner()
        try {
            a.lifecycle.currentState = Lifecycle.State.STARTED
            b.lifecycle.currentState = Lifecycle.State.CREATED
            val stream = FlowBus()[event<Int>("shared")]
            val received = mutableListOf<String>()
            val first = stream.observe(a) { received += "a$it" }
            val second = stream.observe(b) { received += "b$it" }
            val ready = async { awaitAllSubscribed(first, second) }
            runCurrent()
            assertTrue(first.isSubscribed)
            assertFalse(ready.isCompleted)
            a.lifecycle.currentState = Lifecycle.State.CREATED
            runCurrent()
            b.lifecycle.currentState = Lifecycle.State.STARTED
            runCurrent()
            assertFalse(first.isSubscribed)
            assertTrue(second.isSubscribed)
            assertFalse("The two subscriptions have never been active together", ready.isCompleted)
            a.lifecycle.currentState = Lifecycle.State.STARTED
            ready.await()
            stream.emit(1)
            runCurrent()
            assertEquals(listOf("a1", "b1"), received.sorted())
        } finally {
            a.lifecycle.currentState = Lifecycle.State.DESTROYED
            b.lifecycle.currentState = Lifecycle.State.DESTROYED
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test fun groupStopsWaitingWhenLaterOwnerIsDestroyedBeforeFirstStarts() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val a = Owner()
        val b = Owner()
        try {
            a.lifecycle.currentState = Lifecycle.State.CREATED
            b.lifecycle.currentState = Lifecycle.State.CREATED
            val stream = FlowBus()[event<Int>("closed")]
            val first = stream.observe(a) {}
            val second = stream.observe(b) {}
            val waiting = async { runCatching { awaitAllSubscribed(first, second) }.exceptionOrNull() }
            runCurrent()
            b.lifecycle.currentState = Lifecycle.State.DESTROYED
            runCurrent()
            assertTrue(waiting.isCompleted)
            assertTrue(waiting.await() is CancellationException)
            assertFalse(first.isCancelled)
            a.lifecycle.currentState = Lifecycle.State.STARTED
            assertEquals(1L, first.awaitSubscribed())
        } finally {
            a.lifecycle.currentState = Lifecycle.State.DESTROYED
            b.lifecycle.currentState = Lifecycle.State.DESTROYED
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test fun javaAndKotlinShareTheSourceWhileTheViewOwnsCollection() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        FlowBusAndroid.resetForTests()
        val activity = Owner()
        val view = Owner()
        try {
            val spec = event<String>("page.title")
            val javaBus = FlowBusJava.eventBus(activity)
            assertSame(activity.eventBus, javaBus)
            assertNotSame(view.eventBus, javaBus)
            val received = mutableListOf<String>()
            view.lifecycle.currentState = Lifecycle.State.STARTED
            val handle = FlowBusJava.observe(view, javaBus.stream(spec).asSource()) { received += it }
            handle.awaitSubscribed()
            view.eventBus[spec].emit("wrong store")
            activity.eventBus[spec].emit("visible")
            runCurrent()
            view.lifecycle.currentState = Lifecycle.State.DESTROYED
            runCurrent()
            assertTrue(handle.isCompleted)
            assertEquals(0, javaBus[spec].inspect()?.normalSubscriptionCount)
            javaBus[spec].emit("after destroy")
            runCurrent()
            assertEquals(listOf("visible"), received)
        } finally {
            view.lifecycle.currentState = Lifecycle.State.DESTROYED
            runCurrent()
            view.viewModelStore.clear()
            activity.viewModelStore.clear()
            FlowBusAndroid.resetForTests()
            Dispatchers.resetMain()
        }
    }

    @Test fun ownerAndLegacyGlobalRemainDistinctAcrossRestarts() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        FlowBusAndroid.resetForTests()
        val owner = Owner()
        try {
            val spec = event<Int>("v2.owner")
            val stream = owner.eventBus[spec]
            val oldGlobal = FlowBusAndroid.legacyGlobal[spec]
            val global = FlowBus.global[spec]
            val events = mutableListOf<Int>()
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            val subscriptions = listOf(stream, oldGlobal, global).mapIndexed { i, source ->
                source.observe(owner) { events += i * 100 + it }
            }
            runCurrent()
            assertTrue(subscriptions.none { it.isSubscribed })
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            subscriptions.forEach { assertEquals(1L, it.awaitSubscribed()) }
            postEventTo(owner, 1, eventName = spec.name)
            postEvent(2, eventName = spec.name)
            global.tryPublish(3)
            runCurrent()
            assertEquals(listOf(1, 102, 203), events.sorted())
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            runCurrent()
            val next = async { subscriptions.first().awaitSubscribed() }
            stream.emit(4)
            runCurrent()
            assertFalse(next.isCompleted)
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            assertEquals(2L, next.await())
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            runCurrent()
            assertTrue(subscriptions.all { it.isCompleted })
            assertEquals(3, events.size)
        } finally {
            owner.viewModelStore.clear()
            FlowBusAndroid.resetForTests()
            Dispatchers.resetMain()
        }
    }

    @Test fun migrationAndRollbackKeepHistoryInItsOriginalBus() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        FlowBusAndroid.resetForTests()
        val live = event<Int>("migration.live")
        val history = replayEvent<Int>("migration.history")
        val legacy = FlowBusAndroid.legacyGlobal
        val current = FlowBus.global
        try {
            postStickyEvent(10, eventName = history.name)
            assertEquals(10, legacy[history].peekLatest())
            assertNull(current[history].peekLatest())
            val oldEvents = mutableListOf<Int>()
            val observing = launch(start = CoroutineStart.UNDISPATCHED) {
                eventFlow<Int>(eventName = live.name).take(2).toList(oldEvents)
            }
            legacy[live].tryPublish(1)
            legacy[history].emit(11)
            assertEquals(11, stickyEventFlow<Int>(history.name).first())
            current[live].tryPublish(2)
            current[history].emit(12)
            runCurrent()
            assertEquals(listOf(1), oldEvents)
            assertEquals(11, stickyEventFlow<Int>(history.name).first())
            postEvent(3, eventName = live.name)
            observing.join()
            assertEquals(listOf(1, 3), oldEvents)
            assertEquals(12, current[history].consumeLatest())
            assertEquals(11, legacy[history].consumeLatest())
        } finally {
            current[history].clearReplay()
            FlowBusAndroid.resetForTests()
            Dispatchers.resetMain()
        }
    }

    @Test fun restartWaitsForPreviousCallbackAndDestructionWakesEveryWaiter() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val owner = Owner()
        val gate = CompletableDeferred<Unit>()
        try {
            val stream = FlowBus()[event<Int>("restart")]
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            val values = mutableListOf<Int>()
            val subscription = stream.observe(owner) { value ->
                values += value
                if (value == 1) withContext(NonCancellable) { gate.await() }
            }
            assertEquals(1L, subscription.awaitSubscribed())
            stream.emit(1)
            runCurrent()
            assertEquals(listOf(1), values)
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            runCurrent()
            assertFalse(subscription.isSubscribed)
            val next = List(2) { async { subscription.awaitSubscribed() } }
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            runCurrent()
            assertTrue(next.none { it.isCompleted })
            assertFalse(subscription.isCompleted)
            gate.complete(Unit)
            assertEquals(listOf(2L, 2L), next.awaitAll())
            stream.emit(2)
            runCurrent()
            assertEquals(listOf(1, 2), values)
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            runCurrent()
            val waiting = List(2) { async { runCatching { subscription.awaitSubscribed() }.exceptionOrNull() } }
            runCurrent()
            assertTrue(waiting.none { it.isCompleted })
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            assertTrue(waiting.awaitAll().all { it is CancellationException })
            assertTrue(subscription.isCompleted)
            val late = stream.observe(owner) { fail() }
            runCurrent()
            assertTrue(late.isCompleted)
            assertTrue(runCatching { late.awaitSubscribed() }.exceptionOrNull() is CancellationException)
        } finally {
            gate.complete(Unit)
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test fun javaRunnableReceivesReadOnlySignalsOnlyWhileActive() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val owner = Owner()
        try {
            val signal = FlowBus()[com.logan.flowbus.core.signal("refresh")]
            val source = signal.asSource()
            assertFalse(source is com.logan.flowbus.core.EventPublisher<*>)
            var calls = 0
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            val handle = FlowBusJava.observe(owner, source, Runnable { calls++ })
            runCurrent()
            signal.tryPublish()
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            assertEquals(1L, handle.awaitSubscribed())
            signal.tryPublish()
            runCurrent()
            assertEquals(1, calls)
            handle.cancelAndJoin()
            signal.tryPublish()
            runCurrent()
            assertEquals(1, calls)
        } finally {
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test fun replayModeAndCancellationBeforeActivation() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val owner = Owner()
        try {
            val stream = FlowBus()[replayEvent<Int>("test", replay = 3)]
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            assertThrows(IllegalArgumentException::class.java) { stream.observe(owner, Lifecycle.State.DESTROYED) {} }
            val cancelled = stream.observe(owner) { fail() }
            val wait = async { runCatching { cancelled.awaitSubscribed() }.exceptionOrNull() }
            runCurrent()
            cancelled.cancel()
            assertTrue(wait.await() is CancellationException)
            val events = mutableListOf<Int>()
            val subscription = stream.observe(owner, replay = ReplayMode.LATEST) { events += it }
            stream.emit(1)
            stream.emit(2)
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            runCurrent()
            assertEquals(listOf(2), events)
            subscription.cancelAndJoin()
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            runCurrent()
        } finally { Dispatchers.resetMain() }
    }
}
