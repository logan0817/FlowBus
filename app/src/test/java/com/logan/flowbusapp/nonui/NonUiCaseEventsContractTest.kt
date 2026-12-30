package com.logan.flowbusapp.nonui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NonUiCaseEventsContractTest {

    @Test
    fun `non ui log events expose routing metadata outside message text`() {
        assertHasRoutingMetadata<ViewModelSyncLog>()
        assertHasRoutingMetadata<RepositorySyncLog>()
        assertHasRoutingMetadata<WorkerSyncLog>()
    }

    @Test
    fun workerFirstDoesNotCompleteUntilCurrentRepositoryResponds() {
        val worker = WorkerSyncLog("sync", 2, "worker")
        val first = SyncState(ready = true, requestId = 2).append(worker, 12)
        assertTrue(first.running)
        assertFalse(first.complete)
        assertSame(first, first.append(worker, 13))
        assertSame(first, first.append(RepositorySyncLog("sync", 1, "old"), 14))
        val repository = RepositorySyncLog("sync", 2, "repository")
        val done = first.append(repository, 16)
        assertTrue(done.complete)
        assertFalse(done.running)
        assertEquals(listOf(Receipt(worker, 12), Receipt(repository, 16)), done.receipts)
    }

    private inline fun <reified T : Any> assertHasRoutingMetadata() {
        val fields = T::class.java.declaredFields.map { it.name }

        assertTrue(fields.contains("scopeName"))
        assertTrue(fields.contains("requestId"))
        assertTrue(fields.contains("message"))
    }
}
