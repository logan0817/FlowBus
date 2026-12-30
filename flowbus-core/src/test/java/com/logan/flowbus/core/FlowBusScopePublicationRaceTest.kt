package com.logan.flowbus.core

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class FlowBusScopePublicationRaceTest {
    @Test
    fun `concurrent publishers finish on their own generation after close and reopen`() = runBlocking {
        val bus = FlowBus()
        val count = 4
        val pool = Executors.newFixedThreadPool(count)
        val spec = replayEvent<Int>("message", replay = count, buffer = 0, overflow = BufferOverflow.SUSPEND)
        val shared = bus.scope("room")[spec]
        try {
            repeat(100) { iteration ->
                val lifecycle = Job()
                val old = bus.openScope("room", lifecycle)
                val stream = old[spec]
                var registrations = 0
                val flow = stream.flow { registrations++ }
                val identity = checkNotNull(stream.diagnosticChannel())
                val receiver = async(start = CoroutineStart.UNDISPATCHED) { flow.take(count).toList() }
                assertEquals(1, registrations)
                val published = CountDownLatch(count)
                val release = CountDownLatch(1)
                // 诊断发生在提交之后、在途计数递减之前。把所有线程固定在同一个清理窗口。
                val observer = bus.observeDiagnostics { event ->
                    if (event is FlowBusDiagnosticEvent.Published && event.channel == identity) {
                        published.countDown()
                        assertTrue(release.await(10, TimeUnit.SECONDS))
                    }
                }
                try {
                    val sends = (0 until count).map { id -> pool.submit<Boolean> { stream.tryPublish(id).accepted } }
                    assertTrue(published.await(5, TimeUnit.SECONDS))
                    val order = stream.replayCache()
                    assertEquals((0 until count).toList(), order.sorted())
                    if (iteration % 2 == 0) lifecycle.complete() else old.close()
                    assertTrue(old.isClosed)
                    assertEquals(count, old.tryClose(0).inFlightOperationCount)
                    assertNull(shared.peekLatest())
                    val next = bus.openScope("room")
                    try {
                        assertTrue(next[spec].tryPublish(-1).accepted)
                        assertNotEquals(identity.storeId, checkNotNull(shared.diagnosticChannel()).storeId)
                        bus.removeScope(old)
                        observer.close()
                        release.countDown()
                        sends.forEach { assertTrue(it.get(5, TimeUnit.SECONDS)) }
                        withTimeout(5_000) {
                            assertTrue(old.closeSuspending().closed)
                            assertEquals(order, receiver.await())
                        }
                        val replayed = mutableListOf<Int>()
                        val probe = launch(start = CoroutineStart.UNDISPATCHED) { flow.collect { replayed += it } }
                        probe.cancelAndJoin()
                        assertEquals(2, registrations)
                        assertTrue(replayed.isEmpty())
                        assertEquals(listOf(-1), shared.replayCache())
                        assertEquals(0, shared.inspect()?.stickySubscriptionCount)
                    } finally {
                        next.close()
                    }
                } finally {
                    release.countDown()
                    observer.close()
                    receiver.cancelAndJoin()
                    lifecycle.cancel()
                    old.close()
                }
                assertFalse(bus.hasScope("room"))
            }
        } finally {
            pool.shutdownNow()
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
        }
    }
}
