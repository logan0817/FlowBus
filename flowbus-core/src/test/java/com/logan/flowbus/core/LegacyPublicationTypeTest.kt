package com.logan.flowbus.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LegacyPublicationTypeTest {
    // 模拟用 1.4.0 编译的 Java 调用方传入与泛型不一致的 KClass。
    @Suppress("UNCHECKED_CAST")
    private fun oldKey(name: String) = eventKey<Int>(name) as EventKey<String>

    @Test fun invalidFirstWriteNeverClaimsAChannel() = runTest {
        val bus = FlowBus()
        val old = oldKey("legacy")
        val error = assertThrows(IllegalArgumentException::class.java) { bus.postSticky(old, "private") }
        assertFalse(error.message.orEmpty().contains("private"))
        assertTrue(runCatching { bus.emit(old, "private") }.exceptionOrNull() is IllegalArgumentException)
        assertNull(bus.inspectChannel(old))
        assertTrue(bus[event<String>(old.name)].tryPublish("valid").accepted)
    }

    @Test fun oldWritersCannotReplaceTypedHistoryOrReachLiveCollectors() = runTest {
        val bus = FlowBus()
        val replay = bus[replayEvent<Int>("count")]
        val typed = eventKey<Int>("count")
        val raw = rawEventKey("count")
        val values = mutableListOf<Int>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { bus.flow(typed).collect { values += it } }
        try {
            replay.tryPublish(42)
            val before = bus.inspect()
            assertThrows(IllegalArgumentException::class.java) { bus.tryPostStickyResult(oldKey("count"), "wrong") }
            assertThrows(IllegalArgumentException::class.java) { bus.tryPostResult(raw, "wrong") }
            assertTrue(runCatching { bus.emitSticky(raw, "wrong") }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(before, bus.inspect())
            assertEquals(42, replay.consumeLatest())
            bus.emit(raw, 1)
            bus.postSticky(raw, 2)
            runCurrent()
            assertEquals(listOf(1), values)
            assertEquals(2, replay.consumeLatest())
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test fun compatibleBindingCanProceedWhileAnUntypedValueWaits() = runTest {
        val bus = FlowBus(FlowBusConfig(normalBufferCapacity = 0, overflowPolicy = BufferOverflow.SUSPEND))
        val raw = rawEventKey("pending.live")
        val gate = CompletableDeferred<Unit>()
        val received = mutableListOf<Any>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            bus.flow(raw).collect { received += it; gate.await() }
        }
        try {
            bus.emit(raw, 1)
            val sender = launch(start = CoroutineStart.UNDISPATCHED) { bus.emit(raw, 2) }
            assertFalse(sender.isCompleted)
            assertThrows(IllegalArgumentException::class.java) { bus[event<String>(raw.name)].flow() }
            bus[event<Number>(raw.name)].flow()
            assertEquals(Number::class.qualifiedName, bus.inspectChannel(raw)?.valueTypeName)
            assertThrows(IllegalArgumentException::class.java) { bus.postSticky(raw, "wrong") }
            gate.complete(Unit)
            sender.join()
            runCurrent()
            assertEquals(listOf(1, 2), received)
        } finally {
            collector.cancelAndJoin()
        }
    }

    @Test fun untypedSuspendedWriteBlocksOnlyIncompatibleTypeUntilCancelled() = runTest {
        val bus = FlowBus(FlowBusConfig(overflowPolicy = BufferOverflow.SUSPEND))
        val raw = rawEventKey("pending")
        val replay = bus[replayEvent<Int>(raw.name)]
        val gate = CompletableDeferred<Unit>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) { bus.stickyFlow(raw).collect { gate.await() } }
        bus.emitSticky(raw, 1)
        runCurrent()
        bus.emitSticky(raw, 2)
        val sender = launch(start = CoroutineStart.UNDISPATCHED) { bus.emitSticky(raw, "wrong") }
        try {
            assertFalse(sender.isCompleted)
            assertThrows(IllegalArgumentException::class.java) { replay.flow() }
            assertThrows(IllegalArgumentException::class.java) { bus.stickyFlow(eventKey<Int>(raw.name)) }
            assertNull(bus.inspectChannel(raw)?.valueTypeName)
            sender.cancelAndJoin()
            assertEquals(2, replay.consumeLatest())
            assertNull(replay.peekLatest())
        } finally {
            sender.cancelAndJoin()
            collector.cancelAndJoin()
        }
    }
}
