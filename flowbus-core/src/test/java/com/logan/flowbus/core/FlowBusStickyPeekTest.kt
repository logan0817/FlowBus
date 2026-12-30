package com.logan.flowbus.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class FlowBusStickyPeekTest {
    private val key = eventKey<Int>("sticky.peek")

    @After
    fun tearDown() {
        DefaultFlowBus.resetForTests()
    }

    @Test
    fun `peek preserves entire replay and does not change diagnostics or subscriptions`() = runTest {
        for (capacity in listOf(1, 3)) {
            val bus = FlowBus(FlowBusConfig(stickyReplay = capacity))
            val records = mutableListOf<FlowBusDiagnosticEvent>()
            val registration = bus.observeDiagnostics { records += it }
            try {
                (1..4).forEach { bus.postSticky(key, it) }
                val before = bus.inspect()
                val recordCount = records.size
                repeat(2) { assertEquals(4, bus.peekStickyLatest(key)) }
                assertEquals(before, bus.inspect())
                assertEquals(recordCount, records.size)
                assertEquals((5 - capacity..4).toList(), bus.stickyFlow(key).take(capacity).toList())
                assertEquals(4, bus.consumeStickyLatest(key))
                assertNull(bus.peekStickyLatest(key))
            } finally {
                registration.close()
            }
        }
    }

    @Test
    fun `unknown peek does not bind type configuration or initialize default bus`() {
        val bus = FlowBus()
        assertNull(bus.peekStickyLatest(key))
        assertTrue(bus.inspect().root.events.isEmpty())
        bus.configureChannel(eventKey<String>(key.name), FlowBusChannelConfig(stickyReplay = 2))

        assertNull(DefaultFlowBus.peekStickyLatest(key))
        assertNull(DefaultFlowBus.peekStickyLatest<Int>(key.name))
        assertNull(eventChannel<Int>(key.name).peekStickyLatest())
        DefaultFlowBus.install(bus)
        assertSame(bus, DefaultFlowBus.raw())
    }

    @Test
    fun `unknown scoped peek creates neither store nor channel`() {
        val bus = FlowBus()
        assertNull(bus.scoped("shared").peekStickyLatest(key))
        assertNull(bus.inspectScope("shared"))
        val scope = bus.openScope("owned")
        try {
            assertNull(scope.peekStickyLatest(key))
            assertFalse(bus.hasScope("owned"))
        } finally {
            scope.close()
        }
        assertThrows(IllegalStateException::class.java) { scope.peekStickyLatest(key) }
    }

    @Test
    fun `peek preserves type protection even for empty bound channel`() {
        val bus = FlowBus()
        val wrongType = eventKey<String>(key.name)
        bus.configureChannel(key, FlowBusChannelConfig())
        assertThrows(IllegalArgumentException::class.java) { bus.peekStickyLatest(wrongType) }
        bus.postSticky(key, 7)
        assertThrows(IllegalArgumentException::class.java) { bus.peekStickyLatest(wrongType) }
        assertEquals(7, bus.consumeStickyLatest(key))
    }

    @Test
    fun `peek validates legacy untyped payload without binding or consuming it`() {
        val bus = FlowBus()
        bus.postSticky(rawEventKey(key.name), "legacy")
        val before = bus.inspect()
        assertThrows(IllegalArgumentException::class.java) { bus.peekStickyLatest(key) }
        assertEquals("legacy", bus.peekStickyLatest(eventKey<String>(key.name)))
        assertEquals(before, bus.inspect())
    }

    @Test
    fun `peek separates root shared owned default and channel sources`() {
        val bus = FlowBus()
        val shared = bus.scoped("shared")
        val owned = bus.openScope("owned")
        val channel = eventChannel<Int>(key.name)
        try {
            bus.postSticky(key, 1)
            shared.postSticky(key, 2)
            owned.postSticky(key, 3)
            DefaultFlowBus.postSticky(key, 4)
            assertEquals(1, bus.peekStickyLatest<Int>(key.name))
            assertEquals(2, shared.peekStickyLatest<Int>(key.name))
            assertEquals(3, owned.peekStickyLatest<Int>(key.name))
            assertEquals(4, DefaultFlowBus.peekStickyLatest<Int>(key.name))
            assertEquals(1, channel.peekStickyLatestOn(bus))
            assertEquals(2, channel.peekStickyLatestOn(shared))
            assertEquals(3, channel.peekStickyLatestOn(owned))
            assertEquals(4, channel.peekStickyLatest())
            owned.close()
            val reopened = bus.openScope("owned")
            try {
                assertNull(reopened.peekStickyLatest(key))
                reopened.postSticky(key, 5)
                assertEquals(5, reopened.peekStickyLatest(key))
                assertThrows(IllegalStateException::class.java) { owned.peekStickyLatest(key) }
            } finally {
                reopened.close()
            }
        } finally {
            owned.close()
        }
    }

    @Test
    fun `normal events zero replay and cleared or removed replay return null`() {
        val bus = FlowBus()
        bus.post(key, 1)
        assertNull(bus.peekStickyLatest(key))
        bus.postSticky(key, 2)
        bus.clearSticky(key)
        assertNull(bus.peekStickyLatest(key))
        bus.postSticky(key, 3)
        bus.removeSticky(key)
        assertNull(bus.peekStickyLatest(key))
        val zeroReplayBus = FlowBus(FlowBusConfig(stickyReplay = 0, stickyExtraBufferCapacity = 1))
        zeroReplayBus.postSticky(key, 4)
        assertNull(zeroReplayBus.peekStickyLatest(key))
    }

    @Test
    fun `peek excludes pending suspended publication and closing scope rejects it`() = runTest {
        val bus = FlowBus(FlowBusConfig(stickyReplay = 1, overflowPolicy = BufferOverflow.SUSPEND))
        val scope = bus.openScope("pending")
        val release = CompletableDeferred<Unit>()
        val received = CompletableDeferred<Unit>()
        val collector = launch(start = CoroutineStart.UNDISPATCHED) {
            scope.stickyFlow(key).collect {
                received.complete(Unit)
                release.await()
            }
        }
        try {
            scope.emitSticky(key, 1)
            received.await()
            scope.emitSticky(key, 2)
            val sending = async(start = CoroutineStart.UNDISPATCHED) { scope.emitSticky(key, 3) }
            try {
                assertFalse(sending.isCompleted)
                assertEquals(2, scope.peekStickyLatest(key))
                val closing = async(start = CoroutineStart.UNDISPATCHED) { scope.closeSuspending() }
                try {
                    assertFalse(closing.isCompleted)
                    assertThrows(IllegalStateException::class.java) { scope.peekStickyLatest(key) }
                } finally {
                    closing.cancelAndJoin()
                }
                assertEquals(2, scope.peekStickyLatest(key))
                release.complete(Unit)
                sending.await()
                assertEquals(3, scope.peekStickyLatest(key))
            } finally {
                sending.cancelAndJoin()
            }
        } finally {
            release.complete(Unit)
            collector.cancelAndJoin()
            scope.close()
        }
    }
}
